package com.ribin.lumenplay.ui.components

import coil3.BitmapImage
import android.graphics.Bitmap
import androidx.collection.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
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
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.Motion
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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

/** Home / Search card height (104 in the mock; +10 % — the user wanted bigger cards). */
val CARD_HEIGHT = LumenTokens.Card.LandscapeH
/** Portrait (poster) cards another ~10 % taller than the landscape thumbs (user request). */
val POSTER_CARD_HEIGHT = LumenTokens.Card.PosterH
/**
 * Home / Search / Collection card height for a row style at a Settings → Display → Card size
 * [scale] (L = 1): posters POSTER_CARD_HEIGHT, thumbs CARD_HEIGHT, both scaled.
 */
fun cardHeight(style: CardStyle, scale: Float = 1f): Dp =
    (if (style == CardStyle.PORTRAIT) POSTER_CARD_HEIGHT else CARD_HEIGHT) * scale

/** Settings → Display → Card size, as a scale relative to L. */
@Composable
@ReadOnlyComposable
fun cardScale(): Float = LocalAppSettings.current.display.cardSize.scale
private val CardShape = RoundedCornerShape(LumenTokens.Radius.Card)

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
    /** Other servers that also have this title: their marks stack under the source badge. */
    alsoOn: List<ServerKind> = emptyList(),
    /** Where it is watched (marks under the watched tick); empty = this card's own server. */
    watchedOn: List<ServerKind> = emptyList(),
    height: Dp = CARD_HEIGHT,
    /** Override the label (e.g. episode rows show the episode name, not the show). */
    label: String? = null,
    subLabel: String? = null,
    /**
     * false = don't fetch the art yet (the card shows its skeleton): rows below the first
     * screen wait until it has settled, so their posters never compete with the visible ones.
     */
    loadArt: Boolean = true,
    /**
     * Non-null = a display-only card (Settings → Card size preview): never focusable, and it
     * shows the focused look (zoom + rim) exactly when this is true.
     */
    previewFocused: Boolean? = null,
    /** A tag in the NEW tag's place and look (the player's episode shelf: "PLAYING"). */
    tag: String? = null,
    onFocused: () -> Unit = {},
    onColor: (Color) -> Unit = {},
    onClick: () -> Unit = {},
    onLongPress: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val lightweight = LocalLightweight.current
    val resolver = LocalArtwork.current
    val display = LocalAppSettings.current.display
    // Settings → Display → "Blur unwatched episode images": spoiler-free stills come from a
    // tiny server-scaled image drawn large (bilinear) — a pre-blurred picture, no runtime blur
    val spoiler = display.blurUnwatchedThumbs && style == CardStyle.LANDSCAPE &&
        item.type == MediaType.EPISODE && !item.played && item.resumePositionMs <= 0L
    val onFocusedNow by rememberUpdatedState(onFocused)
    val onColorNow by rememberUpdatedState(onColor)

    // [focused] drives the look; [hasFocus] is the real focus state. A card restored after
    // Back starts LOOKING focused (no re-pop) until real focus arrives — or, if it does not
    // within a moment, drops the look. Real focus gains are always reported.
    var focused by remember { mutableStateOf(initiallyFocused || previewFocused == true) }
    LaunchedEffect(previewFocused) { if (previewFocused != null) focused = previewFocused }
    var hasFocus by remember { mutableStateOf(false) }
    var awaitingRestore by remember { mutableStateOf(initiallyFocused) }
    LaunchedEffect(Unit) {
        if (awaitingRestore) {
            delay(RESTORE_GRACE_MS)
            awaitingRestore = false
            focused = hasFocus
        }
    }
    var pressed by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }

    // zoom: starts at 1.1 when restoring focus (no re-pop on Back)
    val zoom = remember { Animatable(if (initiallyFocused) LumenTokens.Card.FocusScale else 1f) }
    LaunchedEffect(focused, pressed) {
        val target = when {
            focused && pressed -> LumenTokens.Card.FocusScale * LumenTokens.Card.PressScale
            focused -> LumenTokens.Card.FocusScale
            else -> 1f
        }
        if (pressed) zoom.animateTo(target, tween(Motion.T_PRESS)) else zoom.animateTo(target, Motion.springFocus())
    }
    // Animated values are read only in graphicsLayer / draw blocks (and composition only
    // sees derived booleans), so a running animation redraws without recomposing the card.
    val rim = animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST, easing = LinearEasing), label = "rim")
    val dim = animateFloatAsState(if (dimmed && !focused) LumenTokens.Card.RowDim else 1f, tween(Motion.T_DIM), label = "dim")

    // first-appearance stagger (rows entering): translateY 8 dp → 0 + alpha
    val enter = remember { Animatable(if (enterDelayMs >= 0) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (enterDelayMs >= 0) { delay(enterDelayMs.toLong()); enter.animateTo(1f, tween(Motion.T_ENTER, easing = Motion.EaseOut)) }
    }

    var aspect by remember(item.key, style) { mutableFloatStateOf(styleAspect(style)) }
    val width by animateDpAsState(height * aspect, Motion.springSize(), label = "cardW")

    var cardColor by remember(item.key) { mutableStateOf(CardColors.get(item.key)) }
    LaunchedEffect(focused, cardColor) { if (focused) cardColor?.let { onColorNow(it) } }
    /** The decoded art, kept for Palette (read only when this card is focused). */
    var artBitmap by remember(item.key, style) { mutableStateOf<Bitmap?>(null) }
    // Ambient colour only for the FOCUSED card, once its art is shown: debounced (gliding
    // past cards costs nothing) and on one background thread — never a burst of Palette
    // runs while a screenful of posters decodes.
    LaunchedEffect(focused, artBitmap) {
        val bmp = artBitmap
        if (!focused || cardColor != null || bmp == null) return@LaunchedEffect
        delay(PALETTE_DEBOUNCE_MS)
        val c = withContext(PaletteThread) { dominantColor(bmp.softwareCopy()) }
        CardColors.put(item.key, c)
        cardColor = c
    }
    /** Art revealed (or failed): the card's content is static. */
    var settled by remember(item.key, style) { mutableStateOf(false) }

    // stable callbacks for the content (same instances on every recomposition → it skips)
    val onAspect = remember(item.key, style) { { a: Float -> aspect = a } }
    val onArt = remember(item.key, style) { { bmp: Bitmap -> if (cardColor == null) artBitmap = bmp } }
    val onSettled = remember(item.key, style) { { v: Boolean -> settled = v } }

    Box(
        modifier
            .width(width)
            .height(height)
            .graphicsLayer {
                val z = zoom.value
                scaleX = z; scaleY = z
                alpha = dim.value * enter.value
                translationY = (1f - enter.value) * LumenTokens.Card.EnterRise.toPx()
            }
            .onFocusChanged {
                if (previewFocused != null) return@onFocusChanged
                val f = it.isFocused
                if (f != hasFocus) {
                    hasFocus = f
                    if (f) { awaitingRestore = false; onFocusedNow() }
                }
                focused = f || awaitingRestore
                if (!f) pressed = false
            }
            .onKeyEvent { e -> keys.handle(e.nativeKeyEvent, onClick, onLongPress) { pressed = it } }
            .then(if (previewFocused == null) Modifier.focusable() else Modifier)
            .graphicsLayer {
                // A resting card (unfocused, zoom 1.0, rim gone, art revealed) is cached as one
                // texture: the RenderThread then issues a single quad for it instead of its
                // ~10 ops (clip, base, art, scrim, two texts, badge, progress) on every frame
                // a row scrolls — at 1:1 scale, so the pixels are identical. Focused / zooming /
                // revealing cards are drawn directly (crisp at 1.1×, no per-frame re-render).
                compositingStrategy = if (!focused && !pressed && settled && zoom.value == 1f && rim.value == 0f) {
                    CompositingStrategy.Offscreen
                } else CompositingStrategy.Auto
            }
            .clip(CardShape)
            .background(LumenColors.CardBase),
    ) {
        // Everything inside depends only on the title, never on focus: a focus change
        // recomposes this shell alone and the content skips (it was ~2 ms per recomposition).
        CardContent(item, style, spoiler, height, loadArt, label, subLabel, showBadge, alsoOn, watchedOn, rim, onAspect, onArt, onSettled, tag)
        // the rim stays composed and fades in the draw phase (no recomposition when it shows / hides)
        Box(
            Modifier.matchParentSize().graphicsLayer {
                alpha = rim.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }.border(LumenTokens.Card.RimWidth, LumenColors.Rim, CardShape),
        )
    }
}

/** A card's static content: art (skeleton → reveal), scrim, tags, texts, source marks, progress. */
@Composable
private fun CardContent(
    item: MediaItem,
    style: CardStyle,
    spoiler: Boolean,
    height: Dp,
    loadArt: Boolean,
    label: String?,
    subLabel: String?,
    showBadge: Boolean,
    alsoOn: List<ServerKind>,
    watchedOn: List<ServerKind>,
    rim: State<Float>,
    onAspect: (Float) -> Unit,
    onArt: (Bitmap) -> Unit,
    onSettled: (Boolean) -> Unit,
    tag: String? = null,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val lightweight = LocalLightweight.current
    val resolver = LocalArtwork.current
    val display = LocalAppSettings.current.display
    Box(Modifier.fillMaxSize()) {
        val channel = item.type == MediaType.CHANNEL
        val request = remember(item.key, style, spoiler) {
            val art = cardArt(item, style)
            val (w, h) = with(density) {
                // ask the server for the zoomed on-screen size, so the 1.1× card stays sharp
                val hp = (height * LumenTokens.Card.FocusScale).roundToPx()
                if (spoiler) SPOILER_W to (SPOILER_W / styleAspect(style)).toInt().coerceAtLeast(1)
                else (hp * styleAspect(style)).toInt() to hp
            }
            resolver.coil(ctx, item.server, art, w, h)
        }
        var loaded by remember(request) { mutableStateOf(request == null) }
        var failed by remember(request) { mutableStateOf(request == null) }
        val reveal = animateFloatAsState(if (loaded) 1f else 0f, tween(Motion.T_REVEAL, easing = Motion.EaseOut), label = "reveal")
        val revealing by remember { derivedStateOf { reveal.value < 1f } }
        // (reported after composition, not written during it; same frame — before layout / draw)
        val settledNow = !revealing || failed
        SideEffect { onSettled(settledNow) }
        if (revealing && !failed) SkeletonBlock(Modifier.fillMaxSize(), radius = 0.dp, tone = LumenColors.CardBase)
        if (failed) NoArt(item, LogoInset)
        if (request != null && loadArt) {
            AsyncImage(
                model = request,
                contentDescription = null,
                // a channel's logo stays whole, above the text; everything else fills the card
                contentScale = if (channel) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(if (channel) LogoInset else Modifier).graphicsLayer {
                    val r = reveal.value
                    alpha = r
                    val s = if (lightweight) 1f else 1.08f - 0.08f * r
                    scaleX = s; scaleY = s
                },
                onSuccess = { st ->
                    (st.result.image as? BitmapImage)?.bitmap?.let { bmp ->
                        if (bmp.height > 0 && !channel) {
                            val a = bmp.width.toFloat() / bmp.height
                            // adopt the real art ratio only when it clearly differs from the row's shape
                            if (abs(a - styleAspect(style)) / styleAspect(style) > 0.15f) onAspect(a.coerceIn(0.6f, 1.85f))
                        }
                        onArt(bmp)
                    }
                    loaded = true
                },
                onError = { failed = true; loaded = true },
            )
        }
        // full-height scrim (transparent top → dark bottom): no band edge
        Box(Modifier.matchParentSize().background(ScrimBrush))
        // top line: NEW (or the row's tag) or the watched badge; the source marks, then ♡ in the right corner
        CardCorner(item.key, LocalFavorites.current.isFavorite(item), heartSize = 13.dp, modifier = Modifier.padding(6.dp), lead = {
            if (tag != null) NewTag(Modifier, tag)
            else if (Format.isNew(item)) NewTag(Modifier)
            else if (display.watchedBadges && (item.played || (item.unwatchedCount ?: 0) > 0)) {
                WatchedBadge(
                    item.played, item.unwatchedCount, Modifier,
                    watchedOn = watchedOn.ifEmpty { listOf(item.server.kind) },
                )
            }
        }, marks = {
            // fades out as the rim fades in (draw phase only: no recomposition on focus)
            if (showBadge && !item.fromRequests) SourceBadges(item.server.kind, alsoOn, Modifier.graphicsLayer { alpha = 1f - rim.value })
        })
        Column(Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 8.dp, bottom = 9.dp)) {
            Txt(label ?: Format.cardTitle(item), LumenType.CardTitle)
            (subLabel ?: Format.cardSub(item, long = style == CardStyle.LANDSCAPE))?.let { Txt(it, LumenType.CardSub, Modifier.padding(top = 2.dp)) }
        }
        val progress = item.progress
        if (progress > 0f) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(LumenTokens.Card.ProgressH).background(LumenColors.ProgressTrack)) {
                Box(Modifier.fillMaxWidth(progress).height(LumenTokens.Card.ProgressH).background(Color.White))
            }
        }
    }
}

/** Where a channel's logo sits in its card. */
private val LogoInset = Modifier.padding(start = 36.dp, end = 36.dp, top = 14.dp, bottom = 42.dp)

/** Focus must rest this long before Palette runs for a card. */
private const val PALETTE_DEBOUNCE_MS = 120L

/** One background thread for every Palette run. */
@OptIn(ExperimentalCoroutinesApi::class)
private val PaletteThread = Dispatchers.Default.limitedParallelism(1)

/** Palette reads pixels: a hardware bitmap (GPU-resident card art) is copied down first. */
private fun Bitmap.softwareCopy(): Bitmap =
    if (config == Bitmap.Config.HARDWARE) copy(Bitmap.Config.ARGB_8888, false) ?: this else this

/** How long a restored card keeps its focused look while waiting for real focus. */
private const val RESTORE_GRACE_MS = 700L

/** Width (px) of the server-scaled still behind a spoiler-blurred episode card. */
private const val SPOILER_W = 40

private val ScrimBrush = Brush.verticalGradient(
    0f to Color.Transparent, 0.52f to Color.Transparent, 1f to LumenColors.ScrimEnd,
)

@Composable
private fun NewTag(modifier: Modifier, text: String = "NEW") {
    // same height, corner radius and top line as the source marks (13 dp tiles, top-right)
    Box(modifier.height(13.dp).background(LumenColors.Accent, RoundedCornerShape(LumenTokens.Radius.Badge)).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Txt(text, LumenType.style(6.5.sp, FontWeight.ExtraBold, LumenColors.OnLight, letterSpacing = 0.5.sp))
    }
}

/** No art (or it failed): a calm gradient so the card still reads as a card; a channel's initials where its logo would be ([logo]). */
@Composable
internal fun NoArt(item: MediaItem, logo: Modifier = Modifier) {
    val c = CardColors.get(item.key) ?: LumenColors.CardPlaceholder
    Box(Modifier.fillMaxSize().background(noArt(c))) {
        if (item.type == MediaType.CHANNEL) Box(Modifier.fillMaxSize().then(logo), contentAlignment = Alignment.Center) {
            Txt(channelInitials(item.seriesTitle ?: item.title), LumenType.style(24.sp, FontWeight.ExtraBold, LumenColors.Text2))
        }
    }
}

private fun noArt(c: Color) = Brush.linearGradient(listOf(c, c.copy(alpha = 0.45f), LumenColors.CardBase))

/** The same gradient for a small picture beside its title: it lies under the picture, which covers it (web `--g-no-art`). */
internal val NoArtBrush = noArt(LumenColors.CardPlaceholder)

/** "HO" for "Harbour One", and for its label "5  Harbour One" (web channelInitials). */
internal fun channelInitials(label: String): String =
    label.substringAfterLast("  ").split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()
