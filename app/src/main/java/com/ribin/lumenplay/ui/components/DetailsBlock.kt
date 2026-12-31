package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.core.library.TitleLogo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideIn
import androidx.compose.animation.slideOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.DisplaySettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenType
import java.util.Locale

/**
 * The details block at the top of Home (mock `.details`, pinned at 48,68, 600 wide, fixed
 * 110 dp tall): source + tech chips · 1-line title · meta (year · runtime · genre · rating,
 * progress + time left) · 1-line overview. Swaps by cross-fade + 12 dp slide in the
 * direction of travel — in: slide 230 ms + fade 190 ms; out: slide 170 ms + fade 130 ms
 * (LumenTV `Feature`). The height never changes, so nothing below moves.
 */
@Composable
fun DetailsBlock(title: MergedTitle?, travel: Travel, modifier: Modifier = Modifier, placeholder: @Composable () -> Unit = {}) {
    val density = LocalDensity.current
    val shiftPx = with(density) { 12.dp.roundToPx() }
    val light = LocalLightweight.current
    val display = LocalAppSettings.current.display
    // Text is laid out OFF the main thread (Compose's own TextMeasurer — the same paragraph
    // engine BasicText uses, so the glyphs and sizes are identical); the swap itself only
    // places and draws ready layouts. Measuring it inline cost 7–14 ms of the UI thread on
    // the stick at every focus move.
    val measurer = rememberTextMeasurer(cacheSize = 0)
    // The travel rides WITH the state it animates to: the text is prepared asynchronously, so
    // a transitionSpec reading the latest `travel` parameter could pair a swap with another
    // move's direction. Each swap uses exactly the travel of the move that produced it.
    var shown by remember { mutableStateOf(Shown(null, Travel.NONE)) }
    val travelNow by rememberUpdatedState(travel)
    LaunchedEffect(title, display.hideUnwatchedSummaries, density) {
        val move = travelNow // the move that changed `title` (set in the same snapshot)
        val p = title?.let { t -> withContext(DetailsPrep) { PreparedDetails.of(t, measurer, density, display) } }
        shown = Shown(p, move)
    }
    AnimatedContent(
        targetState = shown,
        modifier = modifier.height(110.dp),
        contentAlignment = Alignment.TopStart,
        contentKey = { it.prepared?.title?.key },
        transitionSpec = {
            val (dx, dy) = slideAxis(targetState.travel)
            val k = if (light) 0.5f else 1f
            (slideIn(tween((230 * k).toInt())) { IntOffset(dx * shiftPx, dy * shiftPx) } + fadeIn(tween((190 * k).toInt()))) togetherWith
                (slideOut(tween((170 * k).toInt())) { IntOffset(-dx * shiftPx, -dy * shiftPx) } + fadeOut(tween((130 * k).toInt()))) using
                SizeTransform(clip = false)
        },
        label = "details",
    ) { s ->
        val p = s.prepared
        // a leaving title (exit fade) doesn't swap to a logo that finishes loading meanwhile
        if (p == null) placeholder() else DetailsContent(p, active = s === shown)
    }
}

/** What the block shows + the move that led to it. */
private class Shown(val prepared: PreparedDetails?, val travel: Travel)

/**
 * One slide axis per swap (horizontal wins), each component -1..1: content enters from the
 * travel side (+x = from the right, +y = from below) and leaves to the opposite side.
 */
internal fun slideAxis(t: Travel): Pair<Int, Int> {
    val dx = t.dx.coerceIn(-1, 1)
    val dy = if (dx == 0) t.dy.coerceIn(-1, 1) else 0
    return dx to dy
}

/** One background thread for details text layout (layouts never race each other). */
@OptIn(ExperimentalCoroutinesApi::class)
private val DetailsPrep = Dispatchers.Default.limitedParallelism(1)

/** Max widths of the block's parts (mock `.details`): 600 wide, title 600, meta part 260, overview 520. */
private val BLOCK_W = 600.dp
private val META_PART_W = 260.dp
private val OVERVIEW_W = 520.dp
private val DOT_PAD = 6.dp
private val PROGRESS_W = 110.dp
/** A meta part squeezed below this is dropped (with its dot) instead of showing "D…". */
private val MIN_PART = 28.dp

/**
 * Every text of the details block, measured exactly as [Txt] would (single line, ellipsis,
 * same style and the same max-width constraints its Row / Column would give it).
 */
private class PreparedDetails(
    val title: MergedTitle,
    val source: TextLayoutResult,
    val chips: List<TextLayoutResult>,
    val alsoOn: Triple<ServerKind, TextLayoutResult, TextLayoutResult>?,
    val heroTitle: TextLayoutResult,
    val heroName: String,
    val meta: List<TextLayoutResult>,
    val dot: TextLayoutResult?,
    val timeLeft: TextLayoutResult?,
    val overview: TextLayoutResult?,
) {
    companion object {
        fun of(t: MergedTitle, m: TextMeasurer, d: Density, display: DisplaySettings): PreparedDetails = with(d) {
            fun line(text: String, style: TextStyle, maxPx: Int) = m.measure(
                text, style, overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
                constraints = Constraints(maxWidth = maxPx.coerceAtLeast(0)), density = d,
            )
            val item = t.primary
            val block = BLOCK_W.roundToPx()
            val alsoStyle = LumenType.Source.copy(color = LumenType.Meta.color, letterSpacing = LumenType.Chip.letterSpacing)
            val other = t.alsoOn.firstOrNull()
            // meta row: the progress bar + time left first (they never shrink: a bar without its
            // time left was the bug), then the parts (each ≤ 260 dp) fitted into what is left —
            // the genre / episode name gives up its room first (MetaFit; web `.hero-meta .parts`)
            val timeLeftText = if (item.played) null else Format.timeLeft(item)
            val timeLeft = timeLeftText?.let { line(it, TimeLeftStyle, block) }
            val progressW = if (timeLeft != null) (PROGRESS_W + 10.dp + 9.dp).roundToPx() + timeLeft.size.width else 0
            val parts = metaParts(item)
            val dotStyle = LumenType.Meta.copy(color = LumenType.Meta.color.copy(alpha = LumenType.Meta.color.alpha * 0.6f))
            val dot = if (parts.size > 1) line("·", dotStyle, block) else null
            val dotW = (dot?.size?.width ?: 0) + (DOT_PAD * 2).roundToPx()
            val natural = parts.map { line(it.text, LumenType.Meta, META_PART_W.roundToPx()) }
            val widths = MetaFit.fit(natural.map { it.size.width }, parts.map { it.soft }, dotW, block - progressW, MIN_PART.roundToPx())
            val meta = natural.mapIndexedNotNull { i, r ->
                when {
                    widths[i] <= 0 -> null
                    widths[i] >= r.size.width -> r
                    else -> line(parts[i].text, LumenType.Meta, widths[i])
                }
            }
            val overview = item.overview?.replace('\n', ' ')?.trim().orEmpty()
                .takeUnless { Format.summaryHidden(item, display) }.orEmpty()
            PreparedDetails(
                title = t,
                source = line((if (!item.fromRequests) item.server.kind.label() else if (item.type == MediaType.SERIES) "Show" else "Movie").uppercase(Locale.ROOT), LumenType.Source, block),
                chips = Format.chips(item.versions.firstOrNull()).map { line(it, LumenType.Chip, block) },
                alsoOn = other?.let { Triple(it.kind, line("also on", alsoStyle, block), line(it.kind.label(), alsoStyle, block)) },
                heroTitle = line(Format.cardTitle(item), LumenType.HeroTitle, block),
                heroName = Format.cardTitle(item),
                meta = meta,
                dot = dot,
                timeLeft = timeLeft,
                overview = overview.takeIf { it.isNotEmpty() }?.let { line(it, LumenType.Overview, OVERVIEW_W.roundToPx()) },
            )
        }
    }
}

private val TimeLeftStyle = LumenType.style(11.sp, FontWeight.SemiBold, LumenType.Meta.color)

/** The server mark(s) over the logo's top-left corner (Home): the copy shown, then "also on". */
@Composable
internal fun LogoServerBadge(kind: ServerKind, also: ServerKind?) {
    Row(
        Modifier.offset(x = (-6).dp, y = (-6).dp)
            .background(Color(0xB3101218), RoundedCornerShape(7.dp))
            .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(7.dp))
            .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        ServerMark(kind, size = 11.dp)
        also?.let { ServerMark(it, size = 11.dp) }
    }
}

/** A pre-measured line: takes exactly its layout's size and draws it (as BasicText would). */
@Composable
private fun Laid(r: TextLayoutResult, modifier: Modifier = Modifier) {
    Spacer(
        modifier
            .layout { m, _ ->
                val p = m.measure(Constraints.fixed(r.size.width, r.size.height))
                layout(p.width, p.height) { p.place(0, 0) }
            }
            .drawBehind { drawText(r) },
    )
}

@Composable
private fun DetailsContent(p: PreparedDetails, active: Boolean) {
    val item = p.title.primary
    Column {
        // the title's logo replaces the source line AND the name once it has loaded (their joint
        // box keeps the layout); the server then shows as a mark on the logo's top-left corner
        val density = LocalDensity.current
        val headH = with(density) { maxOf(p.source.size.height.toDp(), 16.dp) + 5.dp + p.heroTitle.size.height.toDp() }
        TitleOrLogo(
            versions = p.title.versions, name = p.heroName, maxWidth = BLOCK_W, lineHeight = headH,
            active = active, heightFactor = TitleLogo.HOME_HEIGHT_FACTOR, topAligned = true,
            badge = if (LocalServerMarks.current && !item.fromRequests) ({ LogoServerBadge(item.server.kind, p.alsoOn?.first) }) else null,
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // one server: no "JELLYFIN" source label (the line keeps its height)
                    if (LocalServerMarks.current || item.fromRequests) Laid(p.source)
                    else if (p.chips.isEmpty()) Spacer(Modifier.height(with(LocalDensity.current) { p.source.size.height.toDp() }))
                    p.chips.forEach { c ->
                        Box(
                            Modifier.height(16.dp).border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) { Laid(c) }
                    }
                    p.alsoOn?.let { (kind, label, name) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Laid(label)
                            ServerMark(kind, Modifier.padding(start = 5.dp, end = 3.dp), size = 9.dp)
                            Laid(name)
                        }
                    }
                }
                Laid(p.heroTitle, Modifier.padding(top = 5.dp))
            }
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            p.meta.forEachIndexed { i, r ->
                if (i > 0) p.dot?.let { Laid(it, Modifier.padding(horizontal = DOT_PAD)) }
                Laid(r)
            }
            // the bar shows exactly when its time left does
            p.timeLeft?.let {
                ProgressBar(item.progress, PROGRESS_W, Modifier.padding(start = 10.dp))
                Laid(it, Modifier.padding(start = 9.dp))
            }
        }
        p.overview?.let { Laid(it, Modifier.padding(top = 7.dp)) }
    }
}

/**
 * Meta parts: "2024 · 2h 46m · Sci-Fi · PG-13 · ★ 7.4" (episodes lead with S·E · name; the
 * genre / episode name is the soft part). Same parts as the web hero (home.ts metaParts).
 */
internal fun metaParts(item: MediaItem): List<MetaPart> = buildList {
    if (item.type == MediaType.COLLECTION) { add(MetaPart(Format.collectionSize(item))); return@buildList }
    // Live TV: the channel, then the programme's length
    if (item.type == MediaType.CHANNEL) item.seriesTitle?.let { add(MetaPart(it)) }
    if (item.type == MediaType.EPISODE) {
        Format.episodeCode(item)?.let { add(MetaPart(it)) }
        item.title.takeIf { it.isNotBlank() }?.let { add(MetaPart(it, soft = true)) }
    } else item.year?.let { add(MetaPart(it.toString())) }
    Format.runtime(item.durationMs)?.let { add(MetaPart(it)) }
    if (item.type != MediaType.EPISODE) item.genres.firstOrNull()?.let { add(MetaPart(it, soft = true)) }
    item.contentRating?.let { add(MetaPart(it)) }
    Format.score(item)?.let { add(MetaPart(it)) }
    if (item.fromRequests) add(MetaPart(item.request?.let(RequestRules::label) ?: RequestRules.NOT_IN_LIBRARY))
    else if (!item.inLibrary) add(MetaPart(Format.NOT_IN_LIBRARY))
}

private val Int.sp get() = TextUnit(this.toFloat(), TextUnitType.Sp)
