package com.ribin.lumenplay.ui.player

import android.app.Activity
import android.content.ContextWrapper
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.SeekRamp
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.SleepTimer
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

/**
 * The player screen: full-screen video (VideoHost, under the canvas) + the Compose OSD.
 *
 * D-pad (one deterministic key handler, no focus search):
 *  - OSD hidden: OK = play/pause (pulse glyph; pausing shows the OSD), or the visible Skip /
 *    Up Next action; ←/→ = seek (hold accelerates); ↑/↓ = show the OSD; Back = cancel Up Next,
 *    else exit.
 *  - OSD shown: scrubber (←/→ scrub, OK commit / play-pause), ↓ to chips + transport, ↑ to
 *    Skip / Up Next; Back = cancel the scrub, else hide the OSD.
 *  - Episodes: ↓ from the chips / transport opens the episode shelf ([EpisodeShelfTv]):
 *    ←/→ cards, OK play, ↑ / Back return to the controls; the OSD stays up meanwhile.
 *  - Track sheet: ↑/↓ rows, ←/→ Audio ↔ Subtitles, OK select, Back close.
 * Media keys: play/pause, ff/rew, next, stop.
 */
@Composable
fun PlayerScreen(vm: PlayerViewModel, onExit: () -> Unit, onHome: () -> Unit = onExit) {
    // exit exactly once (the end-of-playback effect and a Back press must not pop twice)
    val exitFlag = remember { booleanArrayOf(false) }
    val exitOnce: () -> Unit = { if (!exitFlag[0]) { exitFlag[0] = true; onExit() } }
    val ui by vm.ui.collectAsState()
    val host = LocalVideoHost.current
    val player = vm.player
    val ctx = LocalContext.current
    val sound = LocalNavSound.current
    val light = LocalLightweight.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current

    // ── Details theme music never plays over the video ───────────────────────────────
    DisposableEffect(Unit) {
        val theme = (ctx.applicationContext as LumenPlayApp).graph.themeMusic
        theme.stopForPlayback(block = true)
        onDispose { theme.unblock() }
    }

    // ── video layer: activate while this screen is up ────────────────────────────────
    DisposableEffect(host) {
        host?.active = true
        onDispose { host?.player = null; host?.active = false }
    }
    LaunchedEffect(host, player) { host?.player = player }
    LaunchedEffect(host, vm.settings.subtitles) { host?.subtitles = vm.settings.subtitles }

    // ── Settings → Playback → Match resolution: ask for the display mode closest to the
    // video (same refresh rate; frame-rate matching is Media3's job). Window-scoped: the
    // previous mode comes back when the player closes. A no-op on single-mode displays.
    if (vm.settings.playback.resolutionMatch) {
        DisposableEffect(player) {
            val p = player ?: return@DisposableEffect onDispose { }
            val window = generateSequence(ctx) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>().firstOrNull()?.window
            val original = window?.attributes?.preferredDisplayModeId ?: 0
            val l = object : Player.Listener {
                override fun onVideoSizeChanged(size: VideoSize) {
                    val w = window ?: return
                    val display = view.display ?: return
                    if (size.height <= 0) return
                    val cur = display.mode
                    val best = display.supportedModes
                        .filter { abs(it.refreshRate - cur.refreshRate) < 0.5f && it.physicalHeight >= size.height }
                        .minByOrNull { it.physicalHeight } ?: return
                    if (best.modeId != w.attributes.preferredDisplayModeId) {
                        w.attributes = w.attributes.apply { preferredDisplayModeId = best.modeId }
                    }
                }
            }
            p.addListener(l)
            onDispose {
                p.removeListener(l)
                window?.let { it.attributes = it.attributes.apply { preferredDisplayModeId = original } }
            }
        }
    }

    // ── lifecycle: pause on background, release on stop, restore on start ────────────
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> vm.onPause()
                Lifecycle.Event.ON_STOP -> vm.onStop()
                Lifecycle.Event.ON_START -> vm.onStart()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    // ── playback polling (cheap: 4 Hz while the OSD shows, 1 Hz otherwise) ────────────
    // (state objects, not delegates: only the OSD pieces that draw them read them — reading
    // them here would recompose the whole screen at the poll rate)
    val position = remember { mutableLongStateOf(0L) }
    val buffered = remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var playWhenReady by remember { mutableStateOf(true) }
    val osd = remember { OsdState() }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlayWhenReadyChanged(pwr: Boolean, reason: Int) { playWhenReady = pwr }
        }
        p.addListener(l)
        playing = p.isPlaying
        playWhenReady = p.playWhenReady
        try {
            while (true) {
                val pos = vm.mediaPositionMs()
                position.longValue = pos
                buffered.longValue = vm.bufferedPositionMs()
                osd.settleMs?.let { t ->
                    // arrived (or a restarted stream took too long): follow playback again
                    if (abs(pos - t) < 1_500L || SystemClock.uptimeMillis() - osd.settleSince > 8_000L) osd.settleMs = null
                }
                delay(if (osd.visible) 250 else 1000)
            }
        } finally {
            p.removeListener(l)
        }
    }

    // keep the screen on while playing
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }

    // ── clock ─────────────────────────────────────────────────────────────────────────
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { val t = System.currentTimeMillis(); now.longValue = t; delay(1000L - t % 1000L) } }
    val timeFmt = remember { DateFormat.getTimeFormat(ctx) }

    // ── OSD auto-hide: 4 s idle while playing (paused, panels and scrubs keep it up) ─────
    // (scrubbing is read as a derived flag: the motor moves scrubMs every frame and must not
    // recompose the whole screen — only the scrubber / times / preview read the live value)
    val scrubbing by remember { derivedStateOf { osd.scrubMs != null } }
    LaunchedEffect(osd.visible, osd.touchedAt, playing, osd.panel, osd.sleepRow, osd.searchRow, osd.shelf, scrubbing, ui.phase) {
        if (!osd.visible || !playing || osd.panel != null || osd.sleepRow != null || osd.searchRow != null || osd.shelf != null || scrubbing || ui.phase != PlayerPhase.PLAYING) return@LaunchedEffect
        delay(4000)
        osd.visible = false
    }
    // first frame: show the OSD briefly with the title (then auto-hide)
    LaunchedEffect(ui.firstFrame) { if (ui.firstFrame) osd.show(Slot.PLAY) }
    // leaving the end / error → back
    LaunchedEffect(ui.phase) { if (ui.phase == PlayerPhase.ENDED) exitOnce() }
    // sleep timer ran out (audio already faded, paused): back to Home so the device can idle
    LaunchedEffect(ui.sleepExpired) {
        if (!ui.sleepExpired) return@LaunchedEffect
        osd.visible = false
        delay(400)
        if (!exitFlag[0]) { exitFlag[0] = true; onHome() }
    }
    // the subtitle search sheet closed itself (subtitle added, next episode): drop its focus
    LaunchedEffect(ui.subSearch == null) {
        if (ui.subSearch == null && osd.searchRow != null) { osd.searchRow = null; osd.touch() }
    }
    // another title (the episode ran out into the next one): the shelf closes
    LaunchedEffect(ui.item?.key) { osd.shelf = null }
    // a skip button / up-next card that disappears can't keep focus
    LaunchedEffect(ui.skip, ui.upNext != null) {
        if (osd.slot == Slot.SKIP && ui.skip == null) osd.slot = Slot.SCRUB
        if (osd.slot == Slot.UPNEXT && ui.upNext == null) osd.slot = Slot.SCRUB
    }

    val shownA = remember { Animatable(1f) }
    val riseA = remember { Animatable(0f) }
    LaunchedEffect(osd.visible) {
        if (osd.visible) {
            launch { shownA.animateTo(1f, tween(if (light) 120 else 180, easing = Motion.EaseOut)) }
            if (!light && shownA.value < 0.5f) { riseA.snapTo(12f); riseA.animateTo(0f, tween(Motion.T_DIM, easing = Motion.EaseOut)) }
        } else {
            shownA.animateTo(0f, tween(if (light) 160 else 300, easing = Motion.EaseIn))
        }
    }
    // the fade values are read only inside the OSD's graphicsLayer blocks (draw phase); the
    // screen reads just whether the OSD is drawn at all, which flips twice per fade
    val shownOf = remember { { shownA.value } }
    // the episode shelf: the panel rises by its height while it is open
    val shelfA = remember { Animatable(0f) }
    LaunchedEffect(osd.shelf != null) { shelfA.animateTo(if (osd.shelf != null) 1f else 0f, Motion.springRow()) }
    val shelfOf = remember { { shelfA.value } }
    val riseOf = remember { { riseA.value - shelfA.value * ShelfDims.LIFT } }
    val osdDrawn by remember { derivedStateOf { shownA.value > 0.001f } }
    val shelfDrawn by remember { derivedStateOf { shelfA.value > 0.001f } }

    val audioList = rememberLazyListState()
    val subList = rememberLazyListState()
    val searchList = rememberLazyListState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    // one handler for the screen's life: it reads the latest ui / play state through these
    // (re-creating it — and its lambdas — on every recomposition was pure garbage)
    val uiNow = rememberUpdatedState(ui)
    val playWhenReadyNow = rememberUpdatedState(playWhenReady)
    val exitNow = rememberUpdatedState(exitOnce)
    val keys = remember(vm, osd, sound, scope) {
        KeyHandler(vm, { uiNow.value }, osd, { playWhenReadyNow.value }, sound::play, { exitNow.value() }, scope, audioList, subList, searchList)
    }
    BackHandler { keys.back() }

    // sheet rows: rebuilt only when the tracks change, not on every recomposition
    val audioRows = remember(ui.audioTracks) { ui.audioTracks.map { TrackPicker.audioLabel(it) } }
    val subtitleRows = remember(ui.subtitleTracks) { listOf("Off" to null) + ui.subtitleTracks.map { TrackPicker.subtitleLabel(it) } }
    val episode = ui.item?.type == MediaType.EPISODE
    val sleepRows = remember(episode) { SLEEP_OPTIONS.map { it.label(episode) } }

    Box(
        Modifier.fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { keys.handle(it.nativeKeyEvent) }
            .focusable(),
    ) {
        Cover(ui.item, show = !ui.firstFrame || ui.phase == PlayerPhase.ERROR)
        Spinner(ui.buffering && (ui.phase == PlayerPhase.LOADING || ui.phase == PlayerPhase.PLAYING) && !scrubbing)
        PulseGlyph(osd.pulse, playWhenReady)

        // remembered per change of what the OSD shows as plain values; the moving values
        // (clock, position, buffer, scrub) are lambdas read only by the pieces that draw them
        val playback = vm.settings.playback
        val frame = remember(
            ui.item?.server?.kind, ui.title, ui.subtitle, ui.chapters, ui.audio, ui.subtitleTrack, ui.tech, ui.stats,
            ui.sleep, ui.sleepLeftMs, osd.scrubLive, playWhenReady, playback.seekBackSec, playback.seekForwardSec, timeFmt,
        ) {
            OsdFrame(
                kind = ui.item?.server?.kind,
                title = ui.title,
                subtitle = ui.subtitle,
                clock = { timeFmt.format(Date(now.longValue)) },
                endsAt = {
                    val dur = vm.durationMs()
                    val remaining = (dur - (osd.settleMs ?: position.longValue)).coerceAtLeast(0L)
                    if (dur > 0) timeFmt.format(Date(now.longValue + remaining)) else null
                },
                positionMs = { osd.settleMs ?: position.longValue },
                bufferedMs = { buffered.longValue },
                durationMs = vm::durationMs,
                scrubMs = { osd.scrubMs },
                scrubLabelMs = { osd.scrubLabelMs },
                scrubLive = osd.scrubLive,
                previewMs = { osd.scrubLabelMs ?: osd.previewMs },
                previewExactMs = { osd.scrubMs ?: osd.previewMs },
                chapters = ui.chapters,
                playing = playWhenReady,
                audioLabel = ui.audio?.let { TrackPicker.audioLabel(it) },
                // the chip keeps only meaningful tags (Forced / SDH); format / "Downloaded" stay in the sheet
                subtitleLabel = ui.subtitleTrack?.let { TrackPicker.subtitleLabel(it) }?.let { (l, t) -> l to t?.takeIf { it == "Forced" || it.startsWith("SDH") }?.removeSuffix(" · Downloaded") } ?: ("Off" to null),
                tech = ui.tech,
                stats = ui.stats,
                seekBackSec = playback.seekBackSec,
                seekFwdSec = playback.seekForwardSec,
                sleepLabel = SleepTimer.chipLabel(ui.sleep, ui.sleepLeftMs),
                sleepOn = ui.sleep != SleepOption.OFF,
            )
        }
        val osdOn = ui.phase == PlayerPhase.PLAYING || ui.phase == PlayerPhase.LOADING
        // bottom subtitles rise above the control panel while it shows
        val lift = if (osdOn && osd.visible) SUBTITLE_LIFT + (if (osd.shelf != null) ShelfDims.LIFT / 540f else 0f) else 0f
        LaunchedEffect(host, lift) { host?.subtitleLift = lift }
        val sheetOpen = osd.panel != null || osd.sleepRow != null || osd.searchRow != null || osd.shelf != null
        if (osdOn && osdDrawn) Osd(frame, shownOf, riseOf, osd.slot.takeIf { osd.visible && !sheetOpen }, osd.pressed.takeIf { !sheetOpen }, vm.thumbnails)
        val shelf by vm.shelf.collectAsState()
        shelf?.let { sh ->
            if (osdOn && osdDrawn) EpisodesHint(shownOf, riseOf, shelfOf)
            if (osdOn && osdDrawn && shelfDrawn) EpisodeShelfTv(sh, osd.shelf != null, osd.shelf ?: 0, vm::mediaPositionMs, shownOf, shelfOf)
        }

        val skipShown = ui.phase == PlayerPhase.PLAYING && ui.skip != null && (ui.skipInWindow || osd.visible) && osd.shelf == null
        SkipButton(
            label = if (skipShown) ui.skip?.kind?.skipLabel else null,
            armed = skipShown && ((!osd.visible && ui.upNext == null) || (osd.visible && osd.slot == Slot.SKIP)),
            osdVisible = osd.visible,
        )
        UpNextCard(
            next = ui.upNext.takeIf { ui.phase == PlayerPhase.PLAYING && osd.shelf == null },
            focused = (!osd.visible && !skipShown) || (osd.visible && osd.slot == Slot.UPNEXT),
        )
        NoticeToast(ui.notice, ui.noticeId)
        ReconnectingPill(ui.reconnecting && ui.phase == PlayerPhase.PLAYING)

        TrackPanel(
            open = osd.panel != null,
            audioRows = audioRows,
            subtitleRows = subtitleRows,
            selectedAudio = ui.audioTracks.indexOfFirst { it.id == ui.audio?.id },
            selectedSubtitle = ui.subtitleTrack?.let { s -> 1 + ui.subtitleTracks.indexOfFirst { it.id == s.id } } ?: 0,
            column = osd.panel ?: 0,
            row = osd.panelRow,
            pressed = osd.pressed != null && osd.panel != null,
            audioList = audioList,
            subtitleList = subList,
        )
        SubtitleSearchPanel(
            state = ui.subSearch.takeIf { osd.searchRow != null },
            row = osd.searchRow ?: 0,
            pressed = osd.pressed != null && osd.searchRow != null,
            list = searchList,
        )
        SleepPanel(
            open = osd.sleepRow != null,
            rows = sleepRows,
            selected = SLEEP_OPTIONS.indexOf(ui.sleep),
            row = osd.sleepRow ?: 0,
            pressed = osd.pressed != null && osd.sleepRow != null,
        )
        ResumePrompt(ui.title, ui.resumeAskMs.takeIf { ui.phase == PlayerPhase.ASK_RESUME }, osd.promptRow, osd.pressed != null)
        ErrorCard(ui.error.takeIf { ui.phase == PlayerPhase.ERROR }, osd.pressed != null)
    }
}

private val SLEEP_OPTIONS = SleepOption.entries

/** UI-only OSD state (focus slot, scrub target, panel). */
class OsdState {
    var visible by mutableStateOf(true)
    var slot by mutableStateOf(Slot.PLAY)
    var touchedAt by mutableLongStateOf(0L)
    /** Pending seek target while scrubbing (null = following playback). */
    private val scrub = mutableStateOf<Long?>(null)
    var scrubMs: Long?
        get() = scrub.value
        set(v) { scrub.value = v; scrubLabelMs = v }
    /** What the time labels / preview picture show: = [scrubMs], but at most every 50 ms while gliding. */
    var scrubLabelMs by mutableStateOf<Long?>(null)

    /** Motor: the knob position every frame; the labels only when [label]. */
    fun glide(v: Long, label: Boolean) {
        scrub.value = v
        if (label) scrubLabelMs = v
    }
    /**
     * The committed seek target until the player reports being there: the bar, times and
     * knob show it (not the last polled position), so a release never jumps back and
     * re-animates forward. Cleared by the position poll (or a timeout).
     */
    var settleMs by mutableStateOf<Long?>(null)
    var settleSince = 0L
    /** The committed seek target, held ~1.2 s so the preview stays up after the seek. */
    var previewMs by mutableStateOf<Long?>(null)
    var panel by mutableStateOf<Int?>(null)
    /** Sleep sheet focused row (null = closed). */
    var sleepRow by mutableStateOf<Int?>(null)
    /** Subtitle search sheet focused row (null = closed). */
    var searchRow by mutableStateOf<Int?>(null)
    /** Episode shelf focused card (null = closed; 0 = the playing episode). */
    var shelf by mutableStateOf<Int?>(null)
    var panelRow by mutableIntStateOf(0)
    var promptRow by mutableIntStateOf(0)
    var pulse by mutableIntStateOf(0)
    var pressed by mutableStateOf<Slot?>(null)

    var holdStartedAt = 0L
    var lastStepAt = 0L
    /** Last seek-key release and its key: HDMI-CEC remotes send a hold as press/release pairs. */
    var lastSeekUpAt = 0L
    var lastSeekKey = 0
    var commitJob: Job? = null
    var previewJob: Job? = null
    /** Held seek key: the per-frame scrub motor, its direction and how the hold arrives. */
    var motorJob: Job? = null
    /** True while the motor glides (the bar and preview follow it directly, no spring). */
    var scrubLive by mutableStateOf(false)
    var lastSeekDownAt = 0L
    /** The hold sends real key repeats (IR / BT remote) — release stops it at once. */
    var repeatHold = false

    fun clearPreview() {
        previewJob?.cancel()
        previewMs = null
    }

    fun show(slot: Slot? = null) {
        if (slot != null && !visible) this.slot = slot
        visible = true
        touch()
    }

    fun touch() { touchedAt = SystemClock.uptimeMillis() }
}

/** Screen fraction bottom subtitles clear while the OSD panel shows (panel top + a gap). */
private const val SUBTITLE_LIFT = (540f - PANEL_TOP + 14f) / 540f

/** A press of the same seek key within this long after its release continues the hold. */
private const val HOLD_GAP_MS = 700L

/** After a real (key-repeat) hold is released, the video seeks this soon. */
private const val RELEASE_COMMIT_MS = 120L

/** While gliding, time labels and the preview picture refresh at most this often (the knob every frame). */
private const val LABEL_EVERY_MS = 50L

/** HDMI-CEC holds arrive as press/release pairs: keep gliding this long after each release. */
private const val CEC_COAST_MS = 280L

/** The single key handler (see [PlayerScreen] for the map). Returns true when consumed. */
private class KeyHandler(
    private val vm: PlayerViewModel,
    private val uiNow: () -> PlayerUi,
    private val osd: OsdState,
    private val playWhenReadyNow: () -> Boolean,
    private val chime: () -> Unit,
    private val exit: () -> Unit,
    private val scope: CoroutineScope,
    private val audioList: LazyListState,
    private val subList: LazyListState,
    private val searchList: LazyListState,
) {
    // (read at each key: the handler outlives recompositions)
    private val ui get() = uiNow()
    private val playWhenReady get() = playWhenReadyNow()

    private val skipVisible get() = ui.phase == PlayerPhase.PLAYING && ui.skip != null && (ui.skipInWindow || osd.visible)
    private val upNextVisible get() = ui.phase == PlayerPhase.PLAYING && ui.upNext != null

    fun handle(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (e.action == KeyEvent.ACTION_UP) back()
            return true
        }
        if (isSelectKey(code)) {
            when (e.action) {
                KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0) osd.pressed = pressedTarget()
                KeyEvent.ACTION_UP -> { osd.pressed = null; select() }
            }
            return true
        }
        if (e.action == KeyEvent.ACTION_UP) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                osd.lastSeekUpAt = SystemClock.uptimeMillis()
                // a real hold ends with this release: stop gliding and land quickly
                scheduleCommit(if (osd.repeatHold) RELEASE_COMMIT_MS else HOLD_GAP_MS)
            }
            return code in NavInput.NAV_KEYS
        }
        if (e.action != KeyEvent.ACTION_DOWN) return false
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { toggle(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (!playWhenReady) toggle(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (playWhenReady) toggle(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { osd.show(Slot.SCRUB); osd.slot = Slot.SCRUB; step(+1, e); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { osd.show(Slot.SCRUB); osd.slot = Slot.SCRUB; step(-1, e); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { vm.playNext(); return true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { exit(); return true }
        }
        if (code !in NavInput.NAV_KEYS) return false
        when (ui.phase) {
            PlayerPhase.ASK_RESUME -> {
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    val n = if (code == KeyEvent.KEYCODE_DPAD_UP) 0 else 1
                    if (n != osd.promptRow) { osd.promptRow = n; chime() }
                }
                return true
            }
            PlayerPhase.ERROR, PlayerPhase.ENDED -> return true
            else -> Unit
        }
        osd.searchRow?.let { r -> searchKey(code, r); return true }
        osd.panel?.let { col -> panelKey(code, col); return true }
        osd.sleepRow?.let { r ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (r > 0) { osd.sleepRow = r - 1; chime() }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (r < SLEEP_OPTIONS.lastIndex) { osd.sleepRow = r + 1; chime() }
            }
            return true
        }
        osd.shelf?.let { i -> shelfKey(code, i); return true }
        if (!osd.visible) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    osd.show(Slot.SCRUB); osd.slot = Slot.SCRUB
                    step(if (code == KeyEvent.KEYCODE_DPAD_RIGHT) +1 else -1, e)
                }
                else -> osd.show(Slot.PLAY)
            }
            return true
        }
        osd.touch()
        when (osd.slot) {
            Slot.SCRUB -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> step(-1, e)
                KeyEvent.KEYCODE_DPAD_RIGHT -> step(+1, e)
                KeyEvent.KEYCODE_DPAD_DOWN -> move(Slot.PLAY)
                KeyEvent.KEYCODE_DPAD_UP -> when {
                    skipVisible -> move(Slot.SKIP)
                    upNextVisible -> move(Slot.UPNEXT)
                    else -> hide()
                }
            }
            Slot.SKIP -> when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> move(Slot.SCRUB)
                KeyEvent.KEYCODE_DPAD_UP -> if (upNextVisible) move(Slot.UPNEXT) else hide()
            }
            Slot.UPNEXT -> when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> move(if (skipVisible) Slot.SKIP else Slot.SCRUB)
                KeyEvent.KEYCODE_DPAD_UP -> hide()
            }
            else -> {
                val row = listOfNotNull(Slot.AUDIO.takeIf { ui.audioTracks.isNotEmpty() }, Slot.SUBS, Slot.SLEEP, Slot.BACK, Slot.PLAY, Slot.FWD)
                val i = row.indexOf(osd.slot).coerceAtLeast(0)
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (i > 0) move(row[i - 1])
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (i < row.lastIndex) move(row[i + 1])
                    KeyEvent.KEYCODE_DPAD_UP -> move(Slot.SCRUB)
                    KeyEvent.KEYCODE_DPAD_DOWN -> openShelf()
                }
            }
        }
        return true
    }

    // ── episode shelf (episodes only: a movie's Down does nothing, as before) ────────────

    private fun openShelf() {
        if (vm.shelf.value == null) return
        vm.loadShelf()
        osd.shelf = 0
        osd.touch()
        chime()
    }

    private fun closeShelf() {
        osd.shelf = null
        osd.touch()
    }

    private fun shelfKey(code: Int, i: Int) {
        osd.touch()
        when (val to = ShelfKeys.move(code, i, vm.shelf.value?.cards?.size ?: 1)) {
            null -> Unit
            ShelfKeys.CLOSE -> { closeShelf(); chime() }
            else -> { osd.shelf = to; chime() }
        }
    }

    /**
     * YouTube-style: Up with nothing further up hides the OSD (normal fade-out). A pending
     * scrub still commits; playback is untouched.
     */
    private fun hide() {
        osd.clearPreview()
        osd.visible = false
    }

    private fun move(to: Slot) {
        if (to == osd.slot) return
        osd.slot = to
        chime()
    }

    private fun pressedTarget(): Slot? = when {
        ui.phase != PlayerPhase.PLAYING -> Slot.PLAY
        osd.panel != null || osd.sleepRow != null || osd.searchRow != null -> Slot.PLAY
        osd.visible -> osd.slot
        else -> null
    }

    /**
     * Seek keys. A tap moves the scrub target by the user's step (the bar glides there). A hold
     * — real key repeats, or (TV remotes over HDMI-CEC) a fresh press of the same key within
     * HOLD_GAP_MS of its release, as those remotes send a held key as press/release pairs —
     * runs a per-frame motor whose speed ramps up exponentially ([SeekRamp.speed]), so the bar,
     * times and preview move continuously instead of jumping. The video seeks on release.
     */
    private fun step(dir: Int, e: KeyEvent) {
        val now = SystemClock.uptimeMillis()
        val holding = e.repeatCount > 0 || (e.keyCode == osd.lastSeekKey && now - osd.lastSeekUpAt < HOLD_GAP_MS)
        if (holding && osd.lastSeekKey != e.keyCode) osd.holdStartedAt = now
        osd.lastSeekKey = e.keyCode
        osd.lastSeekDownAt = now
        osd.commitJob?.cancel() // still scrubbing: the commit waits for the real release
        osd.clearPreview()
        osd.touch()
        if (!holding) {
            osd.holdStartedAt = now
            osd.repeatHold = false
            stopMotor()
            val base = baseStep(dir)
            val dur = vm.durationMs()
            val from = osd.scrubMs ?: osd.settleMs ?: vm.mediaPositionMs()
            osd.scrubMs = clampScrub(from + dir * base, dur)
            return
        }
        if (e.repeatCount > 0) osd.repeatHold = true
        if (osd.motorJob?.isActive != true) startMotor(dir)
    }

    private fun baseStep(dir: Int) = 1000L * (if (dir > 0) vm.settings.playback.seekForwardSec else vm.settings.playback.seekBackSec)

    private fun clampScrub(t: Long, dur: Long) = if (dur > 0) t.coerceIn(0L, (dur - 1_000L).coerceAtLeast(0L)) else t.coerceAtLeast(0L)

    private fun startMotor(dir: Int) {
        osd.scrubLive = true
        osd.motorJob = scope.launch {
            val base = baseStep(dir)
            var pos = (osd.scrubMs ?: osd.settleMs ?: vm.mediaPositionMs()).toDouble()
            var last = withFrameNanos { it }
            var labelAt = 0L
            while (true) {
                val frame = withFrameNanos { it }
                val dt = ((frame - last) / 1_000_000.0).coerceIn(0.0, 50.0) // a dropped frame never leaps
                last = frame
                val now = SystemClock.uptimeMillis()
                val released = osd.lastSeekUpAt > osd.lastSeekDownAt
                // real hold: stop on release; HDMI-CEC pairs: coast through the gap between them
                if (released && (osd.repeatHold || now - osd.lastSeekUpAt > CEC_COAST_MS)) break
                val dur = vm.durationMs()
                val v = SeekRamp.speed(base, now - osd.holdStartedAt, dur)
                pos += dir * v * dt
                val clamped = clampScrub(pos.toLong(), dur)
                pos = clamped.toDouble()
                // (no touch(): auto-hide already waits while scrubbing)
                val label = now - labelAt >= LABEL_EVERY_MS
                if (label) labelAt = now
                osd.glide(clamped, label)
            }
            osd.scrubMs?.let { osd.scrubMs = it } // labels land exactly where it stopped
            osd.scrubLive = false
        }
    }

    private fun stopMotor() {
        osd.motorJob?.cancel()
        osd.motorJob = null
        osd.scrubLive = false
    }

    /**
     * The video seeks only once scrubbing has stopped: HOLD_GAP_MS after the last release
     * (longer than the widest gap an HDMI-CEC remote leaves between the press/release pairs of
     * a held key, so a hold never commits half-way).
     */
    private fun scheduleCommit(delayMs: Long = HOLD_GAP_MS) {
        if (osd.scrubMs == null) return
        osd.commitJob?.cancel()
        osd.commitJob = scope.launch {
            delay(delayMs)
            osd.motorJob?.join() // an HDMI-CEC hold may still be coasting: land where it stops
            osd.scrubMs?.let { commit(it) }
        }
    }

    private fun commit(target: Long) {
        stopMotor()
        osd.commitJob?.cancel()
        osd.settleMs = target
        osd.settleSince = SystemClock.uptimeMillis()
        vm.seekTo(target)
        // keep the preview up a moment after the seek commits
        osd.clearPreview()
        osd.previewMs = target
        osd.previewJob = scope.launch {
            delay(1200)
            osd.previewMs = null
        }
        osd.scrubMs = null
        osd.touch()
    }

    private fun toggle() {
        val pausing = playWhenReady
        vm.togglePlay()
        if (!osd.visible) osd.pulse++
        if (pausing) osd.show(Slot.PLAY) else osd.touch()
    }

    private fun select() {
        when (ui.phase) {
            PlayerPhase.ASK_RESUME -> { vm.answerResume(osd.promptRow == 0); return }
            PlayerPhase.ERROR, PlayerPhase.ENDED -> { exit(); return }
            PlayerPhase.LOADING -> return
            PlayerPhase.PLAYING -> Unit
        }
        osd.searchRow?.let { r -> searchSelect(r); return }
        osd.panel?.let { col -> panelSelect(col); return }
        osd.sleepRow?.let { r ->
            vm.setSleep(SLEEP_OPTIONS[r])
            scope.launch { delay(320); osd.sleepRow = null; osd.touch() }
            return
        }
        osd.shelf?.let { i ->
            val e = ShelfKeys.choose(vm.shelf.value, i)
            closeShelf()
            if (e != null) vm.playEpisode(e)
            return
        }
        if (!osd.visible) {
            when {
                skipVisible && ui.upNext == null -> vm.skipMarker()
                upNextVisible -> vm.playNext()
                skipVisible -> vm.skipMarker()
                else -> toggle()
            }
            return
        }
        osd.touch()
        when (osd.slot) {
            Slot.SCRUB -> { val t = osd.scrubMs; if (t != null) commit(t) else toggle() }
            Slot.SKIP -> { vm.skipMarker(); osd.slot = Slot.SCRUB }
            Slot.UPNEXT -> vm.playNext()
            Slot.AUDIO -> openPanel(0)
            Slot.SUBS -> openPanel(1)
            Slot.SLEEP -> { osd.sleepRow = SLEEP_OPTIONS.indexOf(ui.sleep).coerceAtLeast(0); chime() }
            Slot.PLAY -> toggle()
            Slot.BACK, Slot.FWD -> {
                val sec = if (osd.slot == Slot.FWD) vm.settings.playback.seekForwardSec else -vm.settings.playback.seekBackSec
                val dur = vm.durationMs()
                val to = ((osd.scrubMs ?: osd.settleMs ?: vm.mediaPositionMs()) + sec * 1000L).let { if (dur > 0) it.coerceIn(0L, dur - 1_000L) else it.coerceAtLeast(0L) }
                osd.scrubMs = to
                scheduleCommit()
            }
        }
    }

    fun back() {
        when {
            ui.phase == PlayerPhase.ASK_RESUME || ui.phase == PlayerPhase.ERROR || ui.phase == PlayerPhase.ENDED -> exit()
            osd.searchRow != null -> closeSearch()
            osd.panel != null -> { osd.panel = null; osd.touch() }
            osd.sleepRow != null -> { osd.sleepRow = null; osd.touch() }
            osd.shelf != null -> closeShelf()
            osd.scrubMs != null -> { stopMotor(); osd.commitJob?.cancel(); osd.scrubMs = null; osd.clearPreview(); osd.touch() }
            osd.visible && ui.phase == PlayerPhase.PLAYING -> { osd.clearPreview(); osd.visible = false }
            ui.upNext != null -> vm.dismissUpNext()
            else -> exit()
        }
    }

    // ── track sheet ───────────────────────────────────────────────────────────────────

    /** Subtitles: "Off", the tracks, then "Search online…". */
    private fun rows(col: Int) = if (col == 0) ui.audioTracks.size else ui.subtitleTracks.size + 2

    private val searchOnlineRow get() = ui.subtitleTracks.size + 1

    private fun selectedRow(col: Int) =
        if (col == 0) ui.audioTracks.indexOfFirst { it.id == ui.audio?.id }.coerceAtLeast(0)
        else ui.subtitleTrack?.let { s -> 1 + ui.subtitleTracks.indexOfFirst { it.id == s.id } }?.coerceAtLeast(0) ?: 0

    private fun openPanel(col: Int) {
        val c = if (col == 0 && ui.audioTracks.isEmpty()) 1 else col
        osd.panel = c
        osd.panelRow = selectedRow(c)
        scroll(c, osd.panelRow, animate = false)
        chime()
    }

    private fun panelKey(code: Int, col: Int) {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (osd.panelRow > 0) { osd.panelRow--; chime(); scroll(col, osd.panelRow) }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (osd.panelRow < rows(col) - 1) { osd.panelRow++; chime(); scroll(col, osd.panelRow) }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val other = if (code == KeyEvent.KEYCODE_DPAD_LEFT) 0 else 1
                if (other != col && rows(other) > 0) {
                    osd.panel = other
                    osd.panelRow = selectedRow(other)
                    scroll(other, osd.panelRow, animate = false)
                    chime()
                }
            }
        }
    }

    private fun panelSelect(col: Int) {
        if (col == 0) ui.audioTracks.getOrNull(osd.panelRow)?.let(vm::selectAudio)
        else if (osd.panelRow == searchOnlineRow) {
            vm.openSubtitleSearch()
            osd.panel = null
            osd.searchRow = 0
            scope.launch { searchList.scrollToItem(0) }
            chime()
            return
        } else {
            val t: SubtitleTrack? = if (osd.panelRow == 0) null else ui.subtitleTracks.getOrNull(osd.panelRow - 1)
            vm.selectSubtitle(t)
        }
        // let the check mark animate, then close
        scope.launch { delay(320); osd.panel = null; osd.touch() }
    }

    // ── subtitle search sheet ─────────────────────────────────────────────────────────

    private fun searchKey(code: Int, r: Int) {
        val n = ui.subSearch?.results?.size ?: 0
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (r > 0) { osd.searchRow = r - 1; chime(); scrollSearch(r - 1) }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (r < n - 1) { osd.searchRow = r + 1; chime(); scrollSearch(r + 1) }
        }
    }

    private fun searchSelect(r: Int) {
        val s = ui.subSearch ?: return
        when {
            s.loading -> Unit
            s.results.isEmpty() -> if (s.needsKey) closeSearch() else vm.openSubtitleSearch()
            else -> s.results.getOrNull(r)?.let(vm::downloadSubtitle)
        }
    }

    /** Back from the search: to the track sheet, on "Search online…". */
    private fun closeSearch() {
        vm.closeSubtitleSearch()
        osd.searchRow = null
        osd.panel = 1
        osd.panelRow = searchOnlineRow
        scroll(1, osd.panelRow, animate = false)
        osd.touch()
    }

    private fun scrollSearch(row: Int) {
        scope.launch {
            val first = searchList.firstVisibleItemIndex
            val visible = 5
            val target = when {
                row < first -> row
                row >= first + visible -> row - visible + 1
                else -> return@launch
            }
            searchList.animateScrollToItem(target)
        }
    }

    private fun scroll(col: Int, row: Int, animate: Boolean = true) {
        val state = if (col == 0) audioList else subList
        scope.launch {
            val first = state.firstVisibleItemIndex
            val visible = 6
            val target = when {
                row < first -> row
                row >= first + visible -> row - visible + 1
                else -> return@launch
            }
            if (animate) state.animateScrollToItem(target) else state.scrollToItem(target)
        }
    }
}
