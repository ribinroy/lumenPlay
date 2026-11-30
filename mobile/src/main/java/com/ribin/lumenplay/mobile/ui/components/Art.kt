package com.ribin.lumenplay.mobile.ui.components

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.ribin.lumenplay.core.ArtworkUrls
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.Watchlist
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.mobile.MobileGraph
import coil.request.ImageRequest as CoilRequest

/**
 * Server-relative artwork → Coil requests via :core's [ArtworkUrls]: the token rides in a header
 * (never the URL) and the URL is pinned to the server's own host. The server scales the image
 * to the card's real pixel size.
 */
class ArtResolver(private val sessions: Map<String, ServerSession>) {
    fun request(ctx: Context, server: Server, art: Artwork?, widthPx: Int, heightPx: Int): CoilRequest? {
        art ?: return null
        // Watchlist titles on no server carry plex.tv's public https art (no token)
        if (art.path.startsWith("https://") && server.id == Watchlist.SERVER.id) {
            return CoilRequest.Builder(ctx).data(art.path).size(widthPx, heightPx).build()
        }
        val s = sessions[MobileGraph.serverKey(server)] ?: return null
        val req = ArtworkUrls.request(s, art, widthPx, heightPx) ?: return null
        return CoilRequest.Builder(ctx)
            .data(req.url)
            .apply { req.headers.forEach { (k, v) -> addHeader(k, v) } }
            .size(widthPx, heightPx)
            .build()
    }

    companion object {
        fun of(sessions: List<ServerSession>) = ArtResolver(sessions.associateBy { MobileGraph.serverKey(it.server) })
    }
}

val LocalArt = staticCompositionLocalOf { ArtResolver(emptyMap()) }

/** Which artwork a card of [style] shows (same choice as the TV app). */
fun cardArt(item: MediaItem, style: CardStyle): Artwork? = when (style) {
    CardStyle.LANDSCAPE -> when (item.type) {
        MediaType.EPISODE -> item.still ?: item.backdrop ?: item.poster
        else -> item.backdrop ?: item.poster
    }
    CardStyle.PORTRAIT -> item.poster ?: item.backdrop
}

/** Card / hero texts. */
object Texts {
    /** "Show · S1 E2" for episodes, the title otherwise. */
    fun title(i: MediaItem): String = if (i.type == MediaType.EPISODE) i.seriesTitle ?: i.title else i.title

    fun subtitle(i: MediaItem): String? = when (i.type) {
        MediaType.EPISODE -> listOfNotNull(
            listOfNotNull(i.seasonNumber?.let { "S$it" }, i.episodeNumber?.let { "E$it" }).joinToString(" ").ifBlank { null },
            i.title.takeIf { it.isNotBlank() && it != i.seriesTitle },
        ).joinToString(" · ").ifBlank { null }
        MediaType.SERIES -> listOfNotNull(i.year?.toString(), i.childCount?.let { if (it == 1) "1 season" else "$it seasons" }).joinToString(" · ").ifBlank { null }
        else -> i.year?.toString()
    }

    /** "1 h 12 min", "48 min". */
    fun duration(ms: Long): String {
        val min = (ms / 60_000).toInt()
        return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
    }

    /** "32 min left" for something in progress. */
    fun left(i: MediaItem): String? {
        val d = i.durationMs ?: return null
        if (i.resumePositionMs <= 0 || i.played) return null
        return "${duration((d - i.resumePositionMs).coerceAtLeast(60_000))} left"
    }

    /** 1:02:03 / 4:05 player clock. */
    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000).toInt()
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
