package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.obj
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Fix Match on Jellyfin — and Emby, which shares these endpoints (what their web clients'
 * "Identify" / "Refresh metadata" / "Edit metadata" send):
 * - candidates `POST /Items/RemoteSearch/{Movie|Series}` with a `SearchInfo` (name + year, or
 *   provider ids) — a POST although it changes nothing: the query is a JSON body;
 * - apply `POST /Items/RemoteSearch/Apply/{id}` with the chosen result object (the server then
 *   refreshes the title itself, replacing its images);
 * - refresh `POST /Items/{id}/Refresh` (full metadata + images, recursive so a show's seasons
 *   and episodes follow);
 * - unmatch: the item as the server has it with empty `ProviderIds`, saved via `POST /Items/{id}`.
 * Needs an administrator: [canEdit] reads `Policy.IsAdministrator` of `GET /Users/{uid}`.
 */
class JellyfinMatchService(
    private val identity: ClientIdentity,
    private val session: JellyfinSession,
    private val client: JellyfinClient,
    private val http: OkHttpClient = Http.client,
) : MatchService {
    override val server: Server get() = session.server

    private val admin = CachedCapability {
        send(get(url("Users/${session.userId}"))) { Js.parseObject(it).obj("Policy")?.bool("IsAdministrator") == true }
    }

    override suspend fun canEdit(): Boolean = admin.get()

    override suspend fun search(target: MediaItem, query: MatchQuery): Result<List<MatchCandidate>> {
        val kind = if (target.type == MediaType.SERIES) "Series" else "Movie"
        val body = buildJsonObject {
            putJsonObject("SearchInfo") {
                if (!query.byId) {
                    put("Name", query.title.orEmpty())
                    query.year?.let { put("Year", it) }
                }
                putJsonObject("ProviderIds") { providerIds(query.ids).forEach { (k, v) -> put(k, v) } }
            }
            put("ItemId", target.id)
            put("IncludeDisabledProviders", true)
        }
        return send(post(url("Items/RemoteSearch/$kind"), body.toString())) { JellyfinMatchParser.candidates(it, server) }
    }

    override suspend fun apply(target: MediaItem, candidate: MatchCandidate): Result<Unit> =
        send(post(url("Items/RemoteSearch/Apply/${target.id}") { addQueryParameter("ReplaceAllImages", "true") }, candidate.ref)) { }

    override suspend fun refresh(target: MediaItem): Result<Unit> = send(post(url("Items/${target.id}/Refresh") {
        addQueryParameter("Recursive", "true")
        addQueryParameter("MetadataRefreshMode", "FullRefresh")
        addQueryParameter("ImageRefreshMode", "FullRefresh")
        addQueryParameter("ReplaceAllMetadata", "true")
        addQueryParameter("ReplaceAllImages", "true")
    }, null)) { }

    /**
     * `POST /Items/{id}` replaces the item's editable fields with the body, so it must be the
     * item as the server has it now (read just before), changed only in `ProviderIds`.
     */
    override suspend fun unmatch(target: MediaItem): Result<Unit> = runSuspendCatching {
        val current = send(get(url("Users/${session.userId}/Items/${target.id}"))) { Js.parseObject(it) }.getOrThrow()
        val cleared = JsonObject(current + ("ProviderIds" to JsonObject(emptyMap())))
        send(post(url("Items/${target.id}"), cleared.toString())) { }.getOrThrow()
    }

    override suspend fun reload(target: MediaItem): Result<MediaItem> = client.item(session, target.id)

    private fun url(path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        session.baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments(path).apply(extra).build()

    private fun get(url: HttpUrl): Request = Request.Builder().url(url).get().jellyfinHeaders(identity, session.token).build()

    private fun post(url: HttpUrl, json: String?): Request = Request.Builder().url(url)
        .post((json ?: "").toRequestBody(if (json != null) JSON else null))
        .jellyfinHeaders(identity, session.token)
        .build()

    private suspend fun <T> send(req: Request, parse: (String) -> T): Result<T> = runSuspendCatching {
        http.fetch(req, parse = parse)
    }.onFailure { CoreLog.w(TAG, "${req.method} ${req.url.encodedPath} failed", it) }

    private companion object {
        const val TAG = "JellyfinMatch"
        val JSON = "application/json".toMediaType()

        /** Jellyfin's provider-id keys. */
        fun providerIds(ids: ExternalIds): List<Pair<String, String>> = listOfNotNull(
            ids.imdb?.let { "Imdb" to it },
            ids.tmdb?.let { "Tmdb" to it },
            ids.tvdb?.let { "Tvdb" to it },
        )
    }
}
