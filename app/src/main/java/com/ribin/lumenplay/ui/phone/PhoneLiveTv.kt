package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveGuide
import com.ribin.lumenplay.core.livetv.LiveProgram
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.live.ChannelLogo
import com.ribin.lumenplay.ui.live.GuideDims
import com.ribin.lumenplay.ui.live.GuideGrid
import com.ribin.lumenplay.ui.live.LiveClock
import com.ribin.lumenplay.ui.live.LiveProgress
import com.ribin.lumenplay.ui.live.LiveTvViewModel
import com.ribin.lumenplay.ui.live.LiveView
import com.ribin.lumenplay.ui.live.channelLabel
import com.ribin.lumenplay.ui.live.meta
import com.ribin.lumenplay.ui.live.rememberLiveClock
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

private val PhoneGuide = GuideDims(
    rowH = 58.dp, gap = 4.dp, channelW = 76.dp, perMinute = 3.4.dp, rulerH = 24.dp,
    title = LumenType.style(13.sp, FontWeight.Bold, LumenColors.Text),
    sub = LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted),
    ruler = LumenType.style(11.5.sp, FontWeight.Bold, LumenColors.Muted2),
    radius = 10.dp, pad = 9.dp,
)

/**
 * Live TV on phones: the TV screen's channels (what's on, what's next) and guide, by touch. A tap
 * on a channel watches it; a tap in the guide shows the programme first, with "Watch".
 */
@Composable
fun PhoneLiveTv(vm: LiveTvViewModel, onWatch: (LiveChannel) -> Unit) {
    val channels by vm.live.channels.collectAsState()
    val failed by vm.live.failed.collectAsState()
    val users by vm.users.collectAsState()
    val clock = rememberLiveClock()
    val dims = rememberDims()
    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    val list = channels.orEmpty()
    var picked by remember { mutableStateOf<Pair<LiveChannel, LiveProgram?>?>(null) }
    var pickedOpen by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.wake() }
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H + 4.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = dims.gutter), verticalAlignment = Alignment.CenterVertically) {
                        Txt("Live TV", PT.H1, Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiveView.entries.forEach { v -> FilterPill(v.label, selected = vm.view == v) { vm.view = v } }
                        }
                    }
                    when {
                        list.isEmpty() -> Column(Modifier.padding(horizontal = dims.gutter, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (channels == null && !failed) repeat(6) { Box(Modifier.fillMaxWidth().height(64.dp).background(LumenColors.Card, RoundedCornerShape(12.dp))) }
                            else Txt(if (failed) "Couldn't load the channels. Trying again…" else "Your server has no TV channels.", PT.Body, maxLines = 2)
                        }
                        vm.view == LiveView.CHANNELS -> Channels(vm, list, clock, dims, onWatch)
                        else -> Guide(vm, list, clock, dims, onWatch) { c, p -> picked = c to p; pickedOpen = true }
                    }
                }
            }
            TopBar(users)
            PhoneSheet(pickedOpen, picked?.second?.title ?: picked?.first?.name.orEmpty(), { pickedOpen = false }) {
                val (c, p) = picked ?: return@PhoneSheet
                Txt(channelLabel(c), PT.Source)
                Txt(meta(p, clock, vm.nowMs), PT.HeroMeta, Modifier.padding(top = 6.dp), maxLines = 2)
                p?.overview?.let { Txt(it, PT.Overview, Modifier.padding(top = 8.dp), maxLines = 8) }
                PillBtn("Watch ${c.name}", Modifier.padding(top = 18.dp), primary = true) { pickedOpen = false; onWatch(c) }
            }
        }
    }
}

@Composable
private fun Channels(vm: LiveTvViewModel, list: List<LiveChannel>, clock: LiveClock, dims: Dims, onWatch: (LiveChannel) -> Unit) {
    val state = rememberLazyListState()
    val version by vm.live.guide.version.collectAsState()
    ScrollToTopOnReselect(NavTab.LIVE) { state.animateScrollToItem(0) }
    LaunchedEffect(state, list, version == 0, vm.nowMs / 60_000L) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.let { (it.firstOrNull()?.index ?: 0) to (it.lastOrNull()?.index ?: 0) } }
            .collect { (a, b) -> vm.need(a, b, vm.nowMs, vm.nowMs + LiveGuide.PAGE_MS) }
    }
    LazyColumn(
        Modifier.fillMaxSize(), state,
        contentPadding = PaddingValues(start = dims.gutter, end = dims.gutter, top = 14.dp, bottom = 16.dp + LocalTabBarSpace.current),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(list, key = { _, c -> c.key }) { row, c ->
            val nn = remember(version, vm.nowMs, row, c.key) { LiveGuide.nowNext(vm.live.guide.programs(row), vm.nowMs) }
            Row(
                Modifier.fillMaxWidth().press(0.98f) { onWatch(c) }.background(LumenColors.Card, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ChannelLogo(c, 56.dp, 36.dp, text = PT.CardTitle)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Txt(channelLabel(c), PT.Small, Modifier.weight(1f, fill = false))
                        if (c.favorite) Txt("♥", PT.Small.copy(color = LumenColors.Favorite), Modifier.padding(start = 6.dp))
                    }
                    val now = nn.now
                    Txt(now?.title ?: if (vm.live.guide.loaded(row, vm.nowMs)) "No information" else "…", PT.RowHead.copy(color = if (now == null) LumenColors.Muted2 else LumenColors.Text), Modifier.padding(top = 2.dp))
                    if (now != null) Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        LiveProgress(LiveGuide.progress(now, vm.nowMs), Modifier.width(84.dp), 3.dp)
                        Txt("until ${clock.time(now.endMs)}", PT.CardSub, Modifier.padding(start = 9.dp))
                    }
                    nn.next?.let { Txt("${clock.time(it.startMs)}  ${it.title}", PT.CardSub.copy(color = LumenColors.Muted2), Modifier.padding(top = 4.dp)) }
                }
            }
        }
    }
}

/** The TV's grid, dragged: sideways through the hours, up and down through the channels. */
@Composable
private fun Guide(vm: LiveTvViewModel, list: List<LiveChannel>, clock: LiveClock, dims: Dims, onWatch: (LiveChannel) -> Unit, onPick: (LiveChannel, LiveProgram?) -> Unit) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().padding(top = 12.dp)) {
        val pxPerMs = with(density) { PhoneGuide.perMinute.toPx() } / 60_000f
        val rowPx = with(density) { (PhoneGuide.rowH + PhoneGuide.gap).toPx() }
        val left = dims.gutter
        val gridW = with(density) { (maxWidth - left - PhoneGuide.channelW).toPx() }
        val bodyH = with(density) { (maxHeight - PhoneGuide.rulerH - LocalTabBarSpace.current).toPx() }
        var x by rememberSaveable { mutableFloatStateOf(0f) }
        var y by rememberSaveable { mutableFloatStateOf(0f) }
        val minX = (vm.minMs - vm.baseMs) * pxPerMs
        val maxX = ((vm.maxMs - vm.baseMs) * pxPerMs - gridW).coerceAtLeast(minX)
        val maxY = (list.size * rowPx - bodyH).coerceAtLeast(0f)
        LaunchedEffect(minX, maxX, maxY) { x = x.coerceIn(minX, maxX); y = y.coerceIn(0f, maxY) }
        val across = rememberScrollableState { d -> val to = (x - d).coerceIn(minX, maxX); val used = x - to; x = to; used }
        val down = rememberScrollableState { d -> val to = (y - d).coerceIn(0f, maxY); val used = y - to; y = to; used }
        // labels are refitted every quarter of an hour, not at every pixel
        val quarter = 15 * 60_000L * pxPerMs
        val settled by remember(quarter) { derivedStateOf { (x / quarter).toInt() * quarter } }
        GuideGrid(
            vm, list, clock, PhoneGuide, { x }, { y }, { settled }, focusRow = -1, focusMs = 0L,
            modifier = Modifier.fillMaxSize().padding(start = left).scrollable(down, Orientation.Vertical).scrollable(across, Orientation.Horizontal),
            onTap = { row, cell -> list.getOrNull(row)?.let { onPick(it, cell.program) } },
        ) { _, c, _ ->
            Column(Modifier.fillMaxWidth().press(0.94f) { onWatch(c) }, horizontalAlignment = Alignment.CenterHorizontally) {
                ChannelLogo(c, 52.dp, 30.dp, text = PT.CardTitle)
                Txt(c.number ?: c.name, PT.CardSub, Modifier.padding(top = 2.dp))
            }
        }
    }
}
