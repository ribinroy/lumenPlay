package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Loads Home from ALL configured servers concurrently and builds the configured rows.
 * Only the rows the user enabled are fetched. A server that fails or times out just
 * contributes nothing (and is reported in [HomeSnapshot.failedServers]); it never blocks
 * the other server's rows.
 */
class HomeRepository(
    private val clock: () -> Long = System::currentTimeMillis,
    private val perCallTimeoutMs: Long = 20_000L,
) {
    suspend fun load(sources: List<LibrarySource>, config: HomeRowsConfig): HomeSnapshot = coroutineScope {
        val failed = java.util.Collections.synchronizedSet(LinkedHashSet<Server>())

        suspend fun <T> call(src: LibrarySource, what: String, block: suspend () -> Result<T>): T? {
            val r = withTimeoutOrNull(perCallTimeoutMs) { block() }
            val value = r?.getOrNull()
            if (value == null) {
                failed += src.server
                CoreLog.w(TAG, "${src.server.kind} $what failed", r?.exceptionOrNull())
            }
            return value
        }

        /** Like [call], but a failure doesn't count against the server (plex.tv lookups). */
        suspend fun <T> soft(src: LibrarySource, what: String, block: suspend () -> Result<T>): T? {
            val r = withTimeoutOrNull(perCallTimeoutMs) { block() }
            r?.exceptionOrNull()?.let { CoreLog.w(TAG, "${src.server.kind} $what failed", it) }
            return r?.getOrNull()
        }

        val librariesJob = sources.map { s -> async { call(s, "libraries") { s.libraries() }.orEmpty() } }
        val libraries = librariesJob.awaitAll().flatten()
        val keys = config.enabledKeys(libraries)
        val wantCw = HomeRowKeys.CONTINUE_WATCHING in keys
        val wantUpNext = HomeRowKeys.UP_NEXT in keys

        val watchingJob = sources.map { s ->
            async { if (wantCw || wantUpNext) call(s, "watching") { s.watching() } else null }
        }
        val recentJob = sources.map { s ->
            async { if (HomeRowKeys.RECENTLY_ADDED in keys) call(s, "recentlyAdded") { s.recentlyAdded() }.orEmpty() else emptyList() }
        }
        fun kindRows(kind: LibraryKind) = sources.map { s ->
            async {
                libraries.filter { it.server == s.server && it.kind == kind }
                    .map { lib -> async { call(s, "items ${lib.id}") { s.libraryItems(lib, RowSort.NEWEST_RELEASE) }.orEmpty() } }
                    .awaitAll().flatten()
            }
        }
        val moviesJob = if (HomeRowKeys.MOVIES in keys) kindRows(LibraryKind.MOVIES) else emptyList()
        val showsJob = if (HomeRowKeys.SHOWS in keys) kindRows(LibraryKind.SHOWS) else emptyList()
        val libraryJobs: Map<String, kotlinx.coroutines.Deferred<List<MediaItem>>> = libraries
            .filter { HomeRowKeys.library(it) in keys }
            .associate { lib ->
                val src = sources.first { it.server == lib.server }
                HomeRowKeys.library(lib) to async {
                    call(src, "library ${lib.id}") { src.libraryItems(lib, RowSort.NEWEST_ADDED) }.orEmpty()
                }
            }

        // genre rows: every movie + show library on every server, newest added first
        val genreJobs: Map<String, kotlinx.coroutines.Deferred<List<MediaItem>>> = keys.filter(HomeRowKeys::isGenre).associateWith { key ->
            val name = HomeRowKeys.genreName(key).orEmpty()
            async {
                sources.map { s ->
                    async {
                        libraries.filter { it.server == s.server && (it.kind == LibraryKind.MOVIES || it.kind == LibraryKind.SHOWS) }
                            .map { lib -> async { call(s, "genre ${lib.id}") { s.genreItems(lib, name) }.orEmpty() } }
                            .awaitAll().flatten()
                    }
                }.awaitAll().flatten()
            }
        }

        // Collections / Watchlist / Favourites (opt-in rows)
        val collectionsJob = sources.map { s ->
            async {
                if (HomeRowKeys.COLLECTIONS !in keys) emptyList()
                else call(s, "collections") { s.collections(libraries.filter { it.server == s.server }) }.orEmpty()
            }
        }
        val favouritesJob = sources.map { s ->
            async { if (HomeRowKeys.FAVOURITES in keys) call(s, "favourites") { s.favourites() }.orEmpty() else emptyList() }
        }
        val watchlistJob = async {
            if (HomeRowKeys.WATCHLIST !in keys) return@async emptyList<MergedTitle>()
            // plex.tv being unreachable must not mark the (LAN) server as failed: soft calls
            val entries = sources.map { s -> async { soft(s, "watchlist") { s.watchlist() }.orEmpty() } }
                .awaitAll().flatten().distinctBy { it.item.key }.take(HomeRowsBuilder.ROW_LIMIT)
            if (entries.isEmpty()) return@async emptyList<MergedTitle>()
            val matched = sources.map { s -> async { soft(s, "watchlist match") { s.matchWatchlist(entries) }.orEmpty() } }.awaitAll()
            CollectionRows.watchlist(entries, matched)
        }

        val watching = watchingJob.awaitAll()
        val cw = HomeRowsBuilder.continueWatching(watching.map { it?.continueWatching.orEmpty() })
        val upNext = HomeRowsBuilder.upNext(watching.map { it?.upNext.orEmpty() }, cw)
        val recent = HomeRowsBuilder.recentlyAdded(recentJob.awaitAll())
        val movies = HomeRowsBuilder.byRelease(moviesJob.awaitAll())
        val shows = HomeRowsBuilder.byRelease(showsJob.awaitAll())
        val libRows = libraryJobs.mapValues { (_, d) -> HomeRowsBuilder.library(d.await()) }
        val genreRows = genreJobs.mapValues { (_, d) -> HomeRowsBuilder.recentlyAdded(listOf(d.await())) }
        val collections = CollectionRows.collections(collectionsJob.awaitAll())
        val favourites = HomeRowsBuilder.library(HomeRowsBuilder.interleave(favouritesJob.awaitAll()))
        val watchlist = watchlistJob.await()

        val serverNames = sources.map { it.server.kind.label() }.distinct()
        val rows = keys.mapNotNull { key ->
            when (key) {
                HomeRowKeys.CONTINUE_WATCHING -> HomeRow(key, HomeRowKind.CONTINUE_WATCHING, "Continue Watching",
                    serverNames.joinToString(" + ").ifEmpty { null }, CardStyle.LANDSCAPE, cw)
                HomeRowKeys.UP_NEXT -> HomeRow(key, HomeRowKind.UP_NEXT, "Up Next", "Next episodes", CardStyle.LANDSCAPE, upNext)
                HomeRowKeys.RECENTLY_ADDED -> HomeRow(key, HomeRowKind.RECENTLY_ADDED, "Recently Added", null, CardStyle.PORTRAIT, recent)
                HomeRowKeys.MOVIES -> HomeRow(key, HomeRowKind.MOVIES, "Movies", "Latest releases", CardStyle.PORTRAIT, movies)
                HomeRowKeys.SHOWS -> HomeRow(key, HomeRowKind.SHOWS, "Shows", "Latest releases", CardStyle.PORTRAIT, shows)
                HomeRowKeys.COLLECTIONS -> HomeRow(key, HomeRowKind.COLLECTIONS, "Collections",
                    // only the servers that actually have collections
                    collections.flatMap { t -> t.versions.map { it.server.kind } }.distinct().sorted()
                        .joinToString(" + ") { it.label() }.ifEmpty { null }, CardStyle.PORTRAIT, collections)
                HomeRowKeys.WATCHLIST -> HomeRow(key, HomeRowKind.WATCHLIST, "Watchlist", "Plex", CardStyle.PORTRAIT, watchlist)
                HomeRowKeys.FAVOURITES -> HomeRow(key, HomeRowKind.FAVOURITES, "Favourites", "Jellyfin", CardStyle.PORTRAIT, favourites)
                else -> if (HomeRowKeys.isGenre(key)) {
                    HomeRow(key, HomeRowKind.GENRE, HomeRowKeys.genreName(key).orEmpty(), "Genre", CardStyle.PORTRAIT, genreRows[key].orEmpty())
                } else libraries.firstOrNull { HomeRowKeys.library(it) == key }?.let { lib ->
                    HomeRow(key, HomeRowKind.LIBRARY, lib.title, lib.server.kind.label(), CardStyle.PORTRAIT, libRows[key].orEmpty())
                }
            }
        }.filter { it.items.isNotEmpty() }

        HomeSnapshot(rows = rows, libraries = libraries, failedServers = failed.toList(), loadedAtMs = clock())
    }

    /**
     * Every version of [item] across [sources]: the ones Home already merged ([known]) plus
     * any the other servers find by provider id. [item] stays first.
     */
    suspend fun versionsOf(item: MediaItem, known: MergedTitle?, sources: List<LibrarySource>): List<MediaItem> = coroutineScope {
        val base = (listOf(item) + known?.versions.orEmpty()).distinctBy { it.key }
        if (item.ids.isEmpty) return@coroutineScope base
        val found = sources.filter { s -> base.none { it.server == s.server } }
            .map { s -> async { withTimeoutOrNull(perCallTimeoutMs) { s.findSame(item) }?.getOrNull().orEmpty() } }
            .awaitAll().flatten()
        (base + found).distinctBy { it.key }
    }

    /**
     * The titles of [collection] (every server's version of it), merged across servers and
     * in release order. Null when every server failed.
     */
    suspend fun collectionTitles(collection: MergedTitle, sources: List<LibrarySource>): List<MergedTitle>? = coroutineScope {
        val results = collection.versions.map { v ->
            async {
                val src = sources.firstOrNull { it.server == v.server } ?: return@async null
                withTimeoutOrNull(perCallTimeoutMs) { src.collectionItems(v) }?.getOrNull()
            }
        }.awaitAll()
        if (results.all { it == null }) null else CollectionRows.collectionTitles(results.map { it.orEmpty() })
    }

    private companion object {
        const val TAG = "HomeRepository"
    }
}

fun com.ribin.lumenplay.core.model.ServerKind.label(): String = when (this) {
    com.ribin.lumenplay.core.model.ServerKind.PLEX -> "Plex"
    com.ribin.lumenplay.core.model.ServerKind.JELLYFIN -> "Jellyfin"
}
