package com.ribin.lumenplay.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.SuccessResult
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * The title backdrop: the focused title's landscape fanart in the top-right of Home and of the
 * Movies / Shows / Favorites grids (BrowseScreen), behind the details block, at ~30 % and faded
 * to nothing towards the text (left) and the rows (bottom). The web app draws the same
 * (tv/web/src/ui/titleBackdrop.ts): same box, stops, timings.
 *
 *  - Settles first: a focus move waits [BACKDROP_DEBOUNCE_MS] to load; a newer move cancels the
 *    wait and any load in flight (collectLatest → Coil cancels the request), so only the latest
 *    focused title's image ever appears.
 *  - Shown only once fully loaded AND decoded (Coil's execute returns a decoded bitmap), then
 *    cross-faded in over [FADE_IN_MS]; the previous one fades out. No backdrop / a failed load →
 *    the previous one fades out. A load slower than [BACKDROP_STALE_MS] fades the old one out,
 *    so a title is never shown under another title's art for long.
 *  - Direction of travel, as the details block (DetailsBlock): the new image slides in
 *    by [BACKDROP_SHIFT] from the side focus moved towards (230 ms); the old one slides out to the
 *    other side (170 ms): the details text's offset, durations and easing, under the longer
 *    cross-fade. Each layer is [BACKDROP_SHIFT] larger towards the screen edges (right, top), so
 *    a slide never opens a strip without art there. Lightweight mode: the cross-fade only.
 *  - Cost: the image + its two gradient masks render into one offscreen layer per backdrop,
 *    drawn once; the fade and the slide only change that layer's alpha / translation
 *    (RenderNode properties: no re-render, no recomposition). The focused title is read through
 *    [title] inside a snapshotFlow, so a focus move never recomposes the caller.
 *  - The image is the same 1280×720 server-scaled request Details uses for its backdrop (one
 *    Coil memory / disk cache entry for both).
 */

/** The box: the right two thirds of the 960×540 canvas, 16:9, from the very top. */
internal val BACKDROP_W = 640.dp
internal val BACKDROP_H = 360.dp
/** Request size (real px): Details' backdrop request, so both share Coil's cache entry. */
private const val REQ_W = 1280
private const val REQ_H = 720

/** Overall opacity of the art (the masks fade it further towards the text and the rows). */
internal const val BACKDROP_ALPHA = 0.3f
internal const val BACKDROP_DEBOUNCE_MS = 200L
internal const val BACKDROP_STALE_MS = 600L
private const val FADE_IN_MS = 360
private const val FADE_OUT_MS = 300
/** The slide, as the details block's: 12 dp, in 230 ms, out 170 ms (tween's default easing). */
internal val BACKDROP_SHIFT = 12.dp
private const val SLIDE_IN_MS = 230
private const val SLIDE_OUT_MS = 170

/**
 * Mask stops (fraction of the box → alpha), shared with the web app's CSS masks: transparent at
 * the left edge rising to full at 75 % (the details text sits over the faint part), and full
 * down to 42 % then fading out by the bottom (into the rows). The top is slightly softened so
 * the header's status icons stay crisp.
 */
internal val MASK_X = listOf(0f to 0f, 0.18f to 0.06f, 0.38f to 0.32f, 0.58f to 0.75f, 0.75f to 1f)
internal val MASK_Y = listOf(0f to 0.7f, 0.14f to 1f, 0.42f to 1f, 0.62f to 0.62f, 0.8f to 0.22f, 1f to 0f)

/** The art the backdrop shows for [t]: the first version's landscape backdrop (no poster fallback). */
internal fun backdropOf(t: MergedTitle?): Pair<MediaItem, Artwork>? {
    t ?: return null
    val item = t.primary.takeIf { it.backdrop != null } ?: t.versions.firstOrNull { it.backdrop != null } ?: return null
    return item to (item.backdrop ?: return null)
}

/**
 * Where a layer starts (entering) or ends (leaving) for a move of [travel], in units of [BACKDROP_SHIFT]:
 * the details block's axis ([slideAxis]): in from the side focus moved towards, out to the other.
 */
internal fun backdropSlide(travel: Travel, entering: Boolean): Pair<Int, Int> {
    val (dx, dy) = slideAxis(travel)
    return if (entering) dx to dy else -dx to -dy
}

/** One loaded backdrop and its own fade + slide. */
private class Layer(val key: String, val image: ImageBitmap, from: Pair<Int, Int>) {
    val alpha = Animatable(0f)
    val x = Animatable(from.first.toFloat())
    val y = Animatable(from.second.toFloat())
    var leaving = false
}

/**
 * The focused title's backdrop. [title] (and [travel], the move that changed it) are read only
 * inside a snapshotFlow (no recomposition of the caller). Off with Settings → Display → Backdrops.
 */
@Composable
fun TitleBackdrop(title: () -> MergedTitle?, modifier: Modifier = Modifier, travel: () -> Travel = { Travel.NONE }) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val enabled = LocalAppSettings.current.display.backdrops
    val light = LocalLightweight.current
    val titleNow by rememberUpdatedState(title)
    val travelNow by rememberUpdatedState(travel)
    val shiftPx = with(LocalDensity.current) { BACKDROP_SHIFT.roundToPx() }
    // bottom → top; at most a leaving one + the current one
    var layers by remember { mutableStateOf(emptyList<Layer>()) }
    // fades run outside the load flow: a newer focus move must never freeze one half-way
    val fades = rememberCoroutineScope()

    fun fadeOut(l: Layer, move: Travel) {
        if (l.leaving) return
        l.leaving = true
        if (!light) {
            val (tx, ty) = backdropSlide(move, entering = false)
            if (tx != 0) fades.launch { l.x.animateTo(tx.toFloat(), tween(SLIDE_OUT_MS)) }
            if (ty != 0) fades.launch { l.y.animateTo(ty.toFloat(), tween(SLIDE_OUT_MS)) }
        }
        fades.launch {
            try { l.alpha.animateTo(0f, tween(if (light) 160 else FADE_OUT_MS, easing = Motion.EaseOut)) }
            finally { layers = layers - l }
        }
    }
    fun fadeOutAll(move: Travel) = layers.forEach { fadeOut(it, move) }
    fun show(l: Layer, move: Travel) {
        fadeOutAll(move)
        // at most two still fading out under the new one (very fast moves)
        layers = (layers + l).takeLast(3)
        fades.launch { l.alpha.animateTo(1f, tween(if (light) 180 else FADE_IN_MS, easing = Motion.EaseOut)) }
        if (l.x.value != 0f) fades.launch { l.x.animateTo(0f, tween(SLIDE_IN_MS)) }
        if (l.y.value != 0f) fades.launch { l.y.animateTo(0f, tween(SLIDE_IN_MS)) }
    }

    LaunchedEffect(enabled, resolver) {
        // the move rides with the title it produced (both set in the same focus callback)
        snapshotFlow { (if (enabled) backdropOf(titleNow()) else null) to travelNow() }
            .map { (b, move) -> b?.let { (item, art) -> resolver.coil(ctx, item.server, art, REQ_W, REQ_H) } to move }
            .distinctUntilChanged { a, b -> a.first?.data == b.first?.data }
            .collectLatest { (req, move) ->
                val top = layers.lastOrNull { !it.leaving }
                if (req != null && top?.key == req.data.toString()) return@collectLatest
                delay(BACKDROP_DEBOUNCE_MS) // focus settles first; a newer move cancels this (and the load)
                if (req == null) { fadeOutAll(move); return@collectLatest }
                var stale: Job? = null
                try {
                    stale = fades.launch { delay(BACKDROP_STALE_MS); fadeOutAll(move) }
                    val res = ctx.imageLoader.execute(req) as? SuccessResult
                    val img = res?.let { runCatching { it.drawable.toBitmap().asImageBitmap() }.getOrNull() }
                    stale.cancel()
                    val from = if (light) 0 to 0 else backdropSlide(move, entering = true)
                    if (img == null) fadeOutAll(move) else show(Layer(req.data.toString(), img, from), move)
                } finally {
                    stale?.cancel()
                }
            }
    }

    Box(modifier) {
        layers.forEach { l ->
            key(l) {
                Box(
                    Modifier
                        .matchParentSize()
                        // BACKDROP_SHIFT larger towards the right and the top (the screen's edges): a
                        // layer sliding left / down never leaves a strip there without art
                        .layout { m, c ->
                            val p = m.measure(Constraints.fixed(c.maxWidth + shiftPx, c.maxHeight + shiftPx))
                            layout(c.maxWidth, c.maxHeight) { p.place(0, -shiftPx) }
                        }
                        .graphicsLayer {
                            // the image and its masks are rendered once into this layer; the
                            // fade and the slide only change the layer's alpha / translation
                            compositingStrategy = CompositingStrategy.Offscreen
                            alpha = l.alpha.value * BACKDROP_ALPHA
                            translationX = l.x.value * shiftPx
                            translationY = l.y.value * shiftPx
                        }
                        .drawWithCache {
                            val img = l.image
                            // ContentScale.Crop, centred
                            val k = maxOf(size.width / img.width, size.height / img.height)
                            val sw = (size.width / k).roundToInt().coerceIn(1, img.width)
                            val sh = (size.height / k).roundToInt().coerceIn(1, img.height)
                            val src = IntOffset((img.width - sw) / 2, (img.height - sh) / 2)
                            val dst = IntSize(size.width.roundToInt(), size.height.roundToInt())
                            // the masks span the box (the layer minus its extra strips) and clamp
                            // beyond it: full art to the right, the top's 0.7 above
                            val s = shiftPx.toFloat()
                            val maskX = Brush.horizontalGradient(*stops(MASK_X), startX = 0f, endX = size.width - s)
                            val maskY = Brush.verticalGradient(*stops(MASK_Y), startY = s, endY = size.height)
                            onDrawBehind {
                                drawImage(img, srcOffset = src, srcSize = IntSize(sw, sh), dstSize = dst)
                                drawRect(maskX, blendMode = BlendMode.DstIn)
                                drawRect(maskY, blendMode = BlendMode.DstIn)
                            }
                        },
                )
            }
        }
    }
}

private fun stops(s: List<Pair<Float, Float>>): Array<Pair<Float, Color>> =
    s.map { (at, a) -> at to Color.Black.copy(alpha = a) }.toTypedArray()
