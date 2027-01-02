package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.ui.components.NoArtBrush
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.MissingEpisodes
import com.ribin.lumenplay.core.prefs.DisplaySettings
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.MenuOption
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

/*
 * Details' cards for episodes no server has (core MissingEpisodes): greyed out, "Not on your
 * server" or "Airs 14 Jan". They take focus like any card; OK, a tap or a long press shows what
 * is known about the episode — there is nothing to play or mark. Web: src/ui/missingCard.ts.
 */

/** An empty season's line. */
internal const val NO_EPISODES = "No episodes on your server"

/** The words on a missing episode's card and sheet. */
object MissingText {
    fun code(e: MissingEpisode): String = "S${e.seasonNumber} · E${e.episodeNumber}" + (e.episodeNumberEnd?.takeIf { it > e.episodeNumber }?.let { "–$it" } ?: "")

    fun title(e: MissingEpisode): String = e.title.ifBlank { "Episode ${e.episodeNumber}" }

    /** "Not on your server" / "Airs 14 Jan" / "Airs today". */
    fun status(e: MissingEpisode, nowMs: Long = System.currentTimeMillis()): String {
        val air = MissingEpisodes.air(e.premiere, nowMs)
        val date = air.date
        return when {
            !air.upcoming || date == null -> MissingEpisodes.NOT_ON_SERVER
            air.today -> "Airs today"
            else -> "Airs ${day(date)}"
        }
    }

    fun cardSub(e: MissingEpisode): String = "${code(e)} · ${status(e)}"

    /** The sheet's second line: the card's, plus when a missing one aired. */
    fun sheetSub(e: MissingEpisode, nowMs: Long = System.currentTimeMillis()): String {
        val air = MissingEpisodes.air(e.premiere, nowMs)
        return listOfNotNull(code(e), status(e, nowMs), air.date?.takeIf { !air.upcoming }?.let { "Aired ${day(it)}" }).joinToString(" · ")
    }

    /** The sheet's text (Settings → Display → Hide unwatched episode summaries applies). */
    fun body(e: MissingEpisode, display: DisplaySettings): String? =
        e.overview?.trim()?.takeIf { it.isNotEmpty() && !display.hideUnwatchedSummaries }

    /** "14 Jan" the way the device's language writes it, with the year only when it is more than half a year away. */
    private fun day(d: LocalDate): String {
        val locale = Locale.getDefault()
        val pattern = DateFormat.getBestDateTimePattern(locale, if (abs(ChronoUnit.DAYS.between(LocalDate.now(), d)) <= NEAR_DAYS) "dMMM" else "dMMMyyyy")
        return DateTimeFormatter.ofPattern(pattern, locale).format(d)
    }
}

/** The greyed still under both layouts' cards: no colour, faint (blurred away with the spoiler switch). */
@Composable
fun MissingArt(e: MissingEpisode, w: Dp, h: Dp) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val density = LocalDensity.current
    val blur = LocalAppSettings.current.display.blurUnwatchedThumbs
    val request = remember(e.key, w, h, blur) {
        with(density) { if (blur) resolver.coil(ctx, e.server, e.still ?: e.backdrop, 40, 22) else resolver.coil(ctx, e.server, e.still ?: e.backdrop, w.roundToPx(), h.roundToPx()) }
    }
    var loaded by remember(request) { mutableStateOf(false) }
    var failed by remember(request) { mutableStateOf(request == null) }
    val reveal by animateFloatAsState(if (loaded) 1f else 0f, tween(Motion.T_REVEAL, easing = Motion.EaseOut), label = "missingArt")
    Box(Modifier.fillMaxSize().background(LumenColors.CardBase)) {
        if (failed) Box(Modifier.fillMaxSize().graphicsLayer { alpha = ART_ALPHA }.background(NoArtBrush))
        if (request != null) AsyncImage(
            request, null, contentScale = ContentScale.Crop, colorFilter = Grey, onSuccess = { loaded = true }, onError = { failed = true },
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = reveal * ART_ALPHA },
        )
        Box(Modifier.fillMaxSize().background(Scrim))
    }
}

/** The TV card: PosterCard's size, focus zoom and rim. */
@Composable
internal fun MissingEpisodeCard(e: MissingEpisode, height: Dp, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val keys = remember { SelectKeyState() }
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val zoom = remember { Animatable(1f) }
    LaunchedEffect(focused, pressed) {
        val to = if (!focused) 1f else if (pressed) LumenTokens.Card.FocusScale * LumenTokens.Card.PressScale else LumenTokens.Card.FocusScale
        if (pressed) zoom.animateTo(to, tween(Motion.T_PRESS)) else zoom.animateTo(to, Motion.springFocus())
    }
    val rim by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "missingRim")
    val shape = RoundedCornerShape(LumenTokens.Radius.Card)
    val width = height * (16f / 9f)
    Box(
        modifier.width(width).height(height)
            .graphicsLayer { scaleX = zoom.value; scaleY = zoom.value }
            .onFocusChanged { focused = it.isFocused; if (!focused) pressed = false }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onOpen, onOpen) { p -> pressed = p } }
            .focusable()
            .clip(shape),
    ) {
        MissingArt(e, width, height)
        Column(Modifier.align(Alignment.BottomStart).padding(start = 9.dp, end = 8.dp, bottom = 9.dp)) {
            Txt(MissingText.title(e), LumenType.CardTitle.copy(color = LumenColors.Muted))
            Txt(remember(e) { MissingText.cardSub(e) }, LumenType.CardSub, Modifier.padding(top = 2.dp))
        }
        Box(Modifier.matchParentSize().border(1.dp, LumenColors.Border, shape))
        Box(Modifier.matchParentSize().graphicsLayer { alpha = rim }.border(LumenTokens.Card.RimWidth, LumenColors.Rim, shape))
    }
}

/** OK on a missing episode: its title, when it airs and its overview, in the card menu's sheet. */
@Composable
internal fun BoxScope.MissingEpisodeInfo(e: MissingEpisode, onDismiss: () -> Unit) {
    val display = LocalAppSettings.current.display
    CardMenu(e.server.kind, MissingText.title(e), MissingText.sheetSub(e), MissingText.body(e, display), listOf(MenuOption("Close", action = onDismiss)), onDismiss)
}

private const val ART_ALPHA = 0.38f
private const val NEAR_DAYS = 182L
private val Grey = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
private val Scrim = Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color.Transparent, 1f to LumenColors.ScrimEnd)
