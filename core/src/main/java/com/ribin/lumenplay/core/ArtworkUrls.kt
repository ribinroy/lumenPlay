package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ImageRequest
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.trimUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.HttpUrl

/**
 * Turns a server-relative [Artwork] into a fetchable [ImageRequest]. The token goes into a
 * HEADER (X-Plex-Token; Jellyfin `Authorization` + X-Emby-Token) — never into the URL — and the resolved URL must stay
 * on the session's own host, so a hostile metadata value can't redirect the token elsewhere.
 */
object ArtworkUrls {
    private val TOKEN_PARAMS = setOf("x-plex-token", "api_key", "x-emby-token", "apikey", "token")

    fun request(session: ServerSession, art: Artwork, width: Int, height: Int): ImageRequest? = when (session) {
        is PlexSession -> plex(session, art, width, height)
        is JellyfinSession -> jellyfin(session, art, width, height)
    }

    /**
     * A title logo (transparent art): like [request], but Plex's transcoder is asked for a PNG
     * (its default JPEG would flatten the transparency onto black). Jellyfin / Emby keep the
     * logo's own alpha (PNG / WebP) already.
     */
    fun logo(session: ServerSession, art: Artwork, width: Int, height: Int): ImageRequest? = when (session) {
        is PlexSession -> plex(session, art, width, height, png = true)
        is JellyfinSession -> jellyfin(session, art, width, height)
    }

    /** Plex photo transcoder: a right-sized JPEG (or [png]) instead of the full-resolution original. */
    fun plex(session: PlexSession, art: Artwork, width: Int, height: Int, png: Boolean = false): ImageRequest? {
        val server = session.baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        val original = server.resolve(art.path)?.let { stripTokens(it) } ?: return null
        if (original.host != server.host || original.port != server.port) return null
        val url = server.newBuilder()
            .addPathSegments("photo/:/transcode")
            .addQueryParameter("width", width.toString())
            .addQueryParameter("height", height.toString())
            .addQueryParameter("minSize", "1")
            .addQueryParameter("upscale", "0")
            .apply { if (png) addQueryParameter("format", "png") }
            .addQueryParameter("url", original.encodedPath + (original.encodedQuery?.let { "?$it" } ?: ""))
            .build()
        return ImageRequest(url.toString(), mapOf("X-Plex-Token" to session.token))
    }

    /** Jellyfin `/Items/{id}/Images/{type}` (or `/Users/{id}/Images/Primary`) scaled server-side. */
    fun jellyfin(session: JellyfinSession, art: Artwork, width: Int, height: Int): ImageRequest? {
        val server = session.baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        // Path segments are appended to the base URL (keeps any reverse-proxy base path and
        // can't change host); any query in the stored path is ignored.
        val path = art.path.substringBefore('?').trimStart('/')
        if (path.isEmpty() || path.split('/').any { it == ".." }) return null
        val clean = server.newBuilder().addPathSegments(path).build()
        val url = clean.newBuilder()
            .setQueryParameter("maxWidth", width.toString())
            .setQueryParameter("maxHeight", height.toString())
            .setQueryParameter("quality", "90")
            .apply { art.tag?.let { setQueryParameter("tag", it) } }
            .build()
        return ImageRequest(url.toString(), jellyfinImageHeaders(session))
    }

    /**
     * Jellyfin: `Authorization: MediaBrowser Token="…"` (the only header Jellyfin reads with
     * legacy authorization off) plus `X-Emby-Token`; Emby: `X-Emby-Token` only.
     */
    private fun jellyfinImageHeaders(session: JellyfinSession): Map<String, String> = buildMap {
        if (session.server.kind == ServerKind.JELLYFIN) put("Authorization", "MediaBrowser Token=\"${session.token.replace("\"", "")}\"")
        put("X-Emby-Token", session.token)
    }

    private fun stripTokens(url: HttpUrl): HttpUrl {
        val b = url.newBuilder()
        url.queryParameterNames.filter { it.lowercase() in TOKEN_PARAMS }.forEach { b.removeAllQueryParameters(it) }
        return b.build()
    }
}
