package com.ribin.lumenplay.data

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.favorites.FavoritesBook
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.store.StoredServers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Favorites across the servers (the ♡ on Details, the card menu, the card badge, the
 * Favorites screen). [book] holds every participating server's favorites; it is read from
 * the servers when they change and when the Favorites screen opens ([refresh]). [toggle]
 * updates the book at once (optimistic), writes to every participating server that has the
 * title and rolls back the servers that refused. Pure rules: core `favorites`.
 */
class Favorites(private val graph: AppGraph) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _book = MutableStateFlow(FavoritesBook.EMPTY)
    val book: StateFlow<FavoritesBook> = _book.asStateFlow()

    /** Server keys taking part (signed in, shown, "Use favorites" on). */
    private val _participating = MutableStateFlow<Set<String>>(emptySet())

    /** The taking-part server keys ("JELLYFIN:id"), for the empty Favorites summary line. */
    val participatingKeys: StateFlow<Set<String>> = _participating.asStateFlow()

    /** Some server takes part: the nav item, the ♡ buttons and menu entries show. */
    val active: StateFlow<Boolean> = _participating.map { it.isNotEmpty() }.stateIn(scope, SharingStarted.Eagerly, false)

    /** A read is in flight (the Favorites screen shows its skeleton on the first one). */
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private var loadJob: Job? = null

    /**
     * One ♡ toggle's changes to the book, in order (optimistic flip, copies found, roll-backs).
     * A refresh re-applies them over what it read, so a read that started before (or raced) the
     * toggle can't flip the heart back. Kept until the next refresh *starts* after its writes
     * ended (that read sees the servers' new state). Web favoritesStore.ts does the same.
     */
    private class Pending {
        private val sets = mutableListOf<Pair<MediaItem, Boolean>>()
        @Volatile var done = false
        fun applyTo(b: FavoritesBook): FavoritesBook = synchronized(sets) { sets.fold(b) { acc, (i, on) -> acc.set(i, on) } }
        fun record(item: MediaItem, on: Boolean) { synchronized(sets) { sets += item to on } }
    }
    private val pending = mutableListOf<Pending>()

    private fun reapplyPending(b: FavoritesBook): FavoritesBook = synchronized(pending) { pending.fold(b) { acc, p -> p.applyTo(acc) } }

    /** [item] set to [on] in the book, and recorded in [p] (re-applied over a racing refresh). */
    private fun setRecorded(p: Pending, item: MediaItem, on: Boolean) {
        p.record(item, on)
        _book.update { it.set(item, on) }
    }

    init {
        // servers / switches / profile changed: drop servers that left, read the book again
        scope.launch {
            graph.serverStore.servers.map { participating(it) }.distinctUntilChanged().collect { keys ->
                _participating.value = keys
                _book.update { it.only(keys) }
                refresh()
            }
        }
    }

    private fun participating(s: StoredServers): Set<String> = s.favoriteServers.map(FavoritesPlan::serverKey).toSet()

    /** Read every participating server's favorites again (a failed server keeps what it had). */
    fun refresh() {
        loadJob?.cancel()
        loadJob = scope.launch {
            _loading.value = true
            // toggles whose writes have ended are on the servers now: this read sees them
            synchronized(pending) { pending.removeAll { it.done } }
            val servers = graph.serverStore.servers.first()
            val keys = participating(servers)
            val sources = graph.sources(servers).filter { FavoritesPlan.serverKey(it.server) in keys }
            val results = coroutineScope {
                sources.map { s -> async { s to withTimeoutOrNull(20_000) { s.favourites() }?.getOrNull() } }.awaitAll()
            }
            _book.update { b ->
                // toggles made meanwhile win over what this (possibly older) read says
                reapplyPending(results.fold(b.only(keys)) { acc, (s, items) -> if (items == null) acc else acc.withServer(s.server, items) }).only(keys)
            }
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "favorites read: ${_book.value}")
            _loading.value = false
        }
    }

    fun isFavorite(title: MergedTitle): Boolean = _book.value.isFavorite(title)

    /**
     * ♡ on / off for [title]: the book changes at once; then every participating server that
     * has the title is written (its copies looked up first, as Mark watched does). A server
     * that refuses gets its entry rolled back and [onFailed] gets the notice (main thread).
     */
    fun toggle(title: MergedTitle, on: Boolean, onFailed: (String) -> Unit) {
        val item = title.primary
        if (!FavoritesPlan.favoritable(item.type)) return
        // optimistic: the card's own copies flip now (the lookup below may add more)
        val known = title.versions.filter { FavoritesPlan.serverKey(it.server) in _participating.value }
        val before = _book.value
        val p = Pending()
        synchronized(pending) { pending += p }
        known.forEach { c -> setRecorded(p, c, on) }
        if (!on) _book.value.entriesFor(item).forEach { e -> setRecorded(p, e, false) }
        scope.launch {
            val failed = try {
                runSuspendCatching { write(title, on, before, p) }.getOrElse { listOf(item.server.kind) }
            } finally {
                p.done = true
            }
            FavoritesPlan.failureMessage(failed)?.let { msg -> withContext(Dispatchers.Main) { onFailed(msg) } }
        }
    }

    /** The writes; returns the kinds of the servers that refused (their state rolled back). */
    private suspend fun write(title: MergedTitle, on: Boolean, before: FavoritesBook, p: Pending): List<ServerKind> {
        val item = title.primary
        val servers = graph.serverStore.servers.first()
        val keys = participating(servers)
        val sources = graph.sources(servers).filter { FavoritesPlan.serverKey(it.server) in keys }
        if (sources.isEmpty()) return emptyList()
        val copies = runSuspendCatching {
            val known = graph.snapshot.value?.find(item.key) ?: TitleIndex.find(item.key) ?: title
            graph.homeRepository.copiesOf(item, known, sources)
        }.getOrNull() ?: title.versions
        // removing: also every copy the book holds for this title (a server the lookup missed)
        val all = (title.versions + copies + if (on) emptyList() else before.entriesFor(item)).filter { it.type == item.type }
        val targets = FavoritesPlan.targets(all, keys).filter { it.writes }
        // the copies the lookup found: into the book now too
        targets.forEach { t -> setRecorded(p, t.item, on) }
        val failed = coroutineScope {
            targets.map { t ->
                async {
                    val src = sources.firstOrNull { it.server == t.item.server }
                    val ok = src != null && src.setFavorite(t.item, on).isSuccess
                    if (BuildConfig.DEV_LOGS) Log.i(TAG, "favorite=$on ${t.item.server.kind} ${t.item.type} ok=$ok")
                    if (!ok) {
                        // roll back this server only: its previous state for the title
                        val was = before.has(t.item)
                        setRecorded(p, t.item, was)
                        t.item.server.kind
                    } else null
                }
            }.awaitAll().filterNotNull()
        }
        return failed
    }

    private companion object {
        const val TAG = "LumenFavorites"
    }
}
