package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.FavoriteBadge
import coil3.request.allowHardware
import coil3.BitmapImage
import com.ribin.lumenplay.ui.components.LocalFavorites
import androidx.compose.foundation.layout.Arrangement
import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.basicMarquee
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.SourceBadges
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.cardArt
import com.ribin.lumenplay.ui.components.WatchedBadge
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowCard

/**
 * Server art through the TV's ArtworkResolver (token in a header, host-pinned), revealed like
 * `.pc-art.in`: fades in from 1.08× over 450 ms. [onBitmap] gets a software copy (ambient tint).
 */
@Composable
fun PhoneArt(item: MediaItem, art: Artwork?, w: Dp, h: Dp, modifier: Modifier = Modifier, onBitmap: ((Bitmap) -> Unit)? = null) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val d = LocalDensity.current
    val req = remember(item.key, art, w, h, onBitmap != null) {
        with(d) { resolver.coil(ctx, item.server, art, w.roundToPx(), h.roundToPx()) }
            ?.let { r -> if (onBitmap != null) r.newBuilder().allowHardware(false).build() else r }
    }
    var loaded by remember(req) { mutableStateOf(false) }
    val k by animateFloatAsState(if (loaded) 1f else 0f, tween(Motion.T_REVEAL, easing = Motion.EaseOut), label = "reveal")
    Box(modifier.background(LumenColors.CardBase)) {
        if (req != null) AsyncImage(
            model = req,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { s ->
                loaded = true
                if (onBitmap != null) (s.result.image as? BitmapImage)?.bitmap?.let(onBitmap)
            },
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = k; val z = 1.08f - 0.08f * k; scaleX = z; scaleY = z },
        )
    }
}

/**
 * The TV's card (PosterCard) for touch: art revealed from 1.08×, bottom scrim, NEW tag, the
 * stacked source marks, title + sub, the progress line on the bottom edge. [selected] is the
 * TV's focus look — white rim, 1.06× (the TV's 1.1× would clip in a phone rail), marks hidden.
 */
@Composable
fun PhoneCard(
    t: MergedTitle, style: CardStyle, w: Dp, h: Dp, onClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean = false,
    /** Overrides the card title / second line (Details' episode row). */
    label: String? = null, subLabel: String? = null,
    /**
     * Text, marks, NEW tag and paddings relative to the TV card at phone scale; null = from the
     * card's width ([cardScale]), so every rail and grid sizes its type the same way.
     */
    scale: Float? = null,
    /** Title / sub-line too long for the card scroll smoothly instead of ending in "…". */
    marquee: Boolean = false,
    /** Long-press (the TV's held OK): a haptic tick, then this — the card menu. */
    onLongPress: (() -> Unit)? = null,
    /** A tag in the NEW tag's place and look (the player's episode shelf: "PLAYING"). */
    tag: String? = null,
    /** false: no source marks (the player's episode shelf, as the TV card's showBadge). */
    showBadge: Boolean = true,
) {
    val item = t.primary
    val haptic = LocalHapticFeedback.current
    @Suppress("NAME_SHADOWING") val scale = scale ?: cardScale(style, w)
    val shape = RoundedCornerShape(14.dp)
    val k by animateFloatAsState(if (selected) 1.06f else 1f, Motion.springFocus(), label = "cardSel")
    val rim by animateFloatAsState(if (selected) 1f else 0f, tween(Motion.T_FAST), label = "cardRim")
    Box(modifier.graphicsLayer { scaleX = k; scaleY = k }.press(
            0.96f,
            onLongClick = onLongPress?.let { f -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); f() } },
            onClick = onClick,
        ).size(w, h)) {
        val display = LocalAppSettings.current.display
        // Settings → Display → Blur unwatched episode images: a tiny server-scaled still drawn
        // large (pre-blurred, as the TV card)
        val spoiler = display.blurUnwatchedThumbs && style == CardStyle.LANDSCAPE &&
            item.type == MediaType.EPISODE && !item.played && item.resumePositionMs <= 0L
        Box(Modifier.fillMaxSize().clip(shape)) {
            if (spoiler) PhoneArt(item, cardArt(item, style), 16.dp, 9.dp, Modifier.fillMaxSize())
            else PhoneArt(item, cardArt(item, style), w, h, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.52f to Color.Transparent, 1f to LumenColors.ScrimEnd)))
            // top-left: NEW (or the row's tag) or the watched badge, then the ♡ badge (the TV card's)
            val favorite = LocalFavorites.current.isFavorite(t)
            Row(Modifier.align(Alignment.TopStart).padding(8.dp * scale), horizontalArrangement = Arrangement.spacedBy(4.dp * scale)) {
                if (tag != null) NewTag(Modifier, scale, tag)
                else if (Format.isNew(item) && item.resumePositionMs <= 0L) NewTag(Modifier, scale)
                // Settings → Display → Watched badges (the TV card's tick / unwatched count)
                else if (display.watchedBadges && (item.played || (item.unwatchedCount ?: 0) > 0)) WatchedBadge(
                    item.played, item.unwatchedCount, Modifier,
                    watchedOn = listOf(item.server.kind), size = 15.dp * scale,
                )
                if (favorite) FavoriteBadge(size = 15.dp * scale)
            }
            if (showBadge) SourceBadges(
                item.server.kind, t.alsoOnKinds,
                Modifier.align(Alignment.TopEnd).padding(8.dp * scale).graphicsLayer { alpha = 1f - rim }, size = 17.dp * scale,
            )
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 11.dp * scale, end = 10.dp * scale, bottom = (if (style == CardStyle.LANDSCAPE) 12.dp else 10.dp) * scale)) {
                MarqueeText(label ?: Format.cardTitle(item), PT.CardTitle.copy(fontSize = PT.CardTitle.fontSize * scale, shadow = TextShadowCard), marquee)
                (subLabel ?: Format.cardSub(item, long = style == CardStyle.LANDSCAPE))?.let {
                    MarqueeText(it, PT.CardSub.copy(fontSize = PT.CardSub.fontSize * scale), marquee, Modifier.padding(top = 2.dp * scale))
                }
            }
            if (item.progress > 0f && !item.played) {
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.5.dp).background(Color(0x40FFFFFF))) {
                    Box(Modifier.fillMaxWidth(item.progress).height(3.5.dp).background(Color.White))
                }
            }
            Box(Modifier.fillMaxSize().border(1.dp, Color(0x12FFFFFF), shape))
        }
        if (rim > 0.01f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = rim }.border(2.5.dp, LumenColors.Rim, shape))
    }
}

@Composable
private fun NewTag(modifier: Modifier, scale: Float = 1f, text: String = "NEW") {
    Box(modifier.height(17.dp * scale).background(LumenColors.Accent, RoundedCornerShape(5.dp * scale)).padding(horizontal = 5.dp * scale), contentAlignment = Alignment.Center) {
        Txt(text, LumenType.style(8.5.sp * scale, FontWeight.ExtraBold, LumenColors.OnLight, letterSpacing = 1.sp * scale))
    }
}

/** Small outlined tech chip (`.chip-t`: "4K", "HDR10", "ATMOS"). */
@Composable
fun PhoneChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier.height(20.dp).border(1.dp, Color(0x42FFFFFF), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, PT.Chip) }
}

/** "2024 · 2h 4m · Drama · PG-13" (episodes: S·E · name). Same parts as the TV details block. */
fun metaParts(item: MediaItem): List<String> = buildList {
    if (item.type == MediaType.COLLECTION) { add(Format.collectionSize(item)); return@buildList }
    if (item.type == MediaType.EPISODE) {
        Format.episodeCode(item)?.let(::add)
        item.title.takeIf { it.isNotBlank() }?.let(::add)
    } else item.year?.let { add(it.toString()) }
    Format.runtime(item.durationMs)?.let(::add)
    if (item.type != MediaType.EPISODE) item.genres.firstOrNull()?.let(::add)
    item.contentRating?.let(::add)
}

/**
 * One line of card text. When it doesn't fit and [marquee] is on (and Lightweight mode is
 * off), it scrolls smoothly — 1.2 s before the first pass, ~34 dp/s, a 1.6 s rest at the start
 * of each loop, looping — between soft faded edges; otherwise it truncates with "…" as before.
 * Text that fits never moves.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MarqueeText(text: String, style: TextStyle, marquee: Boolean, modifier: Modifier = Modifier) {
    val light = LocalAppSettings.current.display.lightweightMode
    if (!marquee || light) { Txt(text, style, modifier); return }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val maxPx = constraints.maxWidth
        val overflow = remember(text, style, maxPx) {
            measurer.measure(text, style, maxLines = 1, softWrap = false).size.width > maxPx
        }
        if (!overflow) { Txt(text, style); return@BoxWithConstraints }
        val fade = 10.dp
        BasicText(
            text, style = style, maxLines = 1, softWrap = false,
            modifier = Modifier
                .fillMaxWidth()
                // soft edges: the text fades in / out over 10 dp at both ends (its own layer)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val f = fade.toPx() / size.width
                    drawRect(
                        Brush.horizontalGradient(0f to Color.Transparent, f to Color.Black, 1f - f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                }
                .basicMarquee(
                    iterations = Int.MAX_VALUE,
                    initialDelayMillis = 1_200,
                    repeatDelayMillis = 1_600,
                    spacing = MarqueeSpacing(28.dp),
                    velocity = 34.dp,
                ),
        )
    }
}

/**
 * Card type grows with the card, like viewport units, but gently: proportional to the width
 * over the TV card at phone scale (poster 109 dp, landscape 233 dp) × 0.77, between 1× and
 * 1.23× — a 2-column phone grid / rail poster gets ~1.13–1.23× the TV's card type.
 */
fun cardScale(style: CardStyle, w: Dp): Float {
    val base = if (style == CardStyle.LANDSCAPE) 233f else 109f
    return (w.value / base * 0.77f).coerceIn(1f, 1.23f)
}
