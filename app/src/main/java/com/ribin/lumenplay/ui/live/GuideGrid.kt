package com.ribin.lumenplay.ui.live

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.livetv.GuideCell
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.livetv.LiveGuide
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion
import kotlin.math.floor

/** The guide's measures (TV canvas dp, or a phone's). */
@Immutable
class GuideDims(
    val rowH: Dp, val gap: Dp, val channelW: Dp, val perMinute: Dp, val rulerH: Dp,
    val title: TextStyle, val sub: TextStyle, val ruler: TextStyle, val radius: Dp, val pad: Dp,
)

/** Channel names beside the grid: the whole label on the TV, the logo alone on a phone. */
typealias GuideChannelCell = @Composable (row: Int, channel: LiveChannel, focused: Boolean) -> Unit

/**
 * The guide grid (channels × time) for the TV and phones. It follows [scrollX] / [scrollY] (px
 * from [LiveTvViewModel.baseMs] / the first row) in the layout phase only: a moving guide places
 * what is there, and composes again only when another hour or another channel comes near. Only
 * the rows and hours around the view exist. [focusRow] / [focusMs] = the TV's focus (−1 = none).
 */
@Composable
fun GuideGrid(
    vm: LiveTvViewModel,
    channels: List<LiveChannel>,
    clock: LiveClock,
    dims: GuideDims,
    scrollX: () -> Float,
    scrollY: () -> Float,
    /** Where the view comes to rest (labels are fitted to it once, not per frame). */
    settledX: () -> Float,
    focusRow: Int,
    focusMs: Long,
    modifier: Modifier = Modifier,
    onTap: ((row: Int, cell: GuideCell) -> Unit)? = null,
    channelCell: GuideChannelCell,
) {
    val density = LocalDensity.current
    val version by vm.live.guide.version.collectAsState()
    BoxWithConstraints(modifier) {
        val minutePx = with(density) { dims.perMinute.toPx() }
        val pxPerMs = minutePx / 60_000f
        val rowPx = with(density) { (dims.rowH + dims.gap).toPx() }
        val gridW = with(density) { (maxWidth - dims.channelW).toPx() }
        val bodyH = with(density) { (maxHeight - dims.rulerH).toPx() }
        val spanMs = (gridW / pxPerMs).toLong()
        val visible = (bodyH / rowPx).toInt() + 1
        val first by remember(rowPx, channels.size) { derivedStateOf { floor(scrollY() / rowPx).toInt().coerceIn(0, maxOf(0, channels.size - 1)) } }
        // the hours that exist: the page the view is in, one before and what is ahead
        val page by remember(pxPerMs) { derivedStateOf { floor(scrollX() / pxPerMs / LiveGuide.PAGE_MS).toLong().coerceAtLeast(0L) } }
        val from = vm.baseMs + (page - 1).coerceAtLeast(0L) * LiveGuide.PAGE_MS
        val to = minOf(vm.baseMs + (page + 2) * LiveGuide.PAGE_MS + spanMs, maxOf(vm.maxMs, vm.baseMs + LiveGuide.PAGE_MS))
        LaunchedEffect(first, page, channels, visible, version == 0, vm.nowMs / 60_000L) {
            vm.need(first, (first + visible).coerceAtMost(channels.size - 1), vm.baseMs + page * LiveGuide.PAGE_MS, vm.baseMs + page * LiveGuide.PAGE_MS + spanMs)
        }

        // ── ruler ──
        Box(Modifier.offset(x = dims.channelW).width(maxWidth - dims.channelW).height(dims.rulerH).clipToBounds()) {
            var t = from
            while (t < to) {
                val at = t
                key(at) {
                    Txt(clock.time(at), dims.ruler, Modifier.offset { IntOffset(((at - vm.baseMs) * pxPerMs - scrollX()).toInt(), 0) }.padding(start = 2.dp))
                }
                t += LiveGuide.STEP_MS
            }
        }
        Txt(clock.day(vm.baseMs + (settledX() / pxPerMs).toLong() + 60_000L, vm.nowMs), dims.ruler.copy(color = LumenColors.Text2), Modifier.width(dims.channelW - 8.dp))

        // ── rows ──
        Box(Modifier.offset(y = dims.rulerH).fillMaxSize().clipToBounds()) {
            for (row in (first - 1).coerceAtLeast(0)..(first + visible + 1).coerceAtMost(channels.size - 1)) {
                val c = channels[row]
                key(c.key) {
                    Box(Modifier.offset { IntOffset(0, (row * rowPx - scrollY()).toInt()) }.height(dims.rowH)) {
                        Box(Modifier.width(dims.channelW - 8.dp).fillMaxHeight(), contentAlignment = Alignment.CenterStart) { channelCell(row, c, row == focusRow) }
                        Box(Modifier.offset(x = dims.channelW).width(this@BoxWithConstraints.maxWidth - dims.channelW).fillMaxHeight().clipToBounds()) {
                            val cells = remember(version, row, from, to, channels) { vm.cells(row, from, to) }
                            cells.forEach { cell ->
                                key(cell.startMs) {
                                    GuideCellBox(
                                        cell, vm, clock, dims, pxPerMs, scrollX, settledX,
                                        focused = row == focusRow && focusMs >= cell.startMs && focusMs < cell.endMs,
                                        loaded = cell.program != null || vm.live.guide.loaded(row, cell.startMs),
                                        onTap = onTap?.let { f -> { f(row, cell) } },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // the now line
            Box(
                Modifier.offset(x = dims.channelW).fillMaxHeight().width(this@BoxWithConstraints.maxWidth - dims.channelW).clipToBounds(),
            ) {
                Box(Modifier.offset { IntOffset(((vm.nowMs - vm.baseMs) * pxPerMs - scrollX()).toInt(), 0) }.width(1.5.dp).fillMaxHeight().background(LumenColors.Accent.copy(alpha = 0.75f)))
            }
        }
    }
}

@Composable
private fun GuideCellBox(
    cell: GuideCell, vm: LiveTvViewModel, clock: LiveClock, dims: GuideDims, pxPerMs: Float,
    scrollX: () -> Float, settledX: () -> Float, focused: Boolean, loaded: Boolean, onTap: (() -> Unit)?,
) {
    val density = LocalDensity.current
    val startPx = (cell.startMs - vm.baseMs) * pxPerMs
    val widthPx = (cell.endMs - cell.startMs) * pxPerMs
    val w = with(density) { widthPx.toDp() } - dims.gap
    if (w <= 0.dp) return
    val on = cell.program != null && vm.nowMs >= cell.startMs && vm.nowMs < cell.endMs
    val rim = animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "cellRim")
    val shape = RoundedCornerShape(dims.radius)
    // the label stays in view when its programme began before the left edge
    val textW by remember(startPx, widthPx) { derivedStateOf { with(density) { (widthPx - (settledX() - startPx).coerceAtLeast(0f)).toDp() } - dims.gap - dims.pad * 2 } }
    val tap = if (onTap == null) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onTap)
    Box(
        Modifier.offset { IntOffset((startPx - scrollX()).toInt(), 0) }.width(w).fillMaxHeight()
            .clip(shape).background(if (on) LumenColors.Fill else LumenColors.Glass)
            .then(tap),
        contentAlignment = Alignment.CenterStart,
    ) {
        // the focus: the cards' white rim on brighter glass, faded in the draw phase
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = rim.value }.background(FocusFill, shape).border(1.5.dp, LumenColors.Rim, shape))
        if (textW > 14.dp) Column(Modifier.graphicsLayer { translationX = (scrollX() - startPx).coerceIn(0f, (widthPx - 1f).coerceAtLeast(0f)) }.padding(start = dims.pad).width(textW)) {
            val p = cell.program
            if (p == null) Txt(if (loaded) "No information" else "Loading…", dims.sub)
            else {
                Txt(p.title, dims.title)
                Txt(clock.range(p), dims.sub, Modifier.padding(top = 1.dp))
            }
        }
    }
}

private val FocusFill = Color(0x29FFFFFF)
