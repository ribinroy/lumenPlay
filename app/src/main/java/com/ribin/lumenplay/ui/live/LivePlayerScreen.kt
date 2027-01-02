package com.ribin.lumenplay.ui.live

import android.text.format.DateUtils
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.player.BarTarget
import com.ribin.lumenplay.ui.player.rememberBarGlide
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.livetv.LiveBar
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.SleepTimer
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.showing
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.player.Chip
import com.ribin.lumenplay.ui.player.KeepScreenOn
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.ui.player.NoticeToast
import com.ribin.lumenplay.ui.player.OsdGlass
import com.ribin.lumenplay.ui.player.PANEL_TOP
import com.ribin.lumenplay.ui.player.PlayerGlyph
import com.ribin.lumenplay.ui.player.RoundIcon
import com.ribin.lumenplay.ui.player.SheetRow
import com.ribin.lumenplay.ui.player.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import com.ribin.lumenplay.ui.theme.TextShadowTitle
import kotlinx.coroutines.delay

/** Sleep times for a channel: it has no end to wait for. */
internal val LIVE_SLEEP = listOf(SleepOption.OFF, SleepOption.M30, SleepOption.M60, SleepOption.M90)

/**
 * The live player's life with its screen (TV and phone): no music, the video layer up, and
 * out of sight the tuner is given back ([LivePlayerViewModel.onStop]). [onHome]: the sleep timer.
 */
@Composable
internal fun LiveLifecycle(vm: LivePlayerViewModel, ui: LivePlayerUi, onHome: () -> Unit) {
    val ctx = LocalContext.current
    val host = LocalVideoHost.current
    DisposableEffect(Unit) {
        val music = (ctx.applicationContext as LumenPlayApp).graph.music
        music.videoUp()
        onDispose { music.videoDown() }
    }
    DisposableEffect(host) {
        host?.active = !DemoMode.active
        onDispose { host?.player = null; host?.active = false; host?.zoom = false; host?.subtitleLift = 0f }
    }
    val player = vm.player
    LaunchedEffect(host, player) { host?.player = player }
    LaunchedEffect(host, vm.settings.subtitles) { host?.subtitles = vm.settings.subtitles }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> vm.onStart()
                Lifecycle.Event.ON_RESUME -> vm.onResume()
                Lifecycle.Event.ON_PAUSE -> vm.onPause()
                Lifecycle.Event.ON_STOP -> vm.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(ui.sleepExpired) { if (ui.sleepExpired) { delay(400); onHome() } }
}

/** What the controls show of the running stream, read four times a second at most. */
@Stable
internal class LivePulse {
    var nowMs by mutableLongStateOf(System.currentTimeMillis())
    var bar by mutableStateOf(LiveBar(0f, 0f, 1f))
    var live by mutableStateOf(true)
    var paused by mutableStateOf(false)
    /** How far behind the live picture. */
    var behindMs by mutableLongStateOf(0L)
    /** The bar's programme: how long it is, and which one (channel + start). */
    var barMs by mutableLongStateOf(1L)
    var barId = 0L
    var seekedAt = 0L
    /** Reads the stream again now (right after a seek, not up to 250 ms later). */
    var refresh: () -> Unit = {}
}

@Composable
internal fun rememberLivePulse(vm: LivePlayerViewModel, ui: LivePlayerUi, fast: Boolean): LivePulse {
    val pulse = remember { LivePulse() }
    pulse.refresh = {
        val now = System.currentTimeMillis()
        pulse.nowMs = now / 1000L * 1000L // (the labels: once a second)
        val on = vm.onAir(ui.row, now)
        pulse.barMs = (on.now?.let { it.endMs - it.startMs } ?: vm.endMs()).coerceAtLeast(1L)
        pulse.barId = (ui.channel?.key.hashCode().toLong() shl 32) xor (on.now?.startMs ?: 0L)
        pulse.seekedAt = vm.seekedAt
        pulse.bar = vm.bar(on, now)
        pulse.live = ui.phase != LivePhase.PLAYING || vm.isLive()
        pulse.behindMs = (vm.endMs() - vm.positionMs()).coerceAtLeast(0L)
        pulse.paused = vm.paused()
    }
    LaunchedEffect(vm, ui.row, ui.phase, fast, vm.seekedAt) {
        while (true) {
            pulse.refresh()
            delay(if (fast) 250L else 1000L)
            AppShown.await()
        }
    }
    // the guide runs on while watching
    LaunchedEffect(ui.row) { while (true) { vm.live.needAround(ui.row, System.currentTimeMillis()); delay(60_000L); AppShown.await() } }
    return pulse
}

private enum class LiveSlot { SLEEP, LAST, BACK, PLAY, FWD, LIVE, AUDIO, SUBS }
private enum class LiveSheet { SLEEP, AUDIO, SUBS }

private class Choice(val label: String, val tag: String?, val selected: Boolean?, val pick: () -> Unit)

/**
 * Watching a channel on the TV: the film player's controls, with a channel's rules.
 *  - ↑ / ↓ and CH + / CH − change the channel, controls up or not; the banner shows at once,
 *    the tuner follows when the pressing stops. "Last channel" jumps back to the one before.
 *  - OK shows the controls; ← / → walk them; ⏪ / ⏩ go back and forth in what the server kept
 *    since tuning in; "Live" returns to the newest picture.
 *  - Back closes a sheet, then the controls, then the channel.
 */
@Composable
fun LivePlayerScreen(vm: LivePlayerViewModel, onExit: () -> Unit, onHome: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val gone = remember { booleanArrayOf(false) }
    fun leave(how: () -> Unit) { if (!gone[0]) { gone[0] = true; how() } }
    LiveLifecycle(vm, ui) { leave(onHome) }
    val host = LocalVideoHost.current

    var visible by remember { mutableStateOf(true) }
    var touchedAt by remember { mutableIntStateOf(0) }
    var slot by remember { mutableStateOf(LiveSlot.PLAY) }
    var sheet by remember { mutableStateOf<LiveSheet?>(null) }
    var sheetRow by remember { mutableIntStateOf(0) }
    var pressed by remember { mutableStateOf(false) }
    var errorRow by remember { mutableIntStateOf(0) }
    val pulse = rememberLivePulse(vm, ui, fast = visible)
    KeepScreenOn(ui.phase == LivePhase.TUNING || (ui.phase == LivePhase.PLAYING && !pulse.paused))
    fun wake() { visible = true; touchedAt++ }

    LaunchedEffect(visible, touchedAt, ui.phase, pulse.paused, sheet, ui.channel?.key) {
        if (visible && ui.phase == LivePhase.PLAYING && !pulse.paused && sheet == null) { delay(4000); visible = false }
    }
    LaunchedEffect(ui.phase) { if (ui.phase == LivePhase.ERROR) { sheet = null; errorRow = 0 } }
    val osdOn = visible && ui.phase != LivePhase.ERROR
    LaunchedEffect(host, osdOn) { host?.subtitleLift = if (osdOn) (540f - PANEL_TOP + 14f) / 540f else 0f }

    val slots = buildList {
        add(LiveSlot.SLEEP); if (vm.hasLast) add(LiveSlot.LAST)
        add(LiveSlot.BACK); add(LiveSlot.PLAY); add(LiveSlot.FWD); add(LiveSlot.LIVE)
        if ((ui.stream?.audio?.size ?: 0) > 1) add(LiveSlot.AUDIO)
        if (!ui.stream?.subtitles.isNullOrEmpty()) add(LiveSlot.SUBS)
    }
    if (slot !in slots) slot = LiveSlot.PLAY
    val back = vm.settings.playback.seekBackSec
    val fwd = vm.settings.playback.seekForwardSec

    val rows: List<Choice> = when (sheet) {
        LiveSheet.SLEEP -> LIVE_SLEEP.map { o -> Choice(o.label(false), null, o == ui.sleep) { vm.setSleep(o) } }
        LiveSheet.AUDIO -> ui.stream?.audio.orEmpty().map { t -> TrackPicker.audioLabel(t).let { (a, b) -> Choice(a, b, t.id == ui.audio?.id) { vm.selectAudio(t) } } }
        LiveSheet.SUBS -> listOf(Choice("Off", null, ui.subtitle == null) { vm.selectSubtitle(null) }) +
            ui.stream?.subtitles.orEmpty().map { t -> TrackPicker.subtitleLabel(t).let { (a, b) -> Choice(a, b, t.id == ui.subtitle?.id) { vm.selectSubtitle(t) } } }
        null -> emptyList()
    }
    fun open(s: LiveSheet) { sheet = s; sheetRow = 0 }
    fun act() {
        when {
            ui.phase == LivePhase.ERROR -> if (errorRow == 0) vm.retry() else leave(onExit)
            sheet != null -> { rows.getOrNull(sheetRow)?.pick?.invoke(); sheet = null; wake() }
            !visible -> { slot = LiveSlot.PLAY; wake() }
            else -> {
                wake()
                when (slot) {
                    LiveSlot.SLEEP -> open(LiveSheet.SLEEP)
                    LiveSlot.LAST -> vm.lastChannel()
                    LiveSlot.BACK -> vm.seekBy(-back * 1000L)
                    LiveSlot.PLAY -> vm.togglePlay()
                    LiveSlot.FWD -> vm.seekBy(fwd * 1000L)
                    LiveSlot.LIVE -> vm.toLive()
                    LiveSlot.AUDIO -> open(LiveSheet.AUDIO)
                    LiveSlot.SUBS -> open(LiveSheet.SUBS)
                }
            }
        }
    }
    fun goBack() {
        when {
            sheet != null -> sheet = null
            ui.phase == LivePhase.PLAYING && visible -> visible = false
            else -> leave(onExit)
        }
    }
    fun move(code: Int): Boolean {
        val d = if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
        val vertical = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
        when {
            ui.phase == LivePhase.ERROR && !vertical -> Unit
            ui.phase == LivePhase.ERROR -> errorRow = (errorRow + d).coerceIn(0, 1)
            sheet != null -> { if (vertical) sheetRow = (sheetRow + d).coerceIn(0, rows.size - 1) }
            vertical -> { vm.zap(-d); wake() }
            !visible -> wake()
            else -> { slot = slots[(slots.indexOf(slot) + d).coerceIn(0, slots.size - 1)]; wake() }
        }
        return true
    }
    fun key(k: KeyEvent): Boolean {
        val code = k.keyCode
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) { if (k.action == KeyEvent.ACTION_UP) goBack(); return true }
        if (isSelectKey(code)) {
            if (k.action == KeyEvent.ACTION_DOWN) { if (k.repeatCount == 0) pressed = true } else if (pressed) { pressed = false; act() }
            return true
        }
        if (k.action != KeyEvent.ACTION_DOWN) return false
        return when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> move(code)
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_NEXT -> { sheet = null; vm.zap(1); wake(); true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { sheet = null; vm.zap(-1); wake(); true }
            KeyEvent.KEYCODE_LAST_CHANNEL -> { sheet = null; vm.lastChannel(); wake(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_SPACE -> { if (k.repeatCount == 0) vm.togglePlay(); wake(); true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (vm.paused()) vm.togglePlay(); wake(); true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (!vm.paused()) vm.togglePlay(); wake(); true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { vm.seekBy(-back * 1000L); wake(); true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { vm.seekBy(fwd * 1000L); wake(); true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { leave(onExit); true }
            else -> false
        }
    }

    BackHandler { goBack() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { key(it.nativeKeyEvent) }.focusable()) {
        LiveCover(ui)
        Spinner(ui.buffering && ui.phase != LivePhase.ERROR)
        val shown = remember { Animatable(1f) }
        LaunchedEffect(osdOn) { if (osdOn) shown.animateTo(1f, tween(180, easing = Motion.EaseOut)) else shown.animateTo(0f, tween(300, easing = Motion.EaseIn)) }
        if (osdOn || shown.value > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) {
            LiveOsd(vm, ui, pulse, slot.takeIf { osdOn && sheet == null }, pressed, back, fwd)
        }
        NoticeToast(ui.notice, ui.noticeId)
        Sheet(sheet, rows, sheetRow, pressed)
        ErrorSheet(ui.error.takeIf { ui.phase == LivePhase.ERROR }, ui.channel?.name, errorRow, pressed)
    }
}

/** Black until the channel's first picture (demo mode: a dusk instead of a picture). */
@Composable
internal fun BoxScope.LiveCover(ui: LivePlayerUi) {
    if (DemoMode.active) {
        Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(Color(0xFF14233A), Color(0xFF3B2A4E), Color(0xFF9A5A4A)))))
        return
    }
    val a by animateFloatAsState(if (ui.firstFrame) 0f else 1f, tween(if (ui.firstFrame) 320 else 1), label = "liveCover")
    if (a > 0.001f) Box(Modifier.matchParentSize().graphicsLayer { alpha = a }.background(Color.Black))
}

@Composable
private fun BoxScope.LiveOsd(vm: LivePlayerViewModel, ui: LivePlayerUi, pulse: LivePulse, slot: LiveSlot?, pressed: Boolean, back: Int, fwd: Int) {
    val clock = rememberLiveClock()
    val c = ui.channel
    val version by vm.live.guide.version.collectAsState()
    val nn = remember(version, ui.row, pulse.nowMs, ui.phase) { vm.onAir(ui.row, pulse.nowMs) }
    Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent))))
    Row(Modifier.offset(x = 48.dp, y = 26.dp).width(620.dp), verticalAlignment = Alignment.CenterVertically) {
        if (c != null) {
            ChannelLogo(c, 64.dp, 40.dp)
            Column(Modifier.padding(start = 14.dp)) {
                Txt(nn.now?.title ?: c.name, LumenType.style(22.sp, FontWeight.ExtraBold, Color.White, letterSpacing = (-0.2).sp, shadow = TextShadowTitle))
                Txt(listOfNotNull(channelLabel(c), nn.now?.episodeTitle).joinToString("  ·  "), LumenType.style(12.sp, FontWeight.SemiBold, Color(0xC7EEF1F6), shadow = TextShadowSoft), Modifier.padding(top = 2.dp))
            }
        }
    }
    Txt(clock.time(pulse.nowMs), LumenType.Clock, Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = 24.dp))

    val glass = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    Box(Modifier.offset(x = 24.dp, y = PANEL_TOP.dp).size(912.dp, (540f - PANEL_TOP + 24f).dp).background(OsdGlass.Fill, glass).border(1.dp, OsdGlass.EdgeRim, glass))
    LiveBarView(pulse, Modifier.offset(x = 48.dp, y = (PANEL_TOP + 21f).dp).size(864.dp, 12.dp))
    val small = LumenType.style(11.sp, FontWeight.Bold, Color(0xD9EEF1F6))
    Row(Modifier.offset(x = 48.dp, y = (PANEL_TOP + 36f).dp).width(864.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Txt(nn.now?.let { clock.range(it) } ?: "No programme information", small)
        nn.next?.let { Txt("Next  ${clock.time(it.startMs)}  ${it.title}", small.copy(color = Color(0xE6AEB6C4)), Modifier.width(420.dp).padding(start = 40.dp)) }
    }
    Row(Modifier.offset(x = 48.dp, y = (PANEL_TOP + 58f).dp).width(864.dp).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(PlayerGlyph.MOON, if (ui.sleep != SleepOption.OFF) SleepTimer.chipLabel(ui.sleep, ui.sleepLeftMs) else "Sleep", null, slot == LiveSlot.SLEEP, pressed && slot == LiveSlot.SLEEP, accent = ui.sleep != SleepOption.OFF)
            if (vm.hasLast) Chip(PlayerGlyph.SKIP_BACK, "Last channel", null, slot == LiveSlot.LAST, pressed && slot == LiveSlot.LAST)
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(PlayerGlyph.SKIP_BACK, back.toString(), false, slot == LiveSlot.BACK, pressed && slot == LiveSlot.BACK)
            RoundIcon(if (pulse.paused) PlayerGlyph.PLAY else PlayerGlyph.PAUSE, null, true, slot == LiveSlot.PLAY, pressed && slot == LiveSlot.PLAY)
            RoundIcon(PlayerGlyph.SKIP_FWD, fwd.toString(), false, slot == LiveSlot.FWD, pressed && slot == LiveSlot.FWD)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            LiveChip(pulse, focused = slot == LiveSlot.LIVE, pressed = pressed && slot == LiveSlot.LIVE)
            if ((ui.stream?.audio?.size ?: 0) > 1) ui.audio?.let { t -> TrackPicker.audioLabel(t).let { (a, b) -> Chip(PlayerGlyph.AUDIO, a, b, slot == LiveSlot.AUDIO, pressed && slot == LiveSlot.AUDIO) } }
            if (!ui.stream?.subtitles.isNullOrEmpty()) Chip(PlayerGlyph.SUBTITLES, ui.subtitle?.let { TrackPicker.subtitleLabel(it).first } ?: "Off", null, slot == LiveSlot.SUBS, pressed && slot == LiveSlot.SUBS)
        }
    }
}

/** The programme's bar: what the server kept, what was watched of it, and the live edge. */
@Composable
internal fun LiveBarView(pulse: LivePulse, modifier: Modifier, /** Where a finger holds the position. */ at: () -> Float? = { null }) {
    // after a seek it glides, as the film player's
    val glide = rememberBarGlide {
        val b = pulse.bar
        val to = at()?.coerceIn(b.from, b.live.coerceAtLeast(b.from))
        BarTarget(((to ?: b.position).toDouble() * pulse.barMs).toLong(), pulse.barId, pulse.seekedAt, exact = to != null)
    }
    Canvas(modifier) {
        val b = pulse.bar
        val h = 5.dp.toPx()
        val top = (size.height - h) / 2f
        val r = CornerRadius(h / 2f)
        fun part(from: Float, to: Float, c: Color) { if (to > from) drawRoundRect(c, Offset(from * size.width, top), Size((to - from) * size.width, h), r) }
        part(0f, 1f, Color(0x2EFFFFFF))
        part(b.from, b.live, Color(0x52FFFFFF))
        val position = (glide.value / pulse.barMs).toFloat().coerceIn(b.from, b.live.coerceAtLeast(b.from))
        part(b.from, position, Color.White)
        if (at() != null) drawCircle(Color.White, 8.dp.toPx(), Offset(position * size.width, size.height / 2f))
        // the live edge
        drawCircle(if (pulse.live) LumenColors.Danger else Color(0x99FFFFFF), 4.dp.toPx(), Offset((b.live * size.width).coerceIn(4.dp.toPx(), size.width - 4.dp.toPx()), size.height / 2f))
    }
}

/** "● Live" at the live picture; behind it "● Live −2:10": OK goes back to it. */
@Composable
private fun LiveChip(pulse: LivePulse, focused: Boolean, pressed: Boolean) {
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "liveF")
    val scale by animateFloatAsState(if (pressed) 0.96f else if (focused) 1.06f else 1f, Motion.springPress(), label = "liveS")
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }.height(30.dp)
            .background(lerp(LumenColors.Fill, Color.White, fill), shape).border(1.dp, lerp(LumenColors.Border, Color.White, fill), shape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(7.dp).background(if (pulse.live) LumenColors.Danger else LumenColors.Muted2, CircleShape))
        Txt(liveLabel(pulse), LumenType.style(11.sp, FontWeight.Bold, lerp(LumenTokens.Colors.Button, LumenColors.OnLight, fill)))
    }
}

internal fun liveLabel(pulse: LivePulse): String = if (pulse.live) "Live" else "Live  −${DateUtils.formatElapsedTime(pulse.behindMs / 1000L)}"

@Composable
private fun BoxScope.Sheet(which: LiveSheet?, rows: List<Choice>, row: Int, pressed: Boolean) {
    val pState = animateFloatAsState(if (which != null) 1f else 0f, tween(if (which != null) 200 else 160), label = "liveSheet")
    val p by pState
    // what it showed, while it fades out
    val kept = remember { arrayOf<Pair<LiveSheet, List<Choice>>?>(null) }
    if (which != null) kept[0] = which to rows
    val (title, list) = kept[0] ?: return
    if (!pState.showing()) return
    val state = rememberLazyListState()
    LaunchedEffect(row) { state.animateScrollToItem((row - 3).coerceAtLeast(0)) }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = p }.background(OsdGlass.Scrim))
    Column(
        Modifier.align(if (title == LiveSheet.SLEEP) Alignment.BottomStart else Alignment.BottomEnd).padding(horizontal = 48.dp).padding(bottom = 84.dp).width(280.dp)
            .graphicsLayer { alpha = p; translationY = (1f - p) * 24.dp.toPx() }
            .background(OsdGlass.Fill, OsdGlass.Shape).border(1.dp, OsdGlass.Rim, OsdGlass.Shape).padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Txt(when (title) { LiveSheet.SLEEP -> "SLEEP TIMER"; LiveSheet.AUDIO -> "AUDIO"; LiveSheet.SUBS -> "SUBTITLES" }, LumenType.Label, Modifier.padding(start = 8.dp, bottom = 8.dp))
        LazyColumn(Modifier.height((list.size.coerceAtMost(7) * 38).dp), state) {
            itemsIndexed(list) { i, r -> SheetRow(r.label, r.tag, focused = i == row, selected = r.selected, pressed = pressed && i == row, modifier = Modifier.padding(bottom = 2.dp)) }
        }
    }
}

@Composable
private fun BoxScope.ErrorSheet(message: String?, channel: String?, row: Int, pressed: Boolean) {
    if (message == null) return
    Column(
        Modifier.align(Alignment.Center).width(380.dp).background(OsdGlass.Fill, OsdGlass.Shape).border(1.dp, OsdGlass.Rim, OsdGlass.Shape).padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Txt(channel?.let { "Can't show $it" } ?: "Can't show this channel", LumenType.style(15.sp, FontWeight.ExtraBold, Color.White), Modifier.padding(start = 8.dp, bottom = 4.dp))
        Txt(message, LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 16.sp), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 14.dp), maxLines = 4)
        SheetRow("Try again", focused = row == 0, pressed = pressed && row == 0)
        SheetRow("Back", focused = row == 1, pressed = pressed && row == 1)
    }
}
