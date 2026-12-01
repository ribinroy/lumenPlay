package com.ribin.lumenplay.ui.phone

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.theme.LumenColors

/*
 * Background blur for the phone layout's glass (frosted cards, panes, sheets, round buttons) —
 * CSS `backdrop-filter: blur()`. A screen records its background once into a GraphicsLayer
 * ([backdropSource]); each glass element draws that layer, offset to its own position, through
 * a RenderEffect blur and clipped to its shape ([backdropBlur]). The glass element references
 * the recorded layer, so it follows the background (scrolling, the drifting ambient glow)
 * without re-recording. Android 12+ (RenderEffect); older phones keep the plain translucent
 * glass. The TV layout never uses this.
 *
 * A glass element must not sit inside the source it blurs (it would draw itself): screens use
 * two sources — the ambient glow (for glass in the page) and the whole page (for sheets and
 * buttons floating above it).
 */

/** One recorded background and where it sits on screen. */
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** The backdrop glass inside the page blurs (the ambient glow). */
val LocalPageBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** The backdrop floating glass blurs (the whole page: sheets, round buttons). */
val LocalScreenBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Background blur is real on Android 12+ (RenderEffect). */
val blurSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Records this content as [b]'s background (it still draws normally). */
fun Modifier.backdropSource(b: Backdrop): Modifier = this
    .onGloballyPositioned { b.origin = it.positionInRoot() }
    .drawWithContent {
        b.layer.record { this@drawWithContent.drawContent() }
        drawLayer(b.layer)
    }

/**
 * Draws [b] (default: the page's backdrop) blurred by [radius] behind this element, clipped to
 * [shape]. A no-op without a backdrop or before Android 12.
 */
fun Modifier.backdropBlur(shape: Shape, radius: Dp = 24.dp, b: Backdrop? = null): Modifier = composed {
    val source = b ?: LocalPageBackdrop.current
    if (source == null || !blurSupported) return@composed this
    val blurred = rememberGraphicsLayer()
    var pos by remember { mutableStateOf(Offset.Zero) }
    this
        .onGloballyPositioned { pos = it.positionInRoot() }
        .drawBehind {
            val r = radius.toPx()
            blurred.renderEffect = BlurEffect(r, r, TileMode.Clamp)
            blurred.record {
                translate(source.origin.x - pos.x, source.origin.y - pos.y) { drawLayer(source.layer) }
            }
            val outline = shape.createOutline(size, layoutDirection, this)
            val path = Path().apply { addOutline(outline) }
            // the recorded background is see-through wherever the page has no fill of its own:
            // the app's solid background goes under the blurred copy, so the sharp page behind
            // the glass can't show through it (text behind a sheet stayed crisp)
            clipPath(path) { drawRect(LumenColors.Bg); drawLayer(blurred) }
        }
}
