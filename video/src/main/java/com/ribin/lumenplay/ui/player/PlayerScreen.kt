package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.PlayerPhase
import android.app.Activity
import android.content.ContextWrapper
import android.os.SystemClock
import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.components.rememberDayClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.SeekHold
import com.ribin.lumenplay.core.playback.TapStreak
import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.playback.PlayerQuality
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.SleepTimer
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.together.TogetherRules
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The player screen: full-screen video (VideoHost, under the canvas) + the Compose OSD.
 *
 * D-pad (one deterministic key handler, no focus search):
 *  - OSD hidden: OK = play/pause (pulse glyph; pausing shows the OSD), or the visible Skip /
 *    Up Next action; ←/→ = seek (a 3 s hold accelerates); ↑/↓ = show the OSD; Back = cancel Up Next,
 *    else exit.
 *  - OSD shown: scrubber (←/→ scrub, OK commit / play-pause), ↓ to chips + transport, ↑ to
 *    Skip / Up Next; Back = cancel the scrub, else hide the OSD.
 *  - Episodes: ↓ from the chips / transport opens the episode shelf ([EpisodeShelfTv]):
 *    ←/→ cards, OK play, ↑ / Back return to the controls; the OSD stays up meanwhile.
 *  - Track sheet: ↑/↓ rows, ←/→ Audio ↔ Subtitles, OK select, Back close.
 *  - Subtitles → Timing: ←/→ shift the subtitle (hold: faster), ↓ Reset, OK done, Back to the sheet.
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

    // ── theme music off, video layer up, background / foreground, end → exit ─────────
    PlayerLifecycle(vm, ui.phase, onEnded = exitOnce)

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
                AppShown.await()
            }
        } finally {
            p.removeListener(l)
        }
    }

    // keep the screen on while playing
    KeepScreenOn(playing)

    // ── clock ─────────────────────────────────────────────────────────────────────────
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { val t = System.currentTimeMillis(); now.longValue = t; delay(1000L - t % 1000L); AppShown.await() } }
    val dayClock = rememberDayClock()

    // ── OSD auto-hide: 4 s idle while playing (paused, panels and scrubs keep it up) ─────
    // (scrubbing is read as a derived flag: the motor moves scrubMs every frame and must not
    // recompose the whole screen — only the scrubber / times / preview read the live value)
    val scrubbing by remember { derivedStateOf { osd.scrubMs != null } }
    LaunchedEffect(osd.visible, osd.touchedAt, playing, osd.panel, osd.sleepRow, osd.speedRow, osd.qualityRow, osd.togetherRow, osd.searchRow, osd.shelf, scrubbing, ui.phase) {
        if (!osd.visible || !playing || osd.panel != null || osd.sleepRow != null || osd.speedRow != null || osd.qualityRow != null || osd.togetherRow != null || osd.searchRow != null || osd.shelf != null || scrubbing || ui.phase != PlayerPhase.PLAYING) return@LaunchedEffect
        delay(4000)
        osd.visible = false
    }
    // first frame: show the OSD briefly with the title (then auto-hide)
    LaunchedEffect(ui.firstFrame) { if (ui.firstFrame) osd.show(Slot.PLAY) }
    // leaving the end / error → back
    // sleep timer ran out (audio already faded, paused): back to Home so the device can idle
    LaunchedEffect(ui.sleepExpired) {
        if (!ui.sleepExpired) return@LaunchedEffect
        osd.visible = false
        delay(400)
        if (!exitFlag[0]) { exitFlag[0] = true; onHome() }
    }
    // "Still watching?": nothing but the question, Continue focused
    LaunchedEffect(ui.phase) {
        if (ui.phase != PlayerPhase.STILL_WATCHING) return@LaunchedEffect
        osd.promptRow = 0
        osd.panel = null; osd.sleepRow = null; osd.speedRow = null; osd.qualityRow = null; osd.togetherRow = null; osd.timingRow = null; osd.shelf = null
        if (ui.subSearch != null) vm.closeSubtitleSearch()
        osd.visible = false
    }
    // the subtitle search sheet closed itself (subtitle added, next episode): drop its focus
    LaunchedEffect(ui.subSearch == null) {
        if (ui.subSearch == null && osd.searchRow != null) { osd.searchRow = null; osd.languageRow = null; osd.touch() }
    }
    // the quality control went (another title): so does its sheet
    LaunchedEffect(ui.quality == null) {
        if (ui.quality == null) { osd.qualityRow = null; if (osd.slot == Slot.QUALITY) osd.slot = Slot.PLAY }
    }
    // another title (the episode ran out into the next one): the shelf closes
    LaunchedEffect(ui.item?.key) { osd.shelf = null }
    val timing = timingRow(ui)
    LaunchedEffect(ui.item?.key, timing?.enabled) { if (timing?.enabled != true) osd.timingRow = null }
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
    val languageList = rememberLazyListState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    // Watch together: who's in the group, what can be started / joined / left
    val group by vm.together.state.collectAsState()
    val togetherRows = remember(group, ui.item) { vm.togetherRows(group) }
    val togetherNow = rememberUpdatedState(togetherRows)
    LaunchedEffect(togetherRows) {
        val n = togetherRows.count { it.pick != null }
        if (n == 0) osd.togetherRow = null else osd.togetherRow = osd.togetherRow?.coerceAtMost(n - 1)
        if (n == 0 && osd.slot == Slot.TOGETHER) osd.slot = Slot.PLAY
    }

    // one handler for the screen's life: it reads the latest ui / play state through these
    // (re-creating it — and its lambdas — on every recomposition was pure garbage)
    val uiNow = rememberUpdatedState(ui)
    val playWhenReadyNow = rememberUpdatedState(playWhenReady)
    val exitNow = rememberUpdatedState(exitOnce)
    val keys = remember(vm, osd, sound, scope) {
        KeyHandler(vm, { uiNow.value }, osd, { playWhenReadyNow.value }, sound::play, { exitNow.value() }, scope, audioList, subList, searchList, languageList) { togetherNow.value }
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
            ui.sleep, ui.sleepLeftMs, ui.speed, ui.speedOffered, ui.speedBlocked, ui.quality, osd.scrubLive, playWhenReady, playback.seekBackSec, playback.seekForwardSec, dayClock, group, togetherRows,
        ) {
            OsdFrame(
                kind = ui.item?.server?.kind,
                title = ui.title,
                subtitle = ui.subtitle,
                clock = { dayClock.time(now.longValue) },
                endsAt = {
                    val dur = vm.durationMs()
                    val remaining = (dur - (osd.settleMs ?: position.longValue)).coerceAtLeast(0L)
                    if (dur > 0) dayClock.time(now.longValue + PlaybackSpeed.wallMs(remaining, ui.speed)) else null
                },
                positionMs = { osd.settleMs ?: position.longValue },
                bufferedMs = { buffered.longValue },
                durationMs = vm::durationMs,
                scrubMs = { osd.scrubMs },
                scrubLabelMs = { osd.scrubLabelMs },
                scrubLive = osd.scrubLive,
                previewMs = { osd.scrubLabelMs ?: osd.previewMs },
                seekedAt = { maxOf(osd.seekedAt, vm.seekedAt) },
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
                together = TogetherRules.chip(group).takeIf { togetherRows.isNotEmpty() },
                togetherOn = group.active,
                speed = ui.speed.takeIf { ui.speedOffered },
                speedBlocked = ui.speedBlocked != null,
                quality = ui.quality?.chip,
                qualityOn = ui.quality?.converted == true,
            )
        }
        val osdOn = ui.phase == PlayerPhase.PLAYING || ui.phase == PlayerPhase.LOADING
        // bottom subtitles rise above the control panel while it shows
        val lift = if (osd.timingRow != null) TIMING_LIFT else if (osdOn && osd.visible) SUBTITLE_LIFT + (if (osd.shelf != null) ShelfDims.LIFT / 540f else 0f) else 0f
        LaunchedEffect(host, lift) { host?.subtitleLift = lift }
        val sheetOpen = osd.panel != null || osd.sleepRow != null || osd.speedRow != null || osd.qualityRow != null || osd.togetherRow != null || osd.searchRow != null || osd.shelf != null
        // the seek preview sits where the lifted subtitles are: they step aside while it shows
        val previewing by remember(osd) { derivedStateOf { osd.slot == Slot.SCRUB && (osd.scrubLabelMs ?: osd.previewMs) != null } }
        val hideSubs = osdOn && osd.visible && !sheetOpen && previewing
        LaunchedEffect(host, hideSubs) { host?.subtitlesHidden = hideSubs }
        DisposableEffect(host) { onDispose { host?.subtitlesHidden = false } }
        if (osdOn && osdDrawn && osd.timingRow == null) Osd(frame, shownOf, riseOf, osd.slot.takeIf { osd.visible && !sheetOpen }, osd.pressed.takeIf { !sheetOpen }, vm.thumbnails)
        val shelf by vm.shelf.collectAsState()
        // loaded while open: the focus follows the playing card to its place in the full row
        var shelfPlaying by remember { mutableIntStateOf(0) }
        LaunchedEffect(shelf?.playing) {
            val p = shelf?.playing ?: 0
            osd.shelf = ShelfKeys.follow(osd.shelf, shelfPlaying, shelf)
            shelfPlaying = p
        }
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
            osdVisible = osd.visible,
            skipShown = skipShown,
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
            searchVia = ui.subSearchVia,
            timing = timing,
        )
        SubtitleTimingPanel(osd.timingRow != null, ui.subtitleOffsetMs, osd.timingRow ?: 0, osd.pressed != null && osd.timingRow != null)
        SubtitleSearchPanel(
            state = ui.subSearch.takeIf { osd.searchRow != null && osd.languageRow == null },
            row = osd.searchRow ?: 0,
            pressed = osd.pressed != null && osd.searchRow != null,
            list = searchList,
        )
        SubtitleLanguagePanel(ui.subSearch?.choice.takeIf { osd.languageRow != null }, osd.languageRow ?: 0, osd.pressed != null, languageList)
        SleepPanel(
            open = osd.sleepRow != null,
            rows = sleepRows,
            selected = SLEEP_OPTIONS.indexOf(ui.sleep),
            row = osd.sleepRow ?: 0,
            pressed = osd.pressed != null && osd.sleepRow != null,
        )
        TogetherPanel(osd.togetherRow != null, togetherRows, osd.togetherRow ?: 0, pressed = osd.pressed != null && osd.togetherRow != null)
        SleepPanel(
            open = osd.speedRow != null,
            rows = SPEED_ROWS,
            selected = PlaybackSpeed.OPTIONS.indexOf(ui.speed),
            row = osd.speedRow ?: 0,
            pressed = osd.pressed != null && osd.speedRow != null,
            title = "PLAYBACK SPEED",
        )
        // (kept while it slides away)
        val qualityShown = remember { arrayOfNulls<PlayerQuality.Ui>(1) }
        ui.quality?.let { qualityShown[0] = it }
        qualityShown[0]?.let { q ->
            SleepPanel(
                open = osd.qualityRow != null, rows = q.rows.map { it.label }, selected = q.selected, row = osd.qualityRow ?: 0,
                pressed = osd.pressed != null && osd.qualityRow != null, title = PlayerQuality.TITLE.uppercase(),
                tags = q.rows.map { it.tag }, notes = listOf("Now: ${q.state}", PlayerQuality.NOTE),
            )
        }
        ResumePrompt(ui.title, ui.resumeAskMs.takeIf { ui.phase == PlayerPhase.ASK_RESUME }, osd.promptRow, osd.pressed != null)
        StillWatchingPrompt(ui.stillNext.takeIf { ui.phase == PlayerPhase.STILL_WATCHING }, osd.promptRow, osd.pressed != null)
        ErrorCard(ui.error.takeIf { ui.phase == PlayerPhase.ERROR }, osd.pressed != null)
    }
}

internal val SLEEP_OPTIONS = SleepOption.entries
private val SPEED_ROWS = PlaybackSpeed.OPTIONS.map(PlaybackSpeed::rowLabel)

/** UI-only OSD state (focus slot, scrub target, panel). */
class OsdState {
    var visible by mutableStateOf(true)
    var slot by mutableStateOf(Slot.PLAY)
    var touchedAt by mutableLongStateOf(0L)
    /** Pending seek target while scrubbing (null = following playback). */
    private val scrub = mutableStateOf<Long?>(null)
    var scrubMs: Long?
        get() = scrub.value
        set(v) { scrub.value = v; scrubLabelMs = v; seekedAt = SystemClock.uptimeMillis() }
    /** Uptime of the last seek step / landing (the bar glides there: [SeekGlide]). */
    var seekedAt = 0L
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
    /** Watch together sheet focused action (null = closed). */
    var togetherRow by mutableStateOf<Int?>(null)
    /** Playback speed sheet focused row (null = closed). */
    var speedRow by mutableStateOf<Int?>(null)
    /** Quality sheet focused row (null = closed). */
    var qualityRow by mutableStateOf<Int?>(null)
    /** Subtitle search sheet focused row (null = closed). */
    var searchRow by mutableStateOf<Int?>(null)
    /** The search's language list, over the search sheet: focused row (null = closed). */
    var languageRow by mutableStateOf<Int?>(null)
    /** Subtitles → Timing: the focused row ([TimingKeys]; null = closed). The controls are away meanwhile. */
    var timingRow by mutableStateOf<Int?>(null)
    /** Episode shelf focused card (null = closed; [ShelfUi.playing] = the playing episode). */
    var shelf by mutableStateOf<Int?>(null)
    var panelRow by mutableIntStateOf(0)
    var promptRow by mutableIntStateOf(0)
    var pulse by mutableIntStateOf(0)
    var pressed by mutableStateOf<Slot?>(null)

    /** Press vs hold of the seek keys (core [SeekHold]: key repeats only, never press timing). */
    val seekHold = SeekHold()
    /** Rapid taps of a seek key seek further (core [TapStreak] / TapSeek). */
    val tapStreak = TapStreak()
    /** Last seek-key release (the motor stops on it). */
    var lastSeekUpAt = 0L
    var commitJob: Job? = null
    var previewJob: Job? = null
    /** Held seek key: the per-frame scrub motor. */
    var motorJob: Job? = null
    /** True while the motor glides (the bar and preview follow it directly). */
    var scrubLive by mutableStateOf(false)
    var lastSeekDownAt = 0L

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
