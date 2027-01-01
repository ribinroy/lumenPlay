package com.ribin.lumenplay.ui.components

import kotlin.math.roundToInt
import coil3.request.crossfade
import coil3.request.allowHardware
import coil3.network.httpHeaders
import coil3.network.NetworkHeaders
import com.ribin.lumenplay.core.library.TitleLogo
import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.ribin.lumenplay.core.ArtworkUrls
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.Watchlist
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ImageRequest
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.requests.Requests
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.music.MusicPic
import coil3.request.CachePolicy
import coil3.size.Scale
import coil3.request.ImageRequest as CoilRequest

/**
 * Turns server-relative artwork into Coil requests through :core's [ArtworkUrls]: the URL
 * carries no credentials, the token rides in a header (X-Plex-Token / Jellyfin `Authorization` + X-Emby-Token), and
 * the URL is pinned to the server's own host.
 */
class ArtworkResolver(private val sessions: Map<String, ServerSession>) {

    fun session(server: Server): ServerSession? = sessions[keyOf(server)]

    /** [widthPx]/[heightPx]: the size to ask the server to scale to (real pixels). */
    fun coil(ctx: Context, server: Server, art: Artwork?, widthPx: Int, heightPx: Int): CoilRequest? {
        art ?: return null
        // Watchlist titles that aren't on any server carry plex.tv's public https art (no token)
        // (request titles: TMDb's)
        if (art.path.startsWith("https://") && (server.id == Watchlist.SERVER.id || server.id == Requests.SERVER.id)) {
            return CoilRequest.Builder(ctx).data(art.path).size(widthPx, heightPx).allowHardware(true).crossfade(false).build()
        }
        return coil(ctx, session(server) ?: return null, art, widthPx, heightPx)
    }

    /** A song's, album's or artist's picture. */
    fun music(ctx: Context, pic: MusicPic?, sizePx: Int): CoilRequest? = pic?.let { coil(ctx, sessions[it.serverKey] ?: return null, it.art, sizePx, sizePx) }

    private fun coil(ctx: Context, s: ServerSession, art: Artwork, widthPx: Int, heightPx: Int): CoilRequest? {
        val req = ArtworkUrls.request(s, art, widthPx, heightPx) ?: return null
        return CoilRequest.Builder(ctx)
            .data(req.url)
            .httpHeaders(headers(req.headers))
            .size(widthPx, heightPx)
            // hardware bitmaps: uploaded to the GPU on the decoder thread, not on the
            // RenderThread at first draw (Palette copies the focused card's art down itself)
            .allowHardware(true)
            .crossfade(false)
            .build()
    }

    /**
     * A title logo ([ArtworkUrls.logo]: a PNG from Plex's transcoder, so its transparency
     * survives), decoded to a SOFTWARE bitmap fitted inside [TitleLogo.REQUEST_W_DP] ×
     * [TitleLogo.REQUEST_H_DP] (TitleOrLogo reads its alpha for the drop shadow and keeps it in its
     * own small cache). One size for every screen: the same file and decoded copy serve them all.
     */
    fun logo(ctx: Context, server: Server, art: Artwork): CoilRequest? {
        val d = ctx.resources.displayMetrics.density
        val widthPx = (TitleLogo.REQUEST_W_DP * d).roundToInt()
        val heightPx = (TitleLogo.REQUEST_H_DP * d).roundToInt()
        // Watchlist titles in no library: plex.tv's public https art only (no token), as [coil]
        val req = if (server.id == Watchlist.SERVER.id || server.id == Requests.SERVER.id) {
            if (!art.path.startsWith("https://")) return null
            ImageRequest(art.path, emptyMap())
        } else {
            val s = session(server) ?: return null
            ArtworkUrls.logo(s, art, widthPx, heightPx) ?: return null
        }
        return CoilRequest.Builder(ctx)
            .data(req.url)
            .httpHeaders(headers(req.headers))
            .size(widthPx, heightPx)
            .scale(Scale.FIT)
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .crossfade(false)
            .build()
    }

    /** A public https image (Plex account avatar, agent-hosted people photos) — no token. */
    fun public(ctx: Context, url: String?, sizePx: Int): CoilRequest? {
        if (url == null || !url.startsWith("https://")) return null
        return CoilRequest.Builder(ctx).data(url).size(sizePx, sizePx).crossfade(false).build()
    }

    private fun headers(h: Map<String, String>): NetworkHeaders =
        NetworkHeaders.Builder().apply { h.forEach { (k, v) -> set(k, v) } }.build()

    companion object {
        fun keyOf(server: Server) = server.key
    }
}

val LocalArtwork = staticCompositionLocalOf { ArtworkResolver(emptyMap()) }

/** Which artwork a card of [style] shows for [item]. */
fun cardArt(item: MediaItem, style: CardStyle): Artwork? = when (style) {
    CardStyle.LANDSCAPE -> when (item.type) {
        MediaType.EPISODE, MediaType.CHANNEL -> item.still ?: item.backdrop ?: item.poster
        else -> item.backdrop ?: item.poster
    }
    CardStyle.PORTRAIT -> item.poster ?: item.backdrop
}

/** Nominal art aspect for a card style (the card adapts if the art differs a lot). */
fun styleAspect(style: CardStyle) = if (style == CardStyle.LANDSCAPE) 16f / 9f else 2f / 3f
