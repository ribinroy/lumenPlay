package com.ribin.lumenplay.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.ui.theme.Motion

// The vertical stack of left-anchored carousels shared by Home, Search and Browse: rows sit
// at their own heights below an anchor line, and the whole stack slides (springRow) so the
// focused row's heading rests on that line. One Animatable read in graphicsLayer — a row
// move never relayouts.

/** Height of a row without cards of a [CardStyle] (people, landscape rows at scale 1). */
val PLAIN_ROW_PITCH = 156.dp

/**
 * Row tops (dp, from the anchor line) at each row's own height — a heading + carousel row
 * of that card style at [scale]; null = [PLAIN_ROW_PITCH]; [own]: a row that knows its height. One extra entry = the total.
 */
fun rowTops(styles: List<CardStyle?>, scale: Float, own: List<Dp?> = emptyList()): FloatArray {
    val tops = FloatArray(styles.size + 1)
    styles.forEachIndexed { r, st ->
        val pitch = own.getOrNull(r) ?: if (st == null) PLAIN_ROW_PITCH else railRowPitch(cardHeight(st, scale))
        tops[r + 1] = tops[r] + pitch.value
    }
    return tops
}

/**
 * The stack's scroll (px): starts at [targetPx] and springs to each new target. [key]
 * starts a fresh stack (e.g. a new grid generation) at its target without animating.
 */
@Composable
fun rememberRowScroll(targetPx: Float, key: Any? = Unit): Animatable<Float, AnimationVector1D> {
    val scrollY = remember(key) { Animatable(targetPx) }
    LaunchedEffect(targetPx, scrollY) { scrollY.animateTo(targetPx, Motion.springRow()) }
    return scrollY
}

/**
 * The stack's edge fades, for `drawWithCache` on its offscreen layer of [size]: left (x 14→36 dp),
 * top ([topH] px) and the bottom peek (40 dp). DstIn with alpha 1 is a no-op, so each mask only
 * covers its own edge band — a fraction of a full-area pass.
 */
internal class RowStackMask(size: Size, density: Float, topH: Float) {
    private val leftW = 36f * density
    private val botH = 40f * density
    private val left = Brush.horizontalGradient(
        0f to Color.Transparent, (14f / 36f) to Color.Transparent, (26f / 36f) to Color(0x59000000), 1f to Color.Black,
        startX = 0f, endX = leftW,
    )
    private val top = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = topH)
    private val bottom = Brush.verticalGradient(0f to Color.Black, 1f to Color(0x4D000000), startY = size.height - botH, endY = size.height)
    private val leftSize = Size(leftW, size.height)
    private val topSize = Size(size.width, topH)
    private val botSize = Size(size.width, botH)
    private val botAt = Offset(0f, size.height - botH)

    /** After the content. */
    fun draw(scope: DrawScope) = with(scope) {
        drawRect(left, size = leftSize, blendMode = BlendMode.DstIn)
        drawRect(top, size = topSize, blendMode = BlendMode.DstIn)
        drawRect(bottom, topLeft = botAt, size = botSize, blendMode = BlendMode.DstIn)
    }
}
