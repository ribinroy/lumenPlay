package com.ribin.lumenplay.ui.screensaver

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import android.content.Context
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil.imageLoader
import coil.request.SuccessResult
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.KenBurns
import com.ribin.lumenplay.core.library.KenBurnsMove
import com.ribin.lumenplay.core.library.ScreensaverPlaylist
import com.ribin.lumenplay.core.library.ScreensaverSlide
import com.ribin.lumenplay.core.library.ScreensaverTiming
import com.ribin.lumenplay.core.prefs.ClockFormat
import com.ribin.lumenplay.core.weather.Sky
import com.ribin.lumenplay.data.WeatherSource
import com.ribin.lumenplay.data.demo.DemoMode
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import com.ribin.lumenplay.core.library.TitleLogo
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.LoadedLogo
import com.ribin.lumenplay.ui.components.drawLogo
import com.ribin.lumenplay.ui.components.loadTitleLogo
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import java.text.SimpleDateFormat
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Date
import java.util.Locale

/**
 * Idle tracking for the ambient screensaver. MainActivity feeds every key / scroll through
 * [onKey] / [onInput]: input resets the idle clock, and while the screensaver shows, the key
 * that wakes it is swallowed (down, repeats and up) so it never also triggers an action.
 */
object Idle {
    @Volatile var lastInputAt: Long = SystemClock.uptimeMillis()
        private set
    val asleep = MutableStateFlow(false)
    private val swallowing = HashSet<Int>()

    fun onInput() {
        lastInputAt = SystemClock.uptimeMillis()
        asleep.value = false
    }

    /** True = consume [event] (it woke the screensaver, or is the rest of that key press). */
    fun onKey(event: KeyEvent): Boolean {
        lastInputAt = SystemClock.uptimeMillis()
        val code = event.keyCode
        return when {
            event.action == KeyEvent.ACTION_DOWN && asleep.value -> { asleep.value = false; swallowing += code; true }
            event.action == KeyEvent.ACTION_DOWN -> code in swallowing && event.repeatCount > 0
            event.action == KeyEvent.ACTION_UP -> swallowing.remove(code)
            else -> false
        }
    }

    fun wake() { asleep.value = false }
}

/**
 * Starts the screensaver after Settings → Display → Screensaver of no input while [enabled]
 * (Home / Movies / Shows only — never during playback), and draws it on top. Only runs while
 * the activity is RESUMED. [onCovered]: true while the screensaver fully hides the app, so
 * the screens underneath can skip drawing.
 */
@Composable
fun BoxScope.ScreensaverHost(enabled: Boolean, onCovered: (Boolean) -> Unit) {
    val delayChoice = LocalAppSettings.current.display.screensaver
    val idleMs = DemoMode.screensaverMs
        ?: ScreensaverTiming.idleMs(delayChoice, BuildConfig.SCREENSAVER_DEBUG_SECONDS)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(enabled, idleMs, owner) {
        if (!enabled || idleMs == null) { Idle.wake(); return@LaunchedEffect }
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                Idle.onInput() // (re)entering counts as activity
                while (true) {
                    val wait = Idle.lastInputAt + idleMs - SystemClock.uptimeMillis()
                    if (wait > 0) { delay(wait); continue }
                    Idle.asleep.value = true
                    Idle.asleep.first { !it }
                }
            } finally {
                Idle.wake()
            }
        }
    }
    val asleep by Idle.asleep.collectAsState()
    // stays composed while fading out
    var shown by remember { mutableStateOf(false) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(asleep) {
        if (asleep) {
            shown = true
            alpha.animateTo(1f, tween(1200, easing = LinearEasing))
            onCovered(true)
        } else {
            onCovered(false)
            alpha.animateTo(0f, tween(260))
            shown = false
        }
    }
    if (shown) {
        Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) { Screensaver() }
    }
}

/** A slide ready to show: its decoded backdrop, and its title logo (loading or done; null = none). */
private class Prepared(val slide: ScreensaverSlide, val image: ImageBitmap, val logo: Deferred<LoadedLogo?>?)

@Stable
private class Layer(val slide: ScreensaverSlide, val image: ImageBitmap, val logo: Deferred<LoadedLogo?>?, val move: KenBurnsMove) {
    val alpha = Animatable(0f)
    val progress = Animatable(0f)
    /** 1 = caption shown; fades to 0 as soon as the next slide starts (never two titles at once). */
    val captionOut = Animatable(1f)
}

/** Full-screen ambient slideshow: one backdrop at a time, Ken-Burns drift, cross-fade every 12 s. */
@Composable
private fun Screensaver() {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val lightweight = LocalLightweight.current
    val density = LocalDensity.current
    val logoBox = with(density) { IntSize(LOGO_MAX_W.roundToPx(), LOGO_MAX_H.roundToPx()) }
    val slides = remember { ScreensaverPlaylist.build((ctx.applicationContext as LumenPlayApp).graph.snapshot.value) }
    // at most two layers (showing + fading in); every transform is a graphicsLayer property
    val layers = remember { mutableStateListOf<Layer>() }

    LaunchedEffect(slides) {
        if (slides.isEmpty()) return@LaunchedEffect
        // start somewhere different each time
        var i = (SystemClock.uptimeMillis() / 1000L % slides.size).toInt()
        var shownCount = 0
        // a slide's logo loads alongside its backdrop (one slide ahead), and the one after that is
        // prefetched too, so a caption rarely waits for its logo
        val logoOf = { index: Int ->
            val slide = slides[((index % slides.size) + slides.size) % slides.size]
            slide.logo?.let { owner -> async { loadTitleLogo(ctx, resolver, owner, logoBox.width, logoBox.height, density.density) } }
        }
        var next = load(ctx, resolver, slides, i, logoOf)
        while (true) {
            val cur = next
            if (cur == null) { delay(5_000); next = load(ctx, resolver, slides, ++i, logoOf); continue }
            val layer = Layer(cur.slide, cur.image, cur.logo, if (lightweight) KenBurnsMove.STILL else KenBurns.move(shownCount))
            // the outgoing slide's caption leaves first; the new one comes in after it (Caption)
            layers.forEach { old -> launch { old.captionOut.animateTo(0f, tween(CAPTION_OUT_MS, easing = Motion.EaseIn)) } }
            layers += layer
            launch {
                layer.progress.animateTo(1f, tween((ScreensaverTiming.SLIDE_MS + ScreensaverTiming.CROSSFADE_MS).toInt(), easing = LinearEasing))
            }
            layer.alpha.animateTo(1f, tween(ScreensaverTiming.CROSSFADE_MS.toInt(), easing = LinearEasing))
            // the previous slide is fully covered now: drop it (and its bitmap)
            while (layers.size > 1) layers.removeAt(0)
            shownCount++
            // preload exactly one image ahead while this one is on screen
            val started = SystemClock.uptimeMillis()
            next = if (slides.size > 1) load(ctx, resolver, slides, ++i, logoOf) else next
            if (slides.size > 2) logoOf(i + 1) // prefetch (kept in the session's logo cache)
            delay((ScreensaverTiming.SLIDE_MS - ScreensaverTiming.CROSSFADE_MS - (SystemClock.uptimeMillis() - started)).coerceAtLeast(0L))
        }
    }

    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        layers.forEach { layer ->
            key(layer) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = layer.alpha.value }) {
                    Image(
                        layer.image, contentDescription = null, contentScale = ContentScale.Crop,
                        // muted, slightly darker art: the screensaver is ambience, not a poster wall
                        colorFilter = SLIDE_FILTER,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            val p = layer.progress.value
                            val s = layer.move.scaleAt(p)
                            scaleX = s; scaleY = s
                            translationX = layer.move.xAt(p) * size.width
                            translationY = layer.move.yAt(p) * size.height
                        },
                    )
                    CornerShade()
                    Caption(layer.slide, layer.logo, logoBox, layer.captionOut)
                }
            }
        }
        ScreensaverClock()
    }
}

private suspend fun load(
    ctx: Context, resolver: ArtworkResolver, slides: List<ScreensaverSlide>, index: Int,
    logoOf: (Int) -> Deferred<LoadedLogo?>?,
): Prepared? {
    val slide = slides[((index % slides.size) + slides.size) % slides.size]
    val logo = logoOf(index) // in parallel with the backdrop
    val req = resolver.coil(ctx, slide.item.server, slide.art, 1920, 1080) ?: return null.also { logo?.cancel() }
    val res = ctx.imageLoader.execute(req) as? SuccessResult ?: return null.also { logo?.cancel() }
    return runCatching { Prepared(slide, res.drawable.toBitmap().asImageBitmap(), logo) }.getOrNull()
}

/**
 * Soft radial shade in the bottom-left (title) and top-right (clock) corners, so white text
 * stays readable on bright backdrops. A falloff, never a box: no visible edge. Brushes are
 * built once per size (drawWithCache), so a frame only draws two rects.
 */
@Composable
private fun CornerShade() {
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val w = size.width
            val h = size.height
            val bl = Brush.radialGradient(
                0f to Color(0x8C000000), 0.55f to Color(0x40000000), 1f to Color.Transparent,
                center = Offset(0f, h), radius = w * 0.62f,
            )
            val tr = Brush.radialGradient(
                0f to Color(0x73000000), 0.5f to Color(0x30000000), 1f to Color.Transparent,
                center = Offset(w, 0f), radius = w * 0.34f,
            )
            onDrawBehind {
                drawRect(bl)
                drawRect(tr)
            }
        },
    )
}

/**
 * Title + line under it, bottom-left. When the next slide starts, this caption fades out first
 * ([out], CAPTION_OUT_MS); the new slide's caption then rises 14 dp and fades in (title first, the
 * line 140 ms later), so two titles never overlap. Draw-phase only, so the Ken Burns pan
 * underneath isn't disturbed. Lightweight mode: no rise, just the fades.
 *
 * A slide with a title logo ([logo]) shows the logo instead of the name, fitted into [logoBox]
 * (px) bottom-left, with the dark-logo glow of [TitleOrLogo]. Nothing of the caption shows until
 * the logo has loaded and decoded; then logo and line come in together. A logo that fails shows
 * the name instead.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun BoxScope.Caption(slide: ScreensaverSlide, logo: Deferred<LoadedLogo?>?, logoBox: IntSize, out: Animatable<Float, *>) {
    val light = LocalLightweight.current
    // already decoded (prefetched): known at once
    var ready by remember { mutableStateOf(logo == null || logo.isCompleted) }
    var image by remember { mutableStateOf(if (logo != null && logo.isCompleted) runCatching { logo.getCompleted() }.getOrNull() else null) }
    val title = remember { Animatable(if (light && ready) 1f else 0f) }
    val sub = remember { Animatable(if (light && ready) 1f else 0f) }
    LaunchedEffect(Unit) {
        val started = SystemClock.uptimeMillis()
        if (!ready && logo != null) {
            image = runCatching { logo.await() }.getOrNull()
            ready = true
        }
        if (light) { title.snapTo(1f); sub.snapTo(1f); return@LaunchedEffect }
        // after the previous caption has faded out (CAPTION_OUT_MS) — never two titles at once
        delay((CAPTION_OUT_MS + 250L - (SystemClock.uptimeMillis() - started)).coerceAtLeast(0L))
        launch { title.animateTo(1f, tween(800, easing = Motion.EaseOut)) }
        // a logo comes in with its line (together); a name leads its line by 140 ms
        if (image == null) delay(140)
        sub.animateTo(1f, tween(800, easing = Motion.EaseOut))
    }
    if (!ready) return
    Column(Modifier.align(Alignment.BottomStart).padding(start = Grid.EdgeX, bottom = 44.dp).widthIn(max = 620.dp)) {
        val l = image
        if (l != null) {
            val (_, h) = TitleLogo.fit(l.image.width, l.image.height, logoBox.width, logoBox.height)
            Spacer(
                Modifier
                    .size(with(LocalDensity.current) { logoBox.width.toDp() }, with(LocalDensity.current) { h.toDp() })
                    .semantics { contentDescription = slide.title; role = Role.Image }
                    .graphicsLayer { alpha = title.value * out.value; translationY = (1f - title.value) * 14.dp.toPx() }
                    .drawBehind { drawLogo(l, logoBox.width, logoBox.height, 0) },
            )
        } else Txt(
            slide.title, LumenType.HeroTitle.copy(shadow = TextShadowSoft),
            Modifier.graphicsLayer { alpha = title.value * out.value; translationY = (1f - title.value) * 14.dp.toPx() },
        )
        slide.subtitle?.let {
            Txt(
                it, LumenType.style(14.sp, FontWeight.SemiBold, LumenColors.Text2, shadow = TextShadowSoft),
                Modifier.padding(top = 4.dp).graphicsLayer { alpha = sub.value * out.value; translationY = (1f - sub.value) * 14.dp.toPx() },
            )
        }
    }
}

@Composable
private fun BoxScope.ScreensaverClock() {
    val ctx = LocalContext.current
    val display = LocalAppSettings.current.display
    if (!display.showClock) return
    var now by remember { mutableStateOf("") }
    LaunchedEffect(display.clock) {
        val fmt = when (display.clock) {
            ClockFormat.SYSTEM -> DateFormat.getTimeFormat(ctx)
            ClockFormat.H12 -> SimpleDateFormat("h:mm a", Locale.getDefault())
            ClockFormat.H24 -> SimpleDateFormat("HH:mm", Locale.getDefault())
        }
        while (true) { now = fmt.format(Date()); delay(1000) }
    }
    // current weather under the time (refreshed while the screensaver is up; hidden if unknown)
    val graph = (ctx.applicationContext as LumenPlayApp).graph
    var weather by remember { mutableStateOf<WeatherSource.Reading?>(null) }
    LaunchedEffect(Unit) {
        while (true) { graph.weather.current()?.let { weather = it }; delay(10 * 60_000L) }
    }
    Column(
        Modifier.align(Alignment.TopEnd).padding(end = Grid.HeaderSide, top = Grid.HeaderTop),
        horizontalAlignment = Alignment.End,
    ) {
        Txt(
            now,
            // same size, lighter weight: calm over the art (Regular is Manrope's lightest bundled face)
            LumenType.style(34.sp, FontWeight.Normal, Color(0xF2FFFFFF), letterSpacing = (-0.5).sp, shadow = TextShadowSoft),
        )
        weather?.let { r ->
            val w = r.now
            Row(
                Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WeatherGlyph(w.sky, w.isDay, Modifier.size(18.dp))
                Txt(
                    "${w.temp}°${if (w.fahrenheit) "F" else "C"}  ${w.condition}",
                    LumenType.style(13.sp, FontWeight.Medium, LumenColors.Text2, shadow = TextShadowSoft),
                    Modifier.padding(start = 7.dp),
                )
            }
            // the place the weather is for (from the network's location), small and quiet
            r.place.label?.let {
                Txt(it, LumenType.style(10.5.sp, FontWeight.Medium, LumenColors.Muted, shadow = TextShadowSoft), Modifier.padding(top = 1.dp))
            }
        }
    }
}

/** Line weather icons (LumenTV's set): sun / moon, cloud, rain, snow. */
@Composable
private fun WeatherGlyph(sky: Sky, isDay: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 48f
        val stroke = Stroke(width = 3f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun cloud() {
            val p = Path().apply {
                moveTo(14f * u, 34f * u); lineTo(36f * u, 34f * u)
                cubicTo(48f * u, 34f * u, 48f * u, 16f * u, 36f * u, 16f * u)
                cubicTo(33f * u, 6f * u, 14f * u, 6f * u, 11f * u, 19f * u)
                cubicTo(2f * u, 20f * u, 3f * u, 34f * u, 14f * u, 34f * u); close()
            }
            drawPath(p, Color(0xFFDDE3EE), style = stroke)
        }
        when (sky) {
            Sky.CLEAR -> if (isDay) {
                val c = Offset(24f * u, 24f * u); val col = Color(0xFFFFD27A)
                drawCircle(col, 8f * u, c, style = stroke)
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0); val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
                    drawLine(col, Offset(c.x + dx * 13f * u, c.y + dy * 13f * u), Offset(c.x + dx * 18f * u, c.y + dy * 18f * u), 3f * u, StrokeCap.Round)
                }
            } else {
                val p = Path().apply {
                    moveTo(30f * u, 8f * u)
                    cubicTo(12f * u, 8f * u, 6f * u, 34f * u, 22f * u, 40f * u)
                    cubicTo(30f * u, 43f * u, 37f * u, 38f * u, 40f * u, 30f * u)
                    cubicTo(28f * u, 34f * u, 20f * u, 18f * u, 30f * u, 8f * u); close()
                }
                drawPath(p, Color(0xFFC9D3E6), style = stroke)
            }
            Sky.CLOUDS -> cloud()
            Sky.RAIN -> {
                cloud(); for (x in listOf(17f, 25f, 33f)) drawLine(LumenColors.Accent, Offset(x * u, 39f * u), Offset((x - 2f) * u, 44f * u), 3f * u, StrokeCap.Round)
            }
            Sky.SNOW -> {
                cloud(); for (x in listOf(17f, 25f, 33f)) drawCircle(Color(0xFFEAF1FF), 2f * u, Offset(x * u, 42f * u))
            }
        }
    }
}

/** Screensaver art: saturation ~60 % (greyed) and brightness ~82 % (a little darker), in one matrix. */
private val SLIDE_FILTER: ColorFilter = run {
    val sat = 0.6f
    val bright = 0.82f
    // standard luminance-weighted saturation matrix, every row scaled by [bright]
    val lr = 0.2126f * (1 - sat); val lg = 0.7152f * (1 - sat); val lb = 0.0722f * (1 - sat)
    ColorFilter.colorMatrix(
        ColorMatrix(
            floatArrayOf(
                (lr + sat) * bright, lg * bright, lb * bright, 0f, 0f,
                lr * bright, (lg + sat) * bright, lb * bright, 0f, 0f,
                lr * bright, lg * bright, (lb + sat) * bright, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}

/** The box a slide's title logo is fitted into (web screensaver.ts SS_LOGO_W / SS_LOGO_H, ÷ 2). */
private val LOGO_MAX_W = 560.dp
private val LOGO_MAX_H = 96.dp

/** How fast the outgoing slide's caption fades before the next one rises in. */
private const val CAPTION_OUT_MS = 400
