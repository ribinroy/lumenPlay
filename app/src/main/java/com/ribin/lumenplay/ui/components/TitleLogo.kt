package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.TransformOrigin
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import coil.request.ImageRequest
import android.graphics.BlurMaskFilter
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import android.content.ComponentCallbacks2
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil.imageLoader
import coil.request.SuccessResult
import com.ribin.lumenplay.core.library.TitleLogo
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.core.library.MergedTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * A title's name that turns into its logo (clear logo / title art) once the logo has loaded
 * AND decoded — never a half-loaded image. A title with a logo never flashes its name: the box
 * stays empty while the logo loads, and the name shows only when the logo fails or takes longer
 * than [LOGO_WAIT_MS] (a later logo then swaps in with a short cross-fade). A title without a
 * logo shows its name at once. Home preloads the logos of the cards ahead ([LogoPrefetch]). [text] alone sets the size, so nothing around it moves;
 * the logo is drawn over that box: left-aligned, vertically centred on it, at most
 * [TitleLogo.HEIGHT_FACTOR] × its height tall and [maxWidth] wide, keeping its aspect, with a
 * soft drop shadow so a light (or dark) logo reads on the dark glass. A logo already decoded
 * once (this session) shows at once, without the fade. [name] stays the accessible label.
 *
 * [lineHeight] = one line of the name: the logo is at most [TitleLogo.HEIGHT_FACTOR] × that
 * (and × the real box, when that is smaller) tall. [versions] = the title's copies, primary first: the logo comes from the first that has one
 * (`TitleLogo.pick`). [active] = false while this content is leaving (Home's details swap): a
 * logo that finishes loading then is kept for later but not faded in.
 */
@Composable
fun TitleOrLogo(
    versions: List<MediaItem>,
    name: String,
    maxWidth: Dp,
    lineHeight: Dp,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    /** How much taller than the name's box the logo may be ([TitleLogo.HEIGHT_FACTOR]); Home's
     *  tight hero (source label above, meta line below) uses [TitleLogo.HOME_HEIGHT_FACTOR]. */
    heightFactor: Float = TitleLogo.HEIGHT_FACTOR,
    /** Logo at the top of the box instead of centred (Home: the space below it stays free). */
    topAligned: Boolean = false,
    /** Drawn over the logo's top-left corner while the logo shows (Home: the server mark). */
    badge: (@Composable () -> Unit)? = null,
    text: @Composable () -> Unit,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val resolver = LocalArtwork.current
    val light = LocalLightweight.current
    val boxW = with(density) { maxWidth.roundToPx() }
    val boxH = with(density) { (lineHeight * heightFactor).roundToPx() }
    val owner = remember(versions) { TitleLogo.pick(versions) }
    val request = remember(owner) {
        owner?.logo?.let { resolver.logo(ctx, owner.server, it) }
    }
    val cacheKey = request?.data as? String
    val cached = remember(cacheKey) { cacheKey?.let { LogoCache[it] } }
    var logo by remember(cacheKey) { mutableStateOf(cached) }
    // 1 = logo shown (already cached: no fade)
    val fade = remember(cacheKey) { Animatable(if (cached != null) 1f else 0f) }
    // A title with a logo: the name waits for it (up to [LOGO_WAIT_MS]), so the logo shows at once
    // when ready (no name flash, no fade); only a logo slower than that swaps in, animated.
    var waiting by remember(cacheKey) { mutableStateOf(cached == null && request != null) }
    val activeNow by rememberUpdatedState(active)
    LaunchedEffect(cacheKey) { if (waiting) { delay(LOGO_WAIT_MS); waiting = false } }
    LaunchedEffect(cacheKey) {
        if (request == null || cacheKey == null || logo != null) return@LaunchedEffect
        val ready = decodeLogo(ctx, request, cacheKey, density.density)
        if (ready == null) { waiting = false; return@LaunchedEffect }
        if (!activeNow) return@LaunchedEffect // stale: this title is leaving
        logo = ready
        if (waiting) { waiting = false; fade.snapTo(1f); return@LaunchedEffect }
        // late: the name fades out first, then the logo fades in rising into place (never both at once)
        fade.animateTo(1f, tween(if (light) 200 else 460, easing = Motion.EaseOut))
    }
    Box(modifier) {
        // name: gone in the first third of the swap; hidden while waiting out the grace
        Box(Modifier.graphicsLayer { alpha = if (waiting) 0f else 1f - (fade.value / 0.3f).coerceIn(0f, 1f) }) { text() }
        val l = logo
        if (l != null) {
            Spacer(
                Modifier
                    .matchParentSize()
                    .semantics { contentDescription = name; role = Role.Image }
                    .graphicsLayer {
                        val t = ((fade.value - 0.25f) / 0.75f).coerceIn(0f, 1f) // after the name has gone
                        alpha = t
                        if (t < 1f) {
                            val s = 0.97f + 0.03f * t
                            scaleX = s; scaleY = s
                            transformOrigin = TransformOrigin(0f, if (topAligned) 0f else 0.5f)
                            translationY = (1f - t) * 8.dp.toPx()
                        }
                    }
                    .drawBehind {
                        // a name set on two lines doesn't make the logo twice as tall
                        val maxH = minOf((size.height * heightFactor).roundToInt(), boxH)
                        val (_, h) = TitleLogo.fit(l.image.width, l.image.height, boxW, maxH)
                        val top = if (topAligned) 0 else ((size.height - h) / 2f).roundToInt()
                        drawLogo(l, boxW, maxH, top)
                    },
            )
        }
        if (l != null && badge != null) {
            Box(Modifier.graphicsLayer { alpha = fade.value }) { badge() }
        }
    }
}

/**
 * Draws [l] fitted into [boxW] × [maxH] px (keeping its aspect), left-aligned at [top], with its
 * drop shadow (a light glow behind a dark logo). Shared by [TitleOrLogo] and the screensaver.
 */
internal fun DrawScope.drawLogo(l: LoadedLogo, boxW: Int, maxH: Int, top: Int) {
    val (w, h) = TitleLogo.fit(l.image.width, l.image.height, boxW, maxH)
    if (w == 0) return
    val scale = w.toFloat() / l.image.width
    l.shadow?.let { s ->
        // a dark logo would vanish on the dark glass: a soft light glow behind it
        // instead of the drop shadow (light logos keep the shadow)
        val dy = if (l.dark) 0 else (SHADOW_DY * density).roundToInt()
        val ss = IntSize((s.width * scale).roundToInt(), (s.height * scale).roundToInt())
        val so = IntOffset((l.shadowOffset.x * scale).roundToInt(), top + (l.shadowOffset.y * scale).roundToInt() + dy)
        drawImage(s, dstOffset = so, dstSize = ss, colorFilter = if (l.dark) GlowTint else ShadowTint)
        if (l.dark) drawImage(s, dstOffset = so, dstSize = ss, colorFilter = GlowTint)
    }
    drawImage(l.image, dstOffset = IntOffset(0, top), dstSize = IntSize(w, h))
}

/**
 * Loads + decodes [request] (cached under [cacheKey]) into a ready-to-draw logo; null on failure.
 * One load per logo at a time: a preload and the title asking for the same logo share it (the
 * work runs in [LogoCache.scope], so a caller leaving doesn't cancel it for the other).
 */
private suspend fun decodeLogo(ctx: Context, request: ImageRequest, cacheKey: String, density: Float): LoadedLogo? {
    LogoCache[cacheKey]?.let { return it }
    val job = LogoCache.inflight.getOrPut(cacheKey) {
        val app = ctx.applicationContext
        LogoCache.scope.async {
            try {
                val loaded = runSuspendCatching { app.imageLoader.execute(request) }.getOrNull() as? SuccessResult
                val bmp = (loaded?.drawable as? BitmapDrawable)?.bitmap
                bmp?.let { withContext(Dispatchers.Default) { LoadedLogo.of(it, density) } }?.also { LogoCache.put(cacheKey, it) }
            } finally {
                LogoCache.inflight.remove(cacheKey)
            }
        }
    }
    return job.await()
}

/**
 * Home and the library grids: load the logos of the cards focus is heading to — the next
 * [AHEAD] in the direction of travel — so a card's logo is usually ready (cached) when focus reaches it.
 * Web twin: tv/web/src/ui/titleLogo.ts prefetchLogos.
 */
internal object LogoPrefetch {
    const val AHEAD = 3

    /** [titles] = the row / grid, [index] = the focused card, [step] = how focus moves through
     *  [titles]: +1 right, -1 left; on a grid ± its columns for down / up. */
    fun ahead(ctx: Context, resolver: ArtworkResolver, density: Float, titles: List<MergedTitle>, index: Int, step: Int) {
        if (step == 0) return
        for (n in 1..AHEAD) {
            val t = titles.getOrNull(index + step * n) ?: break
            val owner = TitleLogo.pick(t.versions) ?: continue
            val art = owner.logo ?: continue
            val request = resolver.logo(ctx, owner.server, art) ?: continue
            val key = request.data as? String ?: continue
            if (LogoCache[key] != null || LogoCache.inflight.containsKey(key)) continue
            LogoCache.scope.launch { decodeLogo(ctx, request, key, density) }
        }
    }
}

/**
 * [owner]'s logo loaded and decoded (the one request size, from this session's cache when
 * seen before); null when it has none or it fails. The screensaver waits for it, and prefetches
 * upcoming slides' logos through it.
 */
internal suspend fun loadTitleLogo(ctx: Context, resolver: ArtworkResolver, owner: MediaItem, density: Float): LoadedLogo? {
    val art = owner.logo ?: return null
    val request = resolver.logo(ctx, owner.server, art) ?: return null
    val key = request.data as? String ?: return null
    return decodeLogo(ctx, request, key, density)
}

/** A decoded logo + its blurred alpha (the drop shadow), both ready to draw. */
internal class LoadedLogo(
    val image: ImageBitmap,
    val shadow: ImageBitmap?,
    val shadowOffset: IntOffset,
    val dark: Boolean,
    /** Pixel bytes held (image + shadow): what [LogoCache] counts against its budget. */
    val byteCount: Int,
) {
    companion object {
        fun of(src: Bitmap, density: Float): LoadedLogo? {
            if (src.width <= 0 || src.height <= 0) return null
            // software copy (the request asks for one already): extractAlpha reads pixels
            val bmp = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) ?: return null else src
            val offset = IntArray(2)
            val shadow = runCatching {
                bmp.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(SHADOW_BLUR * density, BlurMaskFilter.Blur.NORMAL) }, offset)
            }.getOrNull()
            // upload once here (off the main thread), not at the first draw
            val image = bmp.asImageBitmap().also { it.prepareToDraw() }
            val bytes = bmp.allocationByteCount + (shadow?.allocationByteCount ?: 0)
            return LoadedLogo(image, shadow?.asImageBitmap()?.also { it.prepareToDraw() }, IntOffset(offset[0], offset[1]), TitleLogo.isDark(meanLuma(bmp)), bytes)
        }
    }
}

/**
 * Logos decoded this session (by URL): a title seen again shows its logo at once. Sized by
 * bytes, not entries: one logo (ARGB, up to ~1200 × 200) plus its blurred shadow can be a few
 * MB, so 32 entries could pin 15–35 MB on the 2 GB stick. The budget is 1/32 of the heap limit,
 * capped at 8 MB; [trimTitleLogoCache] empties it when the system asks for memory.
 */
private object LogoCache {
    private val maxBytes = (Runtime.getRuntime().maxMemory() / 32).coerceIn(2L shl 20, 8L shl 20).toInt()
    private val cache = object : LruCache<String, LoadedLogo>(maxBytes) {
        override fun sizeOf(key: String, value: LoadedLogo): Int = value.byteCount.coerceAtLeast(1)
    }
    /** Loads under way (main thread only), shared by every caller of [decodeLogo]. */
    val inflight = HashMap<String, Deferred<LoadedLogo?>>()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    operator fun get(key: String): LoadedLogo? = cache.get(key)
    fun put(key: String, value: LoadedLogo) { cache.put(key, value) }
    fun trim(level: Int) {
        when {
            // UI hidden or memory getting tight: the logos are cheap to decode again
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> cache.evictAll()
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> cache.trimToSize(maxBytes / 2)
        }
    }
}

/** Called from [com.ribin.lumenplay.LumenPlayApp.onTrimMemory]. */
internal fun trimTitleLogoCache(level: Int) = LogoCache.trim(level)

/**
 * Mean luminance (0..1) of the logo's visible pixels (alpha ≥ 50 %), on a ≤ 48 × 48 sample grid;
 * null when nothing is visible.
 */
private fun meanLuma(bmp: Bitmap): Float? {
    val stepX = maxOf(1, bmp.width / 48)
    val stepY = maxOf(1, bmp.height / 48)
    var sum = 0.0
    var n = 0
    var y = 0
    while (y < bmp.height) {
        var x = 0
        while (x < bmp.width) {
            val c = bmp.getPixel(x, y)
            if ((c ushr 24) >= 128) {
                sum += TitleLogo.luma((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
                n++
            }
            x += stepX
        }
        y += stepY
    }
    return if (n == 0) null else (sum / n).toFloat()
}

/** How long a title's name waits for its logo before showing after all (web titleLogo.ts LOGO_WAIT_MS). */
private const val LOGO_WAIT_MS = 4_000L
private val GlowTint = ColorFilter.tint(Color(0x80FFFFFF))
private const val SHADOW_BLUR = 6f
private const val SHADOW_DY = 2f
private val ShadowTint = ColorFilter.tint(Color(0x8C000000))
