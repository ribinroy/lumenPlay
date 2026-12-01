package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One merged, infinitely-scrolling listing over several libraries (possibly on different
 * servers), e.g. "all Movies" = Plex Films + Plex 4K Movies + Jellyfin Movies.
 *
 * Every library is paged SERVER-side with the same sort ([BrowseSort]); the pager k-way
 * merges the streams by the equivalent [comparator], fetching a stream's next page only when
 * its buffer runs dry (all dry streams concurrently). Titles that exist in several libraries
 * (same IMDb / TMDb / TVDb id and type family) appear ONCE: the first one seen is the
 * card, later ones are appended to its [MergedTitle.versions] — even when they turn up pages
 * later (the earlier title is updated in place; its key never changes, so UI keys are stable).
 *
 * Thread-safe: [loadMore] calls are serialised; [titles] is an immutable snapshot.
 * No Android, no UI — JVM-testable.
 */
class LibraryPager(
    streams: List<Stream>,
    private val comparator: Comparator<MediaItem>,
    private val fetchSize: Int = DEFAULT_FETCH,
    private val perCallTimeoutMs: Long = 20_000L,
) {
    /** One paged source: [fetch] (start, size) → a page in the server's order for the sort. */
    class Stream(val id: String, val fetch: suspend (start: Int, size: Int) -> Result<Page<MediaItem>>)

    /** Convenience: a stream over [library] on [source] for [query]. */
    constructor(sources: List<LibrarySource>, libraries: List<Library>, query: BrowseQuery, fetchSize: Int = DEFAULT_FETCH) : this(
        libraries.mapNotNull { lib ->
            val src = sources.firstOrNull { it.server == lib.server } ?: return@mapNotNull null
            Stream("${lib.server.kind}:${lib.server.id}:${lib.id}") { start, size -> src.browse(lib, query, start, size) }
        },
        query.sort.comparator,
        fetchSize,
    )

    private class Cursor(val index: Int, val stream: Stream) {
        val buffer = ArrayDeque<MediaItem>()
        var next = 0
        var total = -1
        var done = false
        var errors = 0
        var failedThisRound = false
    }

    private val cursors = streams.mapIndexed { i, s -> Cursor(i, s) }
    private val mutex = Mutex()
    private val list = ArrayList<MergedTitle>()
    private val seenKeys = HashSet<String>()
    private val byId = HashMap<String, Int>()
    private val byTitle = HashMap<String, Int>()
    private val headOrder = Comparator<Cursor> { a, b ->
        val c = comparator.compare(a.buffer.first(), b.buffer.first())
        if (c != 0) c else a.index.compareTo(b.index)
    }

    @Volatile var titles: List<MergedTitle> = emptyList()
        private set

    /** Nothing more to load (every stream reached its end or gave up). */
    @Volatile var exhausted: Boolean = cursors.isEmpty()
        private set

    /** Streams that failed repeatedly and were dropped (their titles may be missing). */
    @Volatile var failedStreams: Set<String> = emptySet()
        private set

    /** Sum of the servers' totals (before de-duplication), once every stream has answered. */
    val totalHint: Int?
        get() = if (cursors.any { it.total < 0 && !it.done }) null else cursors.sumOf { it.total.coerceAtLeast(0) }

    /**
     * Appends up to [count] NEW titles (versions merged into existing ones don't count) and
     * returns the full snapshot. Returns early when every stream is exhausted, or when a
     * stream fails this round (its order can't be honoured without its next item).
     */
    suspend fun loadMore(count: Int = fetchSize): List<MergedTitle> = mutex.withLock {
        cursors.forEach { it.failedThisRound = false }
        var added = 0
        while (added < count) {
            val dry = cursors.filter { it.buffer.isEmpty() && !it.done && !it.failedThisRound }
            if (dry.isNotEmpty()) coroutineScope { dry.map { c -> async { fill(c) } }.awaitAll() }
            // a stream that failed this round and isn't done could hold the next item in
            // order: stop here rather than emit out of order; the next call retries it
            if (cursors.any { it.failedThisRound && !it.done && it.buffer.isEmpty() }) break
            val live = cursors.filter { it.buffer.isNotEmpty() }
            if (live.isEmpty()) break
            val best = live.minWith(headOrder)
            if (absorb(best.buffer.removeFirst())) added++
        }
        exhausted = cursors.all { it.done && it.buffer.isEmpty() }
        failedStreams = cursors.filter { it.done && it.errors >= MAX_ERRORS }.mapTo(LinkedHashSet()) { it.stream.id }
        titles = ArrayList(list)
        titles
    }

    /**
     * Applies [change] to the loaded titles in place (a watched state written from the card
     * menu) and returns the new snapshot — the same list instance when nothing changed.
     */
    suspend fun apply(change: WatchedChange): List<MergedTitle> = mutex.withLock {
        var changed = false
        for (i in list.indices) {
            val t = list[i]
            val u = WatchedEdit.apply(change, t)
            if (u !== t) { list[i] = u; changed = true }
        }
        if (changed) titles = ArrayList(list)
        titles
    }

    private suspend fun fill(c: Cursor) {
        // null = our own per-call timeout: the server was too slow, which counts as a failure
        val r = withTimeoutOrNull(perCallTimeoutMs) { c.stream.fetch(c.next, fetchSize) }
        // loadMore itself was cancelled (screen left): not the stream's fault, leave it untouched
        currentCoroutineContext().ensureActive()
        val page = r?.getOrNull()
        if (page == null) {
            c.failedThisRound = true
            val error = r?.exceptionOrNull()
            if (error is CancellationException) {
                // a fetch that reports its own cancellation (e.g. an inner timeout wrapped into a
                // Result) didn't hear from the server at all: retry next round, never drop the
                // stream for it
                CoreLog.w(TAG, "stream ${c.stream.id} page @${c.next} cancelled; will retry", error)
                return
            }
            c.errors++
            if (c.errors >= MAX_ERRORS) c.done = true
            CoreLog.w(TAG, "stream ${c.stream.id} page @${c.next} failed (${c.errors})", error)
            return
        }
        c.errors = 0
        c.buffer.addAll(page.items)
        c.next += page.items.size
        c.total = page.total
        if (page.items.isEmpty() || c.next >= page.total) c.done = true
    }

    /** Adds [item] as a new title (true) or as another version of an existing one (false). */
    private fun absorb(item: MediaItem): Boolean {
        if (!seenKeys.add(item.key)) return false
        val ids = idKeys(item)
        val tk = item.titleYearKey()
        val existing = ids.firstNotNullOfOrNull { byId[it] }
            // no shared id: pair by title + year with a version on another server that lacks ids
            ?: tk?.let { byTitle[it] }?.takeIf { i ->
                val t = list[i]
                t.versions.none { it.server == item.server } && (ids.isEmpty() || t.versions.all { it.ids.isEmpty })
            }
        if (existing != null) {
            val t = list[existing]
            list[existing] = t.copy(versions = t.versions + item)
            ids.forEach { byId.putIfAbsent(it, existing) }
            return false
        }
        list += MergedTitle(item)
        val idx = list.lastIndex
        ids.forEach { byId.putIfAbsent(it, idx) }
        tk?.let { byTitle.putIfAbsent(it, idx) }
        return true
    }

    companion object {
        const val DEFAULT_FETCH = 60
        private const val MAX_ERRORS = 3
        private const val TAG = "LibraryPager"

        /** Type-family-scoped provider id keys ("1:imdb:tt…") — same rule as [HomeRowsBuilder.sameTitle]. */
        fun idKeys(item: MediaItem): List<String> {
            val ids = item.ids
            if (ids.isEmpty) return emptyList()
            val fam = when (item.type) {
                MediaType.MOVIE -> 0
                MediaType.SERIES -> 1
                MediaType.SEASON -> 2
                MediaType.EPISODE -> 3
                MediaType.COLLECTION -> 5
                MediaType.OTHER -> 4
            }
            return listOfNotNull(ids.imdb?.let { "$fam:imdb:$it" }, ids.tmdb?.let { "$fam:tmdb:$it" }, ids.tvdb?.let { "$fam:tvdb:$it" })
        }
    }
}

/** Genre names across libraries, de-duplicated case-insensitively and sorted A–Z. */
fun mergeGenres(perLibrary: List<List<String>>): List<String> {
    val byKey = LinkedHashMap<String, String>()
    perLibrary.flatten().forEach { g ->
        val name = g.trim()
        if (name.isNotEmpty()) byKey.putIfAbsent(name.lowercase(), name)
    }
    return byKey.values.sortedBy { it.lowercase() }
}
