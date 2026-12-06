package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Delete on a Plex Media Server (what Plex Web's "Delete" sends): `DELETE
 * /library/metadata/{ratingKey}` for a movie, show, season or episode — the server removes the
 * files from disk. Only the owner / an admin token may, and only with the server setting
 * "Allow media deletion" on: [access] reads `GET /:/prefs` (answered for admins only; 401 / 403
 * = not an admin). The token travels in a header, never the URL.
 */
class PlexDeleteService(
    private val identity: ClientIdentity,
    private val session: PlexSession,
    private val client: PlexClient? = null,
    private val http: OkHttpClient = Http.client,
) : DeleteService {
    override val server: Server get() = session.server

    private val cached = CachedAccess {
        send(url(":/prefs"), "GET") { DeletePlanner.access(server.kind, admin = true, deletion = DeletePlanner.plexAllowsDeletion(it)) }
    }

    override suspend fun access(): DeleteAccess = cached.get()

    override suspend fun libraryIds(item: MediaItem): Result<List<String>> = Result.success(listOfNotNull(item.libraryId))

    override suspend fun delete(item: MediaItem): Result<Unit> = send(url("library/metadata/${item.id}"), "DELETE") { }

    override fun invalidate(item: MediaItem) {
        client?.forget(session, item.id)
        item.seriesId?.let { client?.forget(session, it) }
    }

    private fun url(path: String): HttpUrl = session.baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments(path).build()

    private suspend fun <T> send(url: HttpUrl, method: String, parse: (String) -> T): Result<T> = runSuspendCatching {
        http.fetch(Request.Builder().url(url).method(method, null).plexHeaders(identity, session.token).build(), parse = parse)
    }.onFailure { CoreLog.w(TAG, "$method ${url.encodedPath} failed", it) }

    private companion object { const val TAG = "PlexDelete" }
}

/**
 * Delete on Jellyfin — and Emby, same endpoints: `DELETE /Items/{id}` (movie, series, season or
 * episode; the server removes the files). The user must be an administrator AND have deletion
 * on: `Policy.EnableContentDeletion` (everywhere) or the item's library folder in
 * `Policy.EnableContentDeletionFromFolders` — [access] reads `GET /Users/{uid}`, [libraryIds]
 * the item's ancestors (`GET /Items/{id}/Ancestors`).
 */
class JellyfinDeleteService(
    private val identity: ClientIdentity,
    private val session: JellyfinSession,
    private val http: OkHttpClient = Http.client,
) : DeleteService {
    override val server: Server get() = session.server

    private val cached = CachedAccess {
        send(url("Users/${session.userId}"), "GET") { DeletePlanner.jellyfinAccess(server.kind, it) }
    }

    override suspend fun access(): DeleteAccess = cached.get()

    override suspend fun libraryIds(item: MediaItem): Result<List<String>> =
        send(url("Items/${item.id}/Ancestors", "userId" to session.userId), "GET") { body ->
            Js.parseArray(body).objects().mapNotNull { it.str("Id") }
        }

    override suspend fun delete(item: MediaItem): Result<Unit> = send(url("Items/${item.id}"), "DELETE") { }

    private fun url(path: String, vararg query: Pair<String, String>): HttpUrl =
        session.baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments(path)
            .apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    private suspend fun <T> send(url: HttpUrl, method: String, parse: (String) -> T): Result<T> = runSuspendCatching {
        http.fetch(Request.Builder().url(url).method(method, null).jellyfinHeaders(identity, session.token).build(), parse = parse)
    }.onFailure { CoreLog.w(TAG, "$method ${url.encodedPath} failed", it) }

    private companion object { const val TAG = "JellyfinDelete" }
}
