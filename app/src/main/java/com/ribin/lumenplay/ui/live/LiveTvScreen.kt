package com.ribin.lumenplay.ui.live

import android.view.KeyEvent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ribin.lumenplay.core.livetv.GuideMove
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveGuide
import com.ribin.lumenplay.core.livetv.LiveProgram
import com.ribin.lumenplay.ui.browse.FilterChip
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.TopNav
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

private val BODY_TOP = 178.dp
private val ROW_H = 46.dp
private val ROW_GAP = 4.dp
private const val LIST_ROWS = 7
private const val GUIDE_ROWS = 6

private val TvGuide = GuideDims(
    rowH = ROW_H, gap = ROW_GAP, channelW = 172.dp, perMinute = 4.9.dp, rulerH = 20.dp,
    title = LumenType.style(11.5.sp, FontWeight.Bold, LumenColors.Text),
    sub = LumenType.style(9.sp, FontWeight.SemiBold, LumenColors.Muted),
    ruler = LumenType.style(10.sp, FontWeight.Bold, LumenColors.Muted2),
    radius = 10.dp, pad = 10.dp,
)
/** 960 − the left edge − the channel column, at [TvGuide]'s scale: how much of the evening is in view. */
private const val SPAN_MIN = (960f - 48f - 172f) / 4.9f
private const val SPAN_MS = (SPAN_MIN * 60_000f).toLong()

/**
 * Live TV on the TV: what the focus is on at the top, and below it the channels (what's on, what's
 * next) or the guide. The list and the guide are one focus target each and move their own focus
 * (core LiveGuide), so holding a direction only ever moves a picture that is already there.
 * CH + / CH − page through the channels; OK watches.
 */
@Composable
fun LiveTvScreen(vm: LiveTvViewModel, onWatch: (LiveChannel) -> Unit, onOpenTab: (NavTab) -> Unit) {
    val channels by vm.live.channels.collectAsState()
    val failed by vm.live.failed.collectAsState()
    val clock = rememberLiveClock()
    val sound = LocalNavSound.current
    val navFocus = remember { FocusRequester() }
    val chipFocus = remember { LiveView.entries.associateWith { FocusRequester() } }
    val body = remember { FocusRequester() }
    var inBody by remember { mutableStateOf(false) }
    val list = channels.orEmpty()

    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.wake() }
    LaunchedEffect(list.isNotEmpty()) {
        if (list.isEmpty()) navFocus.requestWhenAttached() else body.requestWhenAttached()
    }
    val visibleRows = if (vm.view == LiveView.CHANNELS) LIST_ROWS else GUIDE_ROWS
    LaunchedEffect(vm.focus.row, visibleRows, list.size) { vm.topRow = LiveGuide.topRow(vm.focus.row, vm.topRow, visibleRows, list.size) }

    Box(Modifier.fillMaxSize()) {
        AmbientGlow(LumenColors.DefaultAmbient, Modifier.fillMaxSize())
        HeaderLogo()
        TopNav(
            active = NavTab.LIVE, firstFocus = navFocus,
            onSelect = { t -> if (t == NavTab.LIVE) body.requestFocus() else onOpenTab(t) },
            onDown = { if (list.isNotEmpty()) chipFocus.getValue(vm.view).requestFocus() },
            onFocused = {},
        )
        Focused(vm, list.getOrNull(vm.focus.row), clock)

        Row(
            Modifier.align(Alignment.TopEnd).padding(end = Grid.EdgeX, top = 140.dp)
                .onPreviewKeyEvent { e ->
                    val k = e.nativeKeyEvent
                    if (k.action != KeyEvent.ACTION_DOWN) false
                    else when (k.keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> { body.requestFocus(); true }
                        KeyEvent.KEYCODE_DPAD_UP -> { navFocus.requestFocus(); true }
                        else -> false
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LiveView.entries.forEach { v ->
                FilterChip(v.label, Modifier.focusRequester(chipFocus.getValue(v)), selected = vm.view == v) { vm.view = v }
            }
        }

        if (list.isEmpty()) {
            Column(Modifier.offset(x = Grid.EdgeX, y = BODY_TOP)) {
                if (channels == null && !failed) repeat(5) { SkeletonBlock(Modifier.padding(bottom = ROW_GAP).width(864.dp).height(ROW_H), radius = 10.dp) }
                else Txt(if (failed) "Couldn't load the channels. Trying again…" else "Your server has no TV channels.", LumenType.Meta)
            }
            return@Box
        }

        val keys = remember { SelectKeyState() }
        Box(
            Modifier.offset(x = Grid.EdgeX, y = BODY_TOP).width(960.dp - Grid.EdgeX).height(540.dp - BODY_TOP)
                .semantics { list.getOrNull(vm.focus.row)?.let { contentDescription = channelLabel(it) } }
                .focusRequester(body)
                .onFocusChanged { inBody = it.isFocused }
                .onPreviewKeyEvent { e ->
                    val k = e.nativeKeyEvent
                    if (keys.handle(k, onClick = { list.getOrNull(vm.focus.row)?.let(onWatch) })) return@onPreviewKeyEvent true
                    if (k.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                    val before = vm.focus
                    val handled = when (k.keyCode) {
                        // (held at the top: stop there, the chips take a fresh press)
                        KeyEvent.KEYCODE_DPAD_UP -> { if (!vm.move(GuideMove.UP, SPAN_MS) && k.repeatCount == 0) chipFocus.getValue(vm.view).requestFocus(); true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { vm.move(GuideMove.DOWN, SPAN_MS); true }
                        KeyEvent.KEYCODE_DPAD_LEFT -> { if (vm.view == LiveView.GUIDE) vm.move(GuideMove.LEFT, SPAN_MS); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { if (vm.view == LiveView.GUIDE) vm.move(GuideMove.RIGHT, SPAN_MS); true }
                        KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { vm.focus = vm.focus.copy(row = (vm.focus.row - visibleRows).coerceAtLeast(0)); true }
                        KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { vm.focus = vm.focus.copy(row = (vm.focus.row + visibleRows).coerceAtMost(list.size - 1)); true }
                        else -> false
                    }
                    if (vm.focus != before) sound.play()
                    handled
                }
                .focusable(),
        ) {
            val light = LocalLightweight.current
            val rowPx = with(LocalDensity.current) { (ROW_H + ROW_GAP).toPx() }
            val pxPerMs = with(LocalDensity.current) { TvGuide.perMinute.toPx() } / 60_000f
            val y = remember { Animatable(vm.topRow * rowPx) }
            LaunchedEffect(vm.topRow, light) { val t = vm.topRow * rowPx; if (light) y.snapTo(t) else y.animateTo(t, Motion.springRow()) }
            if (vm.view == LiveView.CHANNELS) ChannelRows(vm, list, clock, inBody, rowPx) { y.value }
            else {
                // (one instance: the guide's cells skip on a focus move)
                val settled = remember(vm, pxPerMs) { { (vm.focus.viewMs - vm.baseMs) * pxPerMs } }
                val x = remember { Animatable(settled()) }
                LaunchedEffect(vm.focus.viewMs, light) { if (light) x.snapTo(settled()) else x.animateTo(settled(), Motion.springRow()) }
                GuideGrid(
                    vm, list, clock, TvGuide, { x.value }, { y.value }, settled,
                    focusRow = if (inBody) vm.focus.row else -1, focusMs = vm.focus.anchorMs, modifier = Modifier.fillMaxSize(),
                ) { _, c, focused -> GuideChannel(c, focused) }
            }
        }
    }
}

/** The programme (or channel) the focus is on. */
@Composable
private fun Focused(vm: LiveTvViewModel, c: LiveChannel?, clock: LiveClock) {
    val version by vm.live.guide.version.collectAsState()
    val p = remember(version, vm.focus, vm.view, vm.nowMs, c?.key) { if (c == null) null else vm.focusedProgram() }
    Box(Modifier.offset(x = Grid.EdgeX, y = 62.dp).width(640.dp).height(112.dp)) {
        if (c == null) Txt("Live TV", LumenType.HeroTitle.copy(fontSize = 27.sp), Modifier.padding(top = 14.dp))
        else Crossfade(c to p, animationSpec = tween(Motion.T_FADE), label = "liveFocus") { (ch, prog) ->
            Column {
                Txt(channelLabel(ch).uppercase(), LumenType.Source)
                Txt(prog?.title ?: ch.name, LumenType.HeroTitle.copy(fontSize = 25.sp), Modifier.padding(top = 1.dp))
                Txt(meta(prog, clock, vm.nowMs), LumenType.Meta.copy(fontSize = 12.sp), Modifier.padding(top = 2.dp))
                prog?.overview?.let { Txt(it.replace('\n', ' '), LumenType.Overview.copy(fontSize = 11.5.sp, lineHeight = 15.sp), Modifier.padding(top = 4.dp).width(560.dp), maxLines = 2) }
            }
        }
    }
}

/** "20:15 – 21:00 · 45 min · Episode name". */
internal fun meta(p: LiveProgram?, clock: LiveClock, nowMs: Long): String {
    if (p == null) return "No programme information"
    val day = clock.day(p.startMs, nowMs).takeIf { it != "Today" }
    return listOfNotNull(day, clock.range(p), "${((p.endMs - p.startMs) / 60_000L).coerceAtLeast(1)} min", p.episodeTitle).joinToString(" · ")
}

/** The channel list: logo and name, what is on with its progress, what comes next. */
@Composable
private fun ChannelRows(vm: LiveTvViewModel, list: List<LiveChannel>, clock: LiveClock, active: Boolean, rowPx: Float, y: () -> Float) {
    val version by vm.live.guide.version.collectAsState()
    val first by remember(rowPx, list.size) { derivedStateOf { (y() / rowPx).toInt().coerceIn(0, list.size - 1) } }
    LaunchedEffect(first, list, version == 0, vm.nowMs / 60_000L) { vm.need(first, (first + LIST_ROWS).coerceAtMost(list.size - 1), vm.nowMs, vm.nowMs + LiveGuide.PAGE_MS) }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        for (row in (first - 1).coerceAtLeast(0)..(first + LIST_ROWS + 1).coerceAtMost(list.size - 1)) {
            val c = list[row]
            key(c.key) {
                ChannelRow(vm, row, c, clock, version, loaded = vm.live.guide.loaded(row, vm.nowMs), focused = active && row == vm.focus.row, rowPx, y)
            }
        }
    }
}

/** One channel of the list, in its own scope: a focus move recomposes the two rows it is between. */
@Composable
private fun ChannelRow(vm: LiveTvViewModel, row: Int, c: LiveChannel, clock: LiveClock, version: Int, loaded: Boolean, focused: Boolean, rowPx: Float, y: () -> Float) {
    val nn = remember(version, vm.nowMs, row, c.key) { LiveGuide.nowNext(vm.live.guide.programs(row), vm.nowMs) }
    val rim = animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "chRim")
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.offset { IntOffset(0, (row * rowPx - y()).toInt()) }.width(864.dp).height(ROW_H).background(LumenColors.Glass, shape)) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = rim.value }.background(Color(0x29FFFFFF), shape).border(1.5.dp, LumenColors.Rim, shape))
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(c.number.orEmpty(), LumenType.style(12.sp, FontWeight.Bold, LumenColors.Muted), Modifier.width(34.dp))
            ChannelLogo(c, 48.dp, 28.dp)
            Row(Modifier.padding(start = 12.dp).width(170.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(c.name, LumenType.style(12.5.sp, FontWeight.Bold, LumenColors.Text), Modifier.weight(1f, fill = false))
                if (c.favorite) Txt("♥", LumenType.style(9.sp, FontWeight.Bold, LumenColors.Favorite), Modifier.padding(start = 6.dp))
            }
            Column(Modifier.padding(start = 12.dp).weight(1.25f)) {
                val now = nn.now
                Txt(now?.title ?: if (loaded) "No information" else "…", LumenType.style(12.sp, FontWeight.Bold, if (now == null) LumenColors.Muted2 else LumenColors.Text))
                if (now != null) Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    LiveProgress(LiveGuide.progress(now, vm.nowMs), Modifier.width(96.dp), 3.dp)
                    Txt("until ${clock.time(now.endMs)}", LumenType.style(9.5.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.padding(start = 9.dp))
                }
            }
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                nn.next?.let { n ->
                    Txt(clock.time(n.startMs), LumenType.style(9.5.sp, FontWeight.Bold, LumenColors.Muted2))
                    Txt(n.title, LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.padding(top = 1.dp))
                }
            }
        }
    }
}

@Composable
private fun GuideChannel(c: LiveChannel, focused: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(c.number.orEmpty(), LumenType.style(11.sp, FontWeight.Bold, LumenColors.Muted), Modifier.width(27.dp))
        ChannelLogo(c, 40.dp, 24.dp)
        Txt(c.name, LumenType.style(11.sp, FontWeight.Bold, if (focused) LumenColors.Text else LumenColors.Muted), Modifier.padding(start = 9.dp).weight(1f), maxLines = 2)
    }
}
