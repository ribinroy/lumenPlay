package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.identify.MatchPlanner
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withTimeoutOrNull
import com.ribin.lumenplay.core.model.ServerKind
import java.util.Collections

/**
 * One step of a progressive Home load ([HomeRepository.loadProgressively]).
 *
 * [snapshot] holds the rows in the configured order: rows already (re)loaded, rows still
 * showing from the previous snapshot (cache) until their refresh lands, and — on a load with
 * nothing on screen yet — an empty placeholder row for every row still loading, whose key is
 * in [pending] (Home draws a skeleton row there, at the real row's height).
 */
data class HomeProgress(
    val snapshot: HomeSnapshot,
    val pending: Set<String> = emptySet(),
    /** Every row is in (the last step of a load). */
    val done: Boolean = false,
    /** Every server failed: [snapshot] is the previous one, unchanged. */
    val allFailed: Boolean = false,
    /**
     * The rows the screen needs are in ([HomeLoadWindow]); the rest wait for input to rest
     * (a lazy load only; the load goes on — [done] comes later).
     */
    val settled: Boolean = false,
)

/**
 * What a lazy Home load follows ([HomeRepository.loadProgressively], [HomeLoadWindow]): where
 * focus is, how many rows the screen shows, and when the user last pressed a key / touched.
 */
class HomeLoadGate(
    /** The focused row's key (null / not a row = the top). */
    val focus: StateFlow<String?>,
    /** Rows on screen at once, the focused one included. */
    val visible: () -> Int = { HomeLoadWindow.TV_VISIBLE },
    /** The last key press / touch, on [now]'s clock. */
    val lastInputAt: () -> Long,
    val now: () -> Long,
    val idleMs: Long = HomeLoadWindow.IDLE_MS,
) {
    fun idle(): Boolean = now() - lastInputAt() >= idleMs

    /** Returns when focus moves or input has rested [idleMs] (the window may want another row then). */
    suspend fun awaitChange() {
        val f = focus.value
        val wait = lastInputAt() + idleMs - now()
        if (wait <= 0) return
        withTimeoutOrNull(wait) { focus.first { it != f } }
    }
}

/** The connected request server as Home sees it (core/requests; the app's RequestsHub). */
interface RequestRowSource {
    val connected: Boolean
    val name: String?
    suspend fun row(key: String): Result<List<MediaItem>>
}

/**
 * Loads Home from ALL configured servers and builds the configured rows. Only the rows the
 * user enabled are fetched. A server that fails or times out just contributes nothing (and
 * is reported in [HomeSnapshot.failedServers]); it never blocks the other server's rows.
 */
class HomeRepository(
    private val clock: () -> Long = System::currentTimeMillis,
    private val perCallTimeoutMs: Long = ServerHealth.HOME_CALL_TIMEOUT_MS,
    /** Told whether each server could list its libraries (offline servers leave every listing). */
    private val health: ServerHealth? = null,
    /** The connected request server's rows (null, or [RequestRowSource.connected] false = none). */
    private val requests: RequestRowSource? = null,
) {
    /** The whole Home in one go (the last step of [loadProgressively]). */
    suspend fun load(sources: List<LibrarySource>, config: HomeRowsConfig): HomeSnapshot =
        loadProgressively(sources, config).last().snapshot

    /**
     * Home ONE ROW AT A TIME — so a 2 GB stick never parses every row's JSON and decodes every
     * row's artwork at once:
     *  1. libraries (needed to know the rows) — Continue Watching's `watching()` call starts
     *     alongside, and is shared with Up Next;
     *  2. per row: await its data → [rowReady] (Home: wait for the row's first screenful of
     *     art, capped) → emit it in place. The NEXT row's data is fetched while [rowReady]
     *     runs — never more than one row ahead.
     *
     * The order: with a [gate], Home loads as you go ([HomeLoadWindow]): Continue Watching /
     * Up Next, then the rows from the focused one down until the screen + 2 rows with titles
     * are in ([HomeProgress.settled]), following focus as it moves; the rest only once input
     * has rested (they skip [rowReady]: their art loads when focus nears). Without one, every
     * row in the configured order.
     *
     * [previous] (the cached / on-screen snapshot) keeps its rows until each one's refresh
     * lands; a refreshed row equal to the old one keeps the old instance (no recomposition)
     * and skips [rowReady]; a step that changes nothing isn't emitted. A row not loaded yet
     * with nothing to show — every row when there is no [previous], and the rows in
     * [unknown] (still placeholders when the last load stopped) — is an empty placeholder
     * listed in [HomeProgress.pending] (Home draws a skeleton row there).
     */
    fun loadProgressively(
        sources: List<LibrarySource>,
        config: HomeRowsConfig,
        previous: HomeSnapshot? = null,
        gate: HomeLoadGate? = null,
        unknown: Set<String> = emptySet(),
        rowReady: suspend (HomeRow) -> Unit = {},
    ): Flow<HomeProgress> = channelFlow {
        val failed = Collections.synchronizedSet(LinkedHashSet<Server>())

        /** A call to [src]; null when it failed (the server joins [failed], and [rowFailed]). */
        suspend fun <T> call(src: LibrarySource, what: String, rowFailed: MutableSet<Server>? = null, reportHealth: Boolean = false, block: suspend () -> Result<T>): T? {
            val r = withTimeoutOrNull(perCallTimeoutMs) { block() }
            val value = r?.getOrNull()
            // "can it list its libraries?" is the reachability signal (a slow row call is not)
            if (reportHealth && health != null) {
                if (value != null) health.reachable(src.server) else health.failed(src.server, r?.exceptionOrNull())
            }
            if (value == null) {
                failed += src.server
                rowFailed?.add(src.server)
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

        coroutineScope {
            // Continue Watching / Up Next need no library list: their shared call starts now
            val early = config.enabledKeys(emptyList())
            val wantWatching = HomeRowKeys.CONTINUE_WATCHING in early || HomeRowKeys.UP_NEXT in early
            val watchingFailed = Collections.synchronizedSet(LinkedHashSet<Server>())
            val watching = sources.map { s ->
                async { if (wantWatching) call(s, "watching", watchingFailed) { s.watching() } else null }
            }

            val libResults = sources.map { s -> async { s to call(s, "libraries", reportHealth = true) { s.libraries() } } }.awaitAll()
            // a server that can't even list its libraries is down: no row calls to it (each would
            // wait for its own timeout, one row after another)
            val live = libResults.filter { it.second != null }.map { it.first }
            val libraries = libResults.flatMap { it.second.orEmpty() }
            if (sources.isNotEmpty() && live.isEmpty()) {
                watching.forEach { it.cancel() }
                val old = previous ?: HomeSnapshot(emptyList(), failedServers = failed.toList(), loadedAtMs = clock())
                send(HomeProgress(old, done = true, allFailed = true))
                return@coroutineScope
            }
            val keys = config.enabledKeys(libraries).filter { !HomeRowKeys.isRequests(it) || requests?.connected == true }
            // one server connected: no "Jellyfin" row subtitles (every title is evidently from it)
            // (only the servers that could list their libraries count: an offline one's titles are left out)
            val named = ServerMarks.visible(live.map { it.server.kind })
            fun kindsOf(items: List<MergedTitle>) = items.flatMap { t -> t.versions.map { it.server.kind } }

            /** A row's items; ok = false when every server asked failed (keep the old row then). */
            class Fetched(val items: List<MergedTitle>, val ok: Boolean)
            suspend fun <T> perSource(what: String, block: suspend (LibrarySource, MutableSet<Server>) -> T?): Pair<List<T?>, Boolean> {
                val rowFailed = Collections.synchronizedSet(LinkedHashSet<Server>())
                val results = live.map { s -> async { block(s, rowFailed) } }.awaitAll()
                return results to (live.isEmpty() || rowFailed.size < live.size)
            }
            fun libs(s: LibrarySource, kinds: Set<LibraryKind>?) =
                libraries.filter { it.server == s.server && (kinds == null || it.kind in kinds) }
            suspend fun items(s: LibrarySource, libs: List<Library>, f: MutableSet<Server>, what: String, get: suspend (Library) -> Result<List<MediaItem>>) =
                libs.map { lib -> async { call(s, "$what ${lib.id}", f) { get(lib) }.orEmpty() } }.awaitAll().flatten()

            val watchingNow = suspend {
                val w = watching.awaitAll()
                w to (sources.isEmpty() || watchingFailed.size < sources.size)
            }
            /** Each server's titles in progress (feeds Continue Watching and leads Up Next). */
            fun inProgressOf(w: List<Watching?>) = w.map { it?.continueWatching.orEmpty() }

            suspend fun fetch(key: String): Fetched = when (key) {
                HomeRowKeys.CONTINUE_WATCHING -> watchingNow().let { (w, ok) -> Fetched(HomeRowsBuilder.continueWatching(inProgressOf(w)), ok) }
                HomeRowKeys.UP_NEXT -> watchingNow().let { (w, ok) -> Fetched(HomeRowsBuilder.upNext(w.map { it?.upNext.orEmpty() }, inProgressOf(w)), ok) }
                HomeRowKeys.RECENTLY_ADDED -> perSource("recent") { s, f -> call(s, "recentlyAdded", f) { s.recentlyAdded() } }
                    .let { (r, ok) -> Fetched(HomeRowsBuilder.recentlyAdded(r.map { it.orEmpty() }), ok) }
                HomeRowKeys.MOVIES, HomeRowKeys.SHOWS -> {
                    val kind = if (key == HomeRowKeys.MOVIES) LibraryKind.MOVIES else LibraryKind.SHOWS
                    perSource("items") { s, f -> items(s, libs(s, setOf(kind)), f, "items") { s.libraryItems(it, RowSort.NEWEST_RELEASE) } }
                        .let { (r, ok) -> Fetched(HomeRowsBuilder.byRelease(r.map { it.orEmpty() }), ok) }
                }
                HomeRowKeys.COLLECTIONS -> perSource("collections") { s, f -> call(s, "collections", f) { s.collections(libs(s, null)) } }
                    .let { (r, ok) -> Fetched(CollectionRows.collections(r.map { it.orEmpty() }), ok) }
                HomeRowKeys.FAVOURITES -> perSource("favourites") { s, f -> call(s, "favourites", f) { s.favourites() } }
                    .let { (r, ok) -> Fetched(HomeRowsBuilder.library(HomeRowsBuilder.interleave(r.map { it.orEmpty() })), ok) }
                HomeRowKeys.ON_NOW -> perSource("on now") { s, _ -> soft(s, "on now") { s.onNow() } }
                    .let { (r, _) -> Fetched(HomeRowsBuilder.interleave(r.map { it.orEmpty() }).map(::MergedTitle), true) }
                HomeRowKeys.WATCHLIST -> {
                    // plex.tv being unreachable must not mark the (LAN) server as failed: soft calls
                    val entries = live.map { s -> async { soft(s, "watchlist") { s.watchlist() }.orEmpty() } }
                        .awaitAll().flatten().distinctBy { it.item.key }.take(HomeRowsBuilder.ROW_LIMIT)
                    if (entries.isEmpty()) Fetched(emptyList(), true)
                    else {
                        val matched = live.map { s -> async { soft(s, "watchlist match") { s.matchWatchlist(entries) }.orEmpty() } }.awaitAll()
                        Fetched(CollectionRows.watchlist(entries, matched), true)
                    }
                }
                // the request server being down marks no media server as failed
                HomeRowKeys.REQUESTS_TRENDING, HomeRowKeys.REQUESTS_MINE -> withTimeoutOrNull(perCallTimeoutMs) { requests?.row(key)?.getOrNull() }
                    .let { r -> Fetched(r.orEmpty().distinctBy { it.key }.take(HomeRowsBuilder.ROW_LIMIT).map { MergedTitle(it) }, r != null) }
                else -> when {
                    // genre rows: every movie + show library on every server, newest added first
                    HomeRowKeys.isGenre(key) -> {
                        val name = HomeRowKeys.genreName(key).orEmpty()
                        perSource("genre") { s, f -> items(s, libs(s, setOf(LibraryKind.MOVIES, LibraryKind.SHOWS)), f, "genre") { s.genreItems(it, name) } }
                            .let { (r, ok) -> Fetched(HomeRowsBuilder.recentlyAdded(listOf(r.flatMap { it.orEmpty() })), ok) }
                    }
                    else -> {
                        val lib = libraries.firstOrNull { HomeRowKeys.library(it) == key }
                        val src = lib?.let { l -> live.firstOrNull { it.server == l.server } }
                        if (lib == null || src == null) Fetched(emptyList(), lib == null)
                        else {
                            val f = LinkedHashSet<Server>()
                            val items = call(src, "library ${lib.id}", f) { src.libraryItems(lib, RowSort.NEWEST_ADDED) }
                            Fetched(HomeRowsBuilder.library(items.orEmpty()), items != null)
                        }
                    }
                }
            }

            fun row(key: String, items: List<MergedTitle>): HomeRow? = when (key) {
                HomeRowKeys.CONTINUE_WATCHING -> HomeRow(key, HomeRowKind.CONTINUE_WATCHING, "Continue Watching",
                    ServerMarks.rowSubtitle(live.map { it.server.kind }, named), CardStyle.LANDSCAPE, items)
                HomeRowKeys.UP_NEXT -> HomeRow(key, HomeRowKind.UP_NEXT, "Up Next", "Next episodes", CardStyle.LANDSCAPE, items)
                HomeRowKeys.RECENTLY_ADDED -> HomeRow(key, HomeRowKind.RECENTLY_ADDED, "Recently Added", null, CardStyle.PORTRAIT, items)
                HomeRowKeys.MOVIES -> HomeRow(key, HomeRowKind.MOVIES, "Movies", "Latest releases", CardStyle.PORTRAIT, items)
                HomeRowKeys.SHOWS -> HomeRow(key, HomeRowKind.SHOWS, "Shows", "Latest releases", CardStyle.PORTRAIT, items)
                HomeRowKeys.COLLECTIONS -> HomeRow(key, HomeRowKind.COLLECTIONS, "Collections",
                    // only the servers that actually have collections
                    ServerMarks.rowSubtitle(kindsOf(items), named), CardStyle.PORTRAIT, items)
                HomeRowKeys.WATCHLIST -> HomeRow(key, HomeRowKind.WATCHLIST, "Watchlist", "Plex".takeIf { named }, CardStyle.PORTRAIT, items)
                HomeRowKeys.FAVOURITES -> HomeRow(key, HomeRowKind.FAVOURITES, "Favorites",
                    // the servers the favorites come from
                    ServerMarks.rowSubtitle(kindsOf(items), named), CardStyle.PORTRAIT, items)
                HomeRowKeys.ON_NOW -> HomeRow(key, HomeRowKind.ON_NOW, "On now", "Live TV", CardStyle.LANDSCAPE, items)
                HomeRowKeys.REQUESTS_TRENDING -> HomeRow(key, HomeRowKind.REQUESTS, "Trending", "From ${requests?.name ?: "your request server"}", CardStyle.PORTRAIT, items)
                HomeRowKeys.REQUESTS_MINE -> HomeRow(key, HomeRowKind.REQUESTS, "My requests", requests?.name, CardStyle.PORTRAIT, items)
                else -> if (HomeRowKeys.isGenre(key)) {
                    HomeRow(key, HomeRowKind.GENRE, HomeRowKeys.genreName(key).orEmpty(), "Genre", CardStyle.PORTRAIT, items)
                } else libraries.firstOrNull { HomeRowKeys.library(it) == key }?.let { lib ->
                    HomeRow(key, HomeRowKind.LIBRARY, lib.title, lib.server.kind.label().takeIf { named }, CardStyle.PORTRAIT, items)
                }
            }

            val prevRows = previous?.rows.orEmpty().filter { it.key !in unknown }.associateBy { it.key }
            val placeholders = prevRows.isEmpty()
            /** Rows resolved so far (null = no row: empty, or failed with nothing to keep). */
            val resolved = HashMap<String, HomeRow?>()
            /** Placeholder rows, one instance per key (an unchanged step stays unchanged). */
            val skeletons = HashMap<String, HomeRow?>()
            var lastRows: List<HomeRow>? = null

            suspend fun publish(done: Boolean, settled: Boolean = false) {
                val pending = LinkedHashSet<String>()
                val rows = keys.mapNotNull { key ->
                    when {
                        key in resolved -> resolved[key]
                        key in prevRows -> prevRows[key]
                        placeholders || key in unknown -> skeletons.getOrPut(key) { row(key, emptyList()) }?.also { pending += key }
                        else -> null // known empty last time: shows if it loads with titles
                    }
                }
                val same = lastRows?.let { l -> l.size == rows.size && l.indices.all { l[it] === rows[it] } } == true
                if (same && !done && !settled) return
                lastRows = rows
                send(HomeProgress(
                    HomeSnapshot(rows = rows, libraries = libraries, failedServers = failed.toList(), loadedAtMs = clock()),
                    pending = pending, done = done, settled = settled,
                ))
            }

            fun state(): Map<String, HomeLoadWindow.Row> = keys.associateWith { key ->
                when {
                    key in resolved -> if (resolved[key] != null) HomeLoadWindow.Row.FILLED else HomeLoadWindow.Row.EMPTY
                    key in prevRows -> HomeLoadWindow.Row.STALE
                    else -> HomeLoadWindow.Row.UNKNOWN
                }
            }
            /** The row the window wants now (null = none), and the next one counting idle rows. */
            fun windowNext(): String? =
                if (gate == null) keys.firstOrNull { it !in resolved }
                else HomeLoadWindow.next(keys, state(), gate.focus.value, gate.visible(), idle = false)
            fun anyNext(): String? = windowNext() ?: gate?.takeIf { it.idle() }?.let { keys.firstOrNull { k -> k !in resolved } }

            publish(done = false)
            val inFlight = HashMap<String, Deferred<Fetched>>()
            var settled = false
            while (true) {
                val inWindow = windowNext()
                val key = inWindow ?: anyNext()
                if (key == null) {
                    if (keys.all { it in resolved }) break
                    // the screen's rows are in: say so once, then wait for focus to move / input to rest
                    if (!settled) { settled = true; publish(done = false, settled = true) }
                    gate!!.awaitChange()
                    continue
                }
                val got = (inFlight.remove(key) ?: async { fetch(key) }).await()
                val old = prevRows[key]
                val built = if (got.items.isEmpty()) null else row(key, got.items)
                val use = when {
                    !got.ok && built == null -> old // nobody answered: keep what was there
                    built != null && built == old -> old // unchanged: same instance, no art wait
                    else -> built
                }
                resolved[key] = use
                // prefetch the following row's data while this row's art loads
                anyNext()?.let { k -> if (k !in inFlight) inFlight[k] = async { fetch(k) } }
                // (rows loaded on idle, outside the window: their art waits until focus nears)
                if (use != null && use !== old && inWindow != null) rowReady(use)
                publish(done = false)
            }
            publish(done = true)
        }
    }

    /**
     * Every version of [item] across [sources]: the ones Home already merged ([known]) plus
     * any the other servers find by provider id. [item] stays first. An episode's show is read
     * from [item]'s server first, so a same-named show elsewhere isn't taken for it. [duplicates]:
     * every server is asked, also those with a known copy — a server can hold the title more than
     * once (two libraries, entries it didn't merge), and Details offers all of their files.
     */
    suspend fun versionsOf(item: MediaItem, known: MergedTitle?, sources: List<LibrarySource>, duplicates: Boolean = false): List<MediaItem> = coroutineScope {
        val base = (listOf(item) + known?.versions.orEmpty()).distinctBy { it.key }
        if (item.ids.isEmpty && !duplicates) return@coroutineScope base
        val others = sources.filter { s -> duplicates || base.none { it.server == s.server } }
        if (others.isEmpty()) return@coroutineScope base
        val series = if (item.type == MediaType.EPISODE) seriesOf(item, sources) else null
        val found = others
            .map { s -> async { withTimeoutOrNull(perCallTimeoutMs) { s.findSame(item, series) }?.getOrNull().orEmpty() } }
            .awaitAll().flatten()
        (base + found).distinctBy { it.key }
    }

    /** [episode]'s show read in full (ids, year) from its own server; null when unknown / unanswered. */
    private suspend fun seriesOf(episode: MediaItem, sources: List<LibrarySource>): MediaItem? {
        val id = episode.seriesId ?: return null
        val src = sources.firstOrNull { it.server == episode.server } ?: return null
        return withTimeoutOrNull(perCallTimeoutMs) { src.details(id) }?.getOrNull()?.takeIf { it.type == MediaType.SERIES }
    }

    /**
     * Every server's copy of what Identify / Refresh / Unmatch on [title] acts on
     * ([MatchPlanner.targets]: the movie / show, an episode card's show) — a card only carries
     * the copies its row knew (Continue Watching: the one in progress), but the action goes to
     * every server that has the title. The first target is read in full when it
     * has no provider ids (row items / a show built from an episode often lack them), then
     * [versionsOf] adds the other servers' copies — the lookup Details uses for its versions.
     */
    suspend fun matchTargetsOf(title: MergedTitle, sources: List<LibrarySource>): List<MediaItem> {
        val targets = MatchPlanner.targets(title.versions)
        val first = targets.firstOrNull() ?: return emptyList()
        val full = withIds(first, sources)
        val known = MergedTitle(full, listOf(full) + targets.drop(1))
        return MatchPlanner.targets(versionsOf(full, known, sources))
    }

    /**
     * [item] (a movie, show or episode) on every server that has it, one copy per server
     * (plus the entries [known] has more), [item] itself first — what "Mark as watched / unwatched" acts on. A card carries only the
     * copies its row knew, so [known] (what Home merged) is completed the way Details finds its
     * versions: [item] read in full when it has no provider ids, then [versionsOf].
     */
    suspend fun copiesOf(item: MediaItem, known: MergedTitle?, sources: List<LibrarySource>): List<MediaItem> {
        val full = withIds(item, sources)
        val others = versionsOf(full, known, sources).filter { it.type == item.type && it.server != item.server }
        // (the entries of one server the title is known to have are all the title: two libraries)
        return ((listOf(item) + others).distinctBy { it.server } + known?.versions.orEmpty().filter { it.type == item.type }).distinctBy { it.key }
    }

    /** [item], read in full from its server when it has no provider ids (row items often lack them). */
    private suspend fun withIds(item: MediaItem, sources: List<LibrarySource>): MediaItem {
        if (!item.ids.isEmpty) return item
        val src = sources.firstOrNull { it.server == item.server } ?: return item
        return withTimeoutOrNull(perCallTimeoutMs) { src.details(item.id) }?.getOrNull()?.takeIf { it.type == item.type } ?: item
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

fun ServerKind.label(): String = when (this) {
    ServerKind.PLEX -> "Plex"
    ServerKind.JELLYFIN -> "Jellyfin"
    ServerKind.EMBY -> "Emby"
}
