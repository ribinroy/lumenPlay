package com.ribin.lumenplay.core.plex

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.SearchHits
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.allPages
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.TtlCache
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Plex Media Server browse client. Every call here is a GET; the token always travels in the
 * `X-Plex-Token` header, never in the URL. Watched / progress writes live in [PlexWrites]
 * ([setPlayed] for the card menu), match fixes in `identify/PlexMatchService`.
 */
class PlexClient(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
    private val clock: () -> Long = System::currentTimeMillis,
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
     * with provider Guids (includeGuids=1) for cross-server de-duplication. Titles only:
     * includeCollections=0 (plus a `type` filter from the caller) keeps a section whose
     * collection mode is "hide items in collections" from folding films into a collection card,
     * and any collection the server still lists is dropped (it isn't playable in a grid).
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
            addQueryParameter("includeCollections", "0")
            if (sort != null) addQueryParameter("sort", sort)
            filters.forEach { (k, v) -> addQueryParameter(k, v) }
        },
        session.token,
        extraHeaders = mapOf(
            "X-Plex-Container-Start" to start.coerceAtLeast(0).toString(),
            "X-Plex-Container-Size" to size.coerceIn(1, 500).toString(),
        ),
    ) { body -> PlexParser.items(body, session.server, start).let { p -> p.copy(items = p.items.filter { it.type != MediaType.COLLECTION }) } }

    /** GET /library/sections/{id}/collections → the section's collections (read-only listing). */
    suspend fun collections(session: PlexSession, sectionId: String, size: Int = 60): Result<List<MediaItem>> = get(
        url(session, "library/sections/$sectionId/collections"),
        session.token,
        extraHeaders = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to size.coerceIn(1, 200).toString()),
    ) { json ->
        PlexParser.items(json, session.server).items
            .filter { it.type == MediaType.COLLECTION }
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

    /** GET /library/sections/{id}/contentRating → the age ratings its titles carry. */
    suspend fun contentRatings(session: PlexSession, sectionId: String): Result<List<String>> =
        get(url(session, "library/sections/$sectionId/contentRating"), session.token) { PlexParser.filterTitles(it) }

    /**
     * GET /hubs/search?query=… → movies, shows, episodes and people matching [query]
     * ([limit] per hub). The query travels in the URL (it is not a secret); the token in a header.
     */
    suspend fun search(session: PlexSession, query: String, limit: Int = 20): Result<SearchHits> = get(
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

    /**
     * GET /library/metadata/{id}/extras → the title's first trailer extra (its ratingKey; null =
     * none). For titles without a `primaryExtraKey` (local trailer files). Read-only.
     */
    suspend fun trailerExtra(session: PlexSession, ratingKey: String): Result<String?> = get(
        url(session, "library/metadata/$ratingKey/extras"),
        session.token,
    ) { PlexParser.trailerExtraId(it) }

    /** GET /library/metadata/{id}/extras → everything PMS keeps with the title [of], in its order. Read-only. */
    suspend fun extras(session: PlexSession, of: MediaItem): Result<List<Extra>> = get(
        url(session, "library/metadata/${of.id}/extras"),
        session.token,
    ) { PlexParser.extras(it, of) }

    /**
     * GET /library/metadata/{id}/similar → PMS's "more like this": titles of the user's own
     * libraries that share genres / tags, with Guids (`includeGuids=1`) for cross-server
     * merging. Some PMS versions answer 404 or an empty container: callers treat a failure as
     * "none". Read-only.
     */
    suspend fun similar(session: PlexSession, ratingKey: String, size: Int = 24): Result<List<MediaItem>> = get(
        url(session, "library/metadata/$ratingKey/similar") {
            addQueryParameter("includeGuids", "1")
            addQueryParameter("count", size.coerceIn(1, 100).toString())
        },
        session.token,
        extraHeaders = mapOf("X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to size.coerceIn(1, 100).toString()),
    ) { PlexParser.items(it, session.server).items }

    /**
     * GET /library/metadata/{id}/children → seasons of a show / episodes of a season, read in
     * pages of [CHILDREN_PAGE] (a long season at once is over the body cap), at most [MAX_CHILDREN].
     */
    suspend fun children(session: PlexSession, ratingKey: String): Result<List<MediaItem>> = runSuspendCatching {
        allPages(CHILDREN_PAGE, MAX_CHILDREN) { start, size -> childrenPage(session, ratingKey, start, size).getOrThrow() }
    }

    /** One page of [children] (X-Plex-Container-Start / Size). */
    suspend fun childrenPage(session: PlexSession, ratingKey: String, start: Int, size: Int): Result<Page<MediaItem>> = get(
        url(session, "library/metadata/$ratingKey/children") { addQueryParameter("includeGuids", "1") },
        session.token,
        extraHeaders = mapOf(
            "X-Plex-Container-Start" to start.coerceAtLeast(0).toString(),
            "X-Plex-Container-Size" to size.coerceIn(1, CHILDREN_PAGE).toString(),
        ),
    ) { PlexParser.items(it, session.server, start) }

    /** GET /library/metadata/{id,id,…} → the titles with every file's streams (HDR, audio), which listings leave out. */
    suspend fun files(session: PlexSession, ids: List<String>): Result<List<MediaItem>> = runSuspendCatching {
        ids.chunked(FILES_PAGE).flatMap { some ->
            get(url(session, "library/metadata/" + some.joinToString(",")) { addQueryParameter("includeGuids", "1") }, session.token) {
                PlexParser.items(it, session.server).items
            }.getOrThrow()
        }
    }

    /** One page of GET /library/metadata/{showId}/allLeaves: a show's episodes in series order. */
    suspend fun allLeaves(session: PlexSession, showId: String, start: Int, size: Int): Result<Page<MediaItem>> = get(
        url(session, "library/metadata/$showId/allLeaves"),
        session.token,
        extraHeaders = mapOf(
            "X-Plex-Container-Start" to start.coerceAtLeast(0).toString(),
            "X-Plex-Container-Size" to size.coerceIn(1, CHILDREN_PAGE).toString(),
        ),
    ) { PlexParser.items(it, session.server, start) }

    /**
     * GET /myplex/account on the server → the signed-in Plex account. Only carries
     * `username` (often the e-mail) and no avatar — prefer `PlexAuth.account` (plex.tv
     * /api/v2/user: display title + avatar) and use this as the LAN-only fallback.
     */
    suspend fun account(session: PlexSession): Result<SignedInUser> =
        get(url(session, "myplex/account"), session.token) { PlexParser.account(it) ?: error("account: no name") }

    // ---- per-session metadata cache --------------------------------------------------------
    //
    // Home asks for the same slow-changing metadata on every load: the section list, the shows
    // behind recently-added seasons (for their provider ids) and season listings (to find the
    // episode after an in-progress one). One PlexClient lives for the whole app, so the cache
    // lives here, keyed by server + address + token: another server, address or Home profile
    // never sees these entries, and [clearCache] drops everything on sign-out.

    /** Cache key; the token is part of it but never printed. */
    private data class SessionKey(val serverId: String, val baseUrl: String, val token: String, val id: String = "") {
        override fun toString() = "SessionKey($serverId, $baseUrl, $id)"
    }

    private fun PlexSession.key(id: String = "") = SessionKey(server.id, baseUrl.trimUrl(), token, id)

    private val librariesCache = TtlCache<SessionKey, List<Library>>(LIBRARIES_TTL_MS, MAX_SESSIONS, clock)
    private val showCache = TtlCache<SessionKey, MediaItem>(SHOW_TTL_MS, MAX_CACHED_ITEMS, clock)
    private val childrenCache = TtlCache<SessionKey, List<MediaItem>>(CHILDREN_TTL_MS, MAX_CACHED_ITEMS, clock)

    /** [libraries], reused for [LIBRARIES_TTL_MS]. */
    suspend fun cachedLibraries(session: PlexSession): Result<List<Library>> =
        librariesCache.getOrLoad(session.key()) { libraries(session) }

    /** [item] for a show (ids, title, art barely change), reused for [SHOW_TTL_MS]. */
    suspend fun cachedShow(session: PlexSession, ratingKey: String): Result<MediaItem> =
        showCache.getOrLoad(session.key(ratingKey)) { item(session, ratingKey) }

    /**
     * [children], reused for [CHILDREN_TTL_MS]. Short on purpose: listings carry watched
     * state, and Up Next must not suggest an episode the user just finished elsewhere.
     */
    suspend fun cachedChildren(session: PlexSession, ratingKey: String): Result<List<MediaItem>> =
        childrenCache.getOrLoad(session.key(ratingKey)) { children(session, ratingKey) }

    /**
     * Forget what is cached about one title after its metadata changed (a match fix): the
     * show itself and its listing, plus every season listing — episode titles and art follow
     * the show's match, and season keys aren't known here (they refill within one load).
     */
    fun forget(session: PlexSession, ratingKey: String) {
        showCache.remove(session.key(ratingKey))
        childrenCache.clear()
    }

    /**
     * Mark [ratingKey] watched / unwatched ([PlexWrites]: /:/scrobble, /:/unscrobble; a show
     * covers its episodes). Cached listings carry watched state, so they are dropped on success.
     */
    suspend fun setPlayed(session: PlexSession, ratingKey: String, played: Boolean): Result<Unit> =
        writes.setPlayed(session, ratingKey, played).onSuccess { childrenCache.clear() }

    private val writes = PlexWrites(identity, http)

    /** Forget every cached listing (sign-out, server removed). */
    fun clearCache() {
        librariesCache.clear()
        showCache.clear()
        childrenCache.clear()
    }

    /**
     * The episode after [ep]: the next one in its season, else the first of the next season
     * (GETs only). [cached] reuses season listings — right for Home's Up Next, not for the
     * player's "next episode", which must see the server's current state.
     */
    suspend fun nextEpisode(session: PlexSession, ep: MediaItem, cached: Boolean = false): Result<MediaItem?> = runSuspendCatching {
        val list: suspend (String) -> List<MediaItem> = { id ->
            (if (cached) cachedChildren(session, id) else children(session, id)).getOrThrow()
        }
        if (ep.type != MediaType.EPISODE) return@runSuspendCatching null
        val seasonId = ep.seasonId ?: return@runSuspendCatching null
        val idx = ep.episodeNumber ?: return@runSuspendCatching null
        list(seasonId)
            .filter { it.type == MediaType.EPISODE && (it.episodeNumber ?: -1) > idx }
            .minByOrNull { it.episodeNumber ?: Int.MAX_VALUE }
            ?: run {
                val seriesId = ep.seriesId ?: return@run null
                val season = ep.seasonNumber ?: return@run null
                val next = list(seriesId)
                    .filter { it.type == MediaType.SEASON && (it.seasonNumber ?: -1) > season }
                    .minByOrNull { it.seasonNumber ?: Int.MAX_VALUE } ?: return@run null
                list(next.id)
                    .filter { it.type == MediaType.EPISODE }
                    .minByOrNull { it.episodeNumber ?: Int.MAX_VALUE }
            }
    }

    private fun url(session: PlexSession, path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        session.baseUrl.apiUrl(path, extra)

    private suspend fun <T> get(
        url: HttpUrl,
        token: String,
        extraHeaders: Map<String, String> = emptyMap(),
        parse: (String) -> T,
    ): Result<T> = runSuspendCatching {
        http.fetch(Request.Builder().url(url).get().plexHeaders(identity, token, extraHeaders).build(), parse = parse)
    }.onFailure { CoreLog.w(TAG, "GET ${url.encodedPath} failed", it) }

    companion object {
        private const val TAG = "PlexClient"

        /** Children listings are read this many at a time (well under the body cap). */
        const val CHILDREN_PAGE = 200
        private const val FILES_PAGE = 20

        /** A listing stops here (no real season / show has more). */
        const val MAX_CHILDREN = 5_000

        // Libraries and show metadata change rarely; season listings carry watched state.
        const val LIBRARIES_TTL_MS = 5 * 60_000L
        const val SHOW_TTL_MS = 10 * 60_000L
        const val CHILDREN_TTL_MS = 2 * 60_000L

        /** Library lists: one per signed-in server / profile. */
        private const val MAX_SESSIONS = 8

        /** Shows + season listings: enough for a Home load (≤ 40 recently-added shows, follow-ups). */
        private const val MAX_CACHED_ITEMS = 200
    }
}
