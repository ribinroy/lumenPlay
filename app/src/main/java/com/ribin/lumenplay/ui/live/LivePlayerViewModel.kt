package com.ribin.lumenplay.ui.live

import android.app.Application
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.livetv.LiveBar
import com.ribin.lumenplay.core.livetv.LiveBuffer
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveGuide
import com.ribin.lumenplay.core.livetv.LiveStream
import com.ribin.lumenplay.core.livetv.LiveTvException
import com.ribin.lumenplay.core.livetv.NowNext
import com.ribin.lumenplay.core.livetv.TunerState
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.player.SleepController
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.data.LiveTv
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
import com.ribin.lumenplay.ui.player.engine.PlayerEngine
import com.ribin.lumenplay.core.playback.StreamHttp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

enum class LivePhase { TUNING, PLAYING, ERROR }

data class LivePlayerUi(
    /** What the screen is about: while zapping, the channel being passed. */
    val channel: LiveChannel? = null,
    /** Its place in the channel list (−1 = unknown). */
    val row: Int = -1,
    val phase: LivePhase = LivePhase.TUNING,
    val error: String? = null,
    val firstFrame: Boolean = false,
    val buffering: Boolean = true,
    val stream: LiveStream? = null,
    val sleep: SleepOption = SleepOption.OFF,
    val sleepLeftMs: Long? = null,
    val sleepExpired: Boolean = false,
    val notice: String? = null,
    val noticeId: Int = 0,
) {
    val audio: AudioTrack? get() = stream?.let { s -> s.audio.firstOrNull { it.serverIndex == s.audioIndex } ?: s.audio.firstOrNull { it.isDefault } ?: s.audio.firstOrNull() }
    val subtitle: SubtitleTrack? get() = stream?.let { s -> s.subtitles.firstOrNull { it.serverIndex == s.subtitleIndex } }
}

/**
 * Watching a channel (TV and phone). Nothing here resumes, marks as watched or is remembered: a
 * channel is only tuned, watched and given back. The tuner belongs to [LiveTv]; this says what
 * it wants and plays what opens. Every way out ends in [release]: leaving, the background,
 * the sleep timer, an error, another channel.
 */
class LivePlayerViewModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    val live: LiveTv = graph.liveTv
    private val wantedKey = "${saved.get<String>(Routes.ARG_SERVER)}:${saved.get<String>(Routes.ARG_ID)}"

    private val _ui = MutableStateFlow(LivePlayerUi())
    val ui: StateFlow<LivePlayerUi> = _ui.asStateFlow()

    var settings: AppSettings = graph.settings.state.value
        private set
    var player by mutableStateOf<Player?>(null)
        private set
    private var engine: PlayerEngine? = null
    private var playing: LiveStream? = null

    private var zapJob: Job? = null
    private var signJob: Job? = null
    private var watchdog: Job? = null
    private var openJob: Job? = null
    /** The channel the tuner was last asked for. */
    private var tuned: LiveChannel? = null
    private var stopped = false
    private var retriedAt = 0L
    private var readyAt = 0L
    private val sleep = SleepController(SystemClock::elapsedRealtime)

    // demo mode plays nothing: a clock that runs
    private val demo = DemoMode.active
    private var demoFrom = 0L
    private var demoPausedAt: Long? = null
    private var demoBehindMs = 0L

    init {
        viewModelScope.launch {
            settings = graph.settings.read()
            live.refresh()
            val list = withTimeoutOrNull(CHANNELS_WAIT_MS) {
                combine(live.channels, live.failed) { c, failed -> if (failed && c == null) emptyList() else c }.first { it != null }
            }
            val c = list?.firstOrNull { it.key == wantedKey }
            if (c == null) _ui.update { it.copy(phase = LivePhase.ERROR, buffering = false, error = UNAVAILABLE) }
            else tune(c)
        }
        viewModelScope.launch { live.tuner.state.collect(::onTuner) }
        // Kids took over (its screens replace this one): the picture and the sound end with the tuner
        viewModelScope.launch { live.allowed.first { !it }; fail(UNAVAILABLE) }
        viewModelScope.launch { while (true) { delay(1000L); sleepTick() } }
    }

    // ── channels ──

    /** [step] channels on (+1 = the next number): shown at once, tuned when the pressing stops. */
    fun zap(step: Int) {
        val list = live.channels.value ?: return
        val at = _ui.value.channel?.let { c -> list.indexOfFirst { it.key == c.key } } ?: -1
        list.getOrNull(LiveGuide.zap(at, step, list.size))?.let { pass(it) }
    }

    /** Back to the channel watched before this one. */
    fun lastChannel() {
        val c = live.channels.value?.firstOrNull { it.key == live.previous } ?: return
        tune(c)
    }

    val hasLast: Boolean get() = live.previous != null && live.channels.value.orEmpty().any { it.key == live.previous }

    private fun show(c: LiveChannel) {
        val row = live.channels.value.orEmpty().indexOfFirst { it.key == c.key }
        _ui.update { it.copy(channel = c, row = row) }
        live.needAround(row, System.currentTimeMillis())
    }

    private fun pass(c: LiveChannel) {
        show(c)
        zapJob?.cancel()
        zapJob = viewModelScope.launch {
            delay(ZAP_MS)
            // once around, back on the channel that still plays
            if (c.key == tuned?.key && _ui.value.phase == LivePhase.PLAYING) return@launch
            tune(c)
        }
    }

    private fun tune(c: LiveChannel, notice: String? = null) {
        zapJob?.cancel()
        if (!live.allowed.value) return fail(UNAVAILABLE)
        show(c)
        if (stopped) return
        stopPlaying()
        live.watching(c.key)
        tuned = c
        _ui.update { it.copy(phase = LivePhase.TUNING, error = null, firstFrame = false, buffering = true, stream = null) }
        if (notice != null) notice(notice)
        if (demo) { demoFrom = SystemClock.elapsedRealtime() - DEMO_KEPT_MS; demoPausedAt = null; demoBehindMs = LiveBuffer.EDGE_MS; _ui.update { it.copy(phase = LivePhase.PLAYING, buffering = false) } }
        else live.tune(this, c)
    }

    /** The error card's "Try again". */
    fun retry() { _ui.value.channel?.let { retriedAt = 0L; tune(it) } }

    private fun onTuner(s: TunerState<LiveChannel, LiveStream>) {
        if (stopped || tuned == null) return
        when (s) {
            is TunerState.Open -> if (s.want.key == tuned?.key && s.stream !== playing) play(s.stream)
            is TunerState.Failed -> if (s.want.key == tuned?.key) fail(message(s.error))
            else -> Unit
        }
    }

    private fun message(e: Throwable): String =
        if (e is LiveTvException) e.message.orEmpty() else "The server didn't answer. Check that it is running and on this network."

    // ── playing ──

    private fun play(s: LiveStream) {
        val old = playing
        openJob?.cancel()
        releaseEngine()
        playing = s
        openJob = viewModelScope.launch {
            val client = StreamHttp.client(s.session, graph.identity())
            val caps = DeviceCapsProbe.get(getApplication())
            val e = PlayerEngine(getApplication(), client, emptyMap(), settings, PlayerEngine.passthroughFor(settings, caps.passthrough))
            engine = e
            e.player.addListener(listener)
            player = e.player
            _ui.update { it.copy(phase = LivePhase.PLAYING, stream = s, buffering = true) }
            // position 0 of the playlist is the moment of tuning in
            e.open(StreamSpec(s.url, PlayMethod.TRANSCODE, isHls = true, sessionId = s.playSessionId), 0L, true, null, null)
            // another track of the same channel: its old conversion is no longer read
            if (old != null && old.liveStreamId == s.liveStreamId) live.endEncoding(old)
        }
        signJob?.cancel()
        signJob = viewModelScope.launch { while (true) { delay(SIGN_MS); live.progress(s) } }
        watchdog?.cancel()
        watchdog = viewModelScope.launch {
            delay(NO_PICTURE_MS)
            if (readyAt == 0L) fail("The channel is open, but sends no picture.")
        }
        readyAt = 0L
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() { _ui.update { it.copy(firstFrame = true) } }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> { if (readyAt == 0L) readyAt = SystemClock.elapsedRealtime(); _ui.update { it.copy(buffering = false) } }
                Player.STATE_BUFFERING -> _ui.update { it.copy(buffering = true) }
                Player.STATE_ENDED -> lost("The channel stopped sending.")
                else -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) = lost("The stream broke off.")
    }

    /** The stream broke: tune in again by itself, once; if that doesn't hold either, say so. */
    private fun lost(why: String) {
        val c = tuned ?: return
        val now = SystemClock.elapsedRealtime()
        if (now - retriedAt < RETRY_AGAIN_MS) return fail(why)
        retriedAt = now
        tune(c, notice = "Tuning in again…")
    }

    private fun fail(message: String) {
        release()
        _ui.update { it.copy(phase = LivePhase.ERROR, error = message, buffering = false) }
    }

    private fun stopPlaying() {
        openJob?.cancel()
        signJob?.cancel()
        watchdog?.cancel()
        playing = null
        releaseEngine()
    }

    private fun releaseEngine() {
        engine?.let { it.player.removeListener(listener); it.release() }
        engine = null
        player = null
    }

    /** Stop and give the tuner back. */
    private fun release() {
        zapJob?.cancel()
        stopPlaying()
        tuned = null
        live.release(this)
    }

    // ── position: 0 = tuned in, end = the newest second the server has ──

    fun endMs(): Long {
        if (demo) return if (demoFrom == 0L) 0L else SystemClock.elapsedRealtime() - demoFrom
        val p = player ?: return 0L
        return p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: p.bufferedPosition.coerceAtLeast(0L)
    }

    fun positionMs(): Long {
        if (!demo) return player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        return (demoPausedAt ?: (endMs() - demoBehindMs)).coerceAtLeast(0L)
    }

    fun isLive(): Boolean = LiveBuffer.isLive(positionMs(), endMs())
    fun paused(): Boolean = if (demo) demoPausedAt != null else player?.playWhenReady == false

    /** What was on at the moment being watched, and what follows it. */
    fun onAir(row: Int, nowMs: Long): NowNext {
        val at = if (_ui.value.phase == LivePhase.PLAYING && _ui.value.channel?.key == tuned?.key) LiveBuffer.airedAt(positionMs(), endMs(), nowMs) else nowMs
        return LiveGuide.nowNext(live.guide.programs(row), at)
    }

    fun bar(now: NowNext, nowMs: Long): LiveBar = LiveBuffer.bar(now.now, positionMs(), endMs(), nowMs)

    fun togglePlay() {
        if (demo) {
            val at = demoPausedAt
            if (at == null) demoPausedAt = positionMs() else { demoBehindMs = endMs() - at; demoPausedAt = null }
            return
        }
        player?.let { if (it.playWhenReady) it.pause() else it.play() }
    }

    fun seekBy(deltaMs: Long) = seekTo(LiveBuffer.seek(positionMs(), deltaMs, endMs()))

    /** Uptime of the last seek: the bar glides there ([BarTarget]). */
    var seekedAt by mutableLongStateOf(0L)
        private set

    fun seekTo(ms: Long) {
        seekedAt = SystemClock.uptimeMillis()
        val to = LiveBuffer.clamp(ms, endMs())
        if (demo) { if (demoPausedAt != null) demoPausedAt = to else demoBehindMs = endMs() - to; return }
        player?.seekTo(to)
    }

    /** "Live": back to the newest picture, playing. */
    fun toLive() {
        seekedAt = SystemClock.uptimeMillis()
        if (demo) { demoPausedAt = null; demoBehindMs = LiveBuffer.EDGE_MS; return }
        seekTo(endMs())
        player?.play()
    }

    // ── tracks: the same tuner, a new playlist ──

    fun selectAudio(t: AudioTrack) { val s = playing ?: return; if (t.id != _ui.value.audio?.id) switch(s, t.serverIndex, s.subtitleIndex) }
    fun selectSubtitle(t: SubtitleTrack?) { val s = playing ?: return; if (t?.id != _ui.value.subtitle?.id) switch(s, s.audioIndex, t?.serverIndex) }

    private fun switch(s: LiveStream, audio: Int?, subtitle: Int?) {
        _ui.update { it.copy(buffering = true, firstFrame = false) }
        viewModelScope.launch {
            val next = live.switchTracks(s, audio, subtitle, UUID.randomUUID().toString().replace("-", ""))
            // (another channel meanwhile: that stream was closed with everything on it)
            if (playing === s) live.tuner.replace(next)
        }
    }

    // ── sleep timer ──

    fun setSleep(o: SleepOption) {
        val left = sleep.set(o, 0L, 0L)
        player?.volume = 1f
        _ui.update { it.copy(sleep = o, sleepLeftMs = left) }
    }

    private fun sleepTick() {
        val u = _ui.value
        when (val t = sleep.tick(u.sleep, u.sleepExpired, 0L, 0L, u.sleepLeftMs)) {
            null -> Unit
            is SleepController.Tick.Running -> { player?.volume = t.volume; if (t.publish) _ui.update { it.copy(sleepLeftMs = t.leftMs) } }
            is SleepController.Tick.Expired -> { release(); _ui.update { it.copy(sleepExpired = true, buffering = false) } }
        }
    }

    // ── lifecycle ──

    private var pausedBySystem = false

    fun onPause() { player?.let { if (it.playWhenReady) { it.pause(); pausedBySystem = true } } }
    fun onResume() { if (pausedBySystem) player?.play(); pausedBySystem = false }

    /** Out of sight: a tuner nobody watches is given back. */
    fun onStop() {
        stopped = true
        pausedBySystem = false
        release()
    }

    /** Back again: tune in anew, live. */
    fun onStart() {
        if (!stopped) return
        stopped = false
        val u = _ui.value
        if (u.phase != LivePhase.ERROR && !u.sleepExpired) u.channel?.let { tune(it) }
    }

    override fun onCleared() = release()

    fun notice(text: String) = _ui.update { it.copy(notice = text, noticeId = it.noticeId + 1) }

    private companion object {
        /** Zapping: a channel is tuned once the pressing stopped this long. */
        const val ZAP_MS = 600L
        const val SIGN_MS = 10_000L
        const val NO_PICTURE_MS = 45_000L
        const val RETRY_AGAIN_MS = 60_000L
        const val UNAVAILABLE = "This channel isn't available any more."
        const val CHANNELS_WAIT_MS = 25_000L
        const val DEMO_KEPT_MS = 8 * 60_000L
    }
}
