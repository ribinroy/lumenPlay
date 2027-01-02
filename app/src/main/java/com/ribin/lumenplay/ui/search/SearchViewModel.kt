package com.ribin.lumenplay.ui.search

import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.music.MusicHits
import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.collection.LruCache
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.SearchGroups
import com.ribin.lumenplay.core.library.SearchRepository
import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.nav.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SearchUiState(
    val query: String = "",
    /** Results for [SearchGroups.query] (may lag [query] by the debounce). */
    val results: SearchGroups = SearchGroups(),
    val searching: Boolean = false,
    val recent: List<String> = emptyList(),
    val users: List<HeaderUser> = emptyList(),
    /** Titles the request server knows for [requestsQuery] (empty without one), see [notOwned]. */
    val requests: List<MediaItem> = emptyList(),
    val requestsQuery: String = "",
    val requestsSearching: Boolean = false,
    /** Which servers can take writes (card menu "Mark as watched"), by server key. */
    val writable: Set<String> = emptySet(),
    /** What the servers' music has for [musicQuery]; it comes after the films, and under them. */
    val music: MusicHits = MusicHits(),
    val musicQuery: String = "",
    val musicSearching: Boolean = false,
) {
    /** The music for what the films above it are for; never that of another query. */
    val tunes: MusicHits get() = if (musicQuery.equals(results.query, ignoreCase = true)) music else MusicHits()

    /** "Not in your library": what the request server found minus the titles the results already show. */
    val notOwned: List<MergedTitle> by lazy {
        if (requests.isEmpty() || !requestsQuery.equals(results.query, ignoreCase = true)) emptyList()
        else RequestRules.notOwned(requests, (results.movies + results.shows).flatMap { it.versions }).map { MergedTitle(it) }
    }
}

/**
 * Unified search: debounced (300 ms) queries against every configured server concurrently
 * (core [SearchRepository]); recent queries cached in memory so Backspace is instant; the
 * last queries that led somewhere are kept as "recent searches" on the device.
 */
class SearchViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val repo = SearchRepository()
    private val recentStore = RecentSearches(app, kids = graph.kids.active)
    private val _state = MutableStateFlow(SearchUiState(recent = recentStore.read()))
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    // ---- focus memory ----
    var focusedRowKey: String? = null
    val focusedItemByRow = HashMap<String, String>()
    var hasFocused = false
    var lastKey: String? = null

    private var sources: List<LibrarySource>? = null
    private var job: Job? = null
    private val cache = LruCache<String, SearchGroups>(24)
    private var requestsJob: Job? = null
    private val requestsCache = LruCache<String, List<MediaItem>>(24)

    private var musicJob: Job? = null

    init {
        // music found on its servers, gone with them (and in a Kids profile): its rows again
        viewModelScope.launch {
            combine(graph.music.active, graph.music.epoch) { on, e -> on to e }.collect { searchMusic(_state.value.query.trim(), 0L) }
        }
        // The servers to search, kept current: this ViewModel outlives a visit to Settings and is
        // restored with the Search tab, so a sign-in / sign-out / server switch, a server shown /
        // hidden, or one going offline / coming back gives new sources, drops the answers cached
        // from the old ones and searches the query again (never the old servers' titles).
        viewModelScope.launch {
            combine(graph.serverStore.servers, graph.serverHealth.unavailable) { servers, offline -> servers to offline }
                .distinctUntilChanged()
                .collect { (servers, _) ->
                    val changed = sources != null
                    sources = graph.sources(servers)
                    cache.evictAll()
                    _state.update {
                        it.copy(
                            users = servers.users.map { (server, user) -> HeaderUser(server, user) },
                            writable = servers.writable.map { s -> Routes.serverKey(s) }.toSet(),
                        )
                    }
                    // a query typed before the sources were ready, or searched on the old servers
                    val q = _state.value.query.trim()
                    if (q.length >= MIN_LEN) schedule(q, 0L)
                    else if (changed) _state.update { it.copy(results = SearchGroups(query = q), searching = false) }
                }
        }
        // the request server connected / replaced / gone, or a request made or cancelled: its row again
        viewModelScope.launch {
            merge(graph.requests.connection.map { }, graph.requests.changes).collect {
                requestsCache.evictAll()
                searchRequests(_state.value.query.trim(), 0L)
            }
        }
        // a watched state written from a card menu: the result cards (and cached answers) change in place
        viewModelScope.launch {
            graph.watched.changes.collect { c ->
                _state.update {
                    it.copy(results = WatchedEdit.apply(c, it.results))
                }
                cache.snapshot().forEach { (k, v) -> val u = WatchedEdit.apply(c, v); if (u !== v) cache.put(k, u) }
            }
        }
        // copies deleted (Delete…): they leave the results (and cached answers) at once
        viewModelScope.launch {
            graph.mediaDeletes.changes.collect { d ->
                _state.update {
                    it.copy(results = DeleteEdit.apply(d, it.results))
                }
                cache.snapshot().forEach { (k, v) -> val u = DeleteEdit.apply(d, v); if (u !== v) cache.put(k, u) }
            }
        }
    }

    /** Card menu "Mark as watched / unwatched" (every server that has the title); [onFailed] = the server refused it. */
    fun setWatched(item: MediaItem, played: Boolean, onFailed: () -> Unit) =
        graph.watched.request(item, played, onFailed)

    fun type(c: Char) = setQuery(_state.value.query + c)
    fun backspace() = setQuery(_state.value.query.dropLast(1))
    fun clear() = setQuery("")

    /** A whole query at once (voice): replaces the text and searches without the debounce. */
    fun submit(raw: String) {
        setQuery(raw)
        val q = _state.value.query.trim()
        if (q.length >= MIN_LEN && _state.value.searching) schedule(q, 0L)
    }

    fun setQuery(raw: String) {
        val q = raw.take(MAX_LEN)
        if (q == _state.value.query) return
        _state.update { it.copy(query = q) }
        val norm = q.trim()
        searchRequests(norm, DEBOUNCE_MS)
        searchMusic(norm, DEBOUNCE_MS)
        if (norm.length < MIN_LEN) {
            job?.cancel()
            _state.update { it.copy(results = SearchGroups(query = norm), searching = false) }
            return
        }
        val cached = cache[norm.lowercase()]
        if (cached != null) {
            job?.cancel()
            _state.update { it.copy(results = cached, searching = false) }
            return
        }
        schedule(norm, DEBOUNCE_MS)
    }

    /** The request server's titles for [q], beside the libraries' search: neither waits for the other. */
    private fun searchRequests(q: String, delayMs: Long) {
        requestsJob?.cancel()
        val none = q.length < MIN_LEN || !graph.requests.connected
        val known = if (none) emptyList() else requestsCache[q.lowercase()]
        _state.update { it.copy(requests = known.orEmpty(), requestsQuery = q, requestsSearching = known == null) }
        if (known != null) return
        requestsJob = viewModelScope.launch {
            delay(delayMs)
            // failing = no row: the libraries' results are what search is about
            val found = graph.requests.search(q).getOrNull()
            if (found != null) requestsCache.put(q.lowercase(), found)
            if (_state.value.query.trim() == q) _state.update { it.copy(requests = found.orEmpty(), requestsQuery = q, requestsSearching = false) }
        }
    }

    /** Music's own search, beside the films': neither waits for the other. Without music no server is asked. */
    private fun searchMusic(q: String, delayMs: Long) {
        musicJob?.cancel()
        val none = q.length < MIN_LEN || !graph.music.active.value
        val known = if (none) MusicHits() else graph.music.found(q)
        _state.update { it.copy(music = known ?: MusicHits(), musicQuery = q, musicSearching = known == null) }
        if (known != null) return
        musicJob = viewModelScope.launch {
            delay(delayMs)
            val hits = runSuspendCatching { graph.music.search(q) }.getOrNull() ?: MusicHits()
            if (_state.value.query.trim() == q) _state.update { it.copy(music = hits, musicQuery = q, musicSearching = false) }
        }
    }

    private fun schedule(q: String, delayMs: Long) {
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(searching = true) }
            delay(delayMs)
            val src = sources ?: return@launch
            val t0 = SystemClock.elapsedRealtime()
            val groups = withContext(Dispatchers.Default) { repo.search(src, q) }
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "search ${q.length} chars: m=${groups.movies.size} s=${groups.shows.size} " +
                "e=${groups.episodes.size} p=${groups.people.size} failed=${groups.failedServers.map { it.kind }} in ${SystemClock.elapsedRealtime() - t0} ms")
            if (groups.failedServers.isEmpty()) cache.put(q.lowercase(), groups)
            if (_state.value.query.trim() == q) _state.update { it.copy(results = groups, searching = false) }
        }
    }

    /** The current query led somewhere (a title / person was opened): remember it. */
    fun commitRecent() {
        val q = _state.value.query.trim()
        if (q.length < MIN_LEN) return
        _state.update { it.copy(recent = recentStore.add(q)) }
    }

    companion object {
        private const val TAG = "LumenSearch"
        const val DEBOUNCE_MS = 300L
        const val MIN_LEN = 2
        const val MAX_LEN = 60
    }
}

/** Recent searches, newest first (max 8, case-insensitive de-dup). Plain app-private prefs. */
class RecentSearches(context: Context, kids: Boolean = false) {
    /** What the grown-ups searched for is not offered in Kids (nor the other way round). */
    private val key = if (kids) "recent_kids" else KEY

    private val prefs = context.applicationContext.getSharedPreferences("search", Context.MODE_PRIVATE)

    fun read(): List<String> = if (DemoMode.active) emptyList() else
        prefs.getString(key, null)?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty().take(MAX)

    fun add(query: String): List<String> {
        val q = query.trim().replace('\n', ' ')
        val list = (listOf(q) + read().filterNot { it.equals(q, ignoreCase = true) }).take(MAX)
        if (DemoMode.active) return list
        prefs.edit().putString(key, list.joinToString("\n")).apply()
        return list
    }

    private companion object {
        const val KEY = "recent"
        const val MAX = 8
    }
}
