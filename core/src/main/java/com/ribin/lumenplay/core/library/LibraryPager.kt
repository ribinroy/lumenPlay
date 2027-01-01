package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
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
 * An item that bridges two loaded titles (IMDb id of one, TMDb id of the other) folds the
 * later title into the earlier one, so the later card leaves the snapshot.
 *
 * Thread-safe: [loadMore] calls are serialised; [titles] is an immutable snapshot.
 * No Android, no UI — JVM-testable.
 */
class LibraryPager(
    streams: List<Stream>,
    private val comparator: Comparator<MediaItem>,
    private val fetchSize: Int = DEFAULT_FETCH,
    private val perCallTimeoutMs: Long = 20_000L,
    /**
     * Unwatched / In progress: the titles watched on any server (read once, before the first
     * page). A server's filtered stream just leaves its watched copy out; without this the copy
     * on the other server would pass for an unwatched title.
     */
    private val watched: (suspend () -> List<MediaItem>)? = null,
    /** A copy whose title is left out (watched here, the servers don't know). */
    private val hide: (MediaItem) -> Boolean = { false },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** One paged source: [fetch] (start, size) → a page in the server's order for the sort. */
    class Stream(val id: String, val fetch: suspend (start: Int, size: Int) -> Result<Page<MediaItem>>)

    /** Convenience: a stream over [library] on [source] for [query]. */
    constructor(
        sources: List<LibrarySource>, libraries: List<Library>, query: BrowseQuery, fetchSize: Int = DEFAULT_FETCH,
        /** Every library of the kind: a title watched in one that isn't shown counts too. */
        all: List<Library> = libraries,
        hide: (MediaItem) -> Boolean = { false },
    ) : this(
        libraries.mapNotNull { lib ->
            val src = sources.firstOrNull { it.server == lib.server } ?: return@mapNotNull null
            Stream("${lib.server.kind}:${lib.server.id}:${lib.id}") { start, size -> src.browse(lib, query, start, size) }
        },
        query.sort.comparator,
        fetchSize,
        watched = if (query.filters.watch == null || all.size < 2) null else { -> watchedAnywhere(sources, all) },
        hide = if (query.filters.watch == null) { _ -> false } else hide,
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
    /** One slot per [TitleIdentity.Grouper] group; null = folded into an earlier title, or [hidden]. */
    private val list = ArrayList<MergedTitle?>()
    private val grouper = TitleIdentity.Grouper()
    /** Groups of titles left out ([watched], [hide]): their later copies stay out too. */
    private val hidden = HashSet<Int>()
    private var watchedRead = watched == null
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
        if (!watchedRead) {
            watched?.invoke()?.forEach { w -> val p = grouper.place(w); if (p is TitleIdentity.Grouper.Placement.Created) { hidden += list.size; list += null } else merged(p) }
            watchedRead = true
        }
        var added = 0
        val since = clock()
        while (added < count) {
            // again while a page came back with nothing left to show (Kids filter, dropped collections):
            // that stream may still hold the next item in order; each fill moves on or ends it
            while (true) {
                val dry = cursors.filter { it.buffer.isEmpty() && !it.done && !it.failedThisRound }
                if (dry.isEmpty()) break
                coroutineScope { dry.map { c -> async { fill(c) } }.awaitAll() }
            }
            // a stream that failed this round and isn't done could hold the next item in
            // order: stop here rather than emit out of order; the next call retries it
            if (cursors.any { it.failedThisRound && !it.done && it.buffer.isEmpty() }) break
            val live = cursors.filter { it.buffer.isNotEmpty() }
            if (live.isEmpty()) break
            val best = live.minWith(headOrder)
            if (absorb(best.buffer.removeFirst())) added++
            // matches far apart (a filter the server doesn't have): show what there is, the caller asks on
            if (added > 0 && clock() - since > ROUND_MS) break
        }
        exhausted = cursors.all { it.done && it.buffer.isEmpty() }
        failedStreams = cursors.filter { it.done && it.errors >= MAX_ERRORS }.mapTo(LinkedHashSet()) { it.stream.id }
        titles = list.filterNotNull()
        titles
    }

    /**
     * Applies [change] to the loaded titles in place (a watched state written from the card
     * menu) and returns the new snapshot — the same list instance when nothing changed.
     */
    suspend fun apply(change: WatchedChange): List<MergedTitle> = mutex.withLock {
        var changed = false
        for (i in list.indices) {
            val t = list[i] ?: continue
            val u = WatchedEdit.apply(change, t)
            if (u !== t) { list[i] = u; changed = true }
        }
        if (changed) titles = list.filterNotNull()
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
        c.next += page.scanned
        c.total = page.total
        if (page.scanned <= 0 || c.next >= page.total) c.done = true
    }

    /**
     * Adds [item] as a new title (true) or as another version of an existing one (false) —
     * by the same [TitleIdentity] rule as Home, so a title merges identically everywhere.
     */
    private fun absorb(item: MediaItem): Boolean = when (val p = grouper.place(item)) {
        TitleIdentity.Grouper.Placement.Duplicate -> false
        is TitleIdentity.Grouper.Placement.Joined -> {
            if (hide(item)) { hidden += p.group; list[p.group] = null }
            list[p.group]?.let { t -> list[p.group] = t.copy(versions = t.versions + item) }
            false
        }
        is TitleIdentity.Grouper.Placement.Merged -> {
            // the item bridged later titles into this one: they leave the list, their versions
            // (then the item) join the earlier title, whose key stays the same
            val t = list[p.group]
            val folded = p.absorbed.flatMap { b -> list[b]?.versions.orEmpty().also { list[b] = null } }
            if (!merged(p) && !hide(item) && t != null) list[p.group] = t.copy(versions = t.versions + folded + item)
            else { hidden += p.group; list[p.group] = null }
            false
        }
        is TitleIdentity.Grouper.Placement.Created -> {
            if (hide(item)) { hidden += list.size; list += null; false }
            else { list += MergedTitle(item); true }
        }
    }

    /** A hidden title folded into another (or the other way round) hides both. */
    private fun merged(p: TitleIdentity.Grouper.Placement): Boolean =
        p is TitleIdentity.Grouper.Placement.Merged && (p.group in hidden || p.absorbed.any { it in hidden }).also { if (it) hidden += p.group }

    companion object {
        const val DEFAULT_FETCH = 60
        private const val MAX_ERRORS = 3
        /** A round that has found something ends after this. */
        private const val ROUND_MS = 2_500L
        private const val TAG = "LibraryPager"

        /** What [all] libraries have watched; one that can't say is left out (its copies then aren't known). */
        private suspend fun watchedAnywhere(sources: List<LibrarySource>, all: List<Library>): List<MediaItem> = coroutineScope {
            all.map { lib ->
                async { sources.firstOrNull { it.server == lib.server }?.let { s -> withTimeoutOrNull(WATCHED_TIMEOUT_MS) { s.watchedTitles(lib) } }?.getOrNull().orEmpty() }
            }.awaitAll().flatten()
        }
        private const val WATCHED_TIMEOUT_MS = 20_000L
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
