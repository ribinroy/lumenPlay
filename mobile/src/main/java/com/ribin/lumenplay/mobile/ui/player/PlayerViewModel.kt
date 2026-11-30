package com.ribin.lumenplay.mobile.ui.player

import android.app.Application
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.DecisionInput
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.JellyfinReporter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackAttempt
import com.ribin.lumenplay.core.playback.PlaybackDecider
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.ResumePolicy
import com.ribin.lumenplay.core.playback.ServerRefusedException
import com.ribin.lumenplay.core.playback.StartDecision
import com.ribin.lumenplay.core.playback.StreamHttp
import com.ribin.lumenplay.core.playback.StreamRequest
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TechLines
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.mobile.BuildConfig
import com.ribin.lumenplay.mobile.MobileApp
import com.ribin.lumenplay.mobile.MobileGraph
import com.ribin.lumenplay.mobile.ui.Routes
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
import com.ribin.lumenplay.ui.player.engine.PlayerEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.UUID

enum class Phase { LOADING, ASK_RESUME, PLAYING, ENDED, ERROR }

data class PlayerUi(
    val phase: Phase = Phase.LOADING,
    val title: String = "",
    val subtitle: String? = null,
    /** "Playing from Jellyfin · Direct Play · 4K HEVC · HDR10". */
    val tech: String? = null,
    val resumeAskMs: Long? = null,
    val error: String? = null,
    val notice: String? = null,
)

/**
 * The phone player's brain — the first slice of the TV PlayerViewModel's job, on the same
 * :core decisions and the same :player engine:
 *  - load the title on its server, apply local resume memory, pick the version that plays best
 *    here and the audio / subtitle tracks (core TrackPicker);
 *  - resume (core ResumePolicy: Settings → Resume, may ask), then core PlaybackDecider's plan:
 *    direct play → direct stream → transcode, each preflighted (Plex `decision`), falling back
 *    to the next on a server refusal or a player error;
 *  - progress: Jellyfin / Emby get `/Sessions/Playing` start / progress (every 10 s and on
 *    pause) / stopped reports (when the server is writable and Settings allows); Plex is
 *    read-only, so its progress goes into local resume memory only (as on the TV); a Plex
 *    transcode session is stopped on exit.
 *
 * Not here yet (later slices, see docs/mobile-app.md): Up Next / next episode, skip intro,
 * cross-server fallback, reconnect UI, trick-play previews, online subtitles, sleep timer.
 */
@OptIn(UnstableApi::class)
class PlayerViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as MobileApp).graph
    private val serverKey: String = handle[Routes.ARG_SERVER] ?: ""
    private val itemId: String = handle[Routes.ARG_ID] ?: ""
    private val requestedPos: Long = handle.get<Long>(Routes.ARG_POS) ?: Routes.POS_AUTO

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    /** The live player (the video surface binds to it). */
    var player by mutableStateOf<ExoPlayer?>(null)
        private set

    private var settings = AppSettings.DEFAULT
    private var session: ServerSession? = null
    private var repo: PlaybackRepository? = null
    private var caps = DeviceCaps()
    private var client: OkHttpClient? = null
    private var engine: PlayerEngine? = null
    private var reporter: JellyfinReporter? = null

    private var item: PlaybackItem? = null
    private var source: PlaybackSource? = null
    private var audio: AudioTrack? = null
    private var subtitle: SubtitleTrack? = null
    private var attempts: List<PlaybackAttempt> = emptyList()
    private var attemptIndex = 0
    private var spec: StreamSpec? = null
    @Volatile private var extraHeaders: Map<String, String> = emptyMap()
    @Volatile private var plexStreamSession: String? = null
    private var playSessionId = newId()
    private var tracksApplied = false
    private var reportedStart = false
    private var everPlayed = false
    private var lastFailure: String? = null
    private var ticker: Job? = null

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        settings = graph.settings.read()
        val servers = graph.serverStore.read()
        val s = servers.sessions.firstOrNull { MobileGraph.serverKey(it.server) == serverKey }
            ?: return fail("This server isn't set up any more.")
        session = s
        val r = graph.playback().also { repo = it }
        caps = DeviceCapsProbe.get(getApplication())
        client = StreamHttp.client(s, graph.identity(), plexSessionId = { plexStreamSession })
        val writable = servers.config(s.server.kind)?.capabilities?.canWrite == true
        reporter = r.reporter(s, enabled = settings.servers.jellyfinReportProgress && writable)

        val loaded = r.load(s, itemId).getOrElse { return fail("Couldn't load this title from ${s.server.name}.") }
        // local resume memory wins when it is newer than the server's last-played time
        val withLocal = loaded.copy(item = graph.resume.book.value.apply(loaded.item))
        val src = pickSource(withLocal) ?: return fail("This title has no playable file.")
        val lang = Locale.getDefault().language
        item = withLocal
        source = src
        audio = TrackPicker.audio(src.audio, settings.audio, lang)
        subtitle = TrackPicker.subtitle(src.subtitles, audio, settings.subtitles, lang)
        val m = withLocal.item
        _ui.update {
            it.copy(
                title = if (m.type == MediaType.EPISODE) m.seriesTitle ?: m.title else m.title,
                subtitle = if (m.type == MediaType.EPISODE) listOfNotNull(
                    m.seasonNumber?.let { n -> "S$n" }, m.episodeNumber?.let { n -> "E$n" }, m.title,
                ).joinToString(" · ") else m.year?.toString(),
            )
        }
        val duration = (src.durationMs ?: m.durationMs)?.takeIf { it > 0 }
        when (val d = ResumePolicy.start(requestedPos, m.resumePositionMs, duration, settings.playback.resume)) {
            is StartDecision.At -> play(d.positionMs)
            is StartDecision.Ask -> _ui.update { it.copy(phase = Phase.ASK_RESUME, resumeAskMs = d.resumeMs) }
        }
    }

    fun answerResume(resume: Boolean) {
        val at = _ui.value.resumeAskMs ?: 0L
        _ui.update { it.copy(resumeAskMs = null) }
        play(if (resume) at else 0L)
    }

    private fun isLocal() = session?.let { PlaybackRepository.isLocal(it) } ?: true

    /** The version that plays best on this device: direct play first, then the tallest picture. */
    private fun pickSource(p: PlaybackItem): PlaybackSource? {
        val kind = session?.server?.kind ?: return p.sources.firstOrNull()
        val lang = Locale.getDefault().language
        return p.sources.maxWithOrNull(
            compareBy<PlaybackSource>(
                { src ->
                    val a = TrackPicker.audio(src.audio, settings.audio, lang)
                    val first = PlaybackDecider.plan(DecisionInput(kind, src, a, null, caps, settings.playback, settings.audio, settings.subtitles, isLocal())).first()
                    when { first.bestEffort -> 0; first.method == PlayMethod.DIRECT_PLAY -> 3; first.method == PlayMethod.DIRECT_STREAM -> 2; else -> 1 }
                },
                { it.height ?: 0 },
                { -it.index },
            ),
        )
    }

    private fun play(startMs: Long) {
        val s = session ?: return
        val src = source ?: return
        attempts = PlaybackDecider.plan(DecisionInput(s.server.kind, src, audio, subtitle, caps, settings.playback, settings.audio, settings.subtitles, isLocal()))
        attemptIndex = 0
        lastFailure = null
        _ui.update { it.copy(phase = Phase.PLAYING) }
        viewModelScope.launch { startAttempt(startMs) }
    }

    /** Open the current attempt at [mediaPosMs]; a refused / unbuildable one moves to the next. */
    private suspend fun startAttempt(mediaPosMs: Long) {
        val s = session ?: return
        val r = repo ?: return
        val it0 = item ?: return
        val src = source ?: return
        while (attemptIndex < attempts.size) {
            val attempt = attempts[attemptIndex]
            val sid = newId()
            val req = StreamRequest(it0, src, attempt, audio, subtitle, mediaPosMs, sid, isLocal())
            val built = r.preflight(s, req).mapCatching { r.stream(s, req) }
            val sp = built.getOrNull()
            if (sp == null) {
                lastFailure = built.exceptionOrNull()?.let(::friendly)
                log("attempt ${attempt.method} unavailable: ${built.exceptionOrNull()?.message}")
                attemptIndex++
                continue
            }
            stopPlexTranscode()
            plexStreamSession = if (sp.method == PlayMethod.DIRECT_PLAY) null else sid
            if (sp.sessionId != null && sp.method != PlayMethod.DIRECT_PLAY) playSessionId = sp.sessionId!!
            spec = sp
            extraHeaders = r.streamHeaders(s, req)
            tracksApplied = false
            val e = engine ?: createEngine()
            e.open(sp, mediaPosMs - sp.startOffsetMs, true, subtitleFor(attempt), audio)
            _ui.update {
                it.copy(
                    tech = TechLines.describe(s.server.kind, src, attempt, caps).toString(),
                    notice = if (attemptIndex > 0 && lastFailure != null) "Switched to ${attempt.method.label}" else null,
                )
            }
            log("playing ${sp.method} at ${mediaPosMs}ms reasons=${attempt.reasons}")
            ensureTicker()
            return
        }
        fail(lastFailure ?: "This video can't be played on this device.")
    }

    /** The subtitle the player renders itself (a burned-in one is part of the picture). */
    private fun subtitleFor(a: PlaybackAttempt): SubtitleTrack? = if (a.burnSubtitle != null) null else subtitle

    private fun createEngine(): PlayerEngine {
        // per-stream headers (Plex transcode profile) only for the server's own host
        val c = client!!.newBuilder().addInterceptor { chain ->
            val req = chain.request()
            val base = session?.baseUrl?.toHttpUrlOrNull()
            val h = extraHeaders
            if (h.isEmpty() || base == null || req.url.host != base.host || req.url.port != base.port) chain.proceed(req)
            else chain.proceed(req.newBuilder().apply { h.forEach { (k, v) -> header(k, v) } }.build())
        }.build()
        val e = PlayerEngine(getApplication(), c, emptyMap(), settings, PlayerEngine.passthroughFor(settings, caps.passthrough))
        e.player.addListener(listener)
        engine = e
        player = e.player
        return e
    }

    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            val e = engine ?: return
            val a = attempts.getOrNull(attemptIndex) ?: return
            if (tracksApplied || tracks.groups.isEmpty()) return
            tracksApplied = true
            e.applyTracks(tracks, audio, subtitleFor(a))
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> if (!reportedStart) { reportedStart = true; report { r, st -> r.started(st) } }
                Player.STATE_ENDED -> onEnded()
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) everPlayed = true
            if (reportedStart) report { r, st -> r.progress(st) }
            if (!isPlaying) recordResume()
        }

        override fun onPlayerError(error: PlaybackException) {
            log("player error ${error.errorCodeName}: ${error.message}")
            lastFailure = friendly(error)
            val pos = mediaPositionMs()
            if (attemptIndex + 1 < attempts.size) {
                attemptIndex++
                viewModelScope.launch { startAttempt(pos) }
            } else {
                fail(lastFailure ?: "Playback failed.")
            }
        }
    }

    private fun onEnded() {
        val d = durationMs()
        report { r, st -> r.stopped(if (d > 0) st.copy(positionMs = d) else st) }
        reportedStart = false
        recordResume(ended = true)
        graph.resume.flush()
        _ui.update { it.copy(phase = Phase.ENDED) }
    }

    /** Progress to Jellyfin / Emby every 10 s while playing; resume memory every 30 s. */
    private fun ensureTicker() {
        if (ticker?.isActive == true) return
        ticker = viewModelScope.launch {
            var n = 0
            while (isActive) {
                delay(10_000)
                n++
                if (player?.isPlaying != true) continue
                report { r, st -> r.progress(st) }
                if (n % 3 == 0) recordResume()
            }
        }
    }

    fun mediaPositionMs(): Long = (spec?.startOffsetMs ?: 0L) + (player?.currentPosition ?: 0L)

    private fun durationMs(): Long {
        val d = source?.durationMs ?: item?.item?.durationMs ?: 0L
        if (d > 0) return d
        val p = player?.duration ?: return 0L
        return if (p > 0) p + (spec?.startOffsetMs ?: 0L) else 0L
    }

    private fun recordResume(ended: Boolean = false) {
        val it0 = item ?: return
        if (!everPlayed || _ui.value.phase == Phase.ERROR) return
        val d = durationMs().takeIf { it > 0 }
        graph.resume.record(it0.item, if (ended) (d ?: mediaPositionMs()) else mediaPositionMs(), d, ended)
    }

    private fun report(block: suspend (JellyfinReporter, JellyfinReporter.State) -> Result<Unit>) {
        val r = reporter ?: return
        val it0 = item ?: return
        val src = source ?: return
        val sp = spec ?: return
        val st = JellyfinReporter.State(
            itemId = it0.item.id,
            mediaSourceId = src.id,
            playSessionId = playSessionId,
            positionMs = mediaPositionMs(),
            paused = player?.isPlaying != true,
            method = sp.method,
            audioIndex = audio?.serverIndex,
            subtitleIndex = subtitle?.serverIndex,
        )
        viewModelScope.launch(Dispatchers.IO + NonCancellable) { block(r, st) }
    }

    /** Plex: tell the server to drop a transcode session we no longer read (a GET, like the TV). */
    private fun stopPlexTranscode() {
        val sid = plexStreamSession ?: return
        val s = session ?: return
        val c = client ?: return
        if (s.server.kind != ServerKind.PLEX) return
        plexStreamSession = null
        val url = s.baseUrl.toHttpUrlOrNull()?.newBuilder()?.addPathSegments("video/:/transcode/universal/stop")
            ?.addQueryParameter("session", sid)?.build() ?: return
        // not viewModelScope: this also runs from onCleared, after the scope is cancelled
        Thread({ runCatching { c.newCall(Request.Builder().url(url).get().build()).execute().close() } }, "plex-stop").start()
    }

    /** The app went to the background: pause, save the position, tell the server. */
    fun onBackground() {
        val p = player ?: return
        p.pause()
        recordResume()
        graph.resume.flush()
        report { r, st -> r.progress(st.copy(paused = true)) }
    }

    private fun fail(message: String) {
        recordResume()
        _ui.update { it.copy(phase = Phase.ERROR, error = message) }
    }

    private fun friendly(t: Throwable): String = when {
        t is ServerRefusedException -> "The server can't convert this video: ${t.message}"
        t is PlaybackException -> when (t.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This device can't decode this video."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "The file's format isn't supported."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Lost the connection to the server."
            else -> "Playback failed (${t.errorCodeName})."
        }
        else -> t.message ?: "Playback failed."
    }

    override fun onCleared() {
        report { r, st -> r.stopped(st) }
        if (engine != null) recordResume()
        graph.resume.flush()
        stopPlexTranscode()
        ticker?.cancel()
        engine?.let { it.player.removeListener(listener); it.release() }
        engine = null
        player = null
    }

    private fun log(msg: String) { if (BuildConfig.DEV_LOGS) Log.i(TAG, msg) }

    private companion object {
        const val TAG = "LumenMobilePlayer"
        fun newId() = UUID.randomUUID().toString().replace("-", "").take(20)
    }
}
