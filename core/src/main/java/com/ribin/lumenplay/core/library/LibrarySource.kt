package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.mapSuspendCatching
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import com.ribin.lumenplay.core.model.WriteDisabledException
import com.ribin.lumenplay.core.plex.PlexDiscover
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import java.util.concurrent.ConcurrentHashMap

/** In-progress items and the next episodes to watch, from one server. */
data class Watching(
    val continueWatching: List<MediaItem>,
    val upNext: List<MediaItem>,
)

/** Library sort used for Home rows. */
enum class RowSort { NEWEST_ADDED, NEWEST_RELEASE }

/**
 * Read-only browse API of one configured server, shaped for Home + Details. Every call is a
 * GET. Implementations: [PlexLibrarySource], [JellyfinLibrarySource].
 */
interface LibrarySource {
    val server: Server
    val session: ServerSession
    val capabilities: ServerCapabilities

    suspend fun libraries(): Result<List<Library>>
    suspend fun watching(): Result<Watching>
    suspend fun recentlyAdded(limit: Int = 40): Result<List<MediaItem>>
    suspend fun libraryItems(library: Library, sort: RowSort, limit: Int = HomeRowsBuilder.ROW_LIMIT): Result<List<MediaItem>>

    /**
     * The screensaver's backdrops: [size] titles of [library] the server picks at random, each
     * call others ([Page.total] = all it picks from). Few fields: backdrop, title logo, name,
     * ids, rating. [start]: a random offset for a server whose random order isn't certain (Plex).
     */
    suspend fun randomItems(library: Library, size: Int, start: Int = 0): Result<Page<MediaItem>> =
        Result.failure(UnsupportedOperationException("randomItems"))

    suspend fun details(id: String): Result<MediaItem>
    /** Seasons of a show, or episodes of a season. */
    suspend fun children(parentId: String): Result<List<MediaItem>>

    /** The server can list episodes it has no file for (Jellyfin / Emby; Plex has no such data). */
    val knowsMissing: Boolean get() = false

    /** Details only: the episodes of [seasonId] this server knows but has no file for. */
    suspend fun missingEpisodes(seasonId: String): Result<List<MissingEpisode>> = Result.success(emptyList())

    /** Details only: the seasons of [showId] this server lists without having any of their episodes. */
    suspend fun missingSeasons(showId: String): Result<List<MediaItem>> = Result.success(emptyList())

    /**
     * The same title on this server (by provider ids), if the server can search for it. For an
     * episode, [series] is its show on [item]'s own server read in full (provider ids, year):
     * two shows with one name ("The Office" 2001 / 2005) are told apart by it; without it an
     * ambiguous show name finds nothing.
     */
    suspend fun findSame(item: MediaItem, series: MediaItem? = null): Result<List<MediaItem>>

    /** [items] of this server with every playable file of each ([MediaItem.versions]); empty = nothing to add. */
    suspend fun files(items: List<MediaItem>): Result<List<MediaItem>> = Result.success(emptyList())

    /** A playable trailer item id for [item], if any. */
    suspend fun trailer(item: MediaItem): Result<String?>

    /** What the server keeps with [item] (a movie / show of this server): Details' row ([ExtrasRepository]). */
    suspend fun extras(item: MediaItem): Result<List<Extra>> = Result.success(emptyList())

    /**
     * The server's "more like this" for [item] (a movie / show of this server): its own order,
     * library items only. Details' row ([SimilarRepository]); a server without it → empty.
     */
    suspend fun similar(item: MediaItem, limit: Int = SimilarTitles.FETCH): Result<List<MediaItem>> = Result.success(emptyList())

    /** Genre names used in [library] (for "Add row → Genre"). */
    suspend fun genres(library: Library): Result<List<String>> = Result.success(emptyList())

    /** Newest-added titles of [genre] in [library]. */
    suspend fun genreItems(library: Library, genre: String, limit: Int = HomeRowsBuilder.ROW_LIMIT): Result<List<MediaItem>> =
        Result.success(emptyList())

    // ---- Movies / Shows grids + search (defaults keep simple fakes compiling) ----------

    /** One page of [library], sorted / filtered SERVER-side, for the merged browse grids. */
    suspend fun browse(library: Library, query: BrowseQuery, start: Int, size: Int): Result<Page<MediaItem>> =
        Result.failure(UnsupportedOperationException("browse"))

    /** Every title of [library] that is watched here ([LibraryPager]'s `watched`): ids, name, year. */
    suspend fun watchedTitles(library: Library): Result<List<MediaItem>> = Result.success(emptyList())

    /** Movies, shows, episodes and people matching [query]. */
    suspend fun search(query: String, limit: Int = SEARCH_LIMIT): Result<SearchHits> = Result.success(SearchHits())

    /** Movies + shows featuring [person] (a [PersonRef] from this server's [search]). */
    suspend fun personTitles(person: PersonRef): Result<List<MediaItem>> = Result.success(emptyList())

    /** People on this server named like [name] (the person page's cross-server match). */
    suspend fun findPeople(name: String): Result<List<PersonRef>> = search(name).map { it.people }

    /** What this server knows about [person] (bio, dates, photo); null = nothing to add. */
    suspend fun personDetails(person: PersonRef): Result<PersonDetails?> = Result.success(null)

    // ---- Collections / Watchlist / Favourites rows (all reads) -------------------------

    /** Collections (Plex) / box sets (Jellyfin) of this server; [libraries] are this server's. */
    suspend fun collections(libraries: List<Library>): Result<List<MediaItem>> = Result.success(emptyList())

    /** The titles in [collection] (a [MediaType.COLLECTION] item of this server). */
    suspend fun collectionItems(collection: MediaItem): Result<List<MediaItem>> = Result.success(emptyList())

    /** The account's Watchlist (Plex only — plex.tv, read-only). */
    suspend fun watchlist(): Result<List<WatchlistEntry>> = Result.success(emptyList())

    /**
     * This server's favorite movies + shows (Jellyfin / Emby favorites; Plex: the plex.tv
     * Watchlist titles that are in its libraries). Empty while its "Use favorites" is off
     * ([ServerCapabilities.favorites]).
     */
    suspend fun favourites(): Result<List<MediaItem>> = Result.success(emptyList())

    /** This server's titles that match any of [entries] (GUID / provider ids); any order. */
    suspend fun matchWatchlist(entries: List<WatchlistEntry>): Result<List<MediaItem>> = Result.success(emptyList())

    /** Live TV channels with what they show right now (Home's "On now" row); empty without Live TV. */
    suspend fun onNow(): Result<List<MediaItem>> = Result.success(emptyList())

    // ---- the one write: watched state (card menu) --------------------------------------

    /**
     * Mark [item] (a movie, episode or show of this server) watched / unwatched: Plex
     * /:/scrobble · /:/unscrobble, Jellyfin / Emby PlayedItems. Fails without write access.
     */
    suspend fun setPlayed(item: MediaItem, played: Boolean): Result<Unit> =
        Result.failure(WriteDisabledException("${server.kind}: watched sync is off"))

    /**
     * The ♡ toggle: [item] (this server's copy of a movie / show) added to / removed from this
     * server's favorites (Plex: the plex.tv Watchlist, by the item's `plex://` GUID). Refused
     * locally while the server's "Use favorites" is off.
     */
    suspend fun setFavorite(item: MediaItem, favorite: Boolean): Result<Unit> =
        Result.failure(WriteDisabledException("${server.kind}: favorites are off"))

    companion object {
        const val SEARCH_LIMIT = 20

        /** Favorites read per server for the Favorites screen (one request). */
        const val FAVORITES_LIMIT = 200

        /** Continue Watching / Up Next candidates asked of a server (Home shows ≤ a row's worth). */
        const val WATCHING_FETCH = 30

        /** findSame: title-search hits to check (episodes share titles like "Pilot", so more). */
        internal const val FIND_SAME_HITS = 20
        internal const val FIND_SAME_TITLE_HITS = 10
    }
}

class PlexLibrarySource(
    override val session: PlexSession,
    override val capabilities: ServerCapabilities,
    private val client: PlexClient,
    /** Watchlist source + the plex.tv account token it needs (null = no Watchlist). */
    private val discover: PlexDiscover? = null,
    private val accountToken: String? = null,
    private val watchingFetch: Int = LibrarySource.WATCHING_FETCH,
) : LibrarySource {
    override val server: Server get() = session.server

    /** Cached briefly: Home, findSame and the rows editor all ask for it. */
    override suspend fun libraries() = client.cachedLibraries(session)

    /**
     * On Deck holds both in-progress items and Plex's own "next episode" picks. In-progress
     * episodes additionally get their following episode looked up (season children, then
     * the next season), so Up Next is filled even when Plex only lists the in-progress one.
     */
    override suspend fun watching(): Result<Watching> = runSuspendCatching {
        val deck = client.onDeck(session, size = watchingFetch).getOrThrow()
        val cw = deck.filter { it.resumePositionMs > 0L }
        val deckNext = deck.filter { it.type == MediaType.EPISODE && it.resumePositionMs == 0L && !it.played }
        val followUps = coroutineScope {
            cw.filter { it.type == MediaType.EPISODE }
                .distinctBy { it.seriesId ?: it.key }
                .take(MAX_FOLLOW_UPS)
                .map { ep -> async { nextEpisodeAfter(ep).getOrNull() } }
                .awaitAll()
                .filterNotNull()
        }
        Watching(continueWatching = cw, upNext = (deckNext + followUps).distinctBy { it.key })
    }

    /**
     * The episode after [ep] (same season, else the first of the next season), if unwatched.
     * Season listings come from the client's short-lived cache: Home asks this for every
     * in-progress show on every load.
     */
    internal suspend fun nextEpisodeAfter(ep: MediaItem): Result<MediaItem?> =
        client.nextEpisode(session, ep, cached = true).map { next ->
            next?.takeIf { !it.played }?.let { n ->
                // season listings carry the episode's own thumb, not the show poster / art: take the
                // show's from the episode we came from
                n.copy(
                    poster = ep.poster ?: n.poster,
                    backdrop = n.backdrop ?: ep.backdrop,
                    seriesTitle = n.seriesTitle ?: ep.seriesTitle,
                    seriesId = n.seriesId ?: ep.seriesId,
                )
            }
        }

    /** Movies as-is; seasons / episodes fold into their show (one card per show). */
    override suspend fun recentlyAdded(limit: Int): Result<List<MediaItem>> =
        client.recentlyAdded(session, limit).map { items -> withShowIds(foldIntoShows(items)) }

    /**
     * Plex lists a new season / episode, which folds into its show without the show's provider
     * ids (a season's ids aren't the show's), so it could never merge with the same show on
     * Jellyfin. Fetch those shows' own metadata (read-only GETs, a few at a time) for ids,
     * title and year; keep the recently-added time. A failed lookup keeps the folded item.
     */
    private suspend fun withShowIds(items: List<MediaItem>): List<MediaItem> = coroutineScope {
        val gate = Semaphore(SHOW_LOOKUP_PARALLELISM)
        items.map { folded ->
            if (folded.type != MediaType.SERIES || !folded.ids.isEmpty) return@map CompletableDeferred(folded)
            async {
                gate.withPermit {
                    client.cachedShow(session, folded.id).getOrNull()
                        ?.takeIf { show -> show.type == MediaType.SERIES }
                        ?.let { show -> show.copy(addedAtMs = folded.addedAtMs ?: show.addedAtMs) }
                        ?: folded
                }
            }
        }.awaitAll()
    }

    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int): Result<List<MediaItem>> =
        client.libraryItems(
            session, library.id, 0, limit,
            sort = when (sort) {
                RowSort.NEWEST_ADDED -> "addedAt:desc"
                RowSort.NEWEST_RELEASE -> "originallyAvailableAt:desc"
            },
            filters = plexTypeFilter(library),
        ).map { it.items }

    /**
     * `sort=random` (what Plex's own random lists and smart filters use; not in its API docs). From
     * a random [start]: should a server not know the sort, the batches still come from all over
     * the library.
     */
    override suspend fun randomItems(library: Library, size: Int, start: Int): Result<Page<MediaItem>> =
        client.libraryItems(session, library.id, start, size, sort = "random", filters = plexTypeFilter(library))

    override suspend fun details(id: String) = client.item(session, id)

    override suspend fun children(parentId: String) = client.children(session, parentId)

    override suspend fun files(items: List<MediaItem>) = client.files(session, items.map { it.id })

    override suspend fun setPlayed(item: MediaItem, played: Boolean): Result<Unit> {
        if (!capabilities.canWrite) return Result.failure(WriteDisabledException("${server.kind} writes are off"))
        if (item.server.kind != server.kind || item.server.id != server.id) return Result.failure(IllegalArgumentException("not this server's item"))
        return client.setPlayed(session, item.id, played)
    }

    // genre title → PMS genre key, per section (PMS filters by key, not by name)
    private val genreKeys = ConcurrentHashMap<String, Map<String, String>>()

    private suspend fun genreMap(library: Library): Result<Map<String, String>> =
        genreKeys[library.id]?.let { Result.success(it) }
            ?: client.genres(session, library.id).onSuccess { genreKeys[library.id] = it }

    override suspend fun genres(library: Library): Result<List<String>> = genreMap(library).map { it.keys.toList() }

    override suspend fun genreItems(library: Library, genre: String, limit: Int): Result<List<MediaItem>> = runSuspendCatching {
        val key = genreMap(library).getOrThrow().entries.firstOrNull { it.key.equals(genre, ignoreCase = true) }?.value
            ?: return@runSuspendCatching emptyList()
        client.libraryItems(session, library.id, 0, limit, sort = "addedAt:desc", filters = plexTypeFilter(library) + ("genre" to key)).getOrThrow().items
    }

    /**
     * The same movie / show on this Plex server. PMS can't filter by IMDb / TMDb / TVDb id, so
     * this asks each matching section for the title (read-only GET, `title` filter) and keeps
     * only results whose provider ids match (or title + year when one side has no ids).
     * Episodes: the same show by title, then its season / episode numbers.
     */
    override suspend fun findSame(item: MediaItem, series: MediaItem?): Result<List<MediaItem>> = runSuspendCatching {
        val (kind, title) = when (item.type) {
            MediaType.MOVIE -> LibraryKind.MOVIES to item.title
            MediaType.SERIES -> LibraryKind.SHOWS to item.title
            MediaType.EPISODE -> LibraryKind.SHOWS to (item.seriesTitle ?: return@runSuspendCatching emptyList())
            else -> return@runSuspendCatching emptyList()
        }
        val query = title.trim().takeIf { it.length >= TitleIdentity.MIN_TITLE_CHARS } ?: return@runSuspendCatching emptyList()
        val libs = client.cachedLibraries(session).getOrThrow().filter { it.kind == kind }
        val hits = coroutineScope {
            libs.map { lib ->
                async { client.libraryItems(session, lib.id, 0, LibrarySource.FIND_SAME_HITS, filters = mapOf("title" to query)).getOrNull()?.items.orEmpty() }
            }.awaitAll().flatten()
        }
        if (item.type != MediaType.EPISODE) return@runSuspendCatching hits.filter { TitleIdentity.copies(it, item) }
        // an episode: its show (by title, told apart from same-named shows by [series]' ids /
        // year — the episode's ids aren't the show's), then season / episode numbers
        val season = item.seasonNumber ?: return@runSuspendCatching emptyList()
        val episode = item.episodeNumber ?: return@runSuspendCatching emptyList()
        val shows = TitleIdentity.sameShows(hits.filter { it.type == MediaType.SERIES && TitleIdentity.sameName(it.title, query) }, series)
        val found = shows.flatMap { show ->
            client.children(session, show.id).getOrNull().orEmpty()
                .firstOrNull { it.type == MediaType.SEASON && it.seasonNumber == season }
                ?.let { s -> client.children(session, s.id).getOrNull().orEmpty().filter { it.type == MediaType.EPISODE && it.episodeNumber == episode } }
                .orEmpty()
        }
        TitleIdentity.sameEpisodes(found, item)
    }

    /** The title's `primaryExtraKey`, else its first trailer extra (local trailer files); movies / shows. */
    override suspend fun trailer(item: MediaItem): Result<String?> = when {
        item.trailerId != null -> Result.success(item.trailerId)
        item.server != server || (item.type != MediaType.MOVIE && item.type != MediaType.SERIES) -> Result.success(null)
        else -> client.trailerExtra(session, item.id)
    }

    override suspend fun extras(item: MediaItem): Result<List<Extra>> =
        if (!Extras.supports(item.type) || item.server != server) Result.success(emptyList()) else client.extras(session, item)

    /** PMS's similar titles; movies / shows only (it may mix in other types on some versions). */
    override suspend fun similar(item: MediaItem, limit: Int): Result<List<MediaItem>> {
        if (!SimilarTitles.supports(item.type) || item.server != server) return Result.success(emptyList())
        return client.similar(session, item.id, limit).map { list -> list.filter { SimilarTitles.supports(it.type) } }
    }

    /** `type` for a section's /all (1 = movie, 2 = show): with it PMS lists titles, not collections. */
    private fun plexTypeFilter(library: Library): Map<String, String> = when (library.kind) {
        LibraryKind.MOVIES -> mapOf("type" to "1")
        LibraryKind.SHOWS -> mapOf("type" to "2")
        else -> emptyMap()
    }

    override suspend fun browse(library: Library, query: BrowseQuery, start: Int, size: Int): Result<Page<MediaItem>> {
        val f = query.filters
        val rated = if (f.maxAge == null) emptyMap() else {
            val labels = f.ratings(ratings.getOrFetch(library.id) { client.contentRatings(session, library.id) }.getOrElse { return Result.failure(it) })
            if (labels.isEmpty()) return Result.success(Page(emptyList(), start, 0))
            mapOf("contentRating" to labels.joinToString(","))
        }
        val filters = plexTypeFilter(library) + f.plexParams(library.kind.isShows) + rated + when (val genre = query.genre) {
            null -> emptyMap()
            else -> {
                val keys = genreMap(library).getOrElse { return Result.failure(it) }
                // a genre this section doesn't have → nothing here (not "everything")
                val key = keys.entries.firstOrNull { it.key.equals(genre, ignoreCase = true) }?.value
                    ?: return Result.success(Page(emptyList(), start, 0))
                mapOf("genre" to key)
            }
        }
        // (4K / HDR are the server's word: its listing doesn't say them)
        return jump.page(library, query, start, size, matches = { f.matches(it, picture = false) }) { s, n ->
            client.libraryItems(session, library.id, s, n, sort = plexSort(query.sort), filters = filters)
        }.map { page -> page.copy(items = page.items.map { if (it.libraryId == null) it.copy(libraryId = library.id) else it }) }
    }

    private val ratings = PerLibrary<List<String>>()
    private val jump = FilteredPages()

    override suspend fun watchedTitles(library: Library): Result<List<MediaItem>> = allPages { start, size ->
        // (shows have no such filter of their own: all are read, the watched ones kept)
        client.libraryItems(session, library.id, start, size, sort = "titleSort", filters = plexTypeFilter(library) + if (library.kind.isShows) emptyMap() else mapOf("unwatched" to "0"))
    }.map { it.filter(LibraryFilters::isWatched) }

    override suspend fun search(query: String, limit: Int): Result<SearchHits> = client.search(session, query, limit)

    /**
     * `actor=` / `director=` / `writer=` <tag id> on [PersonRef.sectionId], or (no section: a
     * Details cast entry / the person page) on every movie + show section — tag ids are
     * library-wide. One section failing doesn't hide the others; all failing is a failure.
     */
    override suspend fun personTitles(person: PersonRef): Result<List<MediaItem>> = runSuspendCatching {
        val role = person.role?.takeIf { it == "actor" || it == "director" || it == "writer" } ?: "actor"
        val sections = person.sectionId?.let(::listOf)
            ?: libraries().getOrThrow().filter { it.kind == LibraryKind.MOVIES || it.kind == LibraryKind.SHOWS }.map { it.id }
        coroutineScope {
            val results = sections.map { section ->
                async { client.libraryItems(session, section, 0, PERSON_LIMIT, sort = "originallyAvailableAt:desc", filters = mapOf(role to person.id)) }
            }.awaitAll()
            if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()
            results.flatMap { r -> r.getOrNull()?.items.orEmpty() }
        }
    }

    override suspend fun collections(libraries: List<Library>): Result<List<MediaItem>> = runSuspendCatching {
        coroutineScope {
            val libs = libraries.filter { it.server == server && (it.kind == LibraryKind.MOVIES || it.kind == LibraryKind.SHOWS) }
            val results = libs.map { lib -> async { client.collections(session, lib.id) } }.awaitAll()
            // one library failing doesn't hide the others' collections; all failing is a failure
            if (results.isNotEmpty() && results.all { it.isFailure }) results.first().getOrThrow()
            results.flatMap { it.getOrDefault(emptyList()) }
        }
    }

    override suspend fun collectionItems(collection: MediaItem): Result<List<MediaItem>> =
        client.collectionItems(session, collection.id).map { list -> list.filter { it.type == MediaType.MOVIE || it.type == MediaType.SERIES } }

    override suspend fun watchlist(): Result<List<WatchlistEntry>> {
        val d = discover ?: return Result.success(emptyList())
        val token = accountToken?.takeIf { it.isNotBlank() } ?: return Result.success(emptyList())
        return d.watchlist(token)
    }

    /** The Watchlist titles this server has (by `plex://` GUID), Watchlist order. */
    override suspend fun favourites(): Result<List<MediaItem>> = runSuspendCatching {
        if (!capabilities.favorites) return@runSuspendCatching emptyList()
        val d = discover ?: return@runSuspendCatching emptyList()
        val token = accountToken?.takeIf { it.isNotBlank() } ?: return@runSuspendCatching emptyList()
        val entries = d.watchlist(token, size = LibrarySource.FAVORITES_LIMIT).getOrThrow()
        val local = matchWatchlist(entries).getOrThrow()
            .filter { it.type == MediaType.MOVIE || it.type == MediaType.SERIES }
        val byGuid = local.filter { it.plexGuid != null }.associateBy { it.plexGuid }
        entries.mapNotNull { e -> e.plexGuid?.let { byGuid[it] } }.distinctBy { it.key }
    }

    override suspend fun setFavorite(item: MediaItem, favorite: Boolean): Result<Unit> {
        if (!capabilities.favorites) return super.setFavorite(item, favorite)
        if (item.server != server) return Result.failure(IllegalArgumentException("not this server's item"))
        val d = discover ?: return Result.failure(IllegalStateException("no plex.tv client"))
        val token = accountToken?.takeIf { it.isNotBlank() } ?: return Result.failure(IllegalStateException("no plex.tv token"))
        val key = FavoritesPlan.plexRatingKey(item.plexGuid)
            ?: return Result.failure(IllegalArgumentException("no plex:// guid: not on plex.tv"))
        return d.setWatchlisted(token, key, favorite)
    }

    /** One GET per [GUID_CHUNK] GUIDs (PMS ORs a comma-separated `guid` filter). */
    override suspend fun matchWatchlist(entries: List<WatchlistEntry>): Result<List<MediaItem>> = runSuspendCatching {
        coroutineScope {
            entries.mapNotNull { it.plexGuid }.distinct().chunked(GUID_CHUNK)
                .map { chunk -> async { client.byGuids(session, chunk).getOrThrow() } }
                .awaitAll().flatten()
        }
    }

    private companion object {
        const val GUID_CHUNK = 20
        const val MAX_FOLLOW_UPS = 8
        /** Show metadata lookups in flight at once (a light stick, a shared connection pool). */
        const val SHOW_LOOKUP_PARALLELISM = 4
        const val PERSON_LIMIT = 100

        fun plexSort(sort: BrowseSort) = when (sort) {
            BrowseSort.ADDED -> "addedAt:desc"
            BrowseSort.TITLE -> "titleSort"
            BrowseSort.YEAR -> "originallyAvailableAt:desc"
            BrowseSort.RATING -> "audienceRating:desc"
            BrowseSort.LAST_PLAYED -> "lastViewedAt:desc"
        }
    }
}

/** Jellyfin Next Up options (Settings → Home). */
data class NextUpOptions(val maxDays: Int = 0, val rewatching: Boolean = false)

class JellyfinLibrarySource(
    override val session: JellyfinSession,
    override val capabilities: ServerCapabilities,
    private val client: JellyfinClient,
    private val nextUp: NextUpOptions = NextUpOptions(),
    private val watchingFetch: Int = LibrarySource.WATCHING_FETCH,
) : LibrarySource {
    override val server: Server get() = session.server

    override suspend fun libraries() = client.libraries(session)

    override suspend fun watching(): Result<Watching> = runSuspendCatching {
        coroutineScope {
            val resume = async { client.resume(session, watchingFetch) }
            val next = async { client.nextUp(session, watchingFetch, maxDays = nextUp.maxDays, rewatching = nextUp.rewatching) }
            Watching(resume.await().getOrThrow(), next.await().getOrDefault(emptyList()))
        }
    }

    override suspend fun recentlyAdded(limit: Int): Result<List<MediaItem>> =
        client.latest(session, limit).map { foldIntoShows(it) }

    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int): Result<List<MediaItem>> =
        client.libraryItems(
            session, library.id, 0, limit,
            sortBy = when (sort) {
                RowSort.NEWEST_ADDED -> "DateCreated,SortName"
                RowSort.NEWEST_RELEASE -> "PremiereDate,SortName"
            },
            descending = true,
            types = jfTypes(library),
        ).map { page -> page.items.map { it.copy(libraryId = library.id) } }

    override suspend fun randomItems(library: Library, size: Int, start: Int): Result<Page<MediaItem>> =
        client.randomItems(session, library.id, size, jfTypes(library))

    override suspend fun genres(library: Library): Result<List<String>> = client.genres(session, library.id)

    override suspend fun genreItems(library: Library, genre: String, limit: Int): Result<List<MediaItem>> =
        client.libraryItems(session, library.id, 0, limit, sortBy = "DateCreated,SortName", descending = true, types = jfTypes(library), genres = genre)
            .map { page -> page.items.map { it.copy(libraryId = library.id) } }

    override suspend fun details(id: String) = client.item(session, id)

    override suspend fun children(parentId: String) = client.children(session, parentId)

    override suspend fun files(items: List<MediaItem>) = client.files(session, items.map { it.id })

    override val knowsMissing: Boolean get() = true

    override suspend fun missingEpisodes(seasonId: String) = client.missingEpisodes(session, seasonId)

    override suspend fun missingSeasons(showId: String) = client.missingSeasons(session, showId)

    override suspend fun setPlayed(item: MediaItem, played: Boolean): Result<Unit> {
        if (!capabilities.canWrite) return Result.failure(WriteDisabledException("${server.kind} writes are off"))
        if (item.server.kind != server.kind || item.server.id != server.id) return Result.failure(IllegalArgumentException("not this server's item"))
        return client.setPlayed(session, item.id, played)
    }

    override suspend fun findSame(item: MediaItem, series: MediaItem?): Result<List<MediaItem>> {
        val types = when (item.type) {
            MediaType.MOVIE -> "Movie"
            MediaType.SERIES -> "Series"
            MediaType.EPISODE -> "Episode"
            else -> return Result.success(emptyList())
        }
        return client.byProviderIds(session, item.ids, types).mapSuspendCatching { found ->
            val byIds = found.filter { TitleIdentity.copies(it, item) }
            // (a server that ignores the id filter answers with any titles: one of them may be
            // this one by chance, so its other copies are still looked for by title)
            if (byIds.isNotEmpty() && byIds.size == found.size) return@mapSuspendCatching byIds
            // no provider-id hit (the copy here may carry other ids, or the server's id
            // lookup misses it): search by title, confirmed by ids / title + year, or for an
            // episode by its show (title, told apart from same-named shows by [series]) +
            // season / episode numbers
            if (item.type == MediaType.EPISODE) {
                val show = item.seriesTitle?.takeIf { TitleIdentity.normalize(it).length >= TitleIdentity.MIN_TITLE_CHARS }
                    ?: return@mapSuspendCatching byIds
                val q = item.title.trim().takeIf { it.length >= TitleIdentity.MIN_TITLE_CHARS } ?: return@mapSuspendCatching byIds
                val hits = client.search(session, q, types, LibrarySource.FIND_SAME_HITS).getOrThrow().filter {
                    it.type == MediaType.EPISODE && TitleIdentity.sameName(it.seriesTitle, show) &&
                        it.seasonNumber == item.seasonNumber && it.episodeNumber == item.episodeNumber
                }
                val showIds = hits.map { it.seriesId }.distinct()
                val shows = when {
                    hits.isEmpty() -> emptyList()
                    // no show to compare with: one show of that name is the show, more are ambiguous
                    series == null || series.ids.isEmpty && series.year == null -> if (showIds.size == 1) showIds else emptyList()
                    else -> {
                        val candidates = coroutineScope {
                            showIds.filterNotNull().map { id -> async { client.item(session, id).getOrNull() } }.awaitAll().filterNotNull()
                        }
                        TitleIdentity.sameShows(candidates, series).map { it.id }
                    }
                }
                (byIds + TitleIdentity.sameEpisodes(hits.filter { it.seriesId in shows }, item)).distinctBy { it.key }
            } else {
                val q = item.title.trim().takeIf { it.length >= TitleIdentity.MIN_TITLE_CHARS } ?: return@mapSuspendCatching byIds
                client.search(session, q, types, LibrarySource.FIND_SAME_TITLE_HITS).getOrThrow().filter { TitleIdentity.copies(it, item) }
                    .let { (byIds + it).distinctBy { c -> c.key } }
            }
        }
    }

    override suspend fun trailer(item: MediaItem): Result<String?> =
        if (!item.hasLocalTrailer) Result.success(null)
        else client.localTrailers(session, item.id).map { it.firstOrNull()?.id }

    /** Special features, and the local trailers (one list failing still leaves the other). */
    override suspend fun extras(item: MediaItem): Result<List<Extra>> {
        if (!Extras.supports(item.type) || item.server != server) return Result.success(emptyList())
        val features = client.specialFeatures(session, item)
        if (!item.hasLocalTrailer) return features
        val trailers = client.localTrailers(session, item.id).map { l -> l.map { Extras.of(it, ExtraKind.TRAILER, item) } }
        return if (features.isFailure && trailers.isFailure) features else Result.success(features.getOrNull().orEmpty() + trailers.getOrNull().orEmpty())
    }

    /** Jellyfin / Emby `/Items/{id}/Similar`; movies / shows only. */
    override suspend fun similar(item: MediaItem, limit: Int): Result<List<MediaItem>> {
        if (!SimilarTitles.supports(item.type) || item.server != server) return Result.success(emptyList())
        return client.similar(session, item.id, limit).map { list -> list.filter { SimilarTitles.supports(it.type) } }
    }


    override suspend fun browse(library: Library, query: BrowseQuery, start: Int, size: Int): Result<Page<MediaItem>> {
        val (sortBy, descending) = when (query.sort) {
            BrowseSort.ADDED -> "DateCreated,SortName" to true
            BrowseSort.TITLE -> "SortName" to false
            BrowseSort.YEAR -> "PremiereDate,ProductionYear,SortName" to true
            BrowseSort.RATING -> "CommunityRating,SortName" to true
            BrowseSort.LAST_PLAYED -> "DatePlayed,SortName" to true
        }
        val f = query.filters
        val shows = library.kind.isShows
        val emby = server.kind == ServerKind.EMBY
        val none = Result.success(Page(emptyList<MediaItem>(), start, 0))
        if (shows && LibraryFilters.pictureUnknown(f, server.kind)) return none
        val uhd = if (shows && f.uhd) uhdShows.getOrFetch(library.id) { uhdShows(library) }.getOrElse { return Result.failure(it) } else null
        // the ratings can't be listed: the answer is checked anyway, it only takes more pages
        val labels = if (f.maxAge == null) null else ratings.getOrFetch(library.id) { client.officialRatings(session, library.id, jfTypes(library)) }.getOrNull()?.let(f::ratings)
        if (labels != null && labels.isEmpty()) return none
        val params = f.jellyfinParams(shows, emby) + if (labels == null) emptyMap() else mapOf("OfficialRatings" to labels.joinToString("|"))
        // what is in no filter of the server's is read from each title's files
        val byFile = !shows && (f.hdr || (f.uhd && emby))
        val fields = when {
            byFile -> "MediaSources"
            shows && f.watch == WatchFilter.IN_PROGRESS -> "RecursiveItemCount"
            else -> null
        }
        val picky = byFile || uhd != null || (shows && f.watch != null) || (f.maxAge != null && labels == null)
        return jump.page(library, query, start, if (picky) maxOf(size, PICKY_PAGE) else size, matches = { (uhd == null || it.id in uhd) && f.matches(it, picture = byFile) }) { s, n ->
            client.libraryItems(session, library.id, s, n, sortBy = sortBy, descending = descending, types = jfTypes(library), genres = query.genre, filters = params, extraFields = fields)
        }.map { page -> page.copy(items = page.items.map { it.copy(libraryId = library.id) }) }
    }

    private val ratings = PerLibrary<List<String>>()
    private val uhdShows = PerLibrary<Set<String>>()
    private val jump = FilteredPages()

    private suspend fun uhdShows(library: Library): Result<Set<String>> = allPages { start, size -> client.uhdShows(session, library.id, start, size) }.map { it.toSet() }

    override suspend fun watchedTitles(library: Library): Result<List<MediaItem>> =
        allPages { start, size -> client.watchedItems(session, library.id, jfTypes(library), start, size) }.map { it.filter(LibraryFilters::isWatched) }

    /** Titles + episodes + people, concurrently; only the title search failing fails the call. */
    override suspend fun search(query: String, limit: Int): Result<SearchHits> = runSuspendCatching {
        coroutineScope {
            val titles = async { client.search(session, query, "Movie,Series", limit) }
            val episodes = async { client.search(session, query, "Episode", limit) }
            val people = async { client.persons(session, query, limit) }
            SearchHits(
                items = titles.await().getOrThrow() + episodes.await().getOrDefault(emptyList()),
                people = people.await().getOrDefault(emptyList()),
            )
        }
    }

    override suspend fun personTitles(person: PersonRef): Result<List<MediaItem>> = client.personItems(session, person.id)

    override suspend fun findPeople(name: String): Result<List<PersonRef>> = client.persons(session, name, PEOPLE_MATCH_LIMIT)

    override suspend fun personDetails(person: PersonRef): Result<PersonDetails?> = client.person(session, person.id)

    /**
     * Box sets from the user's root; some servers only list them under the "Collections"
     * view itself, so with none at the root each mixed view of this server is asked too.
     */
    override suspend fun collections(libraries: List<Library>): Result<List<MediaItem>> = runSuspendCatching {
        val root = client.boxSets(session).getOrThrow()
        if (root.isNotEmpty()) return@runSuspendCatching root
        coroutineScope {
            libraries.filter { it.server == server && it.kind == LibraryKind.MIXED }
                .map { lib -> async { client.boxSets(session, parentId = lib.id).getOrDefault(emptyList()) } }
                .awaitAll().flatten().distinctBy { it.id }
        }
    }

    /** A box set's movies + shows: its direct (linked) children, else a recursive look. */
    override suspend fun collectionItems(collection: MediaItem): Result<List<MediaItem>> = runSuspendCatching {
        fun titles(l: List<MediaItem>) = l.filter { it.type == MediaType.MOVIE || it.type == MediaType.SERIES }
        val direct = titles(client.boxSetItems(session, collection.id).getOrThrow())
        direct.ifEmpty { titles(client.boxSetItems(session, collection.id, recursive = true).getOrDefault(emptyList())) }
    }

    override suspend fun favourites(): Result<List<MediaItem>> =
        if (!capabilities.favorites) Result.success(emptyList())
        else client.favourites(session, limit = LibrarySource.FAVORITES_LIMIT)

    override suspend fun setFavorite(item: MediaItem, favorite: Boolean): Result<Unit> {
        if (!capabilities.favorites) return super.setFavorite(item, favorite)
        if (item.server != server) return Result.failure(IllegalArgumentException("not this server's item"))
        return client.setFavorite(session, item.id, favorite)
    }

    override suspend fun onNow(): Result<List<MediaItem>> =
        client.live.onNow(session).map { l -> System.currentTimeMillis().let { now -> l.map { it.toItem(now) } } }

    override suspend fun matchWatchlist(entries: List<WatchlistEntry>): Result<List<MediaItem>> = runSuspendCatching {
        coroutineScope {
            entries.map { it.item.ids }.filter { !it.isEmpty }.chunked(ID_CHUNK)
                .map { chunk -> async { client.byAnyProviderIds(session, chunk).getOrThrow() } }
                .awaitAll().flatten()
        }
    }

    private companion object {
        const val ID_CHUNK = 25
        const val PEOPLE_MATCH_LIMIT = 10
    }
}

/**
 * Recently-added listings mix movies with seasons / episodes; Home shows one poster per
 * show instead. A folded card keeps the show's id, title and art; provider ids are dropped
 * (a season's ids aren't the show's, so they must not drive cross-server merging).
 */
fun foldIntoShows(items: List<MediaItem>): List<MediaItem> {
    val out = ArrayList<MediaItem>(items.size)
    val seen = HashSet<String>()
    for (it in items) {
        val folded = when (it.type) {
            MediaType.SEASON, MediaType.EPISODE -> {
                val sid = it.seriesId ?: continue
                it.copy(
                    id = sid,
                    type = MediaType.SERIES,
                    title = it.seriesTitle ?: it.title,
                    ids = ExternalIds(),
                    still = null,
                    seriesTitle = null,
                    seriesId = null,
                    seasonId = null,
                    seasonNumber = null,
                    episodeNumber = null,
                    resumePositionMs = 0L,
                    durationMs = null,
                    overview = if (it.type == MediaType.SEASON) it.overview else null,
                    versions = emptyList(),
                )
            }
            MediaType.MOVIE, MediaType.SERIES -> it
            MediaType.COLLECTION, MediaType.OTHER, MediaType.CHANNEL -> continue
        }
        if (seen.add(folded.key)) out += folded
    }
    return out
}

/** Builds the source for a configured server session. */
fun librarySourceFor(
    session: ServerSession,
    capabilities: ServerCapabilities,
    plex: PlexClient,
    jellyfin: JellyfinClient,
    nextUp: NextUpOptions = NextUpOptions(),
    /** Plex Watchlist: the discover client + the plex.tv account token (may differ from the server token). */
    plexDiscover: PlexDiscover? = null,
    plexAccountToken: String? = null,
    /** Kids asks for more: most of what is in progress on a shared account may be filtered out. */
    watchingFetch: Int = LibrarySource.WATCHING_FETCH,
): LibrarySource = when (session) {
    is PlexSession -> PlexLibrarySource(session, capabilities, plex, plexDiscover, plexAccountToken, watchingFetch)
    is JellyfinSession -> JellyfinLibrarySource(session, capabilities, jellyfin, nextUp, watchingFetch)
}

/** Jellyfin item types for a library: a TV library can hold stray movie files (and vice versa). */
/** Rows per page when most of them may not match. */
private const val PICKY_PAGE = 120

/** What was asked once per library (in memory, as long as the source). */
private class PerLibrary<T : Any> {
    private val known = ConcurrentHashMap<String, T>()
    suspend fun getOrFetch(id: String, fetch: suspend () -> Result<T>): Result<T> = known[id]?.let { Result.success(it) } ?: fetch().onSuccess { known[id] = it }
}

/** Every row of a paged answer (500 at a time; a library beyond [MOST] rows is cut there). */
private suspend fun <T> allPages(fetch: suspend (start: Int, size: Int) -> Result<Page<T>>): Result<List<T>> = runSuspendCatching {
    val out = ArrayList<T>()
    var start = 0
    do {
        val page = fetch(start, 500).getOrThrow()
        out += page.items
        start += page.scanned
    } while (page.scanned > 0 && start < page.total && start < MOST)
    out
}
private const val MOST = 20_000

/** Pages of a filtered listing, from a letter on: where it starts is looked up once per listing. */
private class FilteredPages {
    private val starts = ConcurrentHashMap<Pair<String, BrowseQuery>, Int>()

    suspend fun page(
        library: Library, query: BrowseQuery, start: Int, size: Int, matches: (MediaItem) -> Boolean,
        fetch: suspend (start: Int, size: Int) -> Result<Page<MediaItem>>,
    ): Result<Page<MediaItem>> = runSuspendCatching {
        val letter = query.from
        val key = library.id to query
        val skip = if (letter == null) 0 else {
            if (start == 0) starts.remove(key)
            starts[key] ?: LetterJump.start(letter) { s, n -> fetch(s, n).getOrThrow() }.also { starts[key] = it }
        }
        val p = fetch(start + skip, size).getOrThrow()
        Page(p.items.filter { matches(it) && (letter == null || !LetterJump.before(it, letter)) }, start, (p.total - skip).coerceAtLeast(0), scanned = p.scanned)
    }
}

private fun jfTypes(library: Library): String = when (library.kind) {
    LibraryKind.MOVIES -> "Movie"
    LibraryKind.SHOWS -> "Series"
    else -> "Movie,Series"
}
