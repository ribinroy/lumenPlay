package com.ribin.lumenplay.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.ServerMarks
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import androidx.compose.ui.unit.sp

/**
 * Generic server marks (not the trademarked logos): an amber chevron for Plex servers and a
 * purple→blue rounded triangle for Jellyfin, a green disc with a play triangle for Emby, drawn from the mock's 20×20 SVG paths. Paths
 * are built once per size (drawWithCache), never per frame.
 */
@Composable
fun ServerMark(kind: ServerKind, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    Box(
        modifier.size(size).drawWithCache {
            val s = this.size.width / 20f
            when (kind) {
                ServerKind.PLEX -> {
                    val p = Path().apply {
                        moveTo(5f * s, 2.5f * s); lineTo(10f * s, 2.5f * s); lineTo(15.5f * s, 10f * s)
                        lineTo(10f * s, 17.5f * s); lineTo(5f * s, 17.5f * s); lineTo(10.5f * s, 10f * s); close()
                    }
                    onDrawBehind { drawPath(p, LumenColors.Plex) }
                }
                ServerKind.JELLYFIN -> {
                    val outer = Path().apply {
                        moveTo(10f * s, 2.2f * s)
                        cubicTo(10.8f * s, 2.2f * s, 11.4f * s, 2.6f * s, 11.8f * s, 3.3f * s)
                        lineTo(18f * s, 14.6f * s)
                        cubicTo(18.7f * s, 15.9f * s, 17.8f * s, 17.4f * s, 16.3f * s, 17.4f * s)
                        lineTo(3.7f * s, 17.4f * s)
                        cubicTo(2.2f * s, 17.4f * s, 1.3f * s, 15.9f * s, 2f * s, 14.6f * s)
                        lineTo(8.2f * s, 3.3f * s)
                        cubicTo(8.6f * s, 2.6f * s, 9.2f * s, 2.2f * s, 10f * s, 2.2f * s); close()
                    }
                    val inner = Path().apply {
                        moveTo(10f * s, 7.6f * s); lineTo(13.6f * s, 14.2f * s); lineTo(6.4f * s, 14.2f * s); close()
                    }
                    val brush = Brush.linearGradient(
                        listOf(LumenColors.JellyfinA, LumenColors.JellyfinB),
                        start = Offset.Zero, end = Offset(this.size.width, this.size.height),
                    )
                    onDrawBehind {
                        drawPath(outer, brush)
                        drawPath(inner, Color(0xE60B0D14))
                    }
                }
                ServerKind.EMBY -> {
                    val play = Path().apply {
                        moveTo(8.2f * s, 6.4f * s); lineTo(14.2f * s, 10f * s); lineTo(8.2f * s, 13.6f * s); close()
                    }
                    onDrawBehind {
                        drawCircle(LumenColors.Emby, 7.8f * s, Offset(10f * s, 10f * s))
                        drawPath(play, Color(0xE60B0D14))
                    }
                }
            }
        },
    )
}

/**
 * Whether per-title server marks / names show at all ([ServerMarks.visible]: two or more servers
 * connected). With one server every title is evidently from it, so cards, details, the player
 * and "Watched on …" show none. Provided by the roots from the server store; not for pickers,
 * sign-in, settings or the header's account avatars (those always name the server).
 */
val LocalServerMarks = staticCompositionLocalOf { true }

/** Tiny source badge (13 dp, dark glass tile with the server mark) — top-right of a card. */
@Composable
fun SourceBadge(kind: ServerKind, modifier: Modifier = Modifier, size: Dp = 13.dp) {
    if (!LocalServerMarks.current) return
    val shape = RoundedCornerShape(size * 0.3f)
    Box(
        modifier.size(size).background(Color(0xB8080A10), shape).border(0.5.dp, Color(0x2EFFFFFF), shape),
        contentAlignment = Alignment.Center,
    ) { ServerMark(kind, size = size * 0.62f) }
}

/**
 * Source marks for a title on one or more servers, always in alphabetical order (Jellyfin,
 * Plex) so the same pair looks the same on every card. Each tile is OPAQUE with a thin dark
 * separator ring, overlapping the previous one like a fanned stack (semi-transparent tiles
 * let the mark underneath show through).
 */
@Composable
fun SourceBadges(primary: ServerKind, others: List<ServerKind>, modifier: Modifier = Modifier, size: Dp = 13.dp) {
    if (!LocalServerMarks.current) return
    val kinds = (others + primary).distinct().sortedBy { it.name }
    if (kinds.size == 1) { SourceBadge(primary, modifier, size); return }
    val step = size * 0.72f
    Box(modifier.size(size + step * (kinds.size - 1), size)) {
        kinds.forEachIndexed { i, k ->
            val shape = RoundedCornerShape(size * 0.3f)
            Box(
                Modifier.offset(x = step * i).size(size)
                    .background(Color(0xFF0A0C12), shape)
                    .border(0.75.dp, Color(0xFF05060A), shape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.matchParentSize().border(0.5.dp, Color(0x2EFFFFFF), shape))
                ServerMark(k, size = size * 0.62f)
            }
        }
    }
}

/**
 * Settings → Display → Watched badges. A watched title: an opaque dark-glass tile (the source
 * badges' family) with a crisp gold tick and, under a hairline, the tiny mark(s) of where it
 * was watched — Plex, Jellyfin or both (alphabetical, like the stacked source marks). A show
 * with episodes left: a pill with the unwatched count.
 */
@Composable
fun WatchedBadge(
    watched: Boolean,
    unwatched: Int?,
    modifier: Modifier = Modifier,
    /** Where it was watched (alphabetical); empty = no marks, just the tick. */
    watchedOn: List<ServerKind> = emptyList(),
    size: Dp = 13.dp,
) {
    val shape = RoundedCornerShape(size * 0.3f)
    if (!watched && unwatched != null && unwatched > 0) {
        val glass = modifier.height(size).background(Color(0xB8080A10), shape).border(0.5.dp, Color(0x2EFFFFFF), shape)
        Box(glass.padding(horizontal = 3.5.dp), contentAlignment = Alignment.Center) {
            Txt(if (unwatched > 99) "99+" else unwatched.toString(), LumenType.Chip.copy(fontSize = 7.5.sp, letterSpacing = 0.sp, color = Color.White))
        }
        return
    }
    if (!watched) return
    // one server: just the tick (where it was watched is evident)
    val kinds = if (LocalServerMarks.current) watchedOn.distinct().sortedBy { it.name } else emptyList()
    val mark = size * 0.5f
    val gap = size * 0.12f
    val width = if (kinds.size <= 1) size else maxOf(size, mark * kinds.size + gap * (kinds.size - 1) + size * 0.4f)
    val height = if (kinds.isEmpty()) size else size + mark + size * 0.3f
    Box(
        modifier.size(width, height)
            // opaque, with a thin dark separator ring (as the stacked source marks)
            .background(Color(0xFF0A0C12), shape)
            .border(0.75.dp, Color(0xFF05060A), shape),
    ) {
        Box(Modifier.matchParentSize().border(0.5.dp, Color(0x2EFFFFFF), shape))
        // the tick, in the top square
        Box(
            Modifier.align(Alignment.TopCenter).size(size).drawWithCache {
                val w = this.size.width
                val check = Path().apply {
                    moveTo(w * 0.27f, w * 0.52f); lineTo(w * 0.44f, w * 0.68f); lineTo(w * 0.74f, w * 0.34f)
                }
                val stroke = Stroke(
                    width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round,
                )
                onDrawBehind { drawPath(check, LumenColors.Accent, style = stroke) }
            },
        )
        if (kinds.isNotEmpty()) {
            // hairline between the tick and the marks
            Box(
                Modifier.align(Alignment.TopCenter).offset(y = size * 0.98f)
                    .size(width - size * 0.36f, 0.5.dp).background(LumenColors.Edge),
            )
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = size * 0.17f),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) { kinds.forEach { ServerMark(it, size = mark) } }
        }
    }
}
