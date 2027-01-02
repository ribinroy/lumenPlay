package com.ribin.lumenplay.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import kotlin.math.roundToInt

/** Space between two badges of a card's top line (at the TV card's size). */
private val GAP = 3.dp

/**
 * A card's top line, for the TV and the phone card (web `.pc-top`): [lead] (NEW tag / watched
 * badge) on the left, the ♡ in the top right corner, the [marks] of its servers left of it. Marks
 * that don't fit beside both go under the ♡ ([marksPlace]). A ♡ that comes or goes fades, and the
 * marks slide to their new place (at once in Lightweight mode).
 */
@Composable
fun CardCorner(
    /** Whose card this is: another title starts in its final state, without the slide. */
    itemKey: String,
    favorite: Boolean,
    heartSize: Dp,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    lead: @Composable () -> Unit,
    marks: @Composable () -> Unit,
) = key(itemKey) {
    val lightweight = LocalLightweight.current
    // read only while placing / drawing: the slide doesn't recompose the card
    val heart = animateFloatAsState(if (favorite) 1f else 0f, if (lightweight) snap() else tween(Motion.T_UI, easing = Motion.EaseOut), label = "heart")
    val showHeart by remember { derivedStateOf { heart.value > 0f } }
    Layout(
        contents = listOf(
            lead,
            { if (favorite || showHeart) FavoriteBadge(Modifier.graphicsLayer { alpha = heart.value; val s = 0.6f + 0.4f * heart.value; scaleX = s; scaleY = s }, heartSize) },
            marks,
        ),
        modifier = modifier.fillMaxWidth(),
    ) { (leads, hearts, markList), constraints ->
        val loose = Constraints()
        val l = leads.firstOrNull()?.measure(loose)
        val h = hearts.firstOrNull()?.measure(loose)
        val m = markList.firstOrNull()?.measure(loose)
        val w = constraints.maxWidth
        val gap = (GAP * scale).roundToPx()
        val side = heartSize.roundToPx()
        val leadSize = IntSize(l?.width ?: 0, l?.height ?: 0)
        val marksSize = IntSize(m?.width ?: 0, m?.height ?: 0)
        val without = marksPlace(w, leadSize, 0, marksSize, gap)
        val with = marksPlace(w, leadSize, side, marksSize, gap)
        // (the line takes no more height than it has: nothing below it is laid out by it)
        layout(w, maxOf(leadSize.height, side, maxOf(without.y, with.y) + marksSize.height)) {
            l?.place(0, 0)
            m?.place(lerp(without.x.toFloat(), with.x.toFloat(), heart.value).roundToInt(), lerp(without.y.toFloat(), with.y.toFloat(), heart.value).roundToInt())
            h?.place(w - h.width, 0)
        }
    }
}

/**
 * Where the server marks go in a top line [width] wide (px), with a [heart] × [heart] ♡ in its
 * right corner (0 = none): left of the ♡ while they fit beside the [lead], else right-aligned under
 * the ♡, or under the lead too when that is tall (the watched badge with its marks) and in the way.
 */
internal fun marksPlace(width: Int, lead: IntSize, heart: Int, marks: IntSize, gap: Int): IntOffset {
    val leadRoom = if (lead.width > 0) lead.width + gap else 0
    val heartRoom = if (heart > 0) heart + gap else 0
    if (leadRoom + marks.width + heartRoom <= width) return IntOffset(width - heartRoom - marks.width, 0)
    val x = width - marks.width
    val besideLead = leadRoom + marks.width <= width || heartRoom >= lead.height + gap
    return IntOffset(x, if (heart > 0 && besideLead) heartRoom else maxOf(heartRoom, lead.height + gap))
}
