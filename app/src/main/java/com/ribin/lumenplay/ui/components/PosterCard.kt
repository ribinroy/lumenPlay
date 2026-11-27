package com.ribin.lumenplay.ui.components

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.collection.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Dominant poster colours, so revisiting a card never re-runs Palette. */
object CardColors {
    private val cache = LruCache<String, Int>(300)
    fun get(key: String): Color? = cache[key]?.let { Color(it) }
    fun put(key: String, c: Color) { cache.put(key, android.graphics.Color.argb((c.alpha * 255).toInt(), (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt())) }
}

/** LumenTV's ambient pick: vibrant → light vibrant → muted → dominant, on a 48×48 sample. */
fun dominantColor(bitmap: Bitmap, fallback: Color = LumenColors.DefaultAmbient): Color = runCatching {
    val p = Palette.from(bitmap).resizeBitmapArea(48 * 48).maximumColorCount(12).clearFilters().generate()
    val fb = android.graphics.Color.argb(255, (fallback.red * 255).toInt(), (fallback.green * 255).toInt(), (fallback.blue * 255).toInt())
    Color(p.getVibrantColor(p.getLightVibrantColor(p.getMutedColor(p.getDominantColor(fb)))))
}.getOrDefault(fallback)

val CARD_HEIGHT = 104.dp
private val CardShape = RoundedCornerShape(12.dp)

/**
 * A Home poster / thumbnail card (LumenTV `PosterCard`):
 * - fixed height, width from the art aspect (settles with springSize if the art differs);
 * - focus: 1.1× zoom (springFocus) + crisp 1.5 dp white rim (120 ms), no overlay, no glow;
 * - source badge top-right, fading out with the rim (hidden on the focused card);
 * - shimmer until the art decodes, then fade 0→1 + zoom 1.08→1.0 over 450 ms;
 * - full-height title scrim, progress bar, optional NEW tag;
 * - OK = [onClick] on key-up, hold ≥ 450 ms = [onLongPress] (manual timing);
 * - dominant colour → [onColor] (Palette off the main thread, cached).
 */
@Composable
fun PosterCard(
    item: MediaItem,
    style: CardStyle,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    initiallyFocused: Boolean = false,
    enterDelayMs: Int = -1,
    showBadge: Boolean = true,
    height: Dp = CARD_HEIGHT,
    /** Override the label (e.g. episode rows show the episode name, not the show). */
    label: String? = null,
    subLabel: String? = null,
    onFocused: () -> Unit = {},
    onColor: (Color) -> Unit = {},
    onClick: () -> Unit = {},
    onLongPress: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val lightweight = LocalLightweight.current
    val resolver = LocalArtwork.current
    val onFocusedNow by rememberUpdatedState(onFocused)
    val onColorNow by rememberUpdatedState(onColor)

    var focused by remember { mutableStateOf(initiallyFocused) }
    var pressed by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }

    // zoom: starts at 1.1 when restoring focus (no re-pop on Back)
    val zoom = remember { Animatable(if (initiallyFocused) 1.1f else 1f) }
    LaunchedEffect(focused, pressed) {
        val target = when {
            focused && pressed -> 1.1f * 0.96f
            focused -> 1.1f
            else -> 1f
        }
        if (pressed) zoom.animateTo(target, tween(70)) else zoom.animateTo(target, Motion.springFocus())
    }
    val rim by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST, easing = LinearEasing), label = "rim")
    val dim by animateFloatAsState(if (dimmed && !focused) 0.72f else 1f, tween(180), label = "dim")

    // first-appearance stagger (rows entering): translateY 8 dp → 0 + alpha
    val enter = remember { Animatable(if (enterDelayMs >= 0) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (enterDelayMs >= 0) { delay(enterDelayMs.toLong()); enter.animateTo(1f, tween(320, easing = Motion.EaseOut)) }
    }

    val art = remember(item.key, style) { cardArt(item, style) }
    var aspect by remember(item.key, style) { mutableFloatStateOf(styleAspect(style)) }
    val width by animateDpAsState(height * aspect, Motion.springSize(), label = "cardW")

    var cardColor by remember(item.key) { mutableStateOf(CardColors.get(item.key)) }
    LaunchedEffect(focused, cardColor) { if (focused) cardColor?.let { onColorNow(it) } }
    val scope = rememberCoroutineScope()

    Box(
        modifier
            .width(width)
            .height(height)
            .graphicsLayer {
                val z = zoom.value
                scaleX = z; scaleY = z
                alpha = dim * enter.value
                translationY = (1f - enter.value) * 8.dp.toPx()
            }
            .onFocusChanged {
                val f = it.isFocused
                if (f != focused) {
                    focused = f
                    if (f) onFocusedNow()
                }
                if (!f) pressed = false
            }
            .onKeyEvent { e -> keys.handle(e.nativeKeyEvent, onClick, onLongPress) { pressed = it } }
            .focusable()
            .clip(CardShape)
            .background(LumenColors.CardBase),
    ) {
        val request = remember(item.key, style, art) {
            val (w, h) = with(density) {
                // ask the server for the zoomed on-screen size, so the 1.1× card stays sharp
                val hp = (height * 1.1f).roundToPx()
                (hp * styleAspect(style)).toInt() to hp
            }
            resolver.coil(ctx, item.server, art, w, h, forPalette = true)
        }
        var loaded by remember(request) { mutableStateOf(request == null) }
        var failed by remember(request) { mutableStateOf(request == null) }
        val reveal by animateFloatAsState(if (loaded) 1f else 0f, tween(Motion.T_REVEAL, easing = Motion.EaseOut), label = "reveal")
        if (reveal < 1f && !failed) Shimmer(Modifier.fillMaxSize())
        if (failed) FallbackArt(item)
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    alpha = reveal
                    val s = if (lightweight) 1f else 1.08f - 0.08f * reveal
                    scaleX = s; scaleY = s
                },
                onSuccess = { st ->
                    (st.result.drawable as? BitmapDrawable)?.bitmap?.let { bmp ->
                        if (bmp.height > 0) {
                            val a = bmp.width.toFloat() / bmp.height
                            // adopt the real art ratio only when it clearly differs from the row's shape
                            if (kotlin.math.abs(a - styleAspect(style)) / styleAspect(style) > 0.15f) aspect = a.coerceIn(0.6f, 1.85f)
                        }
                        if (cardColor == null) scope.launch {
                            val c = withContext(Dispatchers.Default) { dominantColor(bmp) }
                            CardColors.put(item.key, c)
                            cardColor = c
                        }
                    }
                    loaded = true
                },
                onError = { failed = true; loaded = true },
            )
        }
        // full-height scrim (transparent top → dark bottom): no band edge
        Box(Modifier.matchParentSize().background(ScrimBrush))
        if (Format.isNew(item)) NewTag(Modifier.align(Alignment.TopStart).padding(top = 7.dp, start = 7.dp))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 8.dp, bottom = 9.dp)) {
            Txt(label ?: Format.cardTitle(item), LumenType.CardTitle)
            (subLabel ?: Format.cardSub(item, long = style == CardStyle.LANDSCAPE))?.let { Txt(it, LumenType.CardSub, Modifier.padding(top = 2.dp)) }
        }
        if (showBadge && rim < 0.999f) {
            SourceBadge(item.server.kind, Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp).graphicsLayer { alpha = 1f - rim })
        }
        val progress = item.progress
        if (progress > 0f) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x38FFFFFF))) {
                Box(Modifier.fillMaxWidth(progress).height(3.dp).background(Color.White))
            }
        }
        if (rim > 0.001f) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = rim }.border(1.5.dp, Color(0xF2FFFFFF), CardShape))
        }
    }
}

private val ScrimBrush = Brush.verticalGradient(
    0f to Color.Transparent, 0.52f to Color.Transparent, 1f to Color(0xE6000000),
)

@Composable
private fun NewTag(modifier: Modifier) {
    Box(modifier.height(14.dp).background(LumenColors.Accent, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
        Txt("NEW", LumenType.style(7.5.sp, FontWeight.ExtraBold, LumenColors.OnLight, letterSpacing = 0.6.sp))
    }
}

/** No art (or it failed): a calm gradient so the card still reads as a card. */
@Composable
private fun FallbackArt(item: MediaItem) {
    val c = CardColors.get(item.key) ?: Color(0xFF26324A)
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(c, c.copy(alpha = 0.45f), LumenColors.CardBase))))
}

/** Shimmer placeholder: a soft highlight sweeping every 1100 ms while art loads. */
@Composable
fun Shimmer(modifier: Modifier = Modifier) {
    val tr = rememberInfiniteTransition(label = "shimmer")
    val x = tr.animateFloat(-1f, 2f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "x")
    Box(
        modifier.background(LumenColors.CardBase).drawBehind {
            val w = size.width
            val p = x.value
            drawRect(
                Brush.linearGradient(
                    colors = ShimmerColors,
                    start = Offset(p * w, 0f),
                    end = Offset((p + 0.6f) * w, size.height),
                ),
            )
        },
    )
}

private val ShimmerColors = listOf(Color.Transparent, Color(0x1AFFFFFF), Color.Transparent)
