package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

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
    suspend fun details(id: String): Result<MediaItem>
    /** Seasons of a show, or episodes of a season. */
    suspend fun children(parentId: String): Result<List<MediaItem>>
    /** The same title on this server (by provider ids), if the server can search for it. */
    suspend fun findSame(item: MediaItem): Result<List<MediaItem>>
    /** A playable trailer item id for [item], if any. */
    suspend fun trailer(item: MediaItem): Result<String?>

    /** Genre names used in [library] (for "Add row → Genre"). */
    suspend fun genres(library: Library): Result<List<String>> = Result.success(emptyList())

    /** Newest-added titles of [genre] in [library]. */
    suspend fun genreItems(library: Library, genre: String, limit: Int = HomeRowsBuilder.ROW_LIMIT): Result<List<MediaItem>> =
        Result.success(emptyList())
}

class PlexLibrarySource(
    override val session: PlexSession,
    override val capabilities: ServerCapabilities,
    private val client: PlexClient,
) : LibrarySource {
    override val server: Server get() = session.server

    override suspend fun libraries() = client.libraries(session)

    /**
     * On Deck holds both in-progress items and Plex's own "next episode" picks. In-progress
     * episodes additionally get their following episode looked up (season children, then
     * the next season), so Up Next is filled even when Plex only lists the in-progress one.
     */
    override suspend fun watching(): Result<Watching> = runCatching {
        val deck = client.onDeck(session, size = 30).getOrThrow()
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

    /** The episode after [ep] (same season, else the first of the next season), if unwatched. */
    internal suspend fun nextEpisodeAfter(ep: MediaItem): Result<MediaItem?> = runCatching {
        val seasonId = ep.seasonId ?: return@runCatching null
        val idx = ep.episodeNumber ?: return@runCatching null
        val sameSeason = client.children(session, seasonId).getOrThrow()
            .filter { it.type == MediaType.EPISODE }
            .sortedBy { it.episodeNumber ?: Int.MAX_VALUE }
        val next = sameSeason.firstOrNull { (it.episodeNumber ?: -1) > idx }
            ?: run {
                val seriesId = ep.seriesId ?: return@run null
                val season = ep.seasonNumber ?: return@run null
                val nextSeason = client.children(session, seriesId).getOrThrow()
                    .filter { it.type == MediaType.SEASON && (it.seasonNumber ?: -1) > season }
                    .minByOrNull { it.seasonNumber ?: Int.MAX_VALUE } ?: return@run null
                client.children(session, nextSeason.id).getOrThrow()
                    .filter { it.type == MediaType.EPISODE }
                    .minByOrNull { it.episodeNumber ?: Int.MAX_VALUE }
            }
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
        client.recentlyAdded(session, limit).map { items -> foldIntoShows(items) }

    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int): Result<List<MediaItem>> =
        client.libraryItems(
            session, library.id, 0, limit,
            sort = when (sort) {
                RowSort.NEWEST_ADDED -> "addedAt:desc"
                RowSort.NEWEST_RELEASE -> "originallyAvailableAt:desc"
            },
        ).map { it.items }

    override suspend fun details(id: String) = client.item(session, id)

    override suspend fun children(parentId: String) = client.children(session, parentId)

    // genre title → PMS genre key, per section (PMS filters by key, not by name)
    private val genreKeys = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()

    private suspend fun genreMap(library: Library): Result<Map<String, String>> =
        genreKeys[library.id]?.let { Result.success(it) }
            ?: client.genres(session, library.id).onSuccess { genreKeys[library.id] = it }

    override suspend fun genres(library: Library): Result<List<String>> = genreMap(library).map { it.keys.toList() }

    override suspend fun genreItems(library: Library, genre: String, limit: Int): Result<List<MediaItem>> = runCatching {
        val key = genreMap(library).getOrThrow().entries.firstOrNull { it.key.equals(genre, ignoreCase = true) }?.value
            ?: return@runCatching emptyList()
        client.libraryItems(session, library.id, 0, limit, sort = "addedAt:desc", filters = mapOf("genre" to key)).getOrThrow().items
    }

    /** PMS has no provider-id search for new-agent items; versions come from Home's merge. */
    override suspend fun findSame(item: MediaItem): Result<List<MediaItem>> = Result.success(emptyList())

    override suspend fun trailer(item: MediaItem): Result<String?> = Result.success(item.trailerId)

    private companion object {
        const val MAX_FOLLOW_UPS = 8
    }
}

class JellyfinLibrarySource(
    override val session: JellyfinSession,
    override val capabilities: ServerCapabilities,
    private val client: JellyfinClient,
) : LibrarySource {
    override val server: Server get() = session.server

    override suspend fun libraries() = client.libraries(session)

    override suspend fun watching(): Result<Watching> = runCatching {
        coroutineScope {
            val resume = async { client.resume(session, 30) }
            val next = async { client.nextUp(session, 30) }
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
        ).map { page -> page.items.map { it.copy(libraryId = library.id) } }

    override suspend fun genres(library: Library): Result<List<String>> = client.genres(session, library.id)

    override suspend fun genreItems(library: Library, genre: String, limit: Int): Result<List<MediaItem>> =
        client.libraryItems(session, library.id, 0, limit, sortBy = "DateCreated,SortName", descending = true, genres = genre)
            .map { page -> page.items.map { it.copy(libraryId = library.id) } }

    override suspend fun details(id: String) = client.item(session, id)

    override suspend fun children(parentId: String) = client.children(session, parentId)

    override suspend fun findSame(item: MediaItem): Result<List<MediaItem>> {
        val types = when (item.type) {
            MediaType.MOVIE -> "Movie"
            MediaType.SERIES -> "Series"
            MediaType.EPISODE -> "Episode"
            else -> return Result.success(emptyList())
        }
        return client.byProviderIds(session, item.ids, types).map { found ->
            found.filter { HomeRowsBuilder.sameTitle(it, item) }
        }
    }

    override suspend fun trailer(item: MediaItem): Result<String?> =
        if (!item.hasLocalTrailer) Result.success(null)
        else client.localTrailers(session, item.id).map { it.firstOrNull()?.id }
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
            MediaType.OTHER -> continue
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
): LibrarySource = when (session) {
    is PlexSession -> PlexLibrarySource(session, capabilities, plex)
    is JellyfinSession -> JellyfinLibrarySource(session, capabilities, jellyfin)
}
