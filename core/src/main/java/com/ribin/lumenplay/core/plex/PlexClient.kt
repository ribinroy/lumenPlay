package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * READ-ONLY Plex Media Server browse client. Every call here is a GET; the token always
 * travels in the `X-Plex-Token` header, never in the URL. Writes live in [PlexWrites].
 */
class PlexClient(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    /** GET /identity → the server's machineIdentifier (validates URL + token). */
    suspend fun identify(baseUrl: String, token: String, name: String = "Plex"): Result<Server> = get(
        baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegment("identity").build(), token,
    ) { PlexParser.machineId(it)?.let { id -> Server(ServerKind.PLEX, id, name) } ?: error("identity: no machineIdentifier") }

    /** GET /library/sections → libraries. */
    suspend fun libraries(session: PlexSession): Result<List<Library>> =
        get(url(session, "library/sections"), session.token) { PlexParser.sections(it, session.server) }

    /**
     * GET /library/sections/{id}/all, paged with X-Plex-Container-Start/Size headers,
     * with provider Guids (includeGuids=1) for cross-server de-duplication.
     */
    suspend fun libraryItems(
        session: PlexSession,
        sectionId: String,
        start: Int = 0,
        size: Int = 50,
        /** Plex sort, e.g. "addedAt:desc", "originallyAvailableAt:desc"; null = server default (title). */
        sort: String? = null,
        /** Extra filters, e.g. "genre" to a genre tag id, "actor" to a person tag id. */
        filters: Map<String, String> = emptyMap(),
    ): Result<Page<MediaItem>> = get(
        url(session, "library/sections/$sectionId/all") {
            addQueryParameter("includeGuids", "1")
            if (sort != null) addQueryParameter("sort", sort)
            filters.forEach { (k, v) -> addQueryParameter(k, v) }
        },
        session.token,
        extraHeaders = mapOf(
            "X-Plex-Container-Start" to start.coerceAtLeast(0).toString(),
            "X-Plex-Container-Size" to size.coerceIn(1, 500).toString(),
        ),
    ) { PlexParser.items(it, session.server, start) }

    /** GET /library/sections/{id}/collections → the section's collections (read-only listing). */
    suspend fun collections(session: PlexSession, sectionId: String, size: Int = 60): Result<List<MediaItem>> = get(
        url(session, "library/sections/$sectionId/collections"),
        session.token,
        extraHeaders = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to size.coerceIn(1, 200).toString()),
    ) { json ->
        PlexParser.items(json, session.server).items
            .filter { it.type == com.ribin.lumenplay.core.model.MediaType.COLLECTION }
            .map { if (it.libraryId == null) it.copy(libraryId = sectionId) else it }
    }

    /** GET /library/collections/{id}/children → the titles in a collection. */
    suspend fun collectionItems(session: PlexSession, collectionId: String, size: Int = 200): Result<List<MediaItem>> = get(
        url(session, "library/collections/$collectionId/children") { addQueryParameter("includeGuids", "1") },
        session.token,
        extraHeaders = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to size.coerceIn(1, 500).toString()),
    ) { PlexParser.items(it, session.server).items }

    /**
     * GET /library/all?guid=a,b,… → this server's items carrying any of the given Plex GUIDs
     * (`plex://movie/…`, `plex://show/…`): maps Watchlist entries to playable titles.
     */
    suspend fun byGuids(session: PlexSession, guids: List<String>): Result<List<MediaItem>> {
        if (guids.isEmpty()) return Result.success(emptyList())
        return get(
            url(session, "library/all") {
                addQueryParameter("guid", guids.joinToString(","))
                addQueryParameter("includeGuids", "1")
            },
            session.token,
        ) { PlexParser.items(it, session.server).items }
    }

    /** GET /library/sections/{id}/genre → genre title → key (a read-only listing). */
    suspend fun genres(session: PlexSession, sectionId: String): Result<Map<String, String>> =
        get(url(session, "library/sections/$sectionId/genre"), session.token) { PlexParser.genres(it) }

    /**
     * GET /hubs/search?query=… → movies, shows, episodes and people matching [query]
     * ([limit] per hub). The query travels in the URL (it is not a secret); the token in a header.
     */
    suspend fun search(session: PlexSession, query: String, limit: Int = 20): Result<com.ribin.lumenplay.core.library.SearchHits> = get(
        url(session, "hubs/search") {
            addQueryParameter("query", query)
            addQueryParameter("limit", limit.coerceIn(1, 100).toString())
            addQueryParameter("includeGuids", "1")
            addQueryParameter("includeCollections", "0")
            addQueryParameter("includeExternalMedia", "0")
        },
        session.token,
    ) { PlexParser.searchHubs(it, session.server) }

    /** GET /library/onDeck → Continue Watching. */
    suspend fun onDeck(session: PlexSession, size: Int = 24): Result<List<MediaItem>> = get(
        url(session, "library/onDeck") { addQueryParameter("includeGuids", "1") },
        session.token,
        extraHeaders = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to size.toString()),
    ) { PlexParser.items(it, session.server).items }

    /**
     * GET /library/recentlyAdded → newest additions across all libraries (movies, plus
     * seasons / episodes for shows — callers fold those into their show).
     */
    suspend fun recentlyAdded(session: PlexSession, size: Int = 40): Result<List<MediaItem>> = get(
        url(session, "library/recentlyAdded") { addQueryParameter("includeGuids", "1") },
        session.token,
        extraHeaders = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to size.coerceIn(1, 200).toString()),
    ) { PlexParser.items(it, session.server).items }

    /** GET /library/metadata/{id}?includeGuids=1 → full item details. */
    suspend fun item(session: PlexSession, ratingKey: String): Result<MediaItem> = get(
        url(session, "library/metadata/$ratingKey") { addQueryParameter("includeGuids", "1") },
        session.token,
    ) { PlexParser.metadata(it, session.server) ?: error("metadata: not found") }

    /** GET /library/metadata/{id}/children → seasons of a show / episodes of a season. */
    suspend fun children(session: PlexSession, ratingKey: String): Result<List<MediaItem>> = get(
        url(session, "library/metadata/$ratingKey/children") { addQueryParameter("includeGuids", "1") },
        session.token,
    ) { PlexParser.items(it, session.server).items }

    /**
     * GET /myplex/account on the server → the signed-in Plex account. Only carries
     * `username` (often the e-mail) and no avatar — prefer `PlexAuth.account` (plex.tv
     * /api/v2/user: display title + avatar) and use this as the LAN-only fallback.
     */
    suspend fun account(session: PlexSession): Result<SignedInUser> =
        get(url(session, "myplex/account"), session.token) { PlexParser.account(it) ?: error("account: no name") }

    private fun url(session: PlexSession, path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        session.baseUrl.trimUrl().toHttpUrl().newBuilder().addPathSegments(path).apply(extra).build()

    private suspend fun <T> get(
        url: HttpUrl,
        token: String,
        extraHeaders: Map<String, String> = emptyMap(),
        parse: (String) -> T,
    ): Result<T> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url).get().apply {
                identity.plexHeaders().forEach { (k, v) -> header(k, v) }
                extraHeaders.forEach { (k, v) -> header(k, v) }
                header("X-Plex-Token", token)
            }.build()
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("GET ${url.encodedPath} failed: HTTP ${resp.code}")
                parse(text)
            }
        }.onFailure { CoreLog.w(TAG, "GET ${url.encodedPath} failed", it) }
    }

    private companion object {
        const val TAG = "PlexClient"
    }
}
