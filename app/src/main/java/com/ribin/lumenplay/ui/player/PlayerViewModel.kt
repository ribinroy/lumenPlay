package com.ribin.lumenplay.ui.player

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
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.DecisionInput
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.JellyfinReporter
import com.ribin.lumenplay.core.playback.Marker
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackAttempt
import com.ribin.lumenplay.core.playback.PlaybackDecider
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.ResumePolicy
import com.ribin.lumenplay.core.playback.ServerRefusedException
import com.ribin.lumenplay.core.playback.SkipPlanner
import com.ribin.lumenplay.core.playback.StartDecision
import com.ribin.lumenplay.core.playback.StreamHttp
import com.ribin.lumenplay.core.playback.StreamRequest
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.core.playback.TechLines
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.core.playback.UpNextPolicy
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.prefs.ResumeMode
import com.ribin.lumenplay.core.subtitles.OpenSubtitlesException
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
import com.ribin.lumenplay.ui.player.engine.PlayerEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.UUID

enum class PlayerPhase { LOADING, ASK_RESUME, PLAYING, ERROR, ENDED }

data class UpNextUi(val item: MediaItem, val totalMs: Long, val remainingMs: Long, val counting: Boolean)

/** Subtitles → "Search online…" sheet (OpenSubtitles). */
data class SubtitleSearchUi(
    /** "English · German" — the languages searched. */
    val languages: String,
    val loading: Boolean = true,
    val results: List<com.ribin.lumenplay.core.subtitles.OnlineSubtitle> = emptyList(),
    /** Search failed / nothing to search with (results stay empty). */
    val error: String? = null,
    /** No API key yet: the sheet points to Settings. */
    val needsKey: Boolean = false,
    /** A download that failed (the results stay up). */
    val downloadError: String? = null,
    /** File being downloaded (its row shows progress; other picks wait). */
    val downloading: Long? = null,
)

data class PlayerUi(
    val phase: PlayerPhase = PlayerPhase.LOADING,
    val item: MediaItem? = null,
    val title: String = "",
    val subtitle: String? = null,
    val tech: TechLine? = null,
    val audioTracks: List<AudioTrack> = emptyList(),
    val subtitleTracks: List<SubtitleTrack> = emptyList(),
    val audio: AudioTrack? = null,
    val subtitleTrack: SubtitleTrack? = null,
    val chapters: List<com.ribin.lumenplay.core.playback.Chapter> = emptyList(),
    val durationMs: Long = 0L,
    val resumeAskMs: Long? = null,
    /** Skip button (intro / credits…) the OSD may show, and whether it is in its own show window. */
    val skip: Marker? = null,
    val skipInWindow: Boolean = false,
    val upNext: UpNextUi? = null,
    val error: String? = null,
    /** Transient one-line message (auto-skip, fallback switch). [noticeId] changes per message. */
    val notice: String? = null,
    val noticeId: Int = 0,
    val firstFrame: Boolean = false,
    /** Settings → Playback stats: one technical line (method, why, streams, bitrate). */
    val stats: String? = null,
    /** A stream (re)load is in progress (spinner). */
    val buffering: Boolean = true,
    /** The network / server dropped out: retrying (buffered video keeps playing). */
    val reconnecting: Boolean = false,
    /** Sleep timer (OSD → Sleep) and the time it has left (null = off / unknown). */
    val sleep: com.ribin.lumenplay.core.playback.SleepOption = com.ribin.lumenplay.core.playback.SleepOption.OFF,
    val sleepLeftMs: Long? = null,
    /** The sleep timer ran out: playback paused, the screen goes back to Home. */
    val sleepExpired: Boolean = false,
    /** Open "Search online" subtitle sheet (null = closed). */
    val subSearch: SubtitleSearchUi? = null,
)

/**
 * The player's brain: resolves the title on its server, picks version + tracks, decides
 * direct play / stream / transcode (with fallbacks), owns the Media3 engine, and runs skip
 * markers, Up Next, Jellyfin progress reports (only if enabled) and lifecycle (pause on
 * background, release on stop, restore on return). Plex is never written to.
 */
@OptIn(UnstableApi::class)
class PlayerViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val serverKey: String = handle[Routes.ARG_SERVER] ?: ""
    private val requestedItemId: String = handle[Routes.ARG_ID] ?: ""
    private val requestedPos: Long = handle.get<Long>(Routes.ARG_POS) ?: 0L

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    /** The live player (Compose state: the video layer + OSD bind to it). */
    var player by mutableStateOf<ExoPlayer?>(null)
        private set

    /** Trick-play previews for the scrubber (null until loaded / if the server has none). */
    var thumbnails by mutableStateOf<Thumbnails?>(null)
        private set

    var settings: AppSettings = AppSettings.DEFAULT
        private set

    private var repo: PlaybackRepository? = null
    private var session: ServerSession? = null
    private var caps = DeviceCaps()
    private var client: OkHttpClient? = null
    private var engine: PlayerEngine? = null

    private var item: PlaybackItem? = null
    private var source: PlaybackSource? = null
    private var audio: AudioTrack? = null
    private var subtitle: SubtitleTrack? = null
    private var attempts: List<PlaybackAttempt> = emptyList()
    private var attemptIndex = 0
    private var spec: StreamSpec? = null
    @Volatile private var plexStreamSession: String? = null
    private var tracksApplied = false
    private var ioRetries = 0
    /** When the current run of network failures began (elapsedRealtime; 0 = healthy). */
    private var netSince = 0L
    private var reconnectJob: Job? = null
    private var sleepDeadline: Long? = null

    /** Cross-server fallback: servers already tried for this title, and what was asked for. */
    private val triedServers = HashSet<String>()
    private var loadingId: String = ""
    private var loadingPos: Long = 0L
    private var loadingMode: ResumeMode = ResumeMode.RESUME
    private var fallbackJob: Job? = null
    private var lastFailure: String? = null

    private var next: MediaItem? = null
    private var upNextAt = Long.MAX_VALUE
    private var upNextDismissed = false
    private var countdownLeftMs = 0L
    private val autoSkipped = HashSet<Marker>()

    private var reporter: JellyfinReporter? = null
    private var playSessionId = newId()
    private var lastReportAt = 0L
    private var reportedStart = false

    private var stopped = false
    /** This title really played (resume memory records nothing for a failed or unopened stream). */
    private var everPlayed = false
    private var lastResumeAt = 0L
    private var savedPosMs = 0L
    /**
     * A seek made while no stream is open (restoring after background, a reconnect, a reload):
     * the open in flight starts here instead of at its own position. Without it the seek was
     * silently dropped while the OSD (settleMs) already showed the target, and the restore
     * landed at the old position.
     */
    private var pendingSeekMs: Long? = null
    private var ticker: Job? = null
    private var noticeSeq = 0

    init {
        viewModelScope.launch { start() }
    }

    // ── setup ─────────────────────────────────────────────────────────────────────────

    private suspend fun start() {
        settings = graph.settings.read()
        val servers = graph.serverStore.read()
        val s = servers.sessions.firstOrNull { Routes.serverKey(it.server) == serverKey }
            ?: return fail("This server isn't set up any more. Add it again in Settings.")
        session = s
        repo = graph.playback()
        caps = DeviceCapsProbe.get(getApplication())
        val identity = graph.identity()
        client = StreamHttp.client(s, identity, plexSessionId = { plexStreamSession })
        reporter = repo!!.reporter(s, enabled = settings.servers.jellyfinReportProgress && servers.config(s.server.kind)?.capabilities?.canWrite == true)
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "caps: video=${caps.video.values.map { "${it.codec}:${it.maxWidth}x${it.maxHeight}${if (it.tenBit) "/10b" else ""}" }} hdr=${caps.displayHdr} dv=${caps.dolbyVisionProfiles} audio=${caps.audioDecoders} pt=${caps.passthrough} ch=${caps.maxPcmChannels}")
        loadItem(requestedItemId, requestedPos, resumeMode = settings.playback.resume)
    }

    private suspend fun loadItem(id: String, routePos: Long, resumeMode: ResumeMode) {
        val s = session ?: return
        val r = repo ?: return
        if (id != loadingId) triedServers.clear() // a new title (next episode): every server is fair game again
        loadingId = id
        loadingPos = routePos
        loadingMode = resumeMode
        pendingSeekMs = null // a seek on the previous title never carries over
        cancelOpen() // (an open of the previous title must not finish after this one)
        cancelPrepared()
        _ui.update { it.copy(phase = PlayerPhase.LOADING, buffering = true, error = null, upNext = null, skip = null, firstFrame = false) }
        val fromServer = r.load(s, id).getOrElse { return fail("Couldn't load this title from ${s.server.name}.") }
        val res = resolve(s, id, fromServer) ?: return fail("This title has no playable file.")
        val duration = applyResolved(s, r, res)
        val m = res.loaded.item
        when (val d = ResumePolicy.start(routePos, m.resumePositionMs, duration.takeIf { it > 0 }, resumeMode)) {
            is StartDecision.At -> play(d.positionMs)
            is StartDecision.Ask -> _ui.update { it.copy(phase = PlayerPhase.ASK_RESUME, resumeAskMs = d.resumeMs, buffering = false) }
        }
    }

    /** A loaded title with its version and tracks picked (no state touched). */
    private class Resolved(val loaded: PlaybackItem, val src: PlaybackSource, val audio: AudioTrack?, val subtitle: SubtitleTrack?)

    private fun resolve(s: ServerSession, id: String, fromServer: PlaybackItem): Resolved? {
        // local resume memory wins when it is newer than the server's last-played time
        // (Plex never learns positions from LumenPlay: it is read-only)
        val book = graph.resume.book.value
        val local = book.apply(fromServer.item)
        // cross-server resume: the other server's copy (or LumenPlay's memory of it) may be newer
        val key = "${Routes.serverKey(s.server)}:$id"
        val others = (graph.snapshot.value?.find(key) ?: com.ribin.lumenplay.data.TitleIndex.find(key))?.versions.orEmpty().map(book::apply)
        val crossed = com.ribin.lumenplay.core.resume.CrossResume.apply(local, others)
        // "Watched on any server counts as watched": a copy watched anywhere starts from the top
        val watchedSomewhere = graph.settings.state.value.home.watchedAnywhere &&
            (listOf(local) + others).any { com.ribin.lumenplay.core.resume.WatchedAnywhere.watched(it, book) }
        val loaded = fromServer.copy(item = if (watchedSomewhere) crossed.copy(played = true, resumePositionMs = 0L) else crossed)
        val src = pickSource(loaded)?.let { withDownloaded(it, loaded.item) } ?: return null
        val a = TrackPicker.audio(src.audio, settings.audio, Locale.getDefault().language)
        val sub = TrackPicker.subtitle(src.subtitles, a, settings.subtitles, Locale.getDefault().language)
        return Resolved(loaded, src, a, sub)
    }

    /** Make [res] the current title (state, OSD, previews, next-episode lookup). Returns its duration. */
    private fun applyResolved(s: ServerSession, r: PlaybackRepository, res: Resolved): Long {
        val loaded = res.loaded
        val src = res.src
        item = loaded
        source = src
        audio = res.audio
        subtitle = res.subtitle
        next = null
        everPlayed = false
        upNextDismissed = false
        autoSkipped.clear()
        val m = loaded.item
        val duration = src.durationMs ?: m.durationMs ?: 0L
        upNextAt = if (duration > 0) UpNextPolicy.triggerAt(duration, loaded.markers, settings.playback.autoPlayCountdownSec) else Long.MAX_VALUE
        _ui.update {
            it.copy(
                item = m,
                title = if (m.type == MediaType.EPISODE) m.seriesTitle ?: m.title else m.title,
                subtitle = when (m.type) {
                    MediaType.EPISODE -> listOfNotNull(
                        m.seasonNumber?.let { s -> "S$s" }, m.episodeNumber?.let { e -> "E$e" }, m.title.takeIf { t -> t.isNotBlank() },
                    ).joinToString(" · ").ifBlank { null }
                    else -> listOfNotNull(m.year?.toString(), m.contentRating).joinToString(" · ").ifBlank { null }
                },
                audioTracks = src.audio,
                subtitleTracks = src.subtitles,
                audio = audio,
                subtitleTrack = subtitle,
                chapters = loaded.chapters,
                durationMs = duration,
                subSearch = null,
            )
        }
        thumbnails?.close()
        thumbnails = client?.let { c -> Thumbnails.create(c, s.baseUrl, src.trickplay, loaded.chapters) }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "seek previews: ${when (val tp = src.trickplay) {
            null -> "no trickplay; chapter images=${loaded.chapters.count { it.thumbPath != null }}/${loaded.chapters.size}"
            is com.ribin.lumenplay.core.playback.TrickplayInfo.Bif -> "bif"
            is com.ribin.lumenplay.core.playback.TrickplayInfo.JellyfinTiles -> "jellyfin tiles ${tp.width}x${tp.height} x${tp.count}"
        }} → ${if (thumbnails == null) "none" else "on"}")
        previewJob?.cancel()
        if (thumbnails == null) previewJob = viewModelScope.launch { borrowPreviews(s, loaded, duration) }
        if (m.type == MediaType.EPISODE) viewModelScope.launch { next = r.nextEpisode(s, m).getOrNull() }
        return duration
    }

    // ── Up Next pre-buffer ────────────────────────────────────────────────────────────

    /** The next episode, resolved and queued in the player behind the current one. */
    private class Prepared(val id: String, val res: Resolved, val attempts: List<PlaybackAttempt>, val spec: StreamSpec, val startMs: Long)

    private var prepared: Prepared? = null
    private var prepareJob: Job? = null

    /**
     * During the Up Next countdown: resolve the next episode and queue its stream so the
     * player buffers it (inside the same byte-capped buffer) and it starts with no spinner.
     * Only direct-play streams from the start are queued (a transcode session or a resume
     * point would need a fresh open anyway); everything else falls back to the normal path.
     */
    private fun prepareNext(n: MediaItem) {
        if (prepareJob != null || prepared != null) return
        val s = session ?: return
        val r = repo ?: return
        prepareJob = viewModelScope.launch {
            val fromServer = r.load(s, n.id).getOrNull() ?: return@launch
            val res = resolve(s, n.id, fromServer) ?: return@launch
            val m = res.loaded.item
            val dur = res.src.durationMs ?: m.durationMs
            val mode = if (settings.playback.resume == ResumeMode.START_OVER) ResumeMode.START_OVER else ResumeMode.RESUME
            val start = (ResumePolicy.start(ResumePolicy.AUTO, m.resumePositionMs, dur, mode) as? StartDecision.At)?.positionMs ?: return@launch
            if (start > 0L) return@launch
            val attempts = PlaybackDecider.plan(DecisionInput(s.server.kind, res.src, res.audio, res.subtitle, caps, settings.playback, settings.audio, settings.subtitles, isLocal()))
            val a = attempts.firstOrNull()?.takeIf { it.method == PlayMethod.DIRECT_PLAY && it.burnSubtitle == null } ?: return@launch
            val req = StreamRequest(res.loaded, res.src, a, res.audio, res.subtitle, 0L, newId(), isLocal())
            if (r.preflight(s, req).isFailure) return@launch
            val sp = runCatching { r.stream(s, req) }.getOrNull()?.takeIf { it.method == PlayMethod.DIRECT_PLAY && it.startOffsetMs == 0L } ?: return@launch
            // queued requests go out with the current stream's headers: only when they match
            if (r.streamHeaders(s, req) != extraHeaders) return@launch
            val e = engine ?: return@launch
            if (_ui.value.upNext == null || upNextDismissed) return@launch
            e.queue(sp)
            prepared = Prepared(n.id, res, attempts, sp, 0L)
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "pre-buffering next episode ${m.id} (${sp.method})")
        }
    }

    private fun cancelPrepared() {
        prepareJob?.cancel()
        prepareJob = null
        if (prepared != null) {
            engine?.dequeue()
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "dropped the pre-buffered next episode")
        }
        prepared = null
    }

    /** Move on to the pre-buffered next episode (already playing when [auto]). */
    private fun switchToPrepared(p: Prepared, auto: Boolean) {
        val s = session ?: return
        val r = repo ?: return
        val e = engine ?: return
        // (after an automatic move the player already reports the NEW item's position: the
        // finished episode is reported at its end)
        val endMs = durationMs()
        report { rep, st -> rep.stopped(if (auto && endMs > 0) st.copy(positionMs = endMs) else st) }
        recordResume(ended = auto)
        stopPlexTranscode()
        cancelOpen()
        pendingSeekMs = null
        reportedStart = false
        playSessionId = newId()
        prepared = null
        prepareJob = null
        loadingId = p.id
        loadingPos = p.startMs
        triedServers.clear()
        applyResolved(s, r, p.res)
        attempts = p.attempts
        attemptIndex = 0
        lastFailure = null
        spec = p.spec
        plexStreamSession = null
        tracksApplied = false
        e.trackPrefs(subtitleForStream(attempts[0]), audio)
        _ui.update {
            it.copy(
                phase = PlayerPhase.PLAYING, upNext = null, skip = null, error = null,
                tech = TechLines.describe(s.server.kind, p.res.src, attempts[0], caps), stats = statsLine(p.res.src, attempts[0]),
            )
        }
        thumbnails?.prefetch(0L)
        if (!auto) e.player.seekToNextMediaItem()
        e.dropPlayed()
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "next episode from the pre-buffer (${if (auto) "auto" else "Up Next"})")
    }

    /** [src] plus the subtitles downloaded earlier for this title (files on this device). */
    private fun withDownloaded(src: PlaybackSource, m: MediaItem): PlaybackSource {
        val saved = runCatching { graph.onlineSubtitles.saved(m) }.getOrNull().orEmpty()
        return if (saved.isEmpty()) src else src.copy(subtitles = src.subtitles + saved.filter { s -> src.subtitles.none { it.id == s.id } })
    }

    /** Best version for this device: one that direct-plays, then the tallest picture. */
    private fun pickSource(p: PlaybackItem): PlaybackSource? {
        val kind = session?.server?.kind ?: return p.sources.firstOrNull()
        return p.sources.maxWithOrNull(
            compareBy<PlaybackSource>(
                { src ->
                    val a = TrackPicker.audio(src.audio, settings.audio, Locale.getDefault().language)
                    val first = PlaybackDecider.plan(DecisionInput(kind, src, a, null, caps, settings.playback, settings.audio, settings.subtitles, isLocal())).first()
                    when { first.bestEffort -> 0; first.method == PlayMethod.DIRECT_PLAY -> 3; first.method == PlayMethod.DIRECT_STREAM -> 2; else -> 1 }
                },
                { it.height ?: 0 },
                { -it.index },
            ),
        )
    }

    fun answerResume(resume: Boolean) {
        val at = _ui.value.resumeAskMs ?: 0L
        _ui.update { it.copy(resumeAskMs = null) }
        play(if (resume) at else 0L)
    }

    // ── playing ───────────────────────────────────────────────────────────────────────

    private fun isLocal() = session?.let { PlaybackRepository.isLocal(it) } ?: true

    private fun decisionInput() = DecisionInput(
        session!!.server.kind, source!!, audio, subtitle, caps, settings.playback, settings.audio, settings.subtitles, isLocal(),
    )

    private fun play(startMs: Long) {
        // trick-play: index + the frames around the start load in the background now, so the
        // first scrub shows a picture at once
        thumbnails?.prefetch(startMs)
        attempts = PlaybackDecider.plan(decisionInput())
        attemptIndex = 0
        lastFailure = null
        _ui.update { it.copy(phase = PlayerPhase.PLAYING) }
        launchOpen(startMs, playWhenReady = true)
    }

    /**
     * The one open in flight (first play, reload, restart-seek, error switch, reconnect,
     * restore). Every open goes through [launchOpen], which cancels the previous one: with
     * independent launches the last to *finish* won, and two waiting opens could both find no
     * engine and each create one (a leaked ExoPlayer with its decoders).
     */
    private var openJob: Job? = null
    /** Where [openJob] starts (a seek made meanwhile wins: [pendingSeekMs]). */
    private var openTargetMs = 0L
    private val opening get() = openJob?.isActive == true

    private fun cancelOpen() {
        openJob?.cancel()
        openJob = null
    }

    private fun launchOpen(posMs: Long, playWhenReady: Boolean, reconnecting: Boolean = false, delayMs: Long = 0L): Job? {
        cancelOpen()
        if (heldWhileStopped(pendingSeekMs ?: posMs, "open")) return null
        openTargetMs = posMs
        return viewModelScope.launch {
            if (delayMs > 0) {
                delay(delayMs)
                stopPlexTranscode()
            }
            startAttempt(posMs, playWhenReady, reconnecting)
        }.also { openJob = it }
    }

    private suspend fun startAttempt(mediaPosMs: Long, playWhenReady: Boolean, reconnecting: Boolean) {
        val s = session ?: return
        val r = repo ?: return
        val it0 = item ?: return
        val src = source ?: return
        var posMs = pendingSeekMs ?: mediaPosMs
        if (heldWhileStopped(posMs, "before resolving")) return
        _ui.update { it.copy(buffering = true) }
        while (attemptIndex < attempts.size) {
            val attempt = attempts[attemptIndex]
            val sid = newId()
            val req = StreamRequest(it0, src, attempt, audio, subtitle, posMs, sid, isLocal())
            val pre = r.preflight(s, req)
            val built = pre.mapCatching { r.stream(s, req) }
            // replaced by a newer open (or the screen left) while the server answered: stop
            // here, before touching shared state — the client calls wrap errors in Result, so a
            // cancellation can come back as an ordinary "attempt failed" and must not be counted
            currentCoroutineContext().ensureActive()
            val sp = built.getOrNull()
            // backgrounded while the server answered: no decoder, no playback until onStart
            if (heldWhileStopped(pendingSeekMs ?: posMs, "after resolving")) return
            if (sp == null) {
                // server unreachable while reconnecting: wait and try the same plan again
                val err = built.exceptionOrNull()
                if (reconnecting && err !is ServerRefusedException && com.ribin.lumenplay.core.playback.NetworkRetry.isTransient(null, err)) {
                    reconnect(posMs, playWhenReady)
                    return
                }
                lastFailure = built.exceptionOrNull()?.let(::friendly)
                if (BuildConfig.DEV_LOGS) Log.w(TAG, "attempt ${attempt.method} unavailable: ${built.exceptionOrNull()?.message}")
                attemptIndex++
                continue
            }
            // the user seeked while this stream was being resolved: a stream that starts at a
            // server-side offset must be asked for again at the new position; others just open there
            val seekTo = pendingSeekMs
            if (seekTo != null && seekTo != posMs) {
                if (BuildConfig.DEV_LOGS) Log.i(TAG, "seek ${posMs}ms → ${seekTo}ms arrived while opening (${sp.method}${if (sp.seekByRestart) ", re-resolving" else ""})")
                posMs = seekTo
                if (sp.seekByRestart) {
                    // same attempt, new start position (end the server transcode just started for the old one)
                    if (sp.method != PlayMethod.DIRECT_PLAY) { plexStreamSession = sid; stopPlexTranscode() }
                    continue
                }
            }
            pendingSeekMs = null
            plexStreamSession = if (sp.method == PlayMethod.DIRECT_PLAY) null else sid
            if (sp.sessionId != null && sp.method != PlayMethod.DIRECT_PLAY) playSessionId = sp.sessionId!!
            spec = sp
            val e = engine ?: createEngine()
            extraHeaders = r.streamHeaders(s, req)
            tracksApplied = false
            e.open(sp, posMs - sp.startOffsetMs, playWhenReady, subtitleForStream(attempt), audio)
            _ui.update { it.copy(tech = TechLines.describe(s.server.kind, src, attempt, caps), stats = statsLine(src, attempt)) }
            if (attemptIndex > 0 && lastFailure != null) {
                notice(if (attempt.bestEffort) "Playing the original file — ${lastFailure!!.removeSuffix(".")}" else "Switched to ${attempt.method.label}")
            }
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "playing ${sp.method} at ${posMs}ms reasons=${attempt.reasons} bestEffort=${attempt.bestEffort}")
            ensureTicker()
            return
        }
        fail(lastFailure ?: "This video can't be played on this device.")
    }

    private fun statsLine(src: PlaybackSource, a: PlaybackAttempt): String? {
        if (!settings.playback.showPlaybackStats) return null
        val v = src.video
        val video = v?.let { "${it.width}×${it.height} ${PlaybackDecider.label(it.codec)}${it.bitDepth?.let { b -> " ${b}-bit" } ?: ""}" }
        val au = audio?.let { "${PlaybackDecider.label(it.codec)} ${it.channels ?: "?"}ch${if (a.audioPassthrough) " passthrough" else ""}" }
        val br = src.bitrateKbps?.let { "%.1f Mbps".format(Locale.US, it / 1000f) }
        return listOfNotNull(a.method.label, src.container?.uppercase(), video, au, br, a.reasons.joinToString(", ").ifBlank { null }).joinToString(" · ")
    }

    /** The subtitle the player itself renders for this attempt (burned-in ones are in the picture). */
    private fun subtitleForStream(a: PlaybackAttempt): SubtitleTrack? = if (a.burnSubtitle != null) null else subtitle

    @Volatile private var extraHeaders: Map<String, String> = emptyMap()

    /** Only called right after a `stopped` check with no suspension in between (no decoder in the background). */
    private fun createEngine(): PlayerEngine {
        val c = client!!.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val base = session?.baseUrl?.toHttpUrlOrNull()
                val h = extraHeaders
                if (h.isEmpty() || base == null || req.url.host != base.host || req.url.port != base.port) chain.proceed(req)
                else chain.proceed(req.newBuilder().apply { h.forEach { (k, v) -> header(k, v) } }.build())
            }
            .build()
        val e = PlayerEngine(getApplication(), c, emptyMap(), settings, PlayerEngine.passthroughFor(settings, caps.passthrough))
        e.player.addListener(listener)
        e.onNetworkTrouble = { trouble ->
            if (trouble) { if (netSince == 0L) netSince = android.os.SystemClock.elapsedRealtime(); setReconnecting(true) }
            else if (reconnectJob?.isActive != true) { netSince = 0L; setReconnecting(false) }
        }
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
            val ok = e.applyTracks(tracks, audio, subtitleForStream(a))
            if (!ok && BuildConfig.DEV_LOGS) Log.w(TAG, "track mapping incomplete (audio=${audio?.id} sub=${subtitle?.id})")
        }

        override fun onRenderedFirstFrame() {
            _ui.update { it.copy(firstFrame = true) }
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    ioRetries = 0
                    netSince = 0L
                    setReconnecting(false)
                    _ui.update { it.copy(buffering = false) }
                    if (!reportedStart) { reportedStart = true; report { r, st -> r.started(st) } }
                }
                Player.STATE_BUFFERING -> _ui.update { it.copy(buffering = true) }
                Player.STATE_ENDED -> onEnded()
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) everPlayed = true
            if (reportedStart) report { r, st -> r.progress(st) }
            if (!isPlaying) recordResume()
        }

        override fun onPlayerError(error: PlaybackException) = handleError(error)

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            // the current episode ran out with the next one queued: the player moved on by itself
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) prepared?.let { switchToPrepared(it, auto = true) }
        }
    }

    private fun handleError(error: PlaybackException) {
        val pos = mediaPositionMs()
        if (BuildConfig.DEV_LOGS) Log.w(TAG, "player error ${error.errorCodeName} on ${spec?.method}", error)
        val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val io = error.errorCode in PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED..PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS && com.ribin.lumenplay.core.playback.NetworkRetry.isTransient(status, null))
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            launchOpen(pos, playWhenReady = true)
            return
        }
        if (io) {
            // the loader already retried the same URL; re-resolve it (new session / URL) at the
            // exact position, with backoff, until the give-up window ends
            reconnect(pos, player?.playWhenReady ?: true)
            return
        }
        lastFailure = friendly(error)
        if (attemptIndex < attempts.lastIndex) {
            attemptIndex++
            notice("Switching to ${attempts[attemptIndex].method.label.lowercase()}…")
            launchOpen(pos, playWhenReady = true)
        } else {
            fail(lastFailure ?: "Playback failed.")
        }
    }

    /** Re-open the stream at [pos] after a network failure (backoff; error after [NetworkRetry.GIVE_UP_MS]). */
    private fun reconnect(pos: Long, playWhenReady: Boolean) {
        if (heldWhileStopped(pos, "reconnect")) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (netSince == 0L) netSince = now
        ioRetries++
        val wait = com.ribin.lumenplay.core.playback.NetworkRetry.delayMs(ioRetries, now - netSince)
        if (wait == null) {
            setReconnecting(false)
            netSince = 0L
            return fail("Lost the connection to the server.")
        }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "reconnect #$ioRetries in ${wait}ms at ${pos}ms (failing for ${now - netSince}ms)")
        setReconnecting(true)
        // (the reconnect is the open in flight: a newer open — a reload, a restore — replaces it)
        reconnectJob = launchOpen(pos, playWhenReady, reconnecting = true, delayMs = wait)
    }

    private fun setReconnecting(on: Boolean) {
        if (_ui.value.reconnecting != on) _ui.update { it.copy(reconnecting = on) }
    }

    private fun onEnded() {
        report { r, st -> r.stopped(st) }
        recordResume(ended = true)
        if (_ui.value.sleep == com.ribin.lumenplay.core.playback.SleepOption.END_OF_ITEM && !_ui.value.sleepExpired) {
            sleepExpire()
            return
        }
        val n = next
        if (n != null && settings.playback.autoPlayNext && !upNextDismissed) playNext() else _ui.update { it.copy(phase = PlayerPhase.ENDED) }
    }

    fun playNext() {
        val n = next ?: return
        prepared?.takeIf { it.id == n.id && engine != null && (player?.mediaItemCount ?: 0) > (player?.currentMediaItemIndex ?: 0) + 1 }?.let { p ->
            if (player?.playbackState != Player.STATE_ENDED) recordResume()
            switchToPrepared(p, auto = false)
            return
        }
        cancelOpen()
        cancelPrepared()
        report { r, st -> r.stopped(st) }
        if (player?.playbackState != Player.STATE_ENDED) recordResume() // (credits → ≥ 90 % = finished)
        stopPlexTranscode()
        reportedStart = false
        playSessionId = newId()
        engine?.player?.stop()
        _ui.update { it.copy(upNext = null, firstFrame = false) }
        viewModelScope.launch {
            val mode = if (settings.playback.resume == ResumeMode.START_OVER) ResumeMode.START_OVER else ResumeMode.RESUME
            loadItem(n.id, ResumePolicy.AUTO, mode)
        }
    }

    fun dismissUpNext() {
        upNextDismissed = true
        cancelPrepared()
        _ui.update { it.copy(upNext = null) }
    }

    // ── transport ─────────────────────────────────────────────────────────────────────

    /** Where playback is — or, with a seek waiting for a stream to open, where it is going. */
    fun mediaPositionMs(): Long = pendingSeekMs ?: ((spec?.startOffsetMs ?: 0L) + (player?.currentPosition ?: savedPosMs - (spec?.startOffsetMs ?: 0L)))

    fun bufferedPositionMs(): Long = (spec?.startOffsetMs ?: 0L) + (player?.bufferedPosition ?: 0L)

    fun durationMs(): Long {
        val d = _ui.value.durationMs
        if (d > 0) return d
        val p = player?.duration ?: return 0L
        return if (p > 0) p + (spec?.startOffsetMs ?: 0L) else 0L
    }

    fun togglePlay() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) { seekTo(0L); p.play(); return }
        if (p.playWhenReady) p.pause() else p.play()
    }

    fun seekTo(targetMs: Long) {
        val d = durationMs()
        val t = if (d > 0) targetMs.coerceIn(0L, (d - 1_000L).coerceAtLeast(0L)) else targetMs.coerceAtLeast(0L)
        val p = player
        val sp = spec
        if (p == null || sp == null || opening) {
            // no stream open (restoring after background) or one being (re)opened (reconnect,
            // reload): seeking the old player would be overwritten by the open's own start, so
            // the open in flight — or the restore in onStart — starts at the target instead
            val why = when { p == null -> "no player"; sp == null -> "no stream"; else -> "opening" }
            if (_ui.value.phase == PlayerPhase.PLAYING) {
                pendingSeekMs = t
                if (BuildConfig.DEV_LOGS) Log.i(TAG, "seek → ${t}ms deferred: $why (stopped=$stopped)")
            } else if (BuildConfig.DEV_LOGS) {
                Log.i(TAG, "seek → ${t}ms ignored: ${_ui.value.phase}, $why")
            }
            return
        }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "seek ${mediaPositionMs()}ms → ${t}ms (${sp.method}${if (sp.seekByRestart) ", restart" else ""}, buffered to ${bufferedPositionMs()}ms)")
        if (t < upNextAt) {
            upNextDismissed = false
            if (_ui.value.upNext != null) _ui.update { it.copy(upNext = null) }
            cancelPrepared()
        }
        if (sp.seekByRestart) {
            val rel = t - sp.startOffsetMs
            if (rel >= 0 && rel <= p.bufferedPosition) p.seekTo(rel)
            else {
                stopPlexTranscode()
                launchOpen(t, playWhenReady = p.playWhenReady)
            }
        } else {
            p.seekTo(t - sp.startOffsetMs)
        }
        if (reportedStart) report { r, st -> r.progress(st.copy(positionMs = t)) }
    }

    fun skipMarker() {
        val m = _ui.value.skip ?: return
        seekTo(SkipPlanner.target(m, durationMs().takeIf { it > 0 }))
        _ui.update { it.copy(skip = null) }
    }

    // ── tracks ────────────────────────────────────────────────────────────────────────

    fun selectAudio(t: AudioTrack) {
        if (t.id == audio?.id) return
        audio = t
        _ui.update { it.copy(audio = t) }
        applyOrReload()
    }

    fun selectSubtitle(t: SubtitleTrack?) {
        if (t?.id == subtitle?.id) return
        subtitle = t
        _ui.update { it.copy(subtitleTrack = t) }
        applyOrReload()
    }

    // ── on-demand subtitles (OpenSubtitles; files stay on this device) ────────────────

    private var subSearchJob: Job? = null

    /** Subtitles → "Search online…": search in the preferred subtitle languages. */
    fun openSubtitleSearch() {
        val m = item?.item ?: return
        val langs = Languages.effective(settings.subtitles.languages, Locale.getDefault().language).ifEmpty { listOf("eng") }
        _ui.update { it.copy(subSearch = SubtitleSearchUi(languages = langs.joinToString(" · ") { l -> Languages.name(l) })) }
        subSearchJob?.cancel()
        subSearchJob = viewModelScope.launch {
            val res = runCatching { graph.onlineSubtitles.search(m, langs) }
            if (item?.item?.key != m.key) return@launch
            _ui.update { cur ->
                val s = cur.subSearch ?: return@update cur
                cur.copy(subSearch = res.fold(
                    { found -> s.copy(loading = false, results = found, error = if (found.isEmpty()) "Nothing found for this title in ${s.languages}." else null) },
                    { e ->
                        if (BuildConfig.DEV_LOGS) Log.w(TAG, "subtitle search failed", e)
                        val noKey = (e as? OpenSubtitlesException)?.kind == OpenSubtitlesException.Kind.NO_KEY
                        s.copy(loading = false, needsKey = noKey, error = e.message ?: "Couldn't search for subtitles.")
                    },
                ))
            }
        }
    }

    fun closeSubtitleSearch() {
        subSearchJob?.cancel()
        _ui.update { it.copy(subSearch = null) }
    }

    /** Download [r], add it to this title's subtitles and switch to it. */
    fun downloadSubtitle(r: com.ribin.lumenplay.core.subtitles.OnlineSubtitle) {
        val m = item?.item ?: return
        val s0 = _ui.value.subSearch ?: return
        if (s0.downloading != null) return
        _ui.update { it.copy(subSearch = s0.copy(downloading = r.fileId, downloadError = null)) }
        subSearchJob = viewModelScope.launch {
            val res = runCatching { graph.onlineSubtitles.download(m, r) }
            if (item?.item?.key != m.key) return@launch
            res.onSuccess { t ->
                source?.let { src -> source = src.copy(subtitles = src.subtitles.filterNot { it.id == t.id } + t) }
                _ui.update { it.copy(subtitleTracks = source?.subtitles.orEmpty(), subSearch = null) }
                selectSubtitle(t)
                notice("Subtitles added — ${TrackPicker.subtitleLabel(t).first}")
            }.onFailure { e ->
                if (BuildConfig.DEV_LOGS) Log.w(TAG, "subtitle download failed", e)
                _ui.update { cur -> cur.copy(subSearch = cur.subSearch?.copy(downloading = null, downloadError = e.message ?: "Download failed.")) }
            }
        }
    }

    /** Switch inside the current stream when it can (direct play), else re-plan at this position. */
    private fun applyOrReload() {
        val e = engine ?: return
        val sp = spec ?: return
        val replan = PlaybackDecider.plan(decisionInput())
        val sub = subtitle
        val inStream = sp.method == PlayMethod.DIRECT_PLAY && replan.first().method == PlayMethod.DIRECT_PLAY &&
            (sub == null || !sub.external || sp.sidecars.any { it.trackId == sub.id })
        if (inStream && e.applyTracks(e.player.currentTracks, audio, sub)) return
        val pos = mediaPositionMs()
        val wasPlaying = e.player.playWhenReady
        stopPlexTranscode()
        attempts = replan
        attemptIndex = 0
        launchOpen(pos, wasPlaying)
    }

    // ── ticker: skip markers, Up Next, progress reports ───────────────────────────────

    private fun ensureTicker() {
        if (ticker?.isActive == true) return
        ticker = viewModelScope.launch {
            var last = System.currentTimeMillis()
            while (isActive) {
                delay(250)
                val now = System.currentTimeMillis()
                val dt = now - last
                last = now
                val p = player ?: continue
                if (_ui.value.phase != PlayerPhase.PLAYING) continue
                val pos = mediaPositionMs()
                tickSkip(pos)
                tickSleep(pos)
                tickUpNext(pos, dt, p.isPlaying)
                if (reporter != null && p.isPlaying && now - lastReportAt > 10_000L) report { r, st -> r.progress(st) }
                if (p.isPlaying && now - lastResumeAt > 10_000L) recordResume()
            }
        }
    }

    private fun tickSkip(pos: Long) {
        val it0 = item ?: return
        val d = durationMs().takeIf { it > 0 }
        val prompt = SkipPlanner.active(it0.markers, pos, settings.playback, next != null, d)
        if (prompt != null && prompt.auto) {
            if (autoSkipped.add(prompt.marker)) {
                seekTo(SkipPlanner.target(prompt.marker, d))
                notice("Skipped ${prompt.marker.kind.name.lowercase()}")
            }
            if (_ui.value.skip != null) _ui.update { it.copy(skip = null) }
            return
        }
        val marker = prompt?.marker
        val inWindow = prompt != null && SkipPlanner.buttonVisible(prompt, pos)
        if (marker != _ui.value.skip || inWindow != _ui.value.skipInWindow) _ui.update { it.copy(skip = marker, skipInWindow = inWindow) }
    }

    // ── sleep timer ───────────────────────────────────────────────────────────────────

    fun setSleep(option: com.ribin.lumenplay.core.playback.SleepOption) {
        val now = android.os.SystemClock.elapsedRealtime()
        sleepDeadline = com.ribin.lumenplay.core.playback.SleepTimer.deadline(option, now)
        player?.volume = 1f
        val left = com.ribin.lumenplay.core.playback.SleepTimer.remainingMs(option, sleepDeadline, now, mediaPositionMs(), durationMs())
        _ui.update { it.copy(sleep = option, sleepLeftMs = left, sleepExpired = false) }
        if (option != com.ribin.lumenplay.core.playback.SleepOption.OFF) {
            notice("Sleep timer: ${option.label(_ui.value.item?.type == MediaType.EPISODE).lowercase()}")
        }
    }

    /** Fade the audio out over the last 10 s, then pause and hand back to Home. */
    private fun tickSleep(pos: Long) {
        val option = _ui.value.sleep
        if (option == com.ribin.lumenplay.core.playback.SleepOption.OFF || _ui.value.sleepExpired) return
        val p = player ?: return
        val left = com.ribin.lumenplay.core.playback.SleepTimer.remainingMs(option, sleepDeadline, android.os.SystemClock.elapsedRealtime(), pos, durationMs())
        p.volume = com.ribin.lumenplay.core.playback.SleepTimer.volume(left)
        if (com.ribin.lumenplay.core.playback.SleepTimer.expired(option, left)) {
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "sleep timer expired ($option) at ${pos}ms")
            sleepExpire()
            return
        }
        // the chip shows whole minutes: only publish when that changes (or inside the fade)
        val prev = _ui.value.sleepLeftMs
        if (prev == null || left == null || prev / 60_000L != left / 60_000L || left < com.ribin.lumenplay.core.playback.SleepTimer.FADE_MS) {
            _ui.update { it.copy(sleepLeftMs = left) }
        }
    }

    private fun sleepExpire() {
        player?.pause()
        recordResume()
        graph.resume.flush()
        _ui.update { it.copy(sleepExpired = true, upNext = null) }
    }

    private fun tickUpNext(pos: Long, dt: Long, playing: Boolean) {
        if (_ui.value.sleep == com.ribin.lumenplay.core.playback.SleepOption.END_OF_ITEM) {
            // sleeping at the end of this item: no Up Next countdown (and nothing queued)
            if (_ui.value.upNext != null) _ui.update { it.copy(upNext = null) }
            cancelPrepared()
            return
        }
        val n = next
        val cur = _ui.value.upNext
        if (n == null || upNextDismissed || pos < upNextAt) {
            if (cur != null) _ui.update { it.copy(upNext = null) }
            if (prepared != null || prepareJob != null) cancelPrepared()
            return
        }
        if (settings.playback.autoPlayNext) prepareNext(n)
        val total = settings.playback.autoPlayCountdownSec * 1000L
        val auto = settings.playback.autoPlayNext
        if (cur == null) {
            countdownLeftMs = total
            _ui.update { it.copy(upNext = UpNextUi(n, total, total, auto)) }
            return
        }
        if (!auto || !playing) return
        countdownLeftMs -= dt
        if (countdownLeftMs <= 0) playNext()
        else _ui.update { it.copy(upNext = cur.copy(remainingMs = countdownLeftMs)) }
    }

    // ── local resume memory (both servers; stays on the device) ───────────────────────

    /** Remember where this title stopped. Only once it has actually played (not on a failed open). */
    private fun recordResume(ended: Boolean = false) {
        val it0 = item ?: return
        if (!everPlayed || _ui.value.phase == PlayerPhase.ERROR) return
        lastResumeAt = System.currentTimeMillis()
        val d = durationMs().takeIf { it > 0 }
        graph.resume.record(it0.item, if (ended) (d ?: mediaPositionMs()) else mediaPositionMs(), d, ended)
    }

    // ── Jellyfin progress (only when enabled; Plex never) ─────────────────────────────

    private fun report(block: suspend (JellyfinReporter, JellyfinReporter.State) -> Result<Unit>) {
        val r = reporter ?: return
        val st = reportState() ?: return
        lastReportAt = System.currentTimeMillis()
        viewModelScope.launch(Dispatchers.IO + NonCancellable) { block(r, st) }
    }

    private fun reportState(): JellyfinReporter.State? {
        val it0 = item ?: return null
        val src = source ?: return null
        val sp = spec ?: return null
        return JellyfinReporter.State(
            itemId = it0.item.id,
            mediaSourceId = src.id,
            playSessionId = playSessionId,
            positionMs = mediaPositionMs(),
            paused = player?.isPlaying != true,
            method = sp.method,
            audioIndex = audio?.serverIndex,
            subtitleIndex = subtitle?.serverIndex,
        )
    }

    /** Plex: end a server transcode we started (GET /video/:/transcode/universal/stop). */
    private fun stopPlexTranscode() {
        val sid = plexStreamSession ?: return
        val s = session ?: return
        val c = client ?: return
        if (s.server.kind != com.ribin.lumenplay.core.model.ServerKind.PLEX) return
        plexStreamSession = null
        val url = s.baseUrl.toHttpUrlOrNull()?.newBuilder()?.addPathSegments("video/:/transcode/universal/stop")
            ?.addQueryParameter("session", sid)?.build() ?: return
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            runCatching { c.newCall(Request.Builder().url(url).get().build()).execute().close() }
        }
    }

    // ── lifecycle ─────────────────────────────────────────────────────────────────────

    fun onPause() {
        player?.pause()
    }

    /** App in background: remember where we are and free the decoders. */
    fun onStop() {
        // set first and unconditionally: an open still resolving (first load, restore,
        // reconnect, fallback to another server) checks it and must not start playback in the
        // background — it parks its position in savedPosMs for onStart instead
        stopped = true
        // an open in flight (reconnect, reload, restore) is where playback was going; otherwise
        // the player's position (with no player: savedPosMs, or a seek waiting for a stream)
        savedPosMs = if (opening) pendingSeekMs ?: openTargetMs else mediaPositionMs()
        cancelOpen() // (the reconnect too: it is the open in flight) onStart re-opens at savedPosMs
        prepareJob?.cancel(); prepareJob = null; prepared = null
        // (a running server fallback is left to finish: cancelling it half-way would leave the
        // new server's session with the old server's title; its open is held back by `stopped`)
        val e = engine ?: return
        recordResume()
        graph.resume.flush()
        report { r, st -> r.stopped(st.copy(paused = true)) }
        reportedStart = false
        stopPlexTranscode()
        e.player.removeListener(listener)
        e.release()
        engine = null
        player = null
    }

    /** Back in the foreground: rebuild at the saved position, paused (OSD shows). */
    fun onStart() {
        if (!stopped) return
        stopped = false
        if (_ui.value.phase != PlayerPhase.PLAYING || source == null) return
        launchOpen(savedPosMs, playWhenReady = false)
    }

    /** In the background: [posMs] is where an open wanted to start; onStart opens there. */
    private fun heldWhileStopped(posMs: Long, where: String): Boolean {
        if (!stopped) return false
        savedPosMs = posMs
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "open at ${posMs}ms held back ($where): app in background")
        return true
    }

    fun notice(text: String) {
        noticeSeq++
        _ui.update { it.copy(notice = text, noticeId = noticeSeq) }
    }

    /**
     * This server's copy can't play: if the same title is on another server, switch to it at
     * the same position (with a clear notice); otherwise show the error.
     */
    private fun fail(message: String) {
        val s = session
        if (s == null || repo == null || fallbackJob?.isActive == true) return showError(message)
        triedServers += Routes.serverKey(s.server)
        val pos = com.ribin.lumenplay.core.playback.ServerFallback.startAt(mediaPositionMs(), everPlayed, loadingPos)
        val wasPlaying = everPlayed
        _ui.update { it.copy(buffering = true) }
        fallbackJob = viewModelScope.launch {
            val alt = runCatching { findOtherCopy(s) }.getOrNull()
            val servers = graph.serverStore.read()
            val s2 = alt?.let { a -> servers.sessions.firstOrNull { it.server == a.server } }
            if (alt == null || s2 == null) return@launch showError(message)
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "fallback ${s.server.kind} → ${s2.server.kind} at ${pos}ms (after: $message)")
            // tear down the failed copy's stream, then open the other server's
            if (wasPlaying) recordResume()
            report { r, st -> r.stopped(st) }
            stopPlexTranscode()
            cancelOpen()
            prepareJob?.cancel(); prepareJob = null; prepared = null
            engine?.let { it.player.removeListener(listener); it.release() }
            engine = null
            player = null
            spec = null
            session = s2
            client = StreamHttp.client(s2, graph.identity(), plexSessionId = { plexStreamSession })
            reporter = repo!!.reporter(s2, enabled = settings.servers.jellyfinReportProgress && servers.config(s2.server.kind)?.capabilities?.canWrite == true)
            reportedStart = false
            playSessionId = newId()
            ioRetries = 0
            netSince = 0L
            setReconnecting(false)
            notice(com.ribin.lumenplay.core.playback.ServerFallback.message(s.server.kind, s2.server.kind))
            loadItem(alt.id, pos, if (pos > 0) ResumeMode.RESUME else loadingMode)
        }
    }

    private var previewJob: Job? = null

    /**
     * The copy being played has no seek previews (e.g. a Jellyfin library without trickplay):
     * borrow them from the same title on another server — found like the fallback copy (Home's
     * merge, the title index, then a provider-id search) — when its running time matches
     * (within 1 %, at least 3 s), so the frames line up. Read-only GETs only.
     */
    private suspend fun borrowPreviews(s: ServerSession, loaded: com.ribin.lumenplay.core.playback.PlaybackItem, duration: Long) {
        val cur = loaded.item
        val key = "${Routes.serverKey(s.server)}:${cur.id}"
        val known = graph.snapshot.value?.find(key) ?: com.ribin.lumenplay.data.TitleIndex.find(key)
        val servers = graph.serverStore.read()
        val sources = graph.sources(servers)
        val versions = runCatching { withContext(Dispatchers.IO) { graph.homeRepository.versionsOf(cur, known, sources) } }.getOrNull().orEmpty()
        val r = repo ?: return
        for (v in versions) {
            if (v.server == s.server) continue
            val s2 = servers.sessions.firstOrNull { it.server == v.server } ?: continue
            val other = withContext(Dispatchers.IO) { r.load(s2, v.id) }.getOrNull() ?: continue
            val src2 = other.sources.firstOrNull { it.trickplay != null } ?: continue
            val d2 = src2.durationMs ?: other.item.durationMs ?: continue
            if (duration > 0 && kotlin.math.abs(d2 - duration) > maxOf(3_000L, duration / 100)) {
                if (BuildConfig.DEV_LOGS) Log.i(TAG, "seek previews: ${s2.server.kind} copy runs ${d2}ms vs ${duration}ms — not borrowed")
                continue
            }
            val t = Thumbnails.create(StreamHttp.client(s2, graph.identity()), s2.baseUrl, src2.trickplay, emptyList()) ?: continue
            if (item?.item?.key != cur.key) { t.close(); return } // moved on meanwhile
            thumbnails?.close()
            thumbnails = t
            t.prefetch(engine?.player?.currentPosition ?: 0L)
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "seek previews: borrowed from the ${s2.server.kind} copy")
            return
        }
    }

    /** The same title on a server not tried yet (Home's merge, the title index, then a provider-id search). */
    private suspend fun findOtherCopy(s: ServerSession): MediaItem? {
        val key = "${Routes.serverKey(s.server)}:$loadingId"
        val known = graph.snapshot.value?.find(key) ?: com.ribin.lumenplay.data.TitleIndex.find(key)
        val current = item?.item ?: known?.versions?.firstOrNull { it.key == key } ?: return null
        val sources = graph.sources(graph.serverStore.read())
        val versions = withContext(Dispatchers.IO) { graph.homeRepository.versionsOf(current, known, sources) }
        return com.ribin.lumenplay.core.playback.ServerFallback.pick(current, versions, triedServers)
    }

    private fun showError(message: String) {
        if (BuildConfig.DEV_LOGS) Log.w(TAG, "fail: $message")
        engine?.player?.stop()
        _ui.update { it.copy(phase = PlayerPhase.ERROR, error = message, buffering = false) }
    }

    override fun onCleared() {
        report { r, st -> r.stopped(st) }
        if (engine != null) recordResume()
        graph.resume.flush()
        stopPlexTranscode()
        ticker?.cancel()
        cancelOpen()
        fallbackJob?.cancel()
        prepareJob?.cancel()
        previewJob?.cancel()
        engine?.let { it.player.removeListener(listener); it.release() }
        engine = null
        player = null
        thumbnails?.close()
    }

    private fun friendly(t: Throwable): String = when {
        t is ServerRefusedException -> "The server can't convert this video: ${t.message}"
        t is PlaybackException -> when (t.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "This device can't decode this video."
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "The file's format isn't supported."
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> when ((t.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode) {
                401, 403 -> "The server refused access. Sign in again in Settings."
                404 -> "The file is missing on the server."
                else -> "The server returned an error."
            }
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "Lost the connection to the server."
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> "The audio format isn't supported by this device."
            else -> "Playback failed (${t.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')})."
        }
        else -> t.message ?: "Playback failed."
    }

    private companion object {
        const val TAG = "LumenPlayer"
        fun newId() = UUID.randomUUID().toString().replace("-", "").take(20)
    }
}
