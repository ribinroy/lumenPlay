package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.ExternalIds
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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Fix Match on a Plex Media Server (what Plex Web's "Fix Match…" / "Refresh Metadata" /
 * "Unmatch" send):
 * - candidates `GET /library/metadata/{id}/matches?manual=1&title=&year=` — an id search
 *   passes Plex's own id syntax as the title ("imdb-tt0111161", "tmdb-603", "tvdb-81189");
 * - apply `PUT /library/metadata/{id}/match?guid=&name=&year=`;
 * - refresh `PUT /library/metadata/{id}/refresh`; unmatch `PUT /library/metadata/{id}/unmatch`.
 * Only the server's owner / admin token may do this; [canEdit] probes `GET /:/prefs` (server
 * settings), which Plex answers for admins only. The token travels in a header, never the URL.
 */
class PlexMatchService(
    private val identity: ClientIdentity,
    private val session: PlexSession,
    private val client: PlexClient,
    private val http: OkHttpClient = Http.client,
) : MatchService {
    override val server: Server get() = session.server

    private val admin = CachedCapability { get(url(":/prefs")) { true } }

    override suspend fun canEdit(): Boolean = admin.get()

    override suspend fun search(target: MediaItem, query: MatchQuery): Result<List<MatchCandidate>> =
        get(url("library/metadata/${target.id}/matches") {
            addQueryParameter("manual", "1")
            addQueryParameter("title", if (query.byId) idTitle(query.ids) else query.title.orEmpty())
            if (!query.byId && query.year != null) addQueryParameter("year", query.year.toString())
        }) { PlexMatchParser.candidates(it, server) }

    override suspend fun apply(target: MediaItem, candidate: MatchCandidate): Result<Unit> =
        put(url("library/metadata/${target.id}/match") {
            addQueryParameter("guid", candidate.ref)
            addQueryParameter("name", candidate.name)
            candidate.year?.let { addQueryParameter("year", it.toString()) }
        })

    override suspend fun refresh(target: MediaItem): Result<Unit> = put(url("library/metadata/${target.id}/refresh"))

    override suspend fun unmatch(target: MediaItem): Result<Unit> = put(url("library/metadata/${target.id}/unmatch"))

    override fun invalidate(target: MediaItem) = client.forget(session, target.id)

    override suspend fun reload(target: MediaItem): Result<MediaItem> = client.item(session, target.id)

    private fun url(path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        session.baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments(path).apply(extra).build()

    private suspend fun <T> get(url: HttpUrl, parse: (String) -> T): Result<T> = runSuspendCatching {
        http.fetch(Request.Builder().url(url).get().plexHeaders(identity, session.token).build(), parse = parse)
    }.onFailure { CoreLog.w(TAG, "GET ${url.encodedPath} failed", it) }

    private suspend fun put(url: HttpUrl): Result<Unit> = runSuspendCatching {
        http.fetch(Request.Builder().url(url).put(ByteArray(0).toRequestBody(null)).plexHeaders(identity, session.token).build()) { }
    }.onFailure { CoreLog.w(TAG, "PUT ${url.encodedPath} failed", it) }

    private companion object {
        const val TAG = "PlexMatch"

        /** Plex's id search syntax (IMDb first: every agent knows it). */
        fun idTitle(ids: ExternalIds): String =
            ids.imdb?.let { "imdb-$it" } ?: ids.tmdb?.let { "tmdb-$it" } ?: ids.tvdb?.let { "tvdb-$it" }.orEmpty()
    }
}
