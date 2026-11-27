package com.ribin.lumenplay.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import androidx.compose.ui.unit.sp

/**
 * Generic server marks (not the trademarked logos): an amber chevron for Plex servers and a
 * purple→blue rounded triangle for Jellyfin, drawn from the mock's 20×20 SVG paths. Paths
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
            }
        },
    )
}

/** Tiny source badge (13 dp, dark glass tile with the server mark) — top-right of a card. */
@Composable
fun SourceBadge(kind: ServerKind, modifier: Modifier = Modifier, size: Dp = 13.dp) {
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
 * Settings → Display → Watched badges: a tiny dark-glass tile (same family as [SourceBadge])
 * with a check for a watched title, or a pill with the unwatched-episode count for a show.
 */
@Composable
fun WatchedBadge(watched: Boolean, unwatched: Int?, modifier: Modifier = Modifier, size: Dp = 13.dp) {
    val shape = RoundedCornerShape(size * 0.3f)
    val glass = modifier.height(size).background(Color(0xB8080A10), shape).border(0.5.dp, Color(0x2EFFFFFF), shape)
    if (!watched && unwatched != null && unwatched > 0) {
        Box(glass.padding(horizontal = 3.5.dp), contentAlignment = Alignment.Center) {
            Txt(if (unwatched > 99) "99+" else unwatched.toString(), LumenType.Chip.copy(fontSize = 7.5.sp, letterSpacing = 0.sp, color = Color.White))
        }
    } else if (watched) {
        Box(
            glass.width(size).drawWithCache {
                val w = this.size.width
                val check = Path().apply {
                    moveTo(w * 0.27f, w * 0.52f); lineTo(w * 0.44f, w * 0.68f); lineTo(w * 0.74f, w * 0.34f)
                }
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = w * 0.12f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round,
                )
                onDrawBehind { drawPath(check, LumenColors.Accent, style = stroke) }
            },
        )
    }
}
