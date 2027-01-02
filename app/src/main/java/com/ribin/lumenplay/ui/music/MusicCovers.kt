package com.ribin.lumenplay.ui.music

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.ribin.lumenplay.core.music.CoverContrast
import com.ribin.lumenplay.core.music.MusicPic
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.dominantColor
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What a server is asked to scale a cover to: few sizes, so one file serves rows, tiles and pages alike. */
internal fun coverPx(px: Int): Int = when { px <= 130 -> 120; px <= 270 -> 240; px <= 540 -> 480; else -> 960 }

@Composable
private fun coverPx(size: Dp): Int = coverPx(with(LocalDensity.current) { size.roundToPx() })

/** No picture (or none that loads): the cards' gradient with a note, a person for artists. */
@Composable
private fun BoxScope.NoCover(round: Boolean, modifier: Modifier = Modifier) = BoxWithConstraints(
    modifier.matchParentSize().background(NoCoverBrush), contentAlignment = Alignment.Center,
) { MIcon(if (round) MGlyph.PERSON else MGlyph.NOTE, NoCoverInk, maxWidth * 0.4f) }

private val NoCoverBrush = Brush.linearGradient(listOf(Color(0xFF232C40), Color(0xFF131824)))
private val NoCoverInk = Color(0x47FFFFFF)

/** [NoCover] with its note as a picture of its own, [px] square: what the system shows of a song without one. */
internal fun noCoverBitmap(px: Int): Bitmap {
    val image = ImageBitmap(px, px)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(px.toFloat(), px.toFloat())) {
        drawRect(NoCoverBrush)
        inset(size.width * 0.3f) { MGlyph.NOTE.draw(this, NoCoverInk) }
    }
    return image.asAndroidBitmap()
}

/** A cover in a list or a grid, shown as the film cards show theirs: a shimmer until it is decoded, then it fades in and settles. */
@Composable
internal fun Cover(pic: MusicPic?, size: Dp, shape: Shape, modifier: Modifier = Modifier, round: Boolean = false, dim: Boolean = false) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val light = LocalLightweight.current
    val px = coverPx(size)
    val req = remember(pic, px, resolver) { resolver.music(ctx, pic, px) }
    var loaded by remember(req) { mutableStateOf(req == null) }
    var failed by remember(req) { mutableStateOf(req == null) }
    val reveal = animateFloatAsState(if (loaded) 1f else 0f, tween(Motion.T_REVEAL, easing = Motion.EaseOut), label = "cover")
    val faint by animateFloatAsState(if (dim) 0.28f else 1f, tween(Motion.T_FAST), label = "coverDim")
    Box(modifier.size(size).clip(shape).background(LumenColors.CardBase)) {
        if (!loaded) SkeletonBlock(Modifier.fillMaxSize(), radius = 0.dp, tone = LumenColors.CardBase)
        if (failed) NoCover(round, Modifier.graphicsLayer { alpha = faint })
        if (req != null && !failed) AsyncImage(
            req, null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val r = reveal.value
                alpha = r * faint
                val s = if (light) 1f else 1.08f - 0.08f * r
                scaleX = s; scaleY = s
            },
            onSuccess = { loaded = true }, onError = { failed = true; loaded = true },
        )
    }
}

@Stable
private class Layer(val pic: MusicPic?, val req: ImageRequest?, val dir: Int, seed: Boolean = false) {
    var ready by mutableStateOf(req == null)
    var failed by mutableStateOf(req == null)
    val t = Animatable(if (dir == 0) 1f else 0f)
    val reveal = Animatable(if (seed) 1f else 0f) // (a seed is in memory: whole from the first frame, as it comes flying)
}

/**
 * The playing song's cover. Another song's waits until it is decoded and then slides over the old one
 * ([dir]: 1 = from below, -1 = from above, 0 = it fades in over it). [seed]: the size of
 * a smaller copy that is there already, shown until the large one is. [there]: it was on screen a moment ago
 * (Now playing flies back to the bar): no fading in again.
 */
@Composable
internal fun SongCover(pic: MusicPic?, size: Dp, dir: Int, shape: Shape, modifier: Modifier = Modifier, seed: Dp? = null, there: Boolean = false) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val light = LocalLightweight.current
    // (on phones the picture springs into its place, as the names do)
    val push = LocalMusicUi.current?.phone != true
    val px = coverPx(size)
    val seedPx = seed?.let { coverPx(it) }
    val layers = remember(px) {
        mutableStateListOf<Layer>().apply {
            if (seedPx != null && seedPx < px) add(Layer(pic, resolver.music(ctx, pic, seedPx), 0, seed = true))
            add(Layer(pic, resolver.music(ctx, pic, px), 0, seed = there))
        }
    }
    val dirNow by rememberUpdatedState(dir)
    LaunchedEffect(pic, resolver) { if (layers.last().pic != pic) layers += Layer(pic, resolver.music(ctx, pic, px), if (light) 0 else dirNow) }
    val whole = if (!push) Modifier else Modifier.graphicsLayer {
        val s = layers.minOfOrNull { if (it.dir != 0 && it.ready) Roll.step(it.t.value) else 1f } ?: 1f
        scaleX = s; scaleY = s
    }
    Box(modifier.size(size).then(whole).clip(shape).background(LumenColors.CardBase)) {
        if (layers.none { it.ready }) SkeletonBlock(Modifier.fillMaxSize(), radius = 0.dp, tone = LumenColors.CardBase)
        layers.forEachIndexed { i, l ->
            key(l) {
                val over = layers.getOrNull(i + 1)?.takeIf { it.dir != 0 && it.ready }
                LaunchedEffect(l.ready) {
                    if (!l.ready) return@LaunchedEffect
                    if (l.dir != 0) { l.reveal.snapTo(1f); l.t.animateTo(1f, tween(if (push) Roll.SWAP_MS else Roll.IN_MS, easing = LinearEasing)) }
                    else l.reveal.animateTo(1f, tween(if (light) Motion.T_FADE else Motion.T_REVEAL, easing = Motion.EaseOut))
                    // everything under it is covered now
                    val at = layers.indexOf(l)
                    if (at > 0) layers.removeRange(0, at)
                }
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        val t = l.t.value
                        val gone = over?.let { if (push) (Roll.push(it.t.value) - Roll.PUSH) * it.dir else Roll.Out.transform((it.t.value * Roll.IN_MS / Roll.OUT_MS).coerceIn(0f, 1f)) * -it.dir } ?: 0f
                        translationY = this.size.height * ((if (push) Roll.push(t) else Roll.cover(t)) * l.dir + gone)
                        val s = if (l.dir != 0) (if (push) 1f else Roll.larger(t)) else if (light || i > 0) 1f else 1.08f - 0.08f * l.reveal.value
                        scaleX = s; scaleY = s
                        alpha = if (l.dir != 0) (if (l.ready) 1f else 0f) else l.reveal.value
                    },
                ) {
                    if (l.failed) NoCover(false)
                    if (l.req != null && !l.failed) AsyncImage(l.req, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { l.ready = true }, onError = { l.failed = true; l.ready = true })
                }
            }
        }
    }
}

/** [pic]'s colour as the ambient glow's or the bar's, dark enough for the text on it ([CoverContrast]). */
@Composable
internal fun coverColor(pic: MusicPic?, ground: CoverContrast.Ground): Color {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val c by produceState(known(pic) ?: LumenColors.DefaultAmbient, pic, resolver) { value = known(pic) ?: read(ctx, resolver, pic) ?: LumenColors.DefaultAmbient }
    return remember(c, ground) { Color(CoverContrast.tame(c.toArgb() and 0xFFFFFF, ground) or (0xFF shl 24)) }
}

/** The colour for a whole card, of [pic]'s ([CoverContrast.card]). */
@Composable
internal fun cardColor(pic: MusicPic?): Color {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val none = remember { cardTone(intArrayOf(LumenColors.DefaultAmbient.toArgb()), 1, 1) }
    val c by produceState(known(pic, CARD) ?: none, pic, resolver) {
        value = known(pic, CARD) ?: read(ctx, resolver, pic, CARD, 480) { b -> cardTone(IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, b.width, b.height) } ?: none
    }
    return c
}

private const val CARD = "card"
private fun cardTone(px: IntArray, w: Int, h: Int) = Color(CoverContrast.card(px, w, h) or (0xFF shl 24))

private fun colorKey(pic: MusicPic, use: String) = "$use:${pic.serverKey}:${pic.art.path}"
private fun known(pic: MusicPic?, use: String = "music"): Color? = pic?.let { CardColors.get(colorKey(it, use)) }

private suspend fun read(ctx: Context, resolver: ArtworkResolver, pic: MusicPic?, use: String = "music", size: Int = 120, of: (Bitmap) -> Color = { dominantColor(it) }): Color? {
    val req = resolver.music(ctx, pic ?: return null, size) ?: return null
    delay(80) // (songs skipped past cost nothing)
    val image = ctx.imageLoader.execute(req.newBuilder(ctx).allowHardware(false).build()).image
    val bmp: Bitmap = (image as? BitmapImage)?.bitmap ?: return null
    return withContext(Dispatchers.Default) { of(bmp) }.also { CardColors.put(colorKey(pic, use), it) }
}
