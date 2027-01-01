package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.library.BrowseQuery
import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.PersonDetails
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.RowSort
import com.ribin.lumenplay.core.library.SearchHits
import com.ribin.lumenplay.core.library.WatchlistEntry
import com.ribin.lumenplay.core.library.Watching
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.mapSuspendCatching
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * THE Kids choke point: every title any screen gets from a server passes here (AppGraph wraps
 * each source while Kids is active). Every method is written out — no `by inner` — so a method
 * added to [LibrarySource] later answers with its empty default in Kids until it is filtered here.
 */
class KidsLibrarySource(
    private val inner: LibrarySource,
    private val gate: KidsGate,
    private val clock: () -> Long = System::currentTimeMillis,
) : LibrarySource {
    override val server: Server get() = inner.server
    override val session: ServerSession get() = inner.session
    override val capabilities: ServerCapabilities get() = inner.capabilities

    private suspend fun show(id: String): MediaItem? = inner.details(id).getOrNull()?.takeIf { it.type == MediaType.SERIES }
    private suspend fun ok(items: List<MediaItem>) = gate.allowed(items, ::show)
    private suspend fun ok(item: MediaItem) = gate.allowed(item, ::show)
    private suspend fun Result<List<MediaItem>>.filtered(limit: Int = Int.MAX_VALUE) = mapSuspendCatching { ok(it).take(limit) }

    override suspend fun libraries(): Result<List<Library>> = inner.libraries()

    override suspend fun watching(): Result<Watching> =
        inner.watching().mapSuspendCatching { Watching(ok(it.continueWatching), ok(it.upNext)) }

    override suspend fun recentlyAdded(limit: Int): Result<List<MediaItem>> =
        inner.recentlyAdded((limit * 5).coerceAtMost(MAX_ASK)).mapSuspendCatching { all ->
            val out = ArrayList<MediaItem>()
            for (some in all.chunked(limit.coerceAtLeast(1))) {
                if (out.size >= limit) break
                out += ok(gate.withShowRatings(some, ::show))
            }
            out.take(limit)
        }

    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int): Result<List<MediaItem>> {
        val by = when (sort) { RowSort.NEWEST_ADDED -> BrowseSort.ADDED; RowSort.NEWEST_RELEASE -> BrowseSort.YEAR }
        return pull(library, BrowseQuery(by), limit) { inner.libraryItems(library, sort, MAX_ASK) }
    }

    override suspend fun genreItems(library: Library, genre: String, limit: Int): Result<List<MediaItem>> =
        pull(library, BrowseQuery(BrowseSort.ADDED, genre), limit) { inner.genreItems(library, genre, MAX_ASK) }

    /** Asks for more at once: most may go. [Page.scanned] / [Page.total] stay the server's. */
    override suspend fun randomItems(library: Library, size: Int, start: Int): Result<Page<MediaItem>> =
        inner.randomItems(library, maxOf(size, MAX_ASK), start).mapSuspendCatching { Page(ok(it.items), it.start, it.total, scanned = it.scanned) }

    /** A Home row's worth of allowed titles: pages on until [limit], the library's end or the time for a row is up. */
    private suspend fun pull(library: Library, query: BrowseQuery, limit: Int, plain: suspend () -> Result<List<MediaItem>>): Result<List<MediaItem>> = runSuspendCatching {
        val out = ArrayList<MediaItem>()
        val until = clock() + ROW_BUDGET_MS
        var start = 0
        do {
            val page = inner.browse(library, query, start, PULL_PAGE).getOrElse {
                if (start == 0) return@runSuspendCatching ok(plain().getOrThrow()).take(limit)
                return@runSuspendCatching out
            }
            out += ok(page.items)
            start += page.scanned
        } while (out.size < limit && page.scanned > 0 && start < page.total && clock() < until)
        out.take(limit)
    }

    override suspend fun details(id: String): Result<MediaItem> = inner.details(id).mapSuspendCatching { item ->
        (if (item.type == MediaType.COLLECTION) item.takeIf { hasAllowed(it) && gate.allows(it) } else ok(item)) ?: throw KidsBlockedException()
    }

    override suspend fun children(parentId: String) = inner.children(parentId).filtered()

    override suspend fun findSame(item: MediaItem, series: MediaItem?) = inner.findSame(item, series).filtered()

    override suspend fun files(items: List<MediaItem>) = inner.files(items).filtered()

    override suspend fun trailer(item: MediaItem): Result<String?> {
        ok(item) ?: return Result.success(null)
        return inner.trailer(item).onSuccess { id -> if (id != null) gate.vouchTrailer(item, id) }
    }

    /** Like the trailer: an allowed title's extras (unrated on the servers) may be shown and played. */
    override suspend fun extras(item: MediaItem): Result<List<Extra>> {
        ok(item) ?: return Result.success(emptyList())
        return inner.extras(item).onSuccess { l -> l.forEach { gate.vouchTrailer(item, it.item.id) } }
    }

    override suspend fun similar(item: MediaItem, limit: Int) = inner.similar(item, (limit * 3).coerceAtMost(MAX_ASK)).filtered(limit)

    override suspend fun genres(library: Library): Result<List<String>> = inner.genres(library)

    /** [Page.scanned] / [Page.total] stay the server's, so a page with nothing left moves on instead of looking like the end. */
    override suspend fun browse(library: Library, query: BrowseQuery, start: Int, size: Int): Result<Page<MediaItem>> =
        inner.browse(library, query, start, (size * 2).coerceIn(size, maxOf(size, MAX_ASK)))
            .mapSuspendCatching { Page(ok(it.items), it.start, it.total, scanned = it.scanned) }

    override suspend fun watchedTitles(library: Library) = inner.watchedTitles(library).filtered()

    override suspend fun search(query: String, limit: Int): Result<SearchHits> =
        inner.search(query, (limit * 3).coerceAtMost(MAX_ASK)).mapSuspendCatching { SearchHits(ok(it.items).take(limit * 2), it.people.take(limit)) }

    override suspend fun personTitles(person: PersonRef) = inner.personTitles(person).filtered()
    override suspend fun findPeople(name: String): Result<List<PersonRef>> = inner.findPeople(name)
    override suspend fun personDetails(person: PersonRef): Result<PersonDetails?> = inner.personDetails(person)

    /** Collections with at least one allowed title (their own rating, when it is known, counts too). */
    override suspend fun collections(libraries: List<Library>): Result<List<MediaItem>> = inner.collections(libraries).mapSuspendCatching { all ->
        val out = ArrayList<MediaItem>()
        val until = clock() + ROW_BUDGET_MS
        for (some in all.chunked(CHECK_PARALLEL)) {
            if (out.size >= HomeRowsBuilder.ROW_LIMIT || clock() >= until) break
            coroutineScope { some.map { c -> async { hasAllowed(c) } }.awaitAll() }
            out += some.filter(gate::allows)
        }
        out
    }

    private suspend fun hasAllowed(c: MediaItem): Boolean = gate.collections[c.key] ?: run {
        val items = inner.collectionItems(c).getOrNull() ?: return false
        ok(items).isNotEmpty().also { gate.collections[c.key] = it }
    }

    override suspend fun collectionItems(collection: MediaItem) = inner.collectionItems(collection).filtered()

    override suspend fun watchlist(): Result<List<WatchlistEntry>> = inner.watchlist().map { l -> l.filter(gate::allowsEntry) }
    override suspend fun favourites() = inner.favourites().filtered()
    override suspend fun matchWatchlist(entries: List<WatchlistEntry>) = inner.matchWatchlist(entries).filtered()

    override suspend fun setPlayed(item: MediaItem, played: Boolean): Result<Unit> =
        if (ok(item) == null) Result.failure(KidsBlockedException()) else inner.setPlayed(item, played)

    override suspend fun setFavorite(item: MediaItem, favorite: Boolean): Result<Unit> =
        if (ok(item) == null) Result.failure(KidsBlockedException()) else inner.setFavorite(item, favorite)

    private companion object {
        /** The most rows asked of a server at once (a page is parsed whole on a 2 GB device). */
        const val MAX_ASK = 200
        const val PULL_PAGE = 120
        const val ROW_BUDGET_MS = 8_000L
        const val CHECK_PARALLEL = 4
    }
}
