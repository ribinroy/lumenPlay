package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Theme songs for Details (Settings → Display → Theme music). GET-only on both servers; the
 * returned URL carries no credentials (the player's client adds the auth header).
 *  - Plex: the item's `theme` / `grandparentTheme` / `parentTheme` (`/library/metadata/{id}/theme/{ts}`).
 *  - Jellyfin: `/Items/{id}/ThemeSongs` (inherited from the show) → `/Audio/{songId}/stream?static=true`.
 */
object ThemeSongs {
    /** Continuity key: the show for episodes / seasons (one theme across them), else the title. */
    fun key(item: MediaItem): String {
        val id = when (item.type) {
            MediaType.EPISODE, MediaType.SEASON -> item.seriesId ?: item.id
            else -> item.id
        }
        return "${item.server.kind}:${item.server.id}:$id"
    }

    /** `/library/metadata/{id}` JSON → the theme path (own, else the show's, else the season's). */
    fun plexThemePath(json: String): String? {
        val m = Js.parseObject(json).obj("MediaContainer")?.arr("Metadata")?.objects()?.firstOrNull() ?: return null
        return listOf("theme", "grandparentTheme", "parentTheme")
            .firstNotNullOfOrNull { k -> m.str(k)?.takeIf { it.startsWith("/library/metadata/") } }
    }

    /** `/Items/{id}/ThemeSongs` JSON → the first song's id. */
    fun jellyfinSongId(json: String): String? =
        Js.parseObject(json).arr("Items")?.objects()?.firstNotNullOfOrNull { it.str("Id")?.takeIf { id -> id.isNotBlank() } }

    /**
     * The theme's stream URL for [item], or null when it has none. Suspends on the shared
     * cancellable transport: leaving Details cancels the request (any thread may call it).
     * Network errors are thrown (callers use `runSuspendCatching`).
     */
    suspend fun resolve(client: OkHttpClient, session: ServerSession, item: MediaItem): String? {
        val base = session.baseUrl.trimUrl().toHttpUrlOrNull() ?: return null
        return when (session) {
            is PlexSession -> {
                val url = base.newBuilder().addPathSegments("library/metadata").addPathSegment(item.id).build()
                val path = getJson(client, url)?.let(::plexThemePath) ?: return null
                sameServer(base, base.resolve(path))
            }
            is JellyfinSession -> {
                val owner = if (item.type == MediaType.EPISODE || item.type == MediaType.SEASON) item.seriesId ?: item.id else item.id
                val url = base.newBuilder().addPathSegment("Items").addPathSegment(owner).addPathSegment("ThemeSongs")
                    .addQueryParameter("UserId", session.userId)
                    .addQueryParameter("InheritFromParent", "true")
                    .build()
                val song = getJson(client, url)?.let(::jellyfinSongId) ?: return null
                sameServer(base, base.newBuilder().addPathSegment("Audio").addPathSegment(song).addPathSegment("stream")
                    .addQueryParameter("static", "true").build())
            }
        }
    }

    private fun sameServer(base: HttpUrl, url: HttpUrl?): String? =
        url?.takeIf { it.host == base.host && it.port == base.port && it.scheme == base.scheme && !UrlSafety.hasCredentials(it.toString()) }?.toString()

    private suspend fun getJson(client: OkHttpClient, url: HttpUrl): String? {
        val req = Request.Builder().url(url).get().header("Accept", "application/json").build()
        return client.exchange(req).takeIf { it.isSuccessful }?.text
    }
}
