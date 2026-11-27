package com.ribin.lumenplay.ui.components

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenType
import java.util.Locale

/** Direction of the focus move that changed the details (drives the slide). */
data class Travel(val dx: Int, val dy: Int) {
    companion object {
        val NONE = Travel(0, 0)
    }
}

/**
 * The details block at the top of Home (mock `.details`, pinned at 48,68, 600 wide, fixed
 * 110 dp tall): source + tech chips · 1-line title · meta (year · runtime · genre · rating,
 * progress + time left) · 1-line overview. Swaps by cross-fade + 12 dp slide in the
 * direction of travel — in: slide 230 ms + fade 190 ms; out: slide 170 ms + fade 130 ms
 * (LumenTV `Feature`). The height never changes, so nothing below moves.
 */
@Composable
fun DetailsBlock(title: MergedTitle?, travel: Travel, modifier: Modifier = Modifier, placeholder: @Composable () -> Unit = {}) {
    val shiftPx = with(LocalDensity.current) { 12.dp.roundToPx() }
    val light = LocalLightweight.current
    AnimatedContent(
        targetState = title,
        modifier = modifier.height(110.dp),
        contentAlignment = Alignment.TopStart,
        contentKey = { it?.key },
        transitionSpec = {
            val dx = travel.dx.coerceIn(-1, 1)
            val dy = if (dx == 0) travel.dy.coerceIn(-1, 1) else 0
            val k = if (light) 0.5f else 1f
            (slideIn(tween((230 * k).toInt())) { IntOffset(dx * shiftPx, dy * shiftPx) } + fadeIn(tween((190 * k).toInt()))) togetherWith
                (slideOut(tween((170 * k).toInt())) { IntOffset(-dx * shiftPx, -dy * shiftPx) } + fadeOut(tween((130 * k).toInt()))) using
                SizeTransform(clip = false)
        },
        label = "details",
    ) { t ->
        if (t == null) placeholder() else DetailsContent(t)
    }
}

@Composable
private fun DetailsContent(t: MergedTitle) {
    val item = t.primary
    val version = item.versions.firstOrNull()
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(item.server.kind.label().uppercase(Locale.ROOT), LumenType.Source)
            Format.chips(version).forEach { TechChip(it) }
            t.alsoOn.firstOrNull()?.let { other ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt("also on", LumenType.Source.copy(color = LumenType.Meta.color, letterSpacing = LumenType.Chip.letterSpacing))
                    ServerMark(other.kind, Modifier.padding(start = 5.dp, end = 3.dp), size = 9.dp)
                    Txt(other.kind.label(), LumenType.Source.copy(color = LumenType.Meta.color, letterSpacing = LumenType.Chip.letterSpacing))
                }
            }
        }
        Txt(Format.cardTitle(item), LumenType.HeroTitle, Modifier.padding(top = 5.dp).widthIn(max = 600.dp))
        MetaLine(item, Modifier.padding(top = 4.dp))
        val overview = item.overview?.replace('\n', ' ')?.trim().orEmpty()
        if (overview.isNotEmpty()) Txt(overview, LumenType.Overview, Modifier.padding(top = 7.dp).widthIn(max = 520.dp))
    }
}

/** "2024 · 2h 46m · Sci-Fi · PG-13  [progress] 1h 01m left" (episodes lead with S·E · name). */
@Composable
fun MetaLine(item: MediaItem, modifier: Modifier = Modifier) {
    val parts = buildList {
        if (item.type == MediaType.EPISODE) {
            Format.episodeCode(item)?.let(::add)
            item.title.takeIf { it.isNotBlank() }?.let(::add)
        } else item.year?.let { add(it.toString()) }
        Format.runtime(item.durationMs)?.let(::add)
        if (item.type != MediaType.EPISODE) item.genres.firstOrNull()?.let(::add)
        item.contentRating?.let(::add)
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, p ->
            if (i > 0) Dot()
            Txt(p, LumenType.Meta, Modifier.widthIn(max = 260.dp))
        }
        if (item.progress > 0f && !item.played) {
            ProgressBar(item.progress, 110.dp, Modifier.padding(start = 10.dp))
            Format.timeLeft(item)?.let { Txt(it, LumenType.style(11.sp, androidx.compose.ui.text.font.FontWeight.SemiBold, LumenType.Meta.color), Modifier.padding(start = 9.dp)) }
        }
    }
}

private val Int.sp get() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)
