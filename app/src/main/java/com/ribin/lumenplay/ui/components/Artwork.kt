package com.ribin.lumenplay.ui.components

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
import coil.request.ImageRequest as CoilRequest

/**
 * Turns server-relative artwork into Coil requests through :core's [ArtworkUrls]: the URL
 * carries no credentials, the token rides in a header (X-Plex-Token / X-Emby-Token), and
 * the URL is pinned to the server's own host.
 */
class ArtworkResolver(private val sessions: Map<String, ServerSession>) {

    fun session(server: Server): ServerSession? = sessions[keyOf(server)]

    /** [widthPx]/[heightPx]: the size to ask the server to scale to (real pixels). */
    fun coil(ctx: Context, server: Server, art: Artwork?, widthPx: Int, heightPx: Int): CoilRequest? {
        art ?: return null
        // Watchlist titles that aren't on any server carry plex.tv's public https art (no token)
        if (art.path.startsWith("https://") && server.id == Watchlist.SERVER.id) {
            return CoilRequest.Builder(ctx).data(art.path).size(widthPx, heightPx).allowHardware(true).crossfade(false).build()
        }
        val s = session(server) ?: return null
        val req = ArtworkUrls.request(s, art, widthPx, heightPx) ?: return null
        return CoilRequest.Builder(ctx)
            .data(req.url)
            .apply { req.headers.forEach { (k, v) -> addHeader(k, v) } }
            .size(widthPx, heightPx)
            // hardware bitmaps: uploaded to the GPU on the decoder thread, not on the
            // RenderThread at first draw (Palette copies the focused card's art down itself)
            .allowHardware(true)
            .crossfade(false)
            .build()
    }

    /** A public https image (Plex account avatar, agent-hosted people photos) — no token. */
    fun public(ctx: Context, url: String?, sizePx: Int): CoilRequest? {
        if (url == null || !url.startsWith("https://")) return null
        return CoilRequest.Builder(ctx).data(url).size(sizePx, sizePx).crossfade(false).build()
    }

    companion object {
        fun keyOf(server: Server) = "${server.kind}:${server.id}"
    }
}

val LocalArtwork = staticCompositionLocalOf { ArtworkResolver(emptyMap()) }

/** Which artwork a card of [style] shows for [item]. */
fun cardArt(item: MediaItem, style: CardStyle): Artwork? = when (style) {
    CardStyle.LANDSCAPE -> when (item.type) {
        MediaType.EPISODE -> item.still ?: item.backdrop ?: item.poster
        else -> item.backdrop ?: item.poster
    }
    CardStyle.PORTRAIT -> item.poster ?: item.backdrop
}

/** Nominal art aspect for a card style (the card adapts if the art differs a lot). */
fun styleAspect(style: CardStyle) = if (style == CardStyle.LANDSCAPE) 16f / 9f else 2f / 3f
