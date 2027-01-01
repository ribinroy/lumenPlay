package com.ribin.lumenplay.core.jellyfin

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.allPages
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.util.CoreLog
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.PersonDetails
import com.ribin.lumenplay.core.livetv.LiveTvClient
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.profiles.ProfileJson
import com.ribin.lumenplay.core.profiles.ProfileUser
import java.time.Duration
import java.time.Instant

/**
 * Jellyfin browse client (GETs, plus the one write: [setPlayed]). The token travels in headers
 * ([com.ribin.lumenplay.core.jellyfinAuthHeaders]: `Authorization` for Jellyfin, the
 * `X-Emby-*` ones for Emby / legacy servers) — never in the URL.
 */
class JellyfinClient(
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) {
    /** Live TV on the same servers: channels, guide, streams. */
    val live by lazy { LiveTvClient(identity, http) }

    /** GET /System/Info/Public → server id + name (no auth needed; validates the URL). */
    suspend fun publicInfo(baseUrl: String): Result<Server> =
        get(baseUrl.apiUrl("System/Info/Public"), null) {
            JellyfinParser.publicInfo(it) ?: error("publicInfo: no Id")
        }

    /**
     * GET /Users/Public (no auth) → the users the server lists on its sign-in screen (empty
     * when the admin hides them).
     */
    suspend fun publicUsers(baseUrl: String): Result<List<ProfileUser>> =
        get(baseUrl.apiUrl("Users/Public"), null) {
            ProfileJson.jellyfinUsers(it)
        }

    /** GET /Users/Me → the signed-in user (name + avatar). */
    suspend fun me(session: JellyfinSession): Result<SignedInUser> =
        get(url(session, "Users/Me"), session) { JellyfinParser.user(it) ?: error("Users/Me: no Name") }

    /** GET /Users/{uid}/Views → libraries. */
    suspend fun libraries(session: JellyfinSession): Result<List<Library>> =
        get(url(session, "Users/${session.userId}/Views"), session) { JellyfinParser.views(it, session.server) }

    /** Movies + series in a library, paged, with provider ids + overview. */
    suspend fun libraryItems(
        session: JellyfinSession,
        parentId: String,
        start: Int = 0,
        limit: Int = 50,
        /** Jellyfin SortBy, e.g. "DateCreated", "PremiereDate,SortName". */
        sortBy: String = "SortName",
        descending: Boolean = false,
        /** Restrict to these types; null = movies + series. */
        types: String = "Movie,Series",
        /** Only items of this genre (by name). */
        genres: String? = null,
        /** More of the server's own filters ([com.ribin.lumenplay.core.library.LibraryFilters.jellyfinParams]). */
        filters: Map<String, String> = emptyMap(),
        /** More Fields ("MediaSources"). */
        extraFields: String? = null,
    ): Result<Page<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("ParentId", parentId)
            if (genres != null) addQueryParameter("Genres", genres)
            addQueryParameter("Recursive", "true")
            // a user's "group movies into collections" must never fold the grid into box sets
            addQueryParameter("CollapseBoxSetItems", "false")
            addQueryParameter("IncludeItemTypes", types)
            addQueryParameter("Fields", listOfNotNull(FIELDS, extraFields).joinToString(","))
            filters.forEach { (k, v) -> addQueryParameter(k, v) }
            addQueryParameter("SortBy", sortBy)
            addQueryParameter("SortOrder", if (descending) "Descending" else "Ascending")
            addQueryParameter("StartIndex", start.coerceAtLeast(0).toString())
            addQueryParameter("Limit", limit.coerceIn(1, 500).toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server, start) }

    /**
     * [limit] movies / series of a library that have a backdrop, in random order (`SortBy=Random`:
     * shuffled anew by the server on every call), with only what a backdrop slide needs.
     */
    suspend fun randomItems(session: JellyfinSession, parentId: String, limit: Int, types: String): Result<Page<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("ParentId", parentId)
            addQueryParameter("Recursive", "true")
            addQueryParameter("CollapseBoxSetItems", "false")
            addQueryParameter("IncludeItemTypes", types)
            addQueryParameter("ImageTypes", "Backdrop")
            addQueryParameter("SortBy", "Random")
            addQueryParameter("Fields", "ProviderIds,OfficialRating,ProductionYear")
            addQueryParameter("EnableImageTypes", "Backdrop,Logo")
            addQueryParameter("ImageTypeLimit", "1")
            addQueryParameter("EnableUserData", "false")
            addQueryParameter("Limit", limit.coerceIn(1, 500).toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server) }

    /** A page of the titles of a library the user has watched: what tells copies apart, nothing else. */
    suspend fun watchedItems(session: JellyfinSession, parentId: String, types: String, start: Int, limit: Int): Result<Page<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("ParentId", parentId)
            addQueryParameter("Recursive", "true")
            addQueryParameter("CollapseBoxSetItems", "false")
            addQueryParameter("IncludeItemTypes", types)
            addQueryParameter("IsPlayed", "true")
            addQueryParameter("Fields", "ProviderIds,ProductionYear")
            addQueryParameter("EnableImages", "false")
            addQueryParameter("SortBy", "SortName")
            addQueryParameter("StartIndex", start.toString())
            addQueryParameter("Limit", limit.toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server, start) }

    /** GET /Items/Filters → the age ratings used in a library. */
    suspend fun officialRatings(session: JellyfinSession, parentId: String, types: String): Result<List<String>> = get(
        url(session, "Items/Filters") {
            addQueryParameter("UserId", session.userId)
            addQueryParameter("ParentId", parentId)
            addQueryParameter("IncludeItemTypes", types)
        },
        session,
    ) { JellyfinParser.officialRatings(it) }

    /** A page of a library's 4K episodes → their shows' ids (Jellyfin only: Emby has no such filter). */
    suspend fun uhdShows(session: JellyfinSession, parentId: String, start: Int, limit: Int): Result<Page<String>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("ParentId", parentId)
            addQueryParameter("Recursive", "true")
            addQueryParameter("IncludeItemTypes", "Episode")
            addQueryParameter("Is4K", "true")
            addQueryParameter("EnableImages", "false")
            addQueryParameter("EnableUserData", "false")
            addQueryParameter("SortBy", "SortName")
            addQueryParameter("StartIndex", start.toString())
            addQueryParameter("Limit", limit.toString())
        },
        session,
    ) { JellyfinParser.seriesIds(it) }

    /** GET /Genres → genre names used in a library (movies + series). */
    suspend fun genres(session: JellyfinSession, parentId: String): Result<List<String>> = get(
        url(session, "Genres") {
            addQueryParameter("UserId", session.userId)
            addQueryParameter("ParentId", parentId)
            addQueryParameter("IncludeItemTypes", "Movie,Series")
            addQueryParameter("SortBy", "SortName")
        },
        session,
    ) { JellyfinParser.genres(it) }

    /** Movies / series / episodes whose name matches [term] (GET /Users/{uid}/Items?searchTerm=…). */
    suspend fun search(session: JellyfinSession, term: String, types: String, limit: Int = 20): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("searchTerm", term)
            addQueryParameter("Recursive", "true")
            addQueryParameter("IncludeItemTypes", types)
            addQueryParameter("Fields", FIELDS)
            addQueryParameter("Limit", limit.coerceIn(1, 100).toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /** People whose name matches [term] (GET /Persons?searchTerm=…). */
    suspend fun persons(session: JellyfinSession, term: String, limit: Int = 20): Result<List<PersonRef>> = get(
        url(session, "Persons") {
            addQueryParameter("searchTerm", term)
            addQueryParameter("userId", session.userId)
            addQueryParameter("limit", limit.coerceIn(1, 100).toString())
        },
        session,
    ) { JellyfinParser.persons(it, session.server) }

    /** Movies + series featuring a person, newest first. */
    suspend fun personItems(session: JellyfinSession, personId: String, limit: Int = 100): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("PersonIds", personId)
            addQueryParameter("Recursive", "true")
            addQueryParameter("IncludeItemTypes", "Movie,Series")
            addQueryParameter("Fields", FIELDS)
            addQueryParameter("SortBy", "PremiereDate,SortName")
            addQueryParameter("SortOrder", "Descending")
            addQueryParameter("Limit", limit.coerceIn(1, 200).toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /** GET /Users/{uid}/Items/{personId} → the person page header (bio, dates, birthplace, photo). */
    suspend fun person(session: JellyfinSession, personId: String): Result<PersonDetails?> = get(
        url(session, "Users/${session.userId}/Items/$personId") { addQueryParameter("Fields", PERSON_FIELDS) },
        session,
    ) { JellyfinParser.personDetails(it, session.server) }

    /** GET /Users/{uid}/Items/Resume → Continue Watching. */
    suspend fun resume(session: JellyfinSession, limit: Int = 24): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items/Resume") {
            addQueryParameter("Limit", limit.toString())
            addQueryParameter("MediaTypes", "Video")
            addQueryParameter("Fields", FIELDS)
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /** GET /Shows/NextUp → the next unwatched episode of each show the user is watching. */
    suspend fun nextUp(
        session: JellyfinSession,
        limit: Int = 24,
        /** Settings → Home "Up Next look-back": ignore shows not watched within this many days (0 = no limit). */
        maxDays: Int = 0,
        /** Settings → Home "Include rewatches" (Jellyfin "Enable rewatching in Next Up"). */
        rewatching: Boolean = false,
        now: Instant = Instant.now(),
    ): Result<List<MediaItem>> = get(
        url(session, "Shows/NextUp") {
            addQueryParameter("UserId", session.userId)
            addQueryParameter("Limit", limit.toString())
            addQueryParameter("Fields", FIELDS)
            if (maxDays > 0) addQueryParameter("NextUpDateCutoff", now.minus(Duration.ofDays(maxDays.toLong())).toString())
            // in-progress episodes already live in Continue Watching
            addQueryParameter("EnableResumable", "false")
            addQueryParameter("EnableRewatching", rewatching.toString())
            addQueryParameter("DisableFirstEpisode", "false")
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /** GET /Users/{uid}/Items/Latest → newest additions (episodes grouped into their show). */
    suspend fun latest(session: JellyfinSession, limit: Int = 40, parentId: String? = null): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items/Latest") {
            addQueryParameter("Limit", limit.toString())
            addQueryParameter("Fields", FIELDS)
            addQueryParameter("IncludeItemTypes", "Movie,Series,Episode")
            addQueryParameter("GroupItems", "true")
            if (parentId != null) addQueryParameter("ParentId", parentId)
        },
        session,
    ) { JellyfinParser.itemArray(it, session.server) }

    /**
     * Seasons of a series (parent = series) or episodes of a season (parent = season), read in
     * pages of [CHILDREN_PAGE] (a long season at once is over the body cap), at most [MAX_CHILDREN].
     */
    suspend fun children(session: JellyfinSession, parentId: String): Result<List<MediaItem>> = runSuspendCatching {
        allPages(CHILDREN_PAGE, MAX_CHILDREN) { start, size ->
            get(
                url(session, "Users/${session.userId}/Items") {
                    addQueryParameter("ParentId", parentId)
                    addQueryParameter("Fields", "$FIELDS,MediaSourceCount") // (how many files; which ones: [files])
                    addQueryParameter("SortBy", "SortName")
                    addQueryParameter("StartIndex", start.toString())
                    addQueryParameter("Limit", size.toString())
                },
                session,
            ) { JellyfinParser.items(it, session.server, start) }.getOrThrow()
        }
    }

    /** [ids] with every file of each (MediaSources), which listings leave out; a few at a time. */
    suspend fun files(session: JellyfinSession, ids: List<String>): Result<List<MediaItem>> = runSuspendCatching {
        ids.chunked(FILES_PAGE).flatMap { some ->
            get(
                url(session, "Users/${session.userId}/Items") {
                    addQueryParameter("Ids", some.joinToString(","))
                    addQueryParameter("Fields", "$FIELDS,MediaSources")
                },
                session,
            ) { JellyfinParser.items(it, session.server).items }.getOrThrow()
        }
    }

    /**
     * The episodes of a season the server has no file for (Details only). `/Items` under a season
     * answers them whatever the user's "Display missing episodes" says; `/Shows/{id}/Episodes`
     * would hide them when it is off. The parser keeps only `LocationType: Virtual` ones, so a
     * server that ignores the filters adds nothing wrong.
     */
    suspend fun missingEpisodes(session: JellyfinSession, seasonId: String): Result<List<MissingEpisode>> = runSuspendCatching {
        allPages(CHILDREN_PAGE, MAX_CHILDREN) { start, size ->
            get(
                url(session, "Users/${session.userId}/Items") {
                    addQueryParameter("ParentId", seasonId)
                    addQueryParameter("LocationTypes", "Virtual")
                    addQueryParameter("IsMissing", "true")
                    addQueryParameter("Fields", MISSING_FIELDS)
                    addQueryParameter("SortBy", "SortName")
                    addQueryParameter("StartIndex", start.toString())
                    addQueryParameter("Limit", size.toString())
                },
                session,
            ) { JellyfinParser.missingEpisodes(it, session.server, start) }.getOrThrow()
        }
    }

    /**
     * The seasons the server lists although it has none of their episodes (it lists them only when
     * the user's "Display missing episodes" is on). A season without a folder of its own is
     * "Virtual" too, so each candidate is checked for one real episode.
     */
    suspend fun missingSeasons(session: JellyfinSession, seriesId: String): Result<List<MediaItem>> = runSuspendCatching {
        suspend fun seasons(isMissing: Boolean?) = get(
            url(session, "Shows/$seriesId/Seasons") {
                addQueryParameter("UserId", session.userId)
                if (isMissing != null) addQueryParameter("IsMissing", isMissing.toString())
            },
            session,
        ) { if (isMissing == null) JellyfinParser.virtualSeasons(it, session.server) else JellyfinParser.items(it, session.server).items }.getOrThrow()
        val virtual = seasons(null)
        if (virtual.isEmpty()) return@runSuspendCatching virtual
        val real = seasons(false).map { it.id }.toSet()
        virtual.filter { s -> s.id !in real && !hasEpisodes(session, s.id) }
    }

    private suspend fun hasEpisodes(session: JellyfinSession, seasonId: String): Boolean = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("ParentId", seasonId)
            addQueryParameter("ExcludeLocationTypes", "Virtual")
            addQueryParameter("Limit", "1")
        },
        session,
    ) { JellyfinParser.items(it, session.server).items.isNotEmpty() }.getOrThrow()

    /** Movies / series carrying any of the given provider ids (cross-server version lookup). */
    suspend fun byProviderIds(session: JellyfinSession, ids: ExternalIds, types: String): Result<List<MediaItem>> {
        val any = listOfNotNull(ids.imdb?.let { "Imdb.$it" }, ids.tmdb?.let { "Tmdb.$it" }, ids.tvdb?.let { "Tvdb.$it" })
        if (any.isEmpty()) return Result.success(emptyList())
        return get(
            url(session, "Users/${session.userId}/Items") {
                addQueryParameter("Recursive", "true")
                addQueryParameter("IncludeItemTypes", types)
                addQueryParameter("AnyProviderIdEquals", any.joinToString(","))
                addQueryParameter("Fields", DETAIL_FIELDS)
                addQueryParameter("Limit", "5")
            },
            session,
        ) { JellyfinParser.items(it, session.server).items }
    }

    /** Box sets (Jellyfin collections) the user can see, A–Z. */
    suspend fun boxSets(session: JellyfinSession, limit: Int = 60, parentId: String? = null): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            if (parentId != null) addQueryParameter("ParentId", parentId)
            addQueryParameter("Recursive", "true")
            addQueryParameter("IncludeItemTypes", "BoxSet")
            addQueryParameter("Fields", "$FIELDS,ChildCount")
            addQueryParameter("SortBy", "SortName")
            addQueryParameter("SortOrder", "Ascending")
            addQueryParameter("Limit", limit.coerceIn(1, 200).toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /** The movies + shows in a box set, oldest release first (the order collections are told in). */
    suspend fun boxSetItems(session: JellyfinSession, boxSetId: String, limit: Int = 200, recursive: Boolean = false): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("ParentId", boxSetId)
            // (no IncludeItemTypes: some servers return no linked children with it — filtered by the caller)
            if (recursive) addQueryParameter("Recursive", "true")
            addQueryParameter("Fields", FIELDS)
            addQueryParameter("SortBy", "PremiereDate,ProductionYear,SortName")
            addQueryParameter("SortOrder", "Ascending")
            addQueryParameter("Limit", limit.coerceIn(1, 500).toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /** The user's favorite movies + shows (`IsFavorite` = `UserData.IsFavorite`), newest added first. */
    suspend fun favourites(session: JellyfinSession, limit: Int = 60): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items") {
            addQueryParameter("Recursive", "true")
            addQueryParameter("IsFavorite", "true")
            addQueryParameter("IncludeItemTypes", "Movie,Series")
            addQueryParameter("Fields", FIELDS)
            addQueryParameter("SortBy", "DateCreated,SortName")
            addQueryParameter("SortOrder", "Descending")
            addQueryParameter("Limit", limit.coerceIn(1, 200).toString())
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /**
     * GET /Items/{id}/Similar → the server's "more like this" for a movie / show. Jellyfin and
     * Emby share the path and take the user as `UserId` (so played state comes back). Read-only.
     */
    suspend fun similar(session: JellyfinSession, itemId: String, limit: Int = 24): Result<List<MediaItem>> = get(
        url(session, "Items/$itemId/Similar") {
            addQueryParameter("UserId", session.userId)
            addQueryParameter("Limit", limit.coerceIn(1, 100).toString())
            addQueryParameter("Fields", FIELDS)
        },
        session,
    ) { JellyfinParser.items(it, session.server).items }

    /**
     * Movies / series carrying any of the provider ids of [idSets] — one request for a whole
     * Watchlist (callers match the results back per title).
     */
    suspend fun byAnyProviderIds(session: JellyfinSession, idSets: List<ExternalIds>, limit: Int = 200): Result<List<MediaItem>> {
        val any = idSets.flatMap { ids -> listOfNotNull(ids.imdb?.let { "Imdb.$it" }, ids.tmdb?.let { "Tmdb.$it" }, ids.tvdb?.let { "Tvdb.$it" }) }.distinct()
        if (any.isEmpty()) return Result.success(emptyList())
        return get(
            url(session, "Users/${session.userId}/Items") {
                addQueryParameter("Recursive", "true")
                addQueryParameter("IncludeItemTypes", "Movie,Series")
                addQueryParameter("AnyProviderIdEquals", any.joinToString(","))
                addQueryParameter("Fields", FIELDS)
                addQueryParameter("Limit", limit.coerceIn(1, 500).toString())
            },
            session,
        ) { JellyfinParser.items(it, session.server).items }
    }

    /** GET /Users/{uid}/Items/{id}/LocalTrailers → playable trailers. */
    suspend fun localTrailers(session: JellyfinSession, itemId: String): Result<List<MediaItem>> = get(
        url(session, "Users/${session.userId}/Items/$itemId/LocalTrailers"),
        session,
    ) { JellyfinParser.itemArray(it, session.server) }

    /** GET /Users/{uid}/Items/{id}/SpecialFeatures → the extras of the title [of] (Jellyfin and Emby). */
    suspend fun specialFeatures(session: JellyfinSession, of: MediaItem): Result<List<Extra>> = get(
        url(session, "Users/${session.userId}/Items/${of.id}/SpecialFeatures"),
        session,
    ) { JellyfinParser.specialFeatures(it, of) }

    /** GET /Users/{uid}/Items/{id} → item details (with versions, people, trailers). */
    suspend fun item(session: JellyfinSession, itemId: String): Result<MediaItem> = get(
        url(session, "Users/${session.userId}/Items/$itemId") { addQueryParameter("Fields", DETAIL_FIELDS) },
        session,
    ) { JellyfinParser.itemDetails(it, session.server) ?: error("item: not found") }

    /**
     * Mark [itemId] watched ([played] = true → POST) or unwatched (DELETE)
     * `/Users/{uid}/PlayedItems/{id}` — the card menu's only write. Emby shares this API.
     */
    suspend fun setPlayed(session: JellyfinSession, itemId: String, played: Boolean): Result<Unit> {
        val url = url(session, "Users/${session.userId}/PlayedItems/$itemId")
        val method = if (played) "POST" else "DELETE"
        return runSuspendCatching {
            val req = Request.Builder().url(url)
                .method(method, if (played) ByteArray(0).toRequestBody(null) else null)
                .jellyfinHeaders(identity, session.token, session.server.kind)
                .build()
            http.fetch(req) { }
        }.onFailure { CoreLog.w(TAG, "$method ${url.encodedPath} failed", it) }
    }

    /**
     * `POST` (add) / `DELETE` (remove) `/Users/{uid}/FavoriteItems/{id}` — the ♡ toggle, only
     * while the server's Settings → Servers "Use favorites" is on. Emby shares this API.
     */
    suspend fun setFavorite(session: JellyfinSession, itemId: String, favorite: Boolean): Result<Unit> {
        val url = url(session, "Users/${session.userId}/FavoriteItems/$itemId")
        val method = if (favorite) "POST" else "DELETE"
        return runSuspendCatching {
            val req = Request.Builder().url(url)
                .method(method, if (favorite) ByteArray(0).toRequestBody(null) else null)
                .jellyfinHeaders(identity, session.token, session.server.kind)
                .build()
            http.fetch(req) { }
        }.onFailure { CoreLog.w(TAG, "$method favorite failed", it) }
    }

    private fun url(session: JellyfinSession, path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        session.baseUrl.apiUrl(path, extra)

    /** GET [url] as [session] (null: anonymous, e.g. public info before sign-in). */
    private suspend fun <T> get(url: HttpUrl, session: JellyfinSession?, parse: (String) -> T): Result<T> = runSuspendCatching {
        val kind = session?.server?.kind ?: ServerKind.JELLYFIN
        http.fetch(Request.Builder().url(url).get().jellyfinHeaders(identity, session?.token, kind).build(), parse = parse)
    }.onFailure { CoreLog.w(TAG, "GET ${url.encodedPath} failed", it) }

    companion object {
        private const val TAG = "JellyfinClient"

        /** Children listings are read this many at a time (well under the body cap). */
        const val CHILDREN_PAGE = 200

        /** A listing stops here (no real season / show has more). */
        const val MAX_CHILDREN = 5_000

        private const val FILES_PAGE = 40
        private const val FIELDS = "ProviderIds,Overview,ProductionYear,ParentBackdropItemId,ParentBackdropImageTags," +
            "Genres,OfficialRating,PremiereDate,DateCreated,SortName"
        private const val MISSING_FIELDS = "Overview,PremiereDate,ParentBackdropItemId,ParentBackdropImageTags"
        private const val PERSON_FIELDS = "Overview,ProductionLocations,ProviderIds,PremiereDate,EndDate"
        private const val DETAIL_FIELDS = "$FIELDS,MediaSources,People,LocalTrailerCount,RemoteTrailers"
    }
}
