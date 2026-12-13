package com.ribin.lumenplay.ui.home

import android.content.Context
import androidx.compose.ui.unit.Density
import coil3.imageLoader
import coil3.request.ImageRequest
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.cardArt
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.styleAspect
import com.ribin.lumenplay.ui.theme.Grid
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * Home's per-row "done" gate (see HomeRepository.loadProgressively): loads the artwork of a
 * row's FIRST SCREENFUL of cards into Coil's memory cache — the exact requests the cards will
 * make (same URL, size and hardware flag → memory-cache hits) — and returns when they are
 * in, or after [TIMEOUT_MS]. The row then appears with its art ready: the cards play their
 * usual reveal (fade + zoom) instead of shimmering, and the next row only starts after.
 * Coil's single decoder thread stays the only place bitmaps decode.
 */
class RowArt(private val context: Context) {

    suspend fun firstScreen(row: HomeRow, resolver: ArtworkResolver, settings: AppSettings) {
        val requests = requests(row, resolver, settings)
        if (requests.isEmpty()) return
        val loader = context.imageLoader
        // on timeout the rest is cancelled: the cards then ask for it themselves
        withTimeoutOrNull(TIMEOUT_MS) {
            coroutineScope { requests.map { r -> async { runSuspendCatching { loader.execute(r) } } }.awaitAll() }
        }
    }

    /** The requests of [row]'s first screenful of cards, mirroring Home + PosterCard. */
    private fun requests(row: HomeRow, resolver: ArtworkResolver, settings: AppSettings): List<ImageRequest> {
        val display = settings.display
        // Home's displayRows: library rows follow Settings → Display → Card artwork and may hide watched titles
        val library = row.kind != HomeRowKind.CONTINUE_WATCHING && row.kind != HomeRowKind.UP_NEXT
        val style = if (library && display.cardArt == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else row.style
        val items = if (library && settings.home.hideWatched) row.items.filter { !it.primary.played } else row.items
        val height = cardHeight(style, display.cardSize.scale)
        val visible = ceil((Grid.W - Grid.EdgeX).value / (height.value * styleAspect(style) + CARD_GAP_DP)).toInt()
        val density = Density(context.resources.displayMetrics.density)
        val hp = with(density) { (height * 1.1f).roundToPx() }
        return items.take(visible).mapNotNull { t ->
            val item = t.primary
            val spoiler = display.blurUnwatchedThumbs && style == CardStyle.LANDSCAPE &&
                item.type == MediaType.EPISODE && !item.played && item.resumePositionMs <= 0L
            val (w, h) = if (spoiler) SPOILER_W to (SPOILER_W / styleAspect(style)).toInt().coerceAtLeast(1)
            else (hp * styleAspect(style)).toInt() to hp
            resolver.coil(context, item.server, cardArt(item, style), w, h)
        }
    }

    private companion object {
        /** A row waits at most this long for its art before the next row starts. */
        const val TIMEOUT_MS = 1_200L
        /** Rail's card spacing. */
        const val CARD_GAP_DP = 12f
        /** PosterCard's spoiler-still width (px). */
        const val SPOILER_W = 40
    }
}
