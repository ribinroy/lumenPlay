package com.ribin.lumenplay.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.flow.collectLatest

// ---------------------------------------------------------------------------------------------
// Skeleton loaders: placeholders shaped like the real content (cards at their real sizes, text
// bars where the titles sit) in a subtle dark-glass tone, with one slow soft highlight sweeping
// across the WHOLE screen (screen-space, so neighbouring blocks light up in sequence like one
// pane of glass). Cost model:
//  - one clock for the whole app ([SkeletonClock], provided at the root): a single frame loop
//    that runs only while at least one animated skeleton is on screen;
//  - each block draws a round-rect + the same round-rect with its own cached gradient brush,
//    the canvas translated so the brush slides: no per-frame allocation, no clip, no layer;
//  - the sweep position is read in draw only (a frame redraws, never recomposes);
//  - Lightweight mode: static blocks, the clock never runs.
// ---------------------------------------------------------------------------------------------

/** Shared sweep clock. [sweepX] = the highlight's left edge in root px (off-screen when resting). */
class SkeletonClock {
    internal val active = mutableIntStateOf(0)
    internal val sweepX = mutableFloatStateOf(OFF)

    companion object { internal const val OFF = -1e6f }
}

val LocalSkeletonClock = staticCompositionLocalOf<SkeletonClock?> { null }

/** Sweep timing: the band crosses the screen in [SWEEP_MS], then rests until [PERIOD_MS]. */
internal const val SWEEP_MS = 1500L
internal const val PERIOD_MS = 2300L
private val BAND = 220.dp

/**
 * Where the highlight band's left edge is at [timeMs] on a screen [screenW] px wide with a
 * band [bandW] px wide, or [SkeletonClock.OFF] while it rests between sweeps. Pure.
 */
internal fun sweepPosition(timeMs: Long, screenW: Float, bandW: Float): Float {
    val t = Math.floorMod(timeMs, PERIOD_MS)
    if (t >= SWEEP_MS) return SkeletonClock.OFF
    val f = t.toFloat() / SWEEP_MS
    return -bandW + f * (screenW + bandW)
}

/** Skeleton visibility: only while the first load runs and nothing real is there to show. */
fun skeletonVisible(loading: Boolean, hasContent: Boolean): Boolean = loading && !hasContent

/**
 * May row [row] fetch its art now? The focused row and the two below it (the first screen:
 * two rows + a peek) always; rows further away (composed ahead for smooth scrolling) only
 * once the first screen has settled ([warm]). Rows above the focused one were seen already.
 */
fun artLoadsNow(row: Int, activeRow: Int, warm: Boolean): Boolean = warm || row <= activeRow + 2

/**
 * Is row [row] composed now? Rows within [above] / [below] of the focused one are kept
 * composed for smooth scrolling, but until [ahead] (the first screen has had its first frames)
 * only the first screen is: the focused row, one above and two below.
 */
fun composedNow(row: Int, activeRow: Int, ahead: Boolean, above: Int, below: Int): Boolean {
    val up = if (ahead) above else minOf(1, above)
    val down = if (ahead) below else minOf(2, below)
    return row >= activeRow - up && row <= activeRow + down
}

/** Provides the app-wide [SkeletonClock]; place once at the root (inside LocalLightweight). */
@Composable
fun ProvideSkeletonClock(content: @Composable () -> Unit) {
    val clock = remember { SkeletonClock() }
    val light = LocalLightweight.current
    val density = LocalDensity.current
    val screenW = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val bandW = with(density) { BAND.toPx() }
    LaunchedEffect(clock, light, screenW, bandW) {
        if (light) { clock.sweepX.floatValue = SkeletonClock.OFF; return@LaunchedEffect }
        snapshotFlow { clock.active.intValue > 0 }.collectLatest { on ->
            if (!on) return@collectLatest
            while (true) {
                withFrameMillis { t ->
                    val x = sweepPosition(t, screenW, bandW)
                    // resting: write once, so idle frames invalidate nothing
                    if (x != clock.sweepX.floatValue) clock.sweepX.floatValue = x
                }
            }
        }
    }
    CompositionLocalProvider(LocalSkeletonClock provides clock, content = content)
}

/** Dark-glass skeleton tone over the app's near-black / ambient background. */
val SkeletonTone = LumenColors.Fill
private val HighlightColors = listOf(Color.Transparent, Color(0x12FFFFFF), Color(0x1CFFFFFF), Color(0x12FFFFFF), Color.Transparent)

/**
 * One skeleton block (card, text bar, button, avatar…). [radius] rounds it (use a large value
 * for pills / circles); [tone] its fill.
 */
@Composable
fun SkeletonBlock(modifier: Modifier, radius: Dp = 6.dp, tone: Color = SkeletonTone) {
    val clock = LocalSkeletonClock.current
    val animated = clock != null && !LocalLightweight.current
    if (animated) DisposableEffect(clock) {
        clock!!.active.intValue++
        onDispose { clock.active.intValue-- }
    }
    // this block's left edge in root px (updated on layout / scroll, not per frame)
    val x0 = remember { FloatArray(1) }
    Spacer(
        modifier
            .then(if (animated) Modifier.onGloballyPositioned { x0[0] = it.positionInRoot().x } else Modifier)
            .drawWithCache {
                val r = CornerRadius(radius.toPx().coerceAtMost(size.minDimension / 2f))
                val band = BAND.toPx()
                // gently slanted band in local coords 0…band; slid by translating the canvas
                val brush = Brush.linearGradient(HighlightColors, start = Offset(0f, 0f), end = Offset(band, band * 0.3f))
                onDrawBehind {
                    drawRoundRect(tone, cornerRadius = r)
                    if (!animated) return@onDrawBehind
                    val dx = clock!!.sweepX.floatValue - x0[0]
                    if (dx + band * 1.3f < 0f || dx > size.width) return@onDrawBehind
                    translate(left = dx) {
                        drawRoundRect(brush, topLeft = Offset(-dx, 0f), size = size, cornerRadius = r)
                    }
                }
            },
    )
}

/**
 * Shows [skeleton] while [visible]; when it turns false the skeleton fades out (in place) over
 * the real content, which fades / reveals in underneath with its own entry motion.
 */
@Composable
fun SkeletonFade(visible: Boolean, modifier: Modifier = Modifier, skeleton: @Composable () -> Unit) {
    val a = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible) { if (visible) a.snapTo(1f) else a.animateTo(0f, tween(SKELETON_FADE_MS)) }
    val shown by remember { derivedStateOf { a.value > 0f } }
    if (visible || shown) {
        // blocks never overlap → per-draw alpha is exact (no offscreen layer)
        Box(modifier.graphicsLayer { alpha = a.value; compositingStrategy = CompositingStrategy.ModulateAlpha }) { skeleton() }
    }
}

const val SKELETON_FADE_MS = 260

/** A text-line bar centred in a line box of [lineH] (so it sits where the glyphs would). */
@Composable
fun SkeletonLine(width: Dp, barH: Dp, lineH: Dp, modifier: Modifier = Modifier) {
    Box(modifier.height(lineH), contentAlignment = Alignment.CenterStart) {
        SkeletonBlock(Modifier.width(width).height(barH), radius = barH / 2)
    }
}

/**
 * The details block (Home / Browse, 110 dp tall at 48,68) while nothing is loaded yet:
 * source · title · meta · overview bars at the real lines' positions (see DetailsContent).
 */
@Composable
fun DetailsSkeleton(modifier: Modifier = Modifier) {
    Column(modifier) {
        SkeletonLine(46.dp, 7.dp, 14.dp)
        SkeletonLine(300.dp, 22.dp, 44.dp, Modifier.padding(top = 5.dp))
        SkeletonLine(210.dp, 9.dp, 18.dp, Modifier.padding(top = 4.dp))
        SkeletonLine(430.dp, 8.dp, 17.dp, Modifier.padding(top = 7.dp))
    }
}

/** A row of card placeholders ([count] × [cardW] × [cardH], [gap] apart, 12 dp radius like PosterCard). */
@Composable
fun SkeletonCardRow(count: Int, cardW: Dp, cardH: Dp, gap: Dp, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap)) {
        repeat(count) { SkeletonBlock(Modifier.width(cardW).height(cardH), radius = 12.dp) }
    }
}

/**
 * A carousel row as Home / Search lay it out: heading bar at the row top (RowHeading line),
 * cards from [railCardTop] below it, starting at [startX].
 */
@Composable
fun SkeletonRail(headingW: Dp, cardW: Dp, cardH: Dp, count: Int, startX: Dp, modifier: Modifier = Modifier) {
    Box(modifier) {
        SkeletonLine(headingW, 9.dp, 17.dp, Modifier.padding(start = startX))
        SkeletonCardRow(count, cardW, cardH, 12.dp, Modifier.offset(y = railCardTop(cardH)).padding(start = startX))
    }
}

/** A round avatar placeholder. */
@Composable
fun SkeletonCircle(size: Dp, modifier: Modifier = Modifier) {
    SkeletonBlock(modifier.size(size), radius = size / 2)
}
