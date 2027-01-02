package com.ribin.lumenplay.cast

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.HlsSegmentFormat
import com.google.android.gms.cast.HlsVideoSegmentFormat
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.core.cast.CastMedia
import com.ribin.lumenplay.core.cast.CastMeta
import com.ribin.lumenplay.core.cast.CastProgress
import com.ribin.lumenplay.core.cast.RemoteIdle
import com.ribin.lumenplay.core.cast.RemoteState
import com.ribin.lumenplay.core.cast.RemoteStatus
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.ReportState
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.player.ProgressReporter
import com.ribin.lumenplay.data.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Google Cast for the touch layout (process-wide, main thread): the Cast SDK's session, device
 * discovery through MediaRouter (only while the app is in the foreground), loading a title on
 * the Default Media Receiver ([CastLauncher]) and progress sync from the receiver's status
 * ([CastProgress] → the same [ProgressReporter] as local playback). The UI reads [state].
 *
 * Never started on the TV layout, and without Google Play services [init] leaves [state]
 * unsupported: no button, no crash ([CastGate]).
 */
object CastHub {
    private const val TAG = "LumenCast"

    private val _state = MutableStateFlow(CastUiState())
    val state: StateFlow<CastUiState> = _state.asStateFlow()

    /** The device chooser / "Casting to …" sheet is open. */
    val sheetOpen = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    // All three hold only the application context (AppGraph is the app's one graph, CastContext and
    // MediaRouter are process singletons themselves): nothing Activity-scoped can leak through them.
    @SuppressLint("StaticFieldLeak") private var graph: AppGraph? = null
    @SuppressLint("StaticFieldLeak") private var castContext: CastContext? = null
    @SuppressLint("StaticFieldLeak") private var router: MediaRouter? = null
    private var selector: MediaRouteSelector? = null
    private var discovering = false
    private var demo = false

    private var client: RemoteMediaClient? = null
    private var progress: CastProgress? = null
    private var current: CastJob? = null
    private var loadJob: Job? = null

    /** What to cast once the chosen device connects (a hand-over from the phone's player). */
    private var pending: (() -> Unit)? = null

    /** Phone layout only: start the Cast SDK if this device can (see [CastGate]). Idempotent. */
    fun init(context: Context, graph: AppGraph, phoneLayout: Boolean) {
        if (castContext != null || demo) return
        this.graph = graph
        val app = context.applicationContext
        val cc = CastGate.start(
            phoneLayout,
            playServicesOk = { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) == ConnectionResult.SUCCESS },
            init = { @Suppress("DEPRECATION") CastContext.getSharedInstance(app) },
        ) ?: return
        castContext = cc
        router = MediaRouter.getInstance(app)
        selector = cc.mergedSelector ?: MediaRouteSelector.Builder()
            .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
            .build()
        cc.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
        _state.update { it.copy(supported = true) }
        // a session that outlived the app (the TV still plays): pick it up
        cc.sessionManager.currentCastSession?.let(::attach)
    }

    /** The app came to the foreground: look for devices (stops in [stopDiscovery]). */
    fun startDiscovery() {
        val r = router ?: return
        val sel = selector ?: return
        if (discovering) return
        discovering = true
        r.addCallback(sel, routes, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
        refreshRoutes()
    }

    fun stopDiscovery() {
        if (!discovering) return
        discovering = false
        router?.removeCallback(routes)
    }

    // ── devices ───────────────────────────────────────────────────────────────────────

    private val routes = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
    }

    private fun refreshRoutes() {
        val r = router ?: return
        val sel = selector ?: return
        val found = r.routes.filter { !it.isDefault && !it.isBluetooth && it.isEnabled && it.matchesSelector(sel) }
            .map { CastTarget(it.id, it.name, it.description) }
        _state.update { it.copy(devices = found) }
    }

    /** Connect to [target] (the SDK starts a session; [sessions] hears it). */
    fun connect(target: CastTarget, then: (() -> Unit)? = null) {
        if (demo) { demoConnect(target); return }
        val route = router?.routes?.firstOrNull { it.id == target.id } ?: return
        pending = then
        _state.update { it.copy(connecting = true, error = null) }
        route.select()
    }

    /** Stop casting: the receiver app closes ([CastProgress] reports "stopped" where it was). */
    fun disconnect() {
        if (demo) { _state.update { it.copy(connectedTo = null, now = null) }; return }
        progress?.end()
        castContext?.sessionManager?.endCurrentSession(true)
    }

    // ── casting a title ───────────────────────────────────────────────────────────────

    /**
     * Play [item] on the connected receiver at [positionMs] ([com.ribin.lumenplay.core.playback.ResumePolicy.AUTO]:
     * its resume point). [audio] / [subtitle] (+ [keepSubtitle]) carry the phone player's choice over.
     */
    fun cast(item: MediaItem, positionMs: Long, audio: AudioTrack? = null, subtitle: SubtitleTrack? = null, keepSubtitle: Boolean = false) {
        if (demo) { demoPlay(item, positionMs); return }
        val g = graph ?: return
        loadJob?.cancel()
        loadJob = scope.launch {
            val job = runSuspendCatching { CastLauncher(g).prepare(item, positionMs, audio, subtitle, keepSubtitle) }
                .getOrElse { e -> fail((e as? CastFailure)?.message ?: "Couldn't cast this title."); return@launch }
            val c = client ?: return@launch fail("The Cast device disconnected.")
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "load ${job.media}")
            g.music.castStarted()
            progress?.end()
            adopted = null
            current = job
            progress = progressFor(job.media.meta, job.reporter, job.item)
            _state.update { it.copy(now = nowOf(job.media, job.item.server.kind, 0L, false, true), error = null) }
            c.load(loadRequest(job.media)).setResultCallback { r ->
                if (!r.status.isSuccess) fail("The Cast device couldn't play this title.")
            }
        }
    }

    /** Kids: what a parent left playing on the receiver isn't shown (it plays on). */
    private fun shown(): Boolean = graph?.kids?.gateNow()?.let { g -> current?.item?.let(g::allows) == true } != false

    /** Kids just started watching ([com.ribin.lumenplay.data.ProfileManager]). */
    fun kidsStarted() { scope.launch { if (!shown()) _state.update { it.copy(now = null) } } }

    /** True when [cast] would go to a receiver now (Play / Resume cast instead of opening the player). */
    val castsNow: Boolean get() = _state.value.connected

    /** Trailers stay on the phone (they never report progress). */
    fun castable(item: MediaItem): Boolean = item.type != MediaType.OTHER

    fun togglePlay() {
        if (demo) { _state.update { s -> s.copy(now = s.now?.copy(playing = !s.now.playing)) }; return }
        client?.togglePlayback()
    }

    fun seekBy(deltaMs: Long) {
        if (demo) { _state.update { s -> s.copy(now = s.now?.let { n -> n.copy(positionMs = (n.positionMs + deltaMs).coerceIn(0L, n.durationMs)) }) }; return }
        val c = client ?: return
        val to = (c.approximateStreamPosition + deltaMs).coerceAtLeast(0L)
        c.seek(MediaSeekOptions.Builder().setPosition(to).build())
    }

    fun clearError() = _state.update { it.copy(error = null) }

    private fun fail(msg: String) {
        _state.update { it.copy(error = msg, now = if (current == null) null else it.now) }
    }

    private fun loadRequest(m: CastMedia): MediaLoadRequestData {
        val meta = MediaMetadata(if (m.subtitle != null) MediaMetadata.MEDIA_TYPE_TV_SHOW else MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, m.title)
            m.subtitle?.let { putString(MediaMetadata.KEY_SUBTITLE, it) }
        }
        val tracks = m.textTracks.map { t ->
            MediaTrack.Builder(t.id, MediaTrack.TYPE_TEXT)
                .setContentId(t.url)
                .setContentType("text/vtt")
                .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                .apply { t.name?.let(::setName); t.language?.let(::setLanguage) }
                .build()
        }
        val info = MediaInfo.Builder(m.url)
            .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(m.contentType)
            .setMetadata(meta)
            .setMediaTracks(tracks)
            .setCustomData(JSONObject(m.meta.toJson()))
            .apply {
                m.durationMs?.let(::setStreamDuration)
                if (m.hls) {
                    setHlsSegmentFormat(HlsSegmentFormat.TS)
                    setHlsVideoSegmentFormat(HlsVideoSegmentFormat.MPEG2_TS)
                }
            }
            .build()
        return MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(m.startMs)
            .apply { if (tracks.isNotEmpty()) setActiveTrackIds(longArrayOf(tracks.first().id)) }
            .build()
    }

    /** Reports for [meta] to [reporter]'s server; [item] (when known) also gets LumenPlay's own resume memory. */
    private fun progressFor(meta: CastMeta, reporter: com.ribin.lumenplay.core.playback.PlaybackReporter?, item: MediaItem?): CastProgress {
        val r = ProgressReporter()
        r.bind(ProgressReporter.sinkOf(reporter))
        r.newSession(meta.playSessionId)
        return CastProgress(
            r,
            state = { pos, d, paused, buffering ->
                ReportState(meta.itemId, meta.mediaSourceId, meta.playSessionId, pos, paused, meta.method, meta.audioIndex, meta.subtitleIndex, d, buffering)
            },
            remember = { pos, d, ended -> if (item != null && item.type != MediaType.OTHER) graph?.resume?.record(item, pos, d, ended) },
        )
    }

    // ── the SDK's session + the receiver's status ─────────────────────────────────────

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) { _state.update { it.copy(connecting = true) } }
        override fun onSessionStarted(session: CastSession, sessionId: String) { attach(session); pending?.invoke(); pending = null }
        override fun onSessionStartFailed(session: CastSession, error: Int) { pending = null; _state.update { it.copy(connecting = false, error = "Couldn't connect to the Cast device.") } }
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionEnded(session: CastSession, error: Int) = detach()
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session)
        override fun onSessionResumeFailed(session: CastSession, error: Int) = detach()
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    private val media = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() = statusChanged()
        override fun onMetadataUpdated() = statusChanged()
    }

    private val ticks = RemoteMediaClient.ProgressListener { _, _ -> statusChanged() }

    private fun attach(session: CastSession) {
        val c = session.remoteMediaClient
        client?.unregisterCallback(media)
        client?.removeProgressListener(ticks)
        client = c
        c?.registerCallback(media)
        c?.addProgressListener(ticks, 1_000L)
        _state.update { it.copy(connecting = false, connectedTo = session.castDevice?.friendlyName ?: "Cast device") }
        statusChanged()
    }

    private fun detach() {
        progress?.end()
        progress = null
        current = null
        adopted = null
        pending = null
        client?.unregisterCallback(media)
        client?.removeProgressListener(ticks)
        client = null
        _state.update { it.copy(connecting = false, connectedTo = null, now = null) }
    }

    private fun statusChanged() {
        val c = client ?: return
        val info = c.mediaInfo
        val meta = CastMeta.parse(info?.customData?.toString())
        // the receiver plays a title of ours we have no reports for (the app was restarted): adopt it
        if (meta != null && progress == null) adopt(meta)
        val st = when (c.playerState) {
            MediaStatus.PLAYER_STATE_PLAYING -> RemoteState.PLAYING
            MediaStatus.PLAYER_STATE_PAUSED -> RemoteState.PAUSED
            MediaStatus.PLAYER_STATE_BUFFERING -> RemoteState.BUFFERING
            MediaStatus.PLAYER_STATE_LOADING -> RemoteState.LOADING
            else -> RemoteState.IDLE
        }
        val idle = when (c.idleReason) {
            MediaStatus.IDLE_REASON_FINISHED -> RemoteIdle.FINISHED
            MediaStatus.IDLE_REASON_CANCELED -> RemoteIdle.CANCELLED
            MediaStatus.IDLE_REASON_INTERRUPTED -> RemoteIdle.INTERRUPTED
            MediaStatus.IDLE_REASON_ERROR -> RemoteIdle.ERROR
            else -> RemoteIdle.NONE
        }
        val pos = c.approximateStreamPosition
        val dur = c.streamDuration.takeIf { it > 0 }
        // only our own title's status feeds our reports (another app may have taken the receiver)
        if (meta != null && meta.playSessionId == currentSessionId()) progress?.onStatus(RemoteStatus(st, pos, dur, idle))
        if (meta == null && st == RemoteState.IDLE && idle != RemoteIdle.NONE) progress?.end()
        val ours = meta != null && meta.playSessionId == currentSessionId()
        _state.update { s ->
            val md = info?.metadata
            s.copy(now = when {
                !shown() -> null
                ours && st != RemoteState.IDLE -> CastNowPlaying(
                    title = md?.getString(MediaMetadata.KEY_TITLE) ?: current?.media?.title ?: "",
                    subtitle = md?.getString(MediaMetadata.KEY_SUBTITLE),
                    kind = current?.item?.server?.kind ?: kindOf(meta.serverKey),
                    positionMs = pos,
                    durationMs = dur ?: current?.media?.durationMs ?: 0L,
                    playing = st == RemoteState.PLAYING,
                    buffering = st == RemoteState.BUFFERING || st == RemoteState.LOADING,
                )
                // our load is on its way (the receiver is still idle / loading): keep "Loading…"
                current != null && progress?.done != true && (st == RemoteState.LOADING || idle == RemoteIdle.NONE) -> s.now
                else -> null
            })
        }
    }

    private fun currentSessionId(): String? = current?.media?.meta?.playSessionId ?: adopted?.playSessionId
    private var adopted: CastMeta? = null

    /** Reports for a title already on the receiver (no local item: the server's reports only). */
    private fun adopt(meta: CastMeta) {
        val g = graph ?: return
        adopted = meta
        val p = progressFor(meta, null, null)
        progress = p
        scope.launch {
            val servers = runSuspendCatching { g.serverStore.read() }.getOrNull() ?: return@launch
            val s = servers.sessions.firstOrNull { it.server.key == meta.serverKey } ?: return@launch
            val sync = g.settings.read().servers.reportProgress && servers.config(s.server.kind)?.capabilities?.canWrite == true
            if (progress === p) {
                val reports = progressFor(meta, g.playback().reporter(s, sync), null)
                p.end() // (it had nowhere to report to)
                progress = reports
            }
        }
    }

    private fun kindOf(serverKey: String?): ServerKind? = serverKey?.substringBefore(':')?.let { k -> ServerKind.entries.firstOrNull { it.name.equals(k, true) } }

    private fun nowOf(m: CastMedia, kind: ServerKind, pos: Long, playing: Boolean, buffering: Boolean) =
        CastNowPlaying(m.title, m.subtitle, kind, if (pos > 0) pos else m.startMs, m.durationMs ?: 0L, playing, buffering)

    // ── debug demo mode (screenshots; no SDK, nothing on the network) ─────────────────

    /** `--es demo_cast devices|playing`: fictional devices, and with "playing" a title on one. */
    fun startDemo(mode: String?, item: MediaItem?) {
        if (!DemoMode.active || mode == null) return
        demo = true
        val devices = DemoMode.castDevices
        _state.value = CastUiState(supported = true, devices = devices)
        if (mode == "playing") {
            _state.update { it.copy(connectedTo = devices.first().name) }
            item?.let { demoPlay(it, 2_712_000L) }
        }
    }

    private fun demoConnect(target: CastTarget) = _state.update { it.copy(connectedTo = target.name, connecting = false) }

    private fun demoPlay(item: MediaItem, positionMs: Long) {
        _state.update {
            it.copy(now = CastNowPlaying(
                title = com.ribin.lumenplay.ui.player.PlayerText.title(item),
                subtitle = com.ribin.lumenplay.ui.player.PlayerText.subtitle(item),
                kind = item.server.kind,
                positionMs = if (positionMs > 0) positionMs else item.resumePositionMs,
                durationMs = item.durationMs ?: 6_480_000L,
                playing = true, buffering = false,
            ))
        }
    }
}
