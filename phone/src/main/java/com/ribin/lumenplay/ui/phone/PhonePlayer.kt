package com.ribin.lumenplay.ui.phone

import androidx.activity.compose.LocalActivity
import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.rememberDayClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import com.ribin.lumenplay.ui.player.BarTarget
import com.ribin.lumenplay.ui.player.rememberBarGlide
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.ribin.lumenplay.ui.player.ShelfKeys
import com.ribin.lumenplay.ui.player.ShelfUi
import com.ribin.lumenplay.ui.player.Thumbnails
import com.ribin.lumenplay.ui.player.clockTime
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.cast.CastHub
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.playback.PlayerQuality
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.StillWatching
import com.ribin.lumenplay.core.playback.SubtitleTiming
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.player.KeepScreenOn
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.ui.player.PlayerLifecycle
import com.ribin.lumenplay.ui.player.stillNextLine
import com.ribin.lumenplay.ui.player.timingRow
import com.ribin.lumenplay.core.player.PlayerPhase
import com.ribin.lumenplay.ui.player.PlayerViewModel
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.ui.together.TogetherRow
import com.ribin.lumenplay.ui.together.TogetherRules
import kotlinx.coroutines.delay

/** What the touch OSD shows (stateless, so the demo / screenshots can draw it too). */
data class ChromeState(
    val kind: ServerKind,
    val title: String,
    val sub: String?,
    val playing: Boolean,
    /** A fixed position (the demo / screenshots); the live player passes [PlayerChrome]'s `position`. */
    val positionMs: Long,
    val durationMs: Long,
    val chapters: List<Chapter> = emptyList(),
    val audio: Pair<String, String?>? = null,
    val subtitles: Pair<String, String?> = "Off" to null,
    val sleep: String? = null,
    /** Playback speed (null = no control: trailers); [speedBlocked] = the audio can't change speed (dimmed). */
    val speed: Float? = PlaybackSpeed.NORMAL,
    val speedBlocked: Boolean = false,
    /** Quality chip (null = none); highlighted while the server converts. */
    val quality: String? = null,
    val qualityOn: Boolean = false,
    val tech: TechLine? = null,
    val loading: Boolean = false,
    val zoom: Boolean = false,
    /** Settings → Playback → Skip back / forward (double-tap and the round buttons). */
    val backSec: Int = 10,
    val fwdSec: Int = 30,
    /** Settings → Playback info overlay: the TV's stats line under the title. */
    val stats: String? = null,
    /** Watch together chip (null = none); highlighted in a group. */
    val together: String? = null,
    val togetherOn: Boolean = false,
)

/**
 * The player on phones: the TV's PlayerViewModel and video layer under the TV's OSD adapted to
 * touch (ui/player/PlayerOsd): title block top left with Back, clock · "ends at" top right,
 * and the dark glass control panel rising from the bottom — chaptered scrubber, times, the
 * audio / subtitle / sleep chips, the transport in the middle, the "Playing from …" line.
 * Tap toggles it (hides after 3.5 s of playback); double-tap left / right skips; drag the
 * scrubber; pinch out / in (or the Zoom chip) fills the screen / fits the whole picture.
 */
@Composable
fun PhonePlayer(vm: PlayerViewModel, onExit: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val host = LocalVideoHost.current
    val player = vm.player
    val ctx = LocalContext.current
    val view = LocalView.current
    ImmersivePlayer()
    // phones: no on-screen Back; the system Back gesture leaves the player the same way
    BackHandler(onBack = onExit)
    // theme music off, video layer up, background / foreground, end → exit (as on the TV)
    PlayerLifecycle(vm, ui.phase, onEnded = onExit)
    // ── playback polling (4 Hz while the controls show, 1 Hz otherwise), as on the TV ──────
    // (a state object, not a delegate: only the scrubber / time labels read it — reading it
    // here would recompose the whole player at the poll rate)
    val position = remember { mutableLongStateOf(0L) }
    // the duration changes rarely (unknown → known): writing the same value recomposes nothing
    var duration by remember { mutableLongStateOf(0L) }
    // whether the controls show (read by the poll loop only, never in composition)
    val osdShown = remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        val l = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying } }
        p.addListener(l)
        playing = p.isPlaying
        try {
            while (true) {
                position.longValue = vm.mediaPositionMs()
                duration = vm.durationMs()
                delay(if (osdShown.value) 250 else 1000)
                AppShown.await()
            }
        } finally {
            p.removeListener(l)
        }
    }
    KeepScreenOn(playing)

    var sheet by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Subtitles → Timing: the subtitles rise above its control; another title / subtitle closes it
    var timingLift by remember { mutableFloatStateOf(0f) }
    val lift = if (sheet == "timing") timingLift else 0f
    LaunchedEffect(host, lift) { host?.subtitleLift = lift }
    DisposableEffect(host) { onDispose { host?.subtitleLift = 0f } }
    val canTime = timingRow(ui)?.enabled == true
    LaunchedEffect(ui.item?.key, canTime) { if (sheet == "timing" && !canTime) sheet = null }
    val shelf by vm.shelf.collectAsState()
    val item = ui.item
    val episode = item?.type == MediaType.EPISODE
    val group by vm.together.state.collectAsState()
    val togetherRows = remember(group, item) { vm.togetherRows(group) }
    val state = ChromeState(
        kind = item?.server?.kind ?: ServerKind.PLEX,
        title = ui.title,
        sub = ui.subtitle,
        playing = playing,
        positionMs = 0L, // live: PlayerChrome reads [position]
        durationMs = duration,
        chapters = ui.chapters,
        audio = ui.audio?.let { TrackPicker.audioLabel(it) },
        subtitles = ui.subtitleTrack?.let { TrackPicker.subtitleLabel(it) } ?: ("Off" to null),
        sleep = if (ui.sleep == SleepOption.OFF) null else ui.sleep.label(episode),
        speed = ui.speed.takeIf { ui.speedOffered },
        speedBlocked = ui.speedBlocked != null,
        quality = ui.quality?.chip,
        qualityOn = ui.quality?.converted == true,
        tech = ui.tech,
        loading = ui.buffering || ui.phase == PlayerPhase.LOADING,
        zoom = host?.zoom == true,
        backSec = vm.settings.playback.seekBackSec,
        fwdSec = vm.settings.playback.seekForwardSec,
        stats = ui.stats,
        together = TogetherRules.chip(group).takeIf { togetherRows.isNotEmpty() },
        togetherOn = group.active,
    )
    // Google Cast: a device picked here takes the title over where it is (same tracks); the
    // phone's player then closes (its stop report goes first, the receiver starts a new session)
    val cast by CastHub.state.collectAsState()
    CastSheet(cast) {
        vm.castHandOff()?.let { h -> CastHub.cast(h.item, h.positionMs, h.audio, h.subtitle, keepSubtitle = true); onExit() }
    }
    val castButton: (@Composable () -> Unit)? =
        if (cast.buttonVisible && ui.phase == PlayerPhase.PLAYING && vm.castHandOff() != null) { { CastRound(cast) } } else null
    // the sleep timer ran out (audio faded, paused): leave the player so the phone can sleep
    LaunchedEffect(ui.sleepExpired) { if (ui.sleepExpired) { delay(400); onExit() } }
    Box(Modifier.fillMaxSize()) {
        PlayerChrome(
            state,
            onBack = onExit,
            onToggle = vm::togglePlay,
            onSeek = vm::seekTo,
            onAudio = { sheet = "audio" },
            onSubtitles = { sheet = "subs" },
            onSleep = { sheet = "sleep" },
            onSpeed = { if (!vm.speedRefused()) sheet = "speed" },
            onQuality = { sheet = "quality" },
            onZoom = { z -> host?.zoom = z },
            onTogether = { sheet = "together"; scope.launch { vm.together.refresh() } },
            hidden = sheet == "timing",
            pinned = ui.phase != PlayerPhase.PLAYING || sheet != null || ui.subSearch != null,
            thumbnails = vm.thumbnails,
            onHoldFast = vm::holdFast,
            shelf = shelf.takeIf { ui.phase == PlayerPhase.PLAYING },
            onShelfOpen = vm::loadShelf,
            onEpisode = vm::playEpisode,
            position = { position.longValue },
            seekedAt = { vm.seekedAt },
            onShownChange = { osdShown.value = it },
            onScrubbing = { host?.subtitlesHidden = it },
            topEnd = castButton,
        ) { osd, lift ->
            val playingNow = ui.phase == PlayerPhase.PLAYING
            PhoneSkipButton(ui.skip?.kind?.skipLabel.takeIf { playingNow && (ui.skipInWindow || osd) }, lift, onSkip = vm::skipMarker)
            PhoneUpNextCard(ui.upNext.takeIf { playingNow }, lift, onPlay = vm::playNext, onDismiss = vm::dismissUpNext)
        }
        PhoneNotice(ui.notice, ui.noticeId)
        PhoneReconnecting(ui.reconnecting && ui.phase == PlayerPhase.PLAYING)
        if (ui.phase == PlayerPhase.ERROR) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(ui.error ?: "This video can't be played.", PT.Lead.copy(color = LumenColors.Text), maxLines = 4)
            PillBtn("Back", Modifier.padding(top = 16.dp), onClick = onExit)
        }
        PhoneSheet(ui.phase == PlayerPhase.ASK_RESUME && ui.resumeAskMs != null, ui.title, onExit) {
            Txt("Resume from ${clock(ui.resumeAskMs ?: 0L)}", PT.Lead, Modifier.padding(bottom = 18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillBtn("Resume", primary = true, onClick = { vm.answerResume(true) })
                PillBtn("Start from the beginning", onClick = { vm.answerResume(false) })
            }
        }
        // "Still watching?": nothing but the question
        LaunchedEffect(ui.phase) { if (ui.phase == PlayerPhase.STILL_WATCHING) { sheet = null; if (ui.subSearch != null) vm.closeSubtitleSearch() } }
        PhoneSheet(ui.phase == PlayerPhase.STILL_WATCHING && ui.stillNext != null, StillWatching.TITLE, onExit) {
            Txt(ui.stillNext?.let(::stillNextLine).orEmpty(), PT.Lead, Modifier.padding(bottom = 18.dp), maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillBtn(StillWatching.CONTINUE, primary = true, onClick = vm::keepWatching)
                PillBtn(StillWatching.STOP, onClick = onExit)
            }
        }
        PhoneSheet(sheet == "audio", "Audio", { sheet = null }) {
            ui.audioTracks.forEach { t ->
                val (a, b) = TrackPicker.audioLabel(t)
                OptionRow(a, b, t.id == ui.audio?.id) { vm.selectAudio(t); sheet = null }
            }
        }
        PhoneSheet(sheet == "subs", "Subtitles", { sheet = null }) {
            OptionRow("Off", null, ui.subtitleTrack == null) { vm.selectSubtitle(null); sheet = null }
            ui.subtitleTracks.forEach { t ->
                val (a, b) = TrackPicker.subtitleLabel(t)
                OptionRow(a, b, t.id == ui.subtitleTrack?.id) { vm.selectSubtitle(t); sheet = null }
            }
            timingRow(ui)?.let { t -> OptionRow(SubtitleTiming.ROW, t.tag, false, enabled = t.enabled) { sheet = "timing" } }
            // the TV's "Search online…" (the playing version's server keeps the file next to the video)
            OptionRow("Search online…", ui.subSearchVia, false) { sheet = null; vm.openSubtitleSearch() }
        }
        // Back steps from the language list to the search, then to the track sheet
        val languagesOpen = sheet == "language" && ui.subSearch != null
        LaunchedEffect(ui.subSearch == null) { if (ui.subSearch == null && sheet == "language") sheet = null } // (the next episode started)
        PhoneSubtitleSearch(
            ui.subSearch.takeIf { !languagesOpen }, onRetry = vm::openSubtitleSearch, onPick = vm::downloadSubtitle,
            onLanguage = { sheet = "language" }, onClose = { vm.closeSubtitleSearch(); sheet = "subs" },
        )
        PhoneSubtitleLanguages(ui.subSearch?.choice.takeIf { languagesOpen }, onPick = { sheet = null; vm.searchSubtitlesIn(it) }, onClose = { sheet = null })
        PhoneSubtitleTiming(
            open = sheet == "timing", offsetMs = ui.subtitleOffsetMs, onChange = vm::setSubtitleOffset,
            onLift = { timingLift = it }, onClose = { sheet = null },
        )
        PhoneSheet(sheet == "sleep", "Sleep timer", { sheet = null }) {
            SleepOption.entries.forEach { o -> OptionRow(o.label(episode), null, o == ui.sleep) { vm.setSleep(o); sheet = null } }
        }
        PhoneTogetherSheet(sheet == "together" && togetherRows.isNotEmpty(), togetherRows) { sheet = null }
        PhoneSheet(sheet == "speed", "Playback speed", { sheet = null }) {
            PlaybackSpeed.OPTIONS.forEach { o -> OptionRow(PlaybackSpeed.rowLabel(o), null, o == ui.speed) { vm.setSpeed(o); sheet = null } }
        }
        PhoneSheet(sheet == "quality" && ui.quality != null, PlayerQuality.TITLE, { sheet = null }) {
            ui.quality?.let { q ->
                q.rows.forEachIndexed { i, r -> OptionRow(r.label, r.tag, i == q.selected) { vm.setQuality(i); sheet = null } }
                Txt("Now: ${q.state}\n${PlayerQuality.NOTE}", PT.Small.copy(color = LumenColors.Muted), Modifier.padding(start = 4.dp, top = 14.dp), maxLines = 4)
            }
        }
    }
}

/** Who's in the group + leave, or start / join (TV TogetherPanel). */
@Composable
internal fun PhoneTogetherSheet(open: Boolean, rows: List<TogetherRow>, onClose: () -> Unit) {
    val people = rows.filter { it.pick == null }
    PhoneSheet(open, WatchTogether.TITLE, onClose) {
        people.forEach { Txt(it.label, PT.Button.copy(color = LumenColors.Text.copy(alpha = 0.78f)), Modifier.padding(horizontal = 16.dp, vertical = 7.dp)) }
        rows.forEach { r -> r.pick?.let { pick -> OptionRow(r.label, r.tag, false) { onClose(); pick() } } }
        if (people.isEmpty()) Txt(TogetherRules.HINT, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(start = 4.dp, top = 14.dp), maxLines = 4)
    }
}

@Composable
internal fun OptionRow(title: String, detail: String?, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 8.dp).fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.5f }.press(0.98f, enabled = enabled, onClick = onClick).height(TvScale.dp(42f))
            .glass(12.dp, base = if (selected) Color(0x1A8FB9FF) else LumenColors.Glass).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, PT.Button.copy(color = LumenColors.Text))
            detail?.let { Txt(it, PT.Small) }
        }
        if (selected) GlyphIcon(Glyph.CHECK, LumenColors.Accent, size = 18.dp)
    }
}

private val TitleShadow = Shadow(Color(0x99000000), Offset(0f, 2f), 18f)
private val TimeStyle = LumenType.style(TvScale.sp(11f), FontWeight.Bold, LumenTokens.Colors.Button, shadow = TextShadowSoft)

/**
 * The TV OSD for touch, stateless. [pinned] keeps it up (paused, a sheet, loading); otherwise a
 * tap on the picture toggles it and it fades after 3.5 s; the panel rises 12 dp as it appears.
 */
@Composable
fun PlayerChrome(
    s: ChromeState,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onAudio: () -> Unit,
    onSubtitles: () -> Unit,
    onSleep: () -> Unit,
    onSpeed: () -> Unit = {},
    onQuality: () -> Unit = {},
    onZoom: (Boolean) -> Unit = {},
    onTogether: () -> Unit = {},
    pinned: Boolean = false,
    /** The controls stay away (Subtitles → Timing has their place), whatever else is on. */
    hidden: Boolean = false,
    /** The scrubber's trick-play frames (null: the time label only). */
    thumbnails: Thumbnails? = null,
    /** Long-press: 2× while held (true), back to the chosen speed on release; false = it can't now. */
    onHoldFast: (Boolean) -> Boolean = { true },
    /** The episode shelf (null = a movie: no Episodes chip); opening it calls [onShelfOpen]. */
    shelf: ShelfUi? = null,
    onShelfOpen: () -> Unit = {},
    onEpisode: (MediaItem) -> Unit = {},
    /**
     * The live playback position, read only where it is drawn (scrubber, times, "ends at") and
     * in the gesture handlers, so a position tick doesn't recompose the whole chrome.
     */
    position: () -> Long = { s.positionMs },
    /** Uptime of the player's last seek (Skip intro, a group's): the bar glides there. */
    seekedAt: () -> Long = { 0L },
    /** Whether the controls show (the player polls the position faster while they do). */
    onShownChange: (Boolean) -> Unit = {},
    /** The scrub preview shows / went (the subtitles under it step aside meanwhile, as on the TV). */
    onScrubbing: (Boolean) -> Unit = {},
    /** Top right, before the clock: the Cast button (shown only while a Cast device is around). */
    topEnd: (@Composable () -> Unit)? = null,
    /** Skip / Up Next: drawn over the picture, placed by whether the controls show. */
    overlay: @Composable BoxScope.(osdShown: Boolean, lift: Dp) -> Unit = { _, _ -> },
) {
    var visible by remember { mutableStateOf(true) }
    var shelfOpen by remember { mutableStateOf(false) }
    if (shelf == null && shelfOpen) shelfOpen = false
    val openShelf = { if (shelf != null && !shelfOpen) { onShelfOpen(); shelfOpen = true } }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val levels = rememberLevels()
    var flash by remember { mutableStateOf<SkipFlash?>(null) }
    var fast by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf<Pair<PlayerGestures.Drag, Float>?>(null) }
    // the latest state for the long-lived gesture handlers
    val now0 by rememberUpdatedState(s)
    val positionNow by rememberUpdatedState(position)
    // a seek of this screen's until the position is there (the poll is up to 250 ms behind, a group
    // longer): the bar and the times show the target meanwhile, never the old position again
    var landingMs by remember { mutableStateOf<Long?>(null) }
    val soughtAt = remember { longArrayOf(0L) }
    val seekedAtNow by rememberUpdatedState(seekedAt)
    val onSeekNow by rememberUpdatedState(onSeek)
    val seek: (Long) -> Unit = remember { { ms -> soughtAt[0] = SystemClock.uptimeMillis(); landingMs = ms; onSeekNow(ms) } }
    LaunchedEffect(landingMs) {
        val to = landingMs ?: return@LaunchedEffect
        withTimeoutOrNull(8_000L) { snapshotFlow { positionNow() }.first { abs(it - to) < 1_500L } }
        landingMs = null
    }
    val show = !hidden && (visible || pinned || !s.playing || scrubMs != null || shelfOpen)
    val shownChanged by rememberUpdatedState(onShownChange)
    LaunchedEffect(show) { shownChanged(show) }
    val scrubbing = scrubMs != null
    val scrubbingChanged by rememberUpdatedState(onScrubbing)
    LaunchedEffect(scrubbing) { scrubbingChanged(scrubbing) }
    DisposableEffect(Unit) { onDispose { scrubbingChanged(false) } }
    LaunchedEffect(show, touchedAt, s.playing, shelfOpen) {
        if (show && s.playing && !pinned && scrubMs == null && !shelfOpen) { delay(3500); visible = false }
    }
    var panelH by remember { mutableIntStateOf(0) }
    val shown by animateFloatAsState(if (show) 1f else 0f, tween(if (show) 160 else 220), label = "osd")
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (shelfOpen) shelfOpen = false else visible = !visible; touchedAt = System.nanoTime() },
                    onDoubleTap = { o ->
                        // double-tap a side: skip by Settings → Skip back / forward; taps in a row add up
                        val side = PlayerGestures.doubleTapSide(o.x, size.width.toFloat())
                        if (side != 0) {
                            val st = now0
                            val prev = flash?.takeIf { it.side == side && System.nanoTime() - it.at < 900_000_000L }
                            val step = if (side < 0) st.backSec else st.fwdSec
                            val to = PlayerGestures.doubleTapTarget(prev?.targetMs ?: positionNow(), st.durationMs, side, st.backSec, st.fwdSec)
                            flash = SkipFlash(side, (prev?.totalSec ?: 0) + step, to, System.nanoTime())
                            seek(to)
                        }
                    },
                    onLongPress = { if (onHoldFast(true)) { fast = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress) } },
                    onPress = { tryAwaitRelease(); if (fast) { fast = false; onHoldFast(false) } },
                )
            }
            .pointerInput(Unit) {
                // one finger: swipe across = scrub (with the previews), up / down on the right =
                // volume, on the left = brightness; two fingers: pinch out = fill, in = fit
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var drag: PlayerGestures.Drag? = null
                    var pinching = false
                    var startDist = 0f
                    var startMs = 0L
                    var startLevel = 0f
                    var lastEdge = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2 && drag == null) {
                            val d = (pressed[0].position - pressed[1].position).getDistance()
                            if (!pinching) { pinching = true; startDist = d }
                            else if (startDist > 0f) PlayerGestures.pinch(d / startDist, now0.zoom)?.let { z ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onZoom(z); startDist = d
                            }
                            ev.changes.forEach { it.consume() }
                            continue
                        }
                        if (pinching) continue
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        val delta = ch.position - down.position
                        if (drag == null) {
                            // the scrubber / a button took it, or not past the slop yet
                            if (ch.isConsumed) break
                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                            drag = PlayerGestures.dragKind(delta.x, delta.y, down.position.x, size.width.toFloat())
                            when (drag) {
                                PlayerGestures.Drag.SCRUB -> startMs = positionNow()
                                PlayerGestures.Drag.VOLUME -> startLevel = levels.volume()
                                PlayerGestures.Drag.BRIGHTNESS -> startLevel = levels.brightness()
                            }
                        }
                        ch.consume()
                        when (drag) {
                            PlayerGestures.Drag.SCRUB -> scrubMs = PlayerGestures.scrubTarget(startMs, delta.x, size.width.toFloat(), now0.durationMs)
                            else -> {
                                val v = PlayerGestures.level(startLevel, delta.y, size.height.toFloat())
                                if (drag == PlayerGestures.Drag.VOLUME) levels.setVolume(v) else levels.setBrightness(v)
                                level = drag to v
                                // a light tick at the ends of the range
                                val edge = v <= 0f || v >= 1f
                                if (edge && !lastEdge) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                lastEdge = edge
                            }
                        }
                    }
                    if (drag == PlayerGestures.Drag.SCRUB) scrubMs?.let { ms -> seek(ms); scrubMs = null; touchedAt = System.nanoTime() }
                    if (drag != null && drag != PlayerGestures.Drag.SCRUB) scope.launch { delay(700); level = null }
                }
            },
    ) {
        // centred in the same safe area as the play button (landscape: the camera cutout makes the
        // side insets uneven, so the screen's centre isn't the button's)
        if (s.loading) Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Spinner(Modifier.align(Alignment.Center), size = 36.dp)
        }
        if (shown > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
            // TV gradients: top 150, bottom 170 (canvas dp)
            Box(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent))))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(190.dp).background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0x8C000000))))
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                // title block (TV: 22 sp ExtraBold title, 12 sp subtitle; the server only in the tech line) with Back
                Row(Modifier.padding(start = 16.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.padding(top = 2.dp).widthIn(max = 560.dp)) {
                        Txt(s.title, LumenType.style(TvScale.sp(19f), FontWeight.ExtraBold, Color.White, letterSpacing = (-0.2).sp, shadow = TitleShadow))
                        s.sub?.let { Txt(it, LumenType.style(TvScale.sp(10.5f), FontWeight.SemiBold, Color(0xC7EEF1F6), shadow = TextShadowSoft), Modifier.padding(top = 2.dp)) }
                        s.stats?.let { Txt(it, LumenType.style(TvScale.sp(9.5f), FontWeight.Medium, LumenTokens.Colors.Label, shadow = TextShadowSoft), Modifier.padding(top = 8.dp), maxLines = 2) }
                    }
                }
                // clock · ends at (TV top right)
                val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 700.dp
                Column(Modifier.align(Alignment.TopEnd).padding(end = 20.dp, top = if (topEnd == null) 22.dp else 12.dp), horizontalAlignment = Alignment.End) {
                    if (topEnd == null) ClockEndsAt(s.durationMs, position, Modifier, s.speed)
                    else Row(verticalAlignment = Alignment.CenterVertically) {
                        // a narrow screen: the Cast button alone (the clock would run into the title)
                        if (wide) ClockEndsAt(s.durationMs, position, Modifier.padding(end = 12.dp), s.speed)
                        topEnd()
                    }
                    // the tech line under it (narrow: below the title too, where the playback info would be: that names the method itself)
                    if (wide || s.stats == null) s.tech?.let { Box(Modifier.padding(top = if (wide || topEnd != null) 4.dp else 18.dp)) { Tech(it, s.kind) } }
                }
                // the transport in the middle of the picture on a phone (thumb reach), over a soft
                // radial darkening so it reads on a bright frame (the video can't be blurred: it is
                // a separate hardware surface)
                if (!shelfOpen) Box(
                    Modifier.align(Alignment.Center).size(560.dp, 360.dp).drawBehind {
                        // an elliptical falloff that reaches transparent well inside the box (no edges)
                        val r = size.height / 2f
                        scale(size.width / size.height, 1f) {
                            drawCircle(
                                Brush.radialGradient(
                                    0f to Color(0x80000000), 0.4f to Color(0x59000000), 0.75f to Color(0x1A000000), 1f to Color.Transparent,
                                    center = center, radius = r,
                                ),
                                radius = r, center = center,
                            )
                        }
                    },
                )
                if (!shelfOpen) Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    RoundIcon(Glyph.BACK10, "${s.backSec}", big = false) { seek(PlayerGestures.doubleTapTarget(landingMs ?: position(), s.durationMs, -1, s.backSec, s.fwdSec)); touchedAt = System.nanoTime() }
                    RoundIcon(if (s.playing) Glyph.PAUSE else Glyph.PLAY, null, big = true) { onToggle(); touchedAt = System.nanoTime() }
                    RoundIcon(Glyph.FWD30, "${s.fwdSec}", big = false) { seek(PlayerGestures.doubleTapTarget(landingMs ?: position(), s.durationMs, 1, s.backSec, s.fwdSec)); touchedAt = System.nanoTime() }
                }
                // the TV control panel: dark glass rising from the bottom edge
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp)
                        .graphicsLayer { translationY = (1f - shown) * 12.dp.toPx() }
                        .background(Brush.verticalGradient(listOf(Color(0xC20B0E15), Color(0xEB06080D))), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .border(1.dp, Brush.verticalGradient(0f to Color(0x2EFFFFFF), 0.45f to LumenColors.Glass, 0.8f to Color.Transparent), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .onSizeChanged { panelH = it.height }
                        .shelfSwipe(shelf != null, onOpen = openShelf, onClose = { shelfOpen = false })
                        .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
                ) {
                    ScrubberAndTimes({ scrubMs ?: landingMs ?: position() }, { maxOf(soughtAt[0], seekedAtNow()) }, { scrubMs != null }, s.durationMs, s.chapters,
                        onScrub = { scrubMs = it }, onRelease = { ms -> seek(ms); scrubMs = null; touchedAt = System.nanoTime() })
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.audio?.let { OsdChip(Glyph.AUDIO, it.first, it.second, onClick = onAudio) }
                        OsdChip(Glyph.SUBS, s.subtitles.first, s.subtitles.second, onClick = onSubtitles)
                        OsdChip(Glyph.MOON, s.sleep ?: "Sleep", null, accent = s.sleep != null, onClick = onSleep)
                        s.speed?.let {
                            Box(Modifier.graphicsLayer { alpha = if (s.speedBlocked) 0.45f else 1f }) {
                                OsdChip(Glyph.SPEED, PlaybackSpeed.label(it), null, accent = it != PlaybackSpeed.NORMAL, onClick = onSpeed)
                            }
                        }
                        s.quality?.let { OsdChip(Glyph.QUALITY, it, null, accent = s.qualityOn, onClick = onQuality) }
                        s.together?.let { OsdChip(Glyph.PEOPLE, it, null, accent = s.togetherOn, onClick = onTogether) }
                        OsdChip(Glyph.ZOOM, if (s.zoom) "Fill" else "Fit", null, accent = s.zoom) { onZoom(!s.zoom) }
                        // the episode shelf's handle (episodes only); swiping the panel up works too
                        if (shelf != null) OsdChip(Glyph.STACK, "Episodes", null, accent = shelfOpen) { if (shelfOpen) shelfOpen = false else openShelf() }
                    }
                    AnimatedVisibility(shelfOpen && shelf != null, enter = expandVertically(Motion.springSize()) + fadeIn(), exit = shrinkVertically(Motion.springSize()) + fadeOut()) {
                        if (shelf != null) PhoneShelfRow(shelf, position()) { i ->
                            shelfOpen = false
                            ShelfKeys.choose(shelf, i)?.let(onEpisode)
                        }
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val lift by animateDpAsState(
                if (show && panelH > 0) with(LocalDensity.current) { panelH.toDp() } + 14.dp else 20.dp,
                Motion.springRow(), label = "overlayLift",
            )
            if (!shelfOpen) overlay(show, lift) // (Skip / Up Next step aside for the shelf)
            // the scrub target with its trick-play frame, above the panel (scrubber drag or a swipe)
            ScrubPreview(scrubMs, s.durationMs, s.chapters, thumbnails, panelH)
        }
        SkipFlashOverlay(flash) { flash = null }
        LevelPill(level)
        SpeedPill(fast)
    }
}

/** The scrubber and its two time labels: the only part of the panel that follows the position. */
@Composable
private fun ScrubberAndTimes(shownMs: () -> Long, seekedAt: () -> Long, dragging: () -> Boolean, durationMs: Long, chapters: List<Chapter>, onScrub: (Long) -> Unit, onRelease: (Long) -> Unit) {
    val ms = shownMs()
    val barMs = rememberBarGlide { BarTarget(shownMs(), durationMs, seekedAt(), exact = dragging()) }
    Scrubber({ barMs.value }, durationMs, chapters, Modifier.fillMaxWidth(), onScrub = onScrub, onRelease = onRelease)
    Row(Modifier.fillMaxWidth()) {
        Txt(clock(ms), TimeStyle)
        Box(Modifier.weight(1f))
        Txt("−" + clock((durationMs - ms).coerceAtLeast(0)), TimeStyle)
    }
}

/** "9:41 · ends 11:02" (TV top right): ticks each second, follows the position. */
@Composable
private fun ClockEndsAt(durationMs: Long, position: () -> Long, modifier: Modifier, speed: Float?) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000L - now % 1000L); AppShown.await() } }
    val dayClock = rememberDayClock()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Txt(dayClock.time(now), LumenType.style(TvScale.sp(12f), FontWeight.Medium, LumenColors.Text2, shadow = TextShadowSoft))
        if (durationMs > 0) Txt(
            "  · ends ${dayClock.time(now + PlaybackSpeed.wallMs((durationMs - position()).coerceAtLeast(0), speed ?: PlaybackSpeed.NORMAL))}",
            LumenType.style(TvScale.sp(10f), FontWeight.Medium, LumenColors.Text2.copy(alpha = 0.6f), shadow = TextShadowSoft),
        )
    }
}

/** TV `.pc` chip: 30 dp glass pill, glyph + label (+ a muted tag), at phone scale. */
@Composable
internal fun OsdChip(glyph: Glyph, label: String, tag: String?, accent: Boolean = false, onClick: () -> Unit) {
    val fg = if (accent) LumenColors.Accent else LumenColors.Text2
    val shape = RoundedCornerShape(TvScale.dp(15f))
    Row(
        Modifier.press(0.95f, onClick = onClick).height(TvScale.dp(30f)).background(LumenColors.Fill, shape).border(1.dp, LumenColors.Border, shape)
            .padding(start = 11.dp, end = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        GlyphIcon(glyph, fg.copy(alpha = 0.85f), size = TvScale.dp(13f), stroke = 1.8.dp)
        Txt(label, LumenType.style(TvScale.sp(10.5f), FontWeight.Bold, fg), Modifier.widthIn(max = 120.dp))
        if (tag != null) Txt(tag, LumenType.style(TvScale.sp(10.5f), FontWeight.SemiBold, Color(0xF2AEB6C4)))
    }
}

/** TV transport button (`.ib` / `.ib.big`: 36 / 44 dp) at phone scale; the big one is glass. */
@Composable
internal fun RoundIcon(g: Glyph, number: String?, big: Boolean, onClick: () -> Unit) {
    val size: Dp = TvScale.dp(if (big) 48f else 40f)
    // dark glass discs (55–62 % black) with the TV's fine light rim and a soft drop shadow, so
    // they read over a bright frame; play / pause is the bigger, brighter-rimmed one
    Box(
        Modifier.press(0.9f, onClick = onClick).size(size)
            .shadow(if (big) 14.dp else 10.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
            .background(if (big) Color(0x9E000000) else Color(0x8C000000), CircleShape)
            .border(if (big) 1.5.dp else 1.dp, if (big) Color(0x66FFFFFF) else Color(0x33FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // crisp white icon on a subtle shadow
        if (g == Glyph.PLAY || g == Glyph.PAUSE) {
            PlayPauseIcon(g == Glyph.PAUSE, Color(0x4D000000), size * 0.46f, Modifier.offset(y = 1.dp))
            PlayPauseIcon(g == Glyph.PAUSE, Color.White, size * 0.46f)
        } else {
            GlyphIcon(g, Color(0x4D000000), Modifier.offset(y = 1.dp), size = size * 0.46f, stroke = 2.2.dp)
            GlyphIcon(g, Color.White, size = size * 0.46f, stroke = 2.2.dp)
        }
        if (number != null) Txt(number, LumenType.style(8.sp, FontWeight.ExtraBold, Color.White, shadow = TextShadowSoft))
    }
}

/** "[server mark] Direct Play · 4K HEVC · HDR10" (the TV's tech line: the server only as its mark). */
@Composable
private fun Tech(t: TechLine, kind: ServerKind) {
    val muted = LumenType.style(TvScale.sp(9.5f), FontWeight.SemiBold, Color(0xE6AEB6C4), shadow = TextShadowSoft)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (LocalServerMarks.current) { ServerMark(kind, size = 11.dp); Txt("  ", muted) }
        val methodColor = when (t.method) {
            PlayMethod.DIRECT_PLAY -> LumenColors.On
            PlayMethod.DIRECT_STREAM -> LumenColors.Accent
            PlayMethod.TRANSCODE -> Color(0xFFE5B45C)
        }
        Txt(t.method.label, muted.copy(color = methodColor, fontWeight = FontWeight.Bold))
        listOfNotNull(t.video, t.hdr).forEach { Txt(" · $it", muted) }
    }
}

/** The TV's chaptered scrubber (played white, track 25 % white, knob): drag to scrub, tap to jump. */
@Composable
private fun Scrubber(posMs: () -> Double, durMs: Long, chapters: List<Chapter>, modifier: Modifier, onScrub: (Long) -> Unit, onRelease: (Long) -> Unit) {
    var last by remember { mutableLongStateOf(0L) }
    fun at(x: Float, w: Int) = if (durMs <= 0 || w <= 0) 0L else ((x / w).coerceIn(0f, 1f) * durMs).toLong().coerceAtMost((durMs - 1000).coerceAtLeast(0))
    Canvas(
        modifier.height(30.dp)
            .pointerInput(durMs) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> last = at(o.x, size.width); onScrub(last) },
                    onDragEnd = { onRelease(last) },
                    onDragCancel = { onRelease(last) },
                    onHorizontalDrag = { c, _ -> last = at(c.position.x, size.width); onScrub(last) },
                )
            }
            .pointerInput(durMs) { detectTapGestures { o -> onRelease(at(o.x, size.width)) } },
    ) {
        val h = 4.dp.toPx()
        val y = size.height / 2 - h / 2
        val f = if (durMs > 0) (posMs() / durMs).toFloat().coerceIn(0f, 1f) else 0f
        val gap = 4.dp.toPx()
        val bounds = chapters.filter { durMs > 0 && it.startMs in 1 until durMs }.map { it.startMs.toFloat() / durMs }
        val edges = (listOf(0f) + bounds + listOf(1f)).distinct().sorted()
        for (i in 0 until edges.size - 1) {
            val x0 = edges[i] * size.width + if (i > 0) gap / 2 else 0f
            val x1 = edges[i + 1] * size.width - if (i < edges.size - 2) gap / 2 else 0f
            if (x1 <= x0) continue
            drawRoundRect(Color(0x40FFFFFF), Offset(x0, y), Size(x1 - x0, h), CornerRadius(h / 2))
            val fx = f * size.width
            if (fx > x0) drawRoundRect(Color.White, Offset(x0, y), Size(minOf(fx, x1) - x0, h), CornerRadius(h / 2))
        }
        drawCircle(Color.White, 7.dp.toPx(), Offset(f * size.width, size.height / 2))
    }
}

/** "31:12" / "1:04:22" (the TV player's [clockTime]). */
fun clock(ms: Long): String = clockTime(ms)

/** Landscape + hidden system bars while the player is open; restored on exit. */
@Composable
internal fun ImmersivePlayer() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        PhoneWindow.player(activity, true)
        onDispose { PhoneWindow.player(activity, false) }
    }
}
