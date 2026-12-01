package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.library.WatchlistEntry
import com.ribin.lumenplay.core.library.Watchlist
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The signed-in account's Plex Watchlist (discover.provider.plex.tv) — READ-ONLY: one GET,
 * the account token in the `X-Plex-Token` header. Nothing is ever added or removed.
 */
class PlexDiscover(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
    private val base: String = "https://discover.provider.plex.tv",
) {
    /** GET /library/sections/watchlist/all → watchlisted movies + shows, newest first. */
    suspend fun watchlist(accountToken: String, size: Int = 60): Result<List<WatchlistEntry>> = runSuspendCatching {
        val url = base.toHttpUrl().newBuilder()
            .addPathSegments("library/sections/watchlist/all")
            .addQueryParameter("includeGuids", "1")
            .build()
        val paging = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to size.coerceIn(1, 200).toString())
        http.fetch(Request.Builder().url(url).get().plexHeaders(identity, accountToken, paging).build(), parse = ::parse)
    }.onFailure { CoreLog.w(TAG, "watchlist failed", it) }

    companion object {
        private const val TAG = "PlexDiscover"

        /** Watchlist JSON → entries (movies + shows only; artwork is absolute https on plex.tv). */
        fun parse(json: String): List<WatchlistEntry> {
            val list = Js.parseObject(json).obj("MediaContainer")?.arr("Metadata")?.objects().orEmpty()
            return list.mapNotNull { o ->
                val item = PlexParser.item(o, Watchlist.SERVER) ?: return@mapNotNull null
                if (item.type != MediaType.MOVIE && item.type != MediaType.SERIES) return@mapNotNull null
                WatchlistEntry(
                    item = item.copy(
                        // only public https art is kept (it is fetched without any token)
                        poster = item.poster?.takeIf { it.path.startsWith("https://") },
                        backdrop = item.backdrop?.takeIf { it.path.startsWith("https://") },
                    ),
                    plexGuid = o.str("guid")?.takeIf { it.startsWith("plex://") },
                )
            }
        }
    }
}
