package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.kids.KidsBlockedException
import com.ribin.lumenplay.core.player.NetworkRecovery
import com.ribin.lumenplay.core.player.NowPlaying
import com.ribin.lumenplay.core.player.ResumeRecorder
import com.ribin.lumenplay.core.player.SleepController
import com.ribin.lumenplay.core.player.SubtitleTimingController
import com.ribin.lumenplay.core.player.UpNextController
import com.ribin.lumenplay.core.player.PlaybackSession
import com.ribin.lumenplay.core.player.ProgressReporter
import com.ribin.lumenplay.core.player.OnlineSubtitleSearch
import com.ribin.lumenplay.core.player.PlayerUi
import com.ribin.lumenplay.core.player.PlayerPhase
import com.ribin.lumenplay.core.player.PlayerLog
import com.ribin.lumenplay.core.player.Resolved
import android.app.Application
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import com.ribin.lumenplay.core.playback.LanguagePick
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.playback.PlaybackDecider
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.HttpStatusException
import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.components.SignedOutText
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.ReportState
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.ResumePolicy
import com.ribin.lumenplay.core.playback.ServerFallback
import com.ribin.lumenplay.core.playback.SkipPlanner
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.StillWatching
import com.ribin.lumenplay.ui.screensaver.Idle
import com.ribin.lumenplay.core.playback.StartDecision
import com.ribin.lumenplay.core.playback.StreamHttp
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TechLines
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.core.playback.UpNextPolicy
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.ResumeMode
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.SearchLanguages
import com.ribin.lumenplay.core.subtitles.SubtitleSearch
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
import com.ribin.lumenplay.ui.player.engine.PlayerEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale
import com.ribin.lumenplay.core.watch.PlayerPort
import com.ribin.lumenplay.core.watch.PlayerView
import com.ribin.lumenplay.core.watch.SyncProtocol
import com.ribin.lumenplay.core.watch.TogetherState
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.ui.together.TogetherRow
import com.ribin.lumenplay.ui.together.TogetherRules
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * The player's brain: resolves the title on its server, picks version + tracks, decides
 * direct play / stream / transcode (with fallbacks), owns the Media3 engine, and runs skip
 * markers, Up Next, progress reports to the playing server (Plex timeline / scrobble, Jellyfin /
 * Emby sessions — only with "Sync progress & watched" on) and lifecycle (pause on background,
 * release on stop, restore on return).
 *
 * The rules live in plain collaborators (most JVM-tested): [PlaybackSession] (engine
 * lifecycle, the one open in flight, seeks while opening, stop / start), [ProgressReporter]
 * (started / progress / stopped to Plex, Jellyfin or Emby), [UpNextController] + [UpNextPrebuffer],
 * [SleepController], [NetworkRecovery] (reconnect backoff), [ResumeRecorder] (local resume
 * memory), [TitleResolver] (version, tracks, resume point), [OtherCopies] (cross-server
 * fallback, borrowed seek previews), [OnlineSubtitleSearch] and [PlayerText] (wording).
 */
@OptIn(UnstableApi::class)
class PlayerViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val serverKey: String = handle[Routes.ARG_SERVER] ?: ""
    private val requestedItemId: String = handle[Routes.ARG_ID] ?: ""
    private val requestedPos: Long = handle.get<Long>(Routes.ARG_POS) ?: 0L
    /**
     * A title's trailer (Details' Trailer button): it never reports progress / watched to the
     * server, never writes local resume memory and never falls back to another server's copy.
     */
    private val trailer: Boolean = handle.get<Boolean>(Routes.ARG_TRAILER) ?: false

    /** The file chosen on Details (null: the player picks one). */
    private val requestedFile: String? = handle[Routes.ARG_FILE]

    /** Start a Watch together group with this title once it is loaded (Details → Watch together). */
    private var startTogether: Boolean = handle.get<Boolean>(Routes.ARG_TOGETHER) ?: false

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui.asStateFlow()

    /** The live player (Compose state: the video layer + OSD bind to it). */
    var player by mutableStateOf<ExoPlayer?>(null)
        private set

    /** Trick-play previews for the scrubber (null until loaded / if the server has none). */
    val thumbnails: Thumbnails? get() = previews.current

    // progress reports to the playing server (sent from the process scope: the last one outlives this ViewModel)
    private val progress = ProgressReporter()

    /** The server, title, version and tracks (shared with [opener]). */
    private val now = NowPlaying()

    var settings: AppSettings by now::settings
        private set

    private var repo: PlaybackRepository? by now::repo
    private var session: ServerSession? by now::session
    private var caps: DeviceCaps by now::caps
    private var client: OkHttpClient? by now::client

    /** Engine lifecycle, the one open in flight, seeks made while opening, stop / start. */
    private val playback = PlaybackSession(
        scope = viewModelScope,
        createEngine = ::newEngine,
        releaseEngine = ::releaseEngine,
        log = { PlayerLog.i { it } },
    )
    private val engine: PlayerEngine? get() = playback.engine

    private var item: PlaybackItem? by now::item
    private var source: PlaybackSource? by now::source
    private var audio: AudioTrack? by now::audio
    private var subtitle: SubtitleTrack? by now::subtitle

    /** Plans, opens, re-opens and switches the stream (methods, reconnects, track changes). */
    private val opener = StreamOpener(
        now, playback, progress, _ui, SystemClock::elapsedRealtime,
        notice = ::notice, fail = ::fail, opened = ::ensureTicker,
    )
    private val spec: StreamSpec? get() = opener.spec

    private val resolver = TitleResolver(graph)
    private val otherCopies = OtherCopies(graph)
    private val previews = SeekPreviews(viewModelScope, otherCopies)
    private val subSearch = OnlineSubtitleSearch(viewModelScope, ::subtitleSearchFor, ::fetchSubtitle, _ui) { item?.item }
    /** The language picked on the search sheet: this title's searches only (null: Settings' languages). */
    private var searchLanguage: String? = null

    /** Cross-server fallback: servers already tried for this title, and what was asked for. */
    private val triedServers = HashSet<String>()
    private var loadingId: String = ""
    private var loadingPos: Long = 0L
    private var loadingMode: ResumeMode = ResumeMode.RESUME
    private var fallbackJob: Job? = null

    /** Subtitles → Timing: each track's offset, applied to the engine and remembered. */
    private val timing = SubtitleTimingController(
        viewModelScope, tracks = { source?.subtitles.orEmpty() },
        apply = { ms -> engine?.setSubtitleOffset(ms); _ui.update { it.copy(subtitleOffsetMs = ms) } },
        save = { key, src, choice -> graph.rememberSubtitle(key, src, choice) },
    )

    private val upNext = UpNextController<MediaItem>()
    private val next: MediaItem? get() = upNext.next
    private val timeline = PlaybackTimeline(_ui, now, upNext, TimelineHost(), SystemClock::elapsedRealtime)
    private val prebuffer = UpNextPrebuffer(viewModelScope) { engine }
    private val speed = SpeedControl(_ui, trailer, apply = { engine?.setSpeed(it) }, notice = ::notice, changed = { upNext.retrigger(upNextAt()) })
    private val shelfLoader = EpisodeShelfLoader(viewModelScope)

    /** The episode shelf (null = not an episode): prefetched after a title starts, or loaded by [loadShelf]. */
    val shelf: StateFlow<ShelfUi?> = shelfLoader.state

    fun loadShelf() = shelfLoader.ensure()

    /** The library entries of each of the shelf's episodes, by its card. */
    @Volatile private var shelfEntries: Map<String, List<MediaItem>> = emptyMap()

    private val resume = ResumeRecorder { m, pos, d, ended -> if (!trailer) graph.resume.record(m, pos, d, ended) }
    private var ticker: Job? = null

    /** "Still watching?": episodes that started by themselves in a row, and when this one did. */
    private var byItself = 0
    private var byItselfAt = 0L
    private var closeJob: Job? = null
    private var noticeSeq = 0

    // ── Watch together (Jellyfin SyncPlay): the group drives this player, and what the user does
    // here (play / pause, seeks, the next title) goes to the group — [WatchTogether]
    val together get() = graph.together.hub
    /** Where the title in flight opens (a group starts from there while nothing plays yet). */
    private var openAtMs = 0L
    /** The next episode as this player found it (in a group the group's queue says what's next). */
    private var ownNext: MediaItem? = null

    private val port = object : PlayerPort {
        override val item: MediaItem? get() = this@PlayerViewModel.item?.item
        override fun view(): PlayerView {
            val p = player
            return PlayerView(
                posMs = mediaPositionMs().toDouble(), durationMs = durationMs().toDouble(), playing = p?.playWhenReady ?: true,
                ready = p != null && !playback.opening && _ui.value.phase == PlayerPhase.PLAYING && p.standsReady(),
                canRate = speed.canTrim && speedCanChange(p?.audioFormat?.sampleMimeType, PlayerEngine.passthroughFor(settings, caps.passthrough)),
            )
        }
        override fun play() { player?.play() }
        override fun pause() { player?.pause() }
        override fun seek(ms: Long) = seekHere(ms)
        override fun rate(r: Float) = speed.trim(r)
        override fun notice(text: String) = this@PlayerViewModel.notice(text)
        override fun open(item: MediaItem, startMs: Long) { switchTo(item, startMs) }
        override fun close() { _ui.update { it.copy(phase = PlayerPhase.ENDED) } }
    }

    private fun startPosition(): Long = if (player == null || playback.opening) openAtMs else mediaPositionMs()

    fun togetherRows(s: TogetherState): List<TogetherRow> = if (trailer) emptyList() else TogetherRules.rows(s, item?.item, together, ::startPosition)

    private suspend fun followGroup() {
        together.state.map { s -> if (s.active) s.nextId.orEmpty() else null }.distinctUntilChanged().collectLatest { id ->
            speed.inGroup(id != null)
            if (id != null) cancelPrepared()
            groupNext(id)
        }
    }

    /** What comes next: this player's own find, or the title [id] of the group's queue ("" = none). */
    private suspend fun groupNext(id: String?) {
        val own = ownNext
        upNext.next = when {
            id == null || (own != null && SyncProtocol.guid(own.id) == id) -> own
            id.isEmpty() -> null
            else -> { upNext.next = null; session?.let { runSuspendCatching { graph.together.item(it.server.id, id) }.getOrNull() } }
        }
    }

    init {
        now.offersQuality = !trailer
        if (!trailer) together.attach(port)
        viewModelScope.launch { start() }
        viewModelScope.launch { together.primeWhenOpen() }
        if (!trailer) viewModelScope.launch { followGroup() }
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
        client = StreamHttp.client(s, identity, plexSessionId = { opener.plexStreamSession })
        progress.bind(ProgressReporter.sinkOf(repo!!.reporter(s, enabled = !trailer && settings.servers.reportProgress && servers.config(s.server.kind)?.capabilities?.canWrite == true)))
        PlayerLog.i { "caps: video=${caps.video.values.map { "${it.codec}:${it.maxWidth}x${it.maxHeight}${if (it.tenBit) "/10b" else ""}" }} hdr=${caps.displayHdr} dv=${caps.dolbyVisionProfiles} audio=${caps.audioDecoders} pt=${caps.passthrough} ch=${caps.maxPcmChannels}" }
        loadItem(requestedItemId, requestedPos, resumeMode = settings.playback.resume, fileId = requestedFile, redirect = !startTogether)
    }

    /** [redirect]: an episode's file choice (its own or its show's) may lead to another library entry of it. */
    private suspend fun loadItem(id: String, routePos: Long, resumeMode: ResumeMode, fileId: String? = null, redirect: Boolean = false) {
        val s = session ?: return
        val r = repo ?: return
        if (id != loadingId) triedServers.clear() // a new title (next episode): every server is fair game again
        if (id != loadingId) searchLanguage = null
        loadingId = id
        loadingPos = routePos
        loadingMode = resumeMode
        ownNext = null
        playback.clearPendingSeek() // a seek on the previous title never carries over
        playback.cancelOpen() // (an open of the previous title must not finish after this one)
        cancelPrepared()
        _ui.update { it.copy(phase = PlayerPhase.LOADING, buffering = true, error = null, upNext = null, skip = null, firstFrame = false) }
        val fromServer = r.load(s, id).getOrElse { e ->
            // a 401: the server refuses our sign-in (core ServerAuthState) — say how to fix it
            return fail(if (e is KidsBlockedException) KidsCopy.BLOCKED else if ((e as? HttpStatusException)?.code == 401) SignedOutText.play(s.server.name) else "Couldn't load this title from ${s.server.name}.")
        }
        if (redirect && fileId == null && !trailer && routePos <= 0L) fromServer.item.let { m ->
            // (an episode in progress goes on in the file it was started in)
            if (m.type == MediaType.EPISODE && m.resumePositionMs <= 0L && graph.versionChoices.knows(m)) {
                val best = graph.episodeFiles.best(s, m, TitleResolver.fits(s, settings, caps))
                if (best.id != id) return loadItem(best.id, routePos, resumeMode, best.fileId)
            }
        }
        val res = resolver.resolve(s, id, fromServer, settings, caps, fileId) ?: return fail("This title has no playable file.")
        val duration = applyResolved(s, r, res)
        val m = res.loaded.item
        when (val d = ResumePolicy.start(routePos, m.resumePositionMs, duration.takeIf { it > 0 }, resumeMode)) {
            is StartDecision.At -> play(d.positionMs)
            is StartDecision.Ask -> _ui.update { it.copy(phase = PlayerPhase.ASK_RESUME, resumeAskMs = d.resumeMs, buffering = false) }
        }
    }

    /** Make [res] the current title (state, OSD, previews, next-episode lookup). Returns its duration. */
    private fun applyResolved(s: ServerSession, r: PlaybackRepository, res: Resolved): Long {
        val loaded = res.loaded
        val src = res.src
        if (!PlaybackSpeed.goesOn(item?.item, loaded.item)) now.quality = null
        item = loaded
        source = src
        audio = res.audio
        subtitle = res.subtitle
        resume.reset()
        timeline.newTitle()
        val m = loaded.item
        timing.title(m.key, src.id, res.subtitleOffsets, subtitle)
        val duration = src.durationMs ?: m.durationMs ?: 0L
        speed.newTitle(m)
        upNext.reset(upNextAt())
        _ui.update {
            it.copy(
                item = m, title = PlayerText.title(m), subtitle = PlayerText.subtitle(m),
                audioTracks = src.audio, subtitleTracks = src.subtitles, audio = audio, subtitleTrack = subtitle, subtitleBurned = false,
                chapters = loaded.chapters, durationMs = duration, subSearch = null,
                subSearchVia = SubtitleSearch.via(s.server.kind),
            )
        }
        previews.load(s, r, client, loaded, src, duration, { item?.item?.key == m.key }, { engine?.player?.currentPosition ?: 0L })
        if (m.type == MediaType.EPISODE) viewModelScope.launch {
            val n = graph.episodeFiles.next(s, r, m, TitleResolver.fits(s, settings, caps))
            if (item?.item?.key == m.key) { // (not if another title started meanwhile)
                ownNext = n
                val g = together.state.value
                groupNext(if (g.active) g.nextId.orEmpty() else null)
            }
        }
        // (one card per episode: a file listed as an episode of its own is another version of it)
        shelfEntries = emptyMap()
        shelfLoader.reset(m) {
            r.episodes(s, m).getOrNull()?.let { graph.episodeFiles.shelf(s, m, it) }
                ?.also { l -> shelfEntries = l.associateBy { it[0].key } }
                ?.map { g -> PlayableFiles.shown(g).copy(fileCount = maxOf(g[0].fileCount, g.size)) }
        }
        return duration
    }

    /** Where this title's Up Next card opens (at the playback speed). */
    private fun upNextAt(): Long {
        val it0 = item ?: return Long.MAX_VALUE
        val duration = source?.durationMs ?: it0.item.durationMs ?: 0L
        return if (duration > 0) UpNextPolicy.triggerAt(duration, it0.markers, settings.playback.autoPlayCountdownSec, _ui.value.speed) else Long.MAX_VALUE
    }

    // ── Up Next pre-buffer ────────────────────────────────────────────────────────────

    /** During the Up Next countdown: queue the next episode's stream behind this one ([UpNextPrebuffer]). */
    private fun prepareNext(n: MediaItem) {
        if (together.active) return // (the group opens the next title, everyone at once)
        if (stillWatching().ask) return // (it must not start by itself)
        val s = session ?: return
        val r = repo ?: return
        prebuffer.prepare({ UpNextPrebuffer.plan(s, r, { s2, id, loaded, set, c -> resolver.resolve(s2, id, loaded, set, c, n.fileId) }, n, settings, caps, { opener.extraHeaders }, StreamOpener.Companion::newId, now.quality) }) {
            _ui.value.upNext != null && !upNext.dismissed
        }
    }

    private fun cancelPrepared() = prebuffer.cancel()

    /** Move on to the pre-buffered next episode (already playing when [auto]). */
    private fun switchToPrepared(p: Prepared, auto: Boolean) {
        val s = session ?: return
        val r = repo ?: return
        val e = engine ?: return
        // (after an automatic move the player already reports the NEW item's position: the
        // finished episode is reported at its end)
        val endMs = durationMs()
        progress.stop(reportState()?.let { st -> if (auto && endMs > 0) st.copy(positionMs = endMs) else st })
        recordResume(ended = auto)
        opener.stopConversion()
        playback.cancelOpen()
        playback.clearPendingSeek()
        progress.newSession()
        prebuffer.forget()
        loadingId = p.id
        loadingPos = p.startMs
        triedServers.clear()
        searchLanguage = null
        applyResolved(s, r, p.res)
        val first = opener.adopt(p)
        e.trackPrefs(opener.subtitleFor(first), audio)
        _ui.update {
            it.copy(
                phase = PlayerPhase.PLAYING, upNext = null, skip = null, error = null,
                tech = TechLines.describe(s.server.kind, p.res.src, first, caps), stats = opener.statsLine(p.res.src, first),
            )
        }
        previews.prefetch(0L)
        if (!auto) e.player.seekToNextMediaItem()
        e.dropPlayed()
        PlayerLog.i { "next episode from the pre-buffer (${if (auto) "auto" else "Up Next"})" }
    }

    fun answerResume(resume: Boolean) {
        val at = _ui.value.resumeAskMs ?: 0L
        _ui.update { it.copy(resumeAskMs = null) }
        play(if (resume) at else 0L)
    }

    // ── playing ───────────────────────────────────────────────────────────────────────

    private fun play(startMs: Long) {
        // trick-play: index + the frames around the start load in the background now, so the
        // first scrub shows a picture at once
        previews.prefetch(startMs)
        _ui.update { it.copy(phase = PlayerPhase.PLAYING) }
        openAtMs = startMs
        opener.play(startMs)
        if (startTogether) {
            startTogether = false
            item?.item?.let { together.create(it, ::startPosition) }
        }
    }

    /** [PlaybackSession] creates the engine (never in the background); the video layer binds to [player]. */
    private fun newEngine(): PlayerEngine {
        val c = client!!.newBuilder().addInterceptor(opener.headersInterceptor()).build()
        val e = PlayerEngine(getApplication(), c, emptyMap(), settings, PlayerEngine.passthroughFor(settings, caps.passthrough))
        e.setSpeed(speed.effective)
        e.player.addListener(listener)
        e.onNetworkTrouble = opener::onNetworkTrouble
        e.setSubtitleOffset(timing.offsetMs)
        player = e.player
        return e
    }

    private fun releaseEngine(e: PlayerEngine) {
        e.player.removeListener(listener)
        e.release()
        player = null
    }

    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            engine?.let {
                opener.onTracksChanged(it, tracks)
                if (!tracks.isEmpty) speed.onTracks(if (it.speedBlocked(tracks)) PlaybackSpeed.blockedReason(PlaybackDecider.label(audio?.codec)) else null)
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = speed.onActual(playbackParameters.speed)

        override fun onRenderedFirstFrame() {
            _ui.update { it.copy(firstFrame = true) }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // paused / played from outside (a headset's button): input too, and a yes to the question
            if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) return
            if (!playWhenReady) byItself = 0
            else if (_ui.value.phase == PlayerPhase.STILL_WATCHING) keepWatching()
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    opener.onReady()
                    _ui.update { it.copy(buffering = false) }
                    progress.start(reportState())
                }
                Player.STATE_BUFFERING -> _ui.update { it.copy(buffering = true) }
                Player.STATE_ENDED -> onEnded()
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) resume.played()
            if (progress.started) progress.progress(reportState())
            if (!isPlaying) recordResume()
        }

        override fun onPlayerError(error: PlaybackException) =
            opener.handleError(error, mediaPositionMs(), player?.playWhenReady ?: true)

        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
            // the current episode ran out with the next one queued: the player moved on by itself
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) prebuffer.prepared?.let {
                startsByItself(stillWatching())
                switchToPrepared(it, auto = true)
            }
        }
    }

    private fun onEnded() {
        progress.stop(reportState())
        recordResume(ended = true)
        if (_ui.value.sleep == SleepOption.END_OF_ITEM && !_ui.value.sleepExpired) {
            sleepExpire()
            return
        }
        if (together.active && settings.playback.autoPlayNext && !upNext.dismissed && together.state.value.nextId != null && together.next()) return
        val n = next
        if (n != null && settings.playback.autoPlayNext && !upNext.dismissed) nextByItself() else _ui.update { it.copy(phase = PlayerPhase.ENDED) }
    }

    // ── "Still watching?" ─────────────────────────────────────────────────────────────

    /** What happens if the next episode is due now and nobody asked for it ([StillWatching]). */
    private fun stillWatching() = StillWatching.next(
        settings.playback.stillWatchingAfter, byItself, touched = Idle.lastInputAt > byItselfAt,
        together = together.active, timer = _ui.value.sleep != SleepOption.OFF,
    )

    private fun startsByItself(s: StillWatching.Next) {
        byItself = s.run
        byItselfAt = SystemClock.uptimeMillis()
    }

    /** The next episode is due and nobody asked for it: it starts, or the question comes first. */
    private fun nextByItself() {
        val s = stillWatching()
        if (s.ask) return askStillWatching()
        startsByItself(s)
        moveOn()
    }

    /** Paused, with this episode reported and saved as if the next one had started. */
    private fun askStillWatching() {
        val n = next ?: return
        PlayerLog.i { "still watching? after $byItself episodes" }
        cancelPrepared()
        _ui.update { it.copy(phase = PlayerPhase.STILL_WATCHING, stillNext = n, upNext = null, skip = null, buffering = false) }
        val ended = player?.playbackState == Player.STATE_ENDED
        player?.pause()
        progress.stop(reportState())
        recordResume(ended = ended)
        resume.reset() // (that's its last word, however long the question stays)
        graph.resume.flush()
        // nothing stays open on the server while it waits (and no dropped connection can answer)
        playback.cancelOpen()
        opener.stopConversion()
        player?.stop()
        closeJob = viewModelScope.launch {
            delay(StillWatching.CLOSE_AFTER_MS)
            if (_ui.value.phase == PlayerPhase.STILL_WATCHING) _ui.update { it.copy(phase = PlayerPhase.ENDED) }
        }
    }

    /** Continue. */
    fun keepWatching() {
        if (_ui.value.phase != PlayerPhase.STILL_WATCHING) return
        closeJob?.cancel()
        _ui.update { it.copy(phase = PlayerPhase.LOADING, buffering = true) }
        playNext()
    }

    /** The user's: Up Next's OK, the remote's Next. */
    fun playNext() {
        byItself = 0
        moveOn()
    }

    private fun moveOn() {
        val n = next ?: return
        if (together.next()) return // the group opens it, here too
        prebuffer.prepared?.takeIf { it.id == n.id && engine != null && (player?.mediaItemCount ?: 0) > (player?.currentMediaItemIndex ?: 0) + 1 }?.let { p ->
            if (player?.playbackState != Player.STATE_ENDED) recordResume()
            switchToPrepared(p, auto = false)
            return
        }
        switchTo(n)
    }

    /**
     * The episode shelf's OK: [picked] plays next — the current one is reported and saved first, as
     * Up Next. One in progress goes on in the library entry it was started in, at its point.
     */
    fun playEpisode(picked: MediaItem) {
        if (picked.key == item?.item?.key) return
        byItself = 0
        val started = shelfEntries[picked.key]?.let { g -> PlayableFiles.started(g.map(graph.resume.book.value::apply)) }
        val e = started ?: picked
        if (together.playItem(e, TogetherRules.startAt(e))) return
        if (e.id == next?.id) playNext() else switchTo(e, goesOn = started != null)
    }

    /** Stop this title (report, save the resume point) and load [n] in its place. */
    private fun switchTo(n: MediaItem, startMs: Long? = null, goesOn: Boolean = false) {
        playback.cancelOpen()
        cancelPrepared()
        progress.stop(reportState())
        if (player?.playbackState != Player.STATE_ENDED) recordResume() // (credits → ≥ 90 % = finished)
        opener.stopConversion()
        progress.newSession()
        engine?.player?.stop()
        _ui.update { it.copy(upNext = null, firstFrame = false) }
        viewModelScope.launch {
            if (startMs != null) { // the group's title: on its server, from its point
                val s2 = graph.serverStore.read().sessions.firstOrNull { it.server == n.server }
                if (s2 != null && s2.server != session?.server) useServer(s2)
                loadItem(n.id, startMs, ResumeMode.RESUME)
            } else {
                val s1 = session
                val e = if (!goesOn && s1 != null && n.fileId == null && n.fileCount > 1) graph.episodeFiles.best(s1, n, TitleResolver.fits(s1, settings, caps)) else n
                loadItem(e.id, ResumePolicy.AUTO, UpNextPrebuffer.nextMode(settings), e.fileId, redirect = !goesOn)
            }
        }
    }

    fun dismissUpNext() {
        upNext.dismiss()
        cancelPrepared()
        _ui.update { it.copy(upNext = null) }
    }

    // ── transport ─────────────────────────────────────────────────────────────────────

    /** Where playback is — or, with a seek waiting for a stream to open, where it is going. */
    fun mediaPositionMs(): Long = playback.pendingSeekMs ?: (player?.let { (spec?.startOffsetMs ?: 0L) + it.currentPosition } ?: playback.resumeAtMs)

    fun bufferedPositionMs(): Long = (spec?.startOffsetMs ?: 0L) + (player?.bufferedPosition ?: 0L)

    fun durationMs(): Long {
        val d = _ui.value.durationMs
        if (d > 0) return d
        val p = player?.duration ?: return 0L
        return if (p > 0) p + (spec?.startOffsetMs ?: 0L) else 0L
    }

    /** What a Cast device takes over (phones): the title, where it is, the tracks chosen here. */
    fun castHandOff(): CastHandOff? {
        val m = item?.item ?: return null
        if (trailer) return null
        return CastHandOff(m, mediaPositionMs(), audio, subtitle)
    }

    fun togglePlay() {
        if (together.toggle()) return // everyone's
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) { seekTo(0L); p.play(); return }
        if (p.playWhenReady) p.pause() else p.play()
    }

    /** Uptime of the last seek (skips, the group's): the bar glides there, and only then. */
    var seekedAt = 0L
        private set

    fun seekTo(targetMs: Long) {
        val d = durationMs()
        if (!together.seek(if (d > 0) targetMs.coerceIn(0L, (d - 1_000L).coerceAtLeast(0L)) else targetMs.coerceAtLeast(0L))) seekHere(targetMs)
    }

    /** This player alone (the group says so, or there is none). */
    private fun seekHere(targetMs: Long) {
        seekedAt = SystemClock.uptimeMillis()
        val d = durationMs()
        val t = if (d > 0) targetMs.coerceIn(0L, (d - 1_000L).coerceAtLeast(0L)) else targetMs.coerceAtLeast(0L)
        val p = player
        val sp = spec
        if (p == null || sp == null || playback.shouldDefer(hasStream = true)) {
            // no stream open (restoring after background) or one being (re)opened (reconnect,
            // reload): seeking the old player would be overwritten by the open's own start, so
            // the open in flight — or the restore in onStart — starts at the target instead
            val why = when { p == null -> "no player"; sp == null -> "no stream"; else -> "opening" }
            if (_ui.value.phase == PlayerPhase.PLAYING) {
                playback.deferSeek(t)
                PlayerLog.i { "seek → ${t}ms deferred: $why (stopped=${playback.stopped})" }
            } else {
                PlayerLog.i { "seek → ${t}ms ignored: ${_ui.value.phase}, $why" }
            }
            return
        }
        PlayerLog.i { "seek ${mediaPositionMs()}ms → ${t}ms (${sp.method}${if (sp.seekByRestart) ", restart" else ""}, buffered to ${bufferedPositionMs()}ms)" }
        if (upNext.seekedTo(t)) {
            if (_ui.value.upNext != null) _ui.update { it.copy(upNext = null) }
            cancelPrepared()
        }
        if (sp.seekByRestart) {
            val rel = t - sp.startOffsetMs
            if (rel >= 0 && rel <= p.bufferedPosition) p.seekTo(rel)
            else {
                opener.stopConversion()
                opener.launchOpen(t, playWhenReady = p.playWhenReady)
            }
        } else {
            p.seekTo(t - sp.startOffsetMs)
        }
        if (progress.started) progress.progress(reportState()?.copy(positionMs = t))
    }

    fun skipMarker() {
        val m = _ui.value.skip ?: return
        seekTo(SkipPlanner.target(m, durationMs().takeIf { it > 0 }))
        _ui.update { it.copy(skip = null) }
    }

    // ── tracks ────────────────────────────────────────────────────────────────────────

    /** The user picked [t]: play it, and use its language for the show's other episodes (or this movie) from now on. */
    fun selectAudio(t: AudioTrack) {
        languagePicked { graph.rememberAudioLanguage(it, LanguagePick.of(t)) }
        if (t.id == audio?.id) return
        audio = t
        _ui.update { it.copy(audio = t) }
        applyOrReload()
    }

    /** Not for a trailer. A next episode already waiting has the old tracks: it opens the normal way instead. */
    private fun languagePicked(remember: (MediaItem) -> Unit) {
        if (trailer) return
        remember(item?.item ?: return)
        cancelPrepared()
    }

    /** The user picked [t] (null = off): play it, and remember it for this title and its language for the show. */
    fun selectSubtitle(t: SubtitleTrack?) {
        // an explicit pick (re-confirming the current track too): restored when the title opens again
        timing.pick(t)
        languagePicked { graph.rememberSubtitleLanguage(it, LanguagePick.of(t)) }
        if (t?.id == subtitle?.id) return
        subtitle = t
        _ui.update { it.copy(subtitleTrack = t) }
        applyOrReload()
    }

    /** Subtitles → Timing: show the subtitle [ms] later (negative = earlier). */
    fun setSubtitleOffset(ms: Int) = timing.set(ms)

    /** Subtitles → "Search online…": search in the preferred subtitle languages, or the one picked for this title. */
    fun openSubtitleSearch() {
        val m = item?.item ?: return
        val src = source
        subSearch.open(m, SearchLanguages.of(
            settings.subtitles.languages, src?.audio.orEmpty().map { it.language }, src?.subtitles.orEmpty().map { it.language },
            Locale.getDefault().language, searchLanguage,
        ))
    }

    /** The search sheet's language list: search again in [language] (null: the preferred ones). Never changes Settings. */
    fun searchSubtitlesIn(language: String?) {
        searchLanguage = language
        openSubtitleSearch()
    }

    fun closeSubtitleSearch() = subSearch.close()

    /** Download [r], add it to this title's subtitles and switch to it. */
    fun downloadSubtitle(r: OnlineSubtitle) {
        val m = item?.item ?: return
        subSearch.download(m, r) { t ->
            source?.let { src -> if (src.subtitles.none { it.id == t.id }) source = src.copy(subtitles = src.subtitles + t) }
            _ui.update { it.copy(subtitleTracks = source?.subtitles.orEmpty(), subSearch = null) }
            selectSubtitle(t)
            val label = TrackPicker.subtitleLabel(t).first
            notice("Subtitles saved on ${session?.server?.name ?: "the server"} — $label")
        }
    }

    /** "Search online…" for [m]: the server of the version playing (null: none). */
    private fun subtitleSearchFor(m: MediaItem): SubtitleSearch? {
        val s = session
        val r = repo
        val src = source
        return if (s != null && r != null && src != null && item?.item?.key == m.key) r.subtitleSearch(s, m, src) else null
    }

    /**
     * Download [r] to the server: the refreshed stream list replaces this version's, the new
     * external track is returned (selecting it re-plans playback if it must be burned in).
     */
    private suspend fun fetchSubtitle(m: MediaItem, r: OnlineSubtitle): SubtitleTrack {
        val s = session ?: error("This server isn't signed in any more.")
        val rp = repo ?: error("This server isn't signed in any more.")
        val src = source ?: error("Nothing is playing.")
        val added = rp.downloadServerSubtitle(s, m, src, r)
        if (item?.item?.key == m.key && source?.id == src.id) {
            // keep the playing track's object in step with the refreshed list (indexes may have shifted)
            source = src.copy(subtitles = added.subtitles)
            subtitle = subtitle?.let { cur -> added.subtitles.firstOrNull { it.id == cur.id && it.language == cur.language && it.codec == cur.codec } ?: cur }
        }
        return added.track
    }

    private fun applyOrReload() {
        engine?.let { opener.applyOrReload(it, mediaPositionMs()) }
    }

    // ── ticker: skip markers, sleep timer, Up Next, progress reports ──────────────────

    private fun ensureTicker() {
        if (ticker?.isActive == true) return
        ticker = viewModelScope.launch {
            var last = System.currentTimeMillis()
            while (isActive) {
                delay(250)
                if (!AppShown.now) { AppShown.await(); last = System.currentTimeMillis() } // (no player there; the time away isn't watching time)
                val now = System.currentTimeMillis()
                val dt = now - last
                last = now
                val p = player ?: continue
                if (_ui.value.phase != PlayerPhase.PLAYING) continue
                timeline.tick(mediaPositionMs(), dt, p.isPlaying)
                if (p.isPlaying && progress.due()) progress.progress(reportState())
                if (p.isPlaying && resume.due()) recordResume()
            }
        }
    }

    fun setSleep(option: SleepOption) = timeline.setSleep(option, mediaPositionMs())

    /** OSD → Speed. */
    fun setSpeed(s: Float) = speed.set(s)

    /** OSD → Quality: [row] of the sheet, from where playback is (this player alone, also in a group). */
    fun setQuality(row: Int) {
        val q = _ui.value.quality ?: return
        if (row == q.selected) return
        val r = q.rows.getOrNull(row) ?: return
        cancelPrepared() // (queued as the old quality had it)
        engine?.let { opener.setQuality(it, mediaPositionMs(), r.pick) }
    }

    /** Keyboard < / >: one choice slower / faster. */
    fun stepSpeed(dir: Int) = speed.step(dir)

    /** The Speed control was pressed while dimmed: says why. True = it can't change now. */
    fun speedRefused(): Boolean = speed.refused()

    /** Phone: 2× while a finger is held on the picture. False = not with this audio / a trailer. */
    fun holdFast(on: Boolean): Boolean = speed.hold(on)

    private fun sleepExpire() {
        together.leave() // asleep: the others watch on
        player?.pause()
        recordResume()
        graph.resume.flush()
        _ui.update { it.copy(sleepExpired = true, upNext = null) }
    }

    private inner class TimelineHost : PlaybackTimeline.Host {
        override val player: Player? get() = this@PlayerViewModel.player
        override val together: Boolean get() = this@PlayerViewModel.together.active
        override fun durationMs() = this@PlayerViewModel.durationMs()
        override fun seekTo(targetMs: Long) = this@PlayerViewModel.seekTo(targetMs)
        override fun notice(text: String) = this@PlayerViewModel.notice(text)
        override fun playNext() = nextByItself()
        override fun prepareNext(n: MediaItem) = this@PlayerViewModel.prepareNext(n)
        override fun cancelPrepared() = this@PlayerViewModel.cancelPrepared()
        override fun sleepExpire() = this@PlayerViewModel.sleepExpire()
    }

    // ── resume memory, progress reports, transcode sessions ───────────────────────────

    private fun recordResume(ended: Boolean = false) =
        resume.record(item?.item, mediaPositionMs(), durationMs(), ended, failed = _ui.value.phase == PlayerPhase.ERROR)

    /** What the next progress report says (null while nothing is open); built now, so positions are current. */
    private fun reportState(): ReportState? = opener.report(
        progress.playSessionId, mediaPositionMs(), paused = player?.isPlaying != true,
        // waiting for data while meant to play (Plex shows "buffering"; Jellyfin ignores it)
        buffering = player?.let { it.playWhenReady && it.playbackState == Player.STATE_BUFFERING } == true,
    )

    // ── lifecycle ─────────────────────────────────────────────────────────────────────

    fun onPause() {
        // (in a group a pause is everyone's: a dialog over the player isn't one; leaving the app is
        // onStop, which leaves the group)
        if (!together.active) player?.pause()
    }

    /** App in background: remember where we are and free the decoders. */
    fun onStop() {
        // first and unconditionally (with or without an engine): the open in flight is
        // cancelled (the reconnect wait too), any later open is held back until onStart, and
        // the session keeps where playback was — or was going
        playback.stop(::mediaPositionMs)
        prebuffer.forget()
        timing.flush()
        // (a running server fallback is left to finish: cancelling it half-way would leave the
        // new server's session with the old server's title; its open is held back meanwhile)
        if (engine == null) return
        recordResume()
        graph.resume.flush()
        progress.stop(reportState()?.copy(paused = true))
        progress.clearStarted()
        opener.stopConversion()
        playback.releaseEngine()
    }

    /** Back in the foreground: rebuild at the saved position, paused (OSD shows). */
    fun onStart() {
        val at = playback.start() ?: return
        if (_ui.value.phase != PlayerPhase.PLAYING || source == null) return
        opener.launchOpen(at, playWhenReady = false)
    }

    fun notice(text: String) {
        noticeSeq++
        _ui.update { it.copy(notice = text, noticeId = noticeSeq) }
    }

    /**
     * This server's copy can't play: if the same title is on another server, switch to it at
     * the same position (with a clear notice); otherwise show the error.
     */
    private fun fail(failure: String) {
        val s = session
        // a signed-out server (it refuses our sign-in): the same words as Home / Details, whatever failed
        val message = if (s != null && graph.serverHealth.auth.isSignedOut(s.server)) SignedOutText.play(s.server.name) else failure
        // in a group: that server's copy or none (the others play it there)
        if (s == null || repo == null || trailer || together.active || startTogether || fallbackJob?.isActive == true) return showError(message)
        triedServers += Routes.serverKey(s.server)
        val pos = ServerFallback.startAt(mediaPositionMs(), resume.everPlayed, loadingPos)
        val wasPlaying = resume.everPlayed
        _ui.update { it.copy(buffering = true) }
        fallbackJob = viewModelScope.launch {
            val alt = runSuspendCatching { otherCopies.fallback(s, loadingId, item?.item, triedServers) }.getOrNull()
            val servers = graph.serverStore.read()
            val s2 = alt?.let { a -> servers.sessions.firstOrNull { it.server == a.server } }
            if (alt == null || s2 == null) return@launch showError(message)
            PlayerLog.i { "fallback ${s.server.kind} → ${s2.server.kind} at ${pos}ms (after: $message)" }
            // tear down the failed copy's stream, then open the other server's
            if (wasPlaying) recordResume()
            progress.stop(reportState())
            opener.stopConversion()
            prebuffer.forget()
            playback.cancelOpen()
            useServer(s2)
            notice(ServerFallback.message(s.server.kind, s2.server.kind))
            loadItem(alt.id, pos, if (pos > 0) ResumeMode.RESUME else loadingMode)
        }
    }

    /** Play from [s2] from here on (the previous stream is torn down already). */
    private suspend fun useServer(s2: ServerSession) {
        val canWrite = graph.serverStore.read().config(s2.server.kind)?.capabilities?.canWrite == true
        playback.releaseEngine()
        opener.switchedServer()
        session = s2
        client = StreamHttp.client(s2, graph.identity(), plexSessionId = { opener.plexStreamSession })
        progress.bind(ProgressReporter.sinkOf(repo!!.reporter(s2, enabled = settings.servers.reportProgress && canWrite)))
        progress.newSession()
    }

    private fun showError(message: String) {
        together.leave()
        PlayerLog.w { "fail: $message" }
        engine?.player?.stop()
        _ui.update { it.copy(phase = PlayerPhase.ERROR, error = message, buffering = false) }
    }

    override fun onCleared() {
        together.detach(port)
        timing.flush()
        progress.stop(reportState())
        progress.close() // (the queue still delivers that last report)
        if (engine != null) recordResume()
        graph.resume.flush()
        opener.stopConversion()
        ticker?.cancel()
        fallbackJob?.cancel()
        prebuffer.forget()
        playback.close() // (no open may finish; the engine is released)
        previews.close()
    }
}

/** The phone player's title, position and tracks, handed to a Cast device. */
data class CastHandOff(val item: MediaItem, val positionMs: Long, val audio: AudioTrack?, val subtitle: SubtitleTrack?)
