package com.ribin.lumenplay.ui.browse

import com.ribin.lumenplay.core.favorites.FavoritesPlan
import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.BrowseQuery
import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.library.LibraryFilters
import com.ribin.lumenplay.core.library.LibraryPager
import com.ribin.lumenplay.core.library.ServerHealth
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.mergeGenres
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.resume.ResumeBook
import com.ribin.lumenplay.core.resume.WatchedAnywhere
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.nav.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Which grid a Browse screen shows. */
enum class BrowseKind(val route: String, val title: String, val libraryKind: LibraryKind, val tab: NavTab, val noun: String) {
    MOVIES(Routes.MOVIES, "Movies", LibraryKind.MOVIES, NavTab.MOVIES, "films"),
    SHOWS(Routes.SHOWS, "Shows", LibraryKind.SHOWS, NavTab.SHOWS, "shows"),
    /** Every participating server's favorites, merged (no libraries / genres: the list is the book). */
    FAVORITES(Routes.FAVORITES, "Favorites", LibraryKind.MIXED, NavTab.FAVORITES, "titles");

    /** A fixed list sorted on the device (Favorites), not a server-paged library. */
    val isList: Boolean get() = this == FAVORITES

    companion object {
        fun of(route: String?) = entries.firstOrNull { it.route == route } ?: MOVIES
    }
}

data class BrowseUiState(
    val kind: BrowseKind,
    /** This kind's libraries on every configured server. */
    val libraries: List<Library> = emptyList(),
    /** Selected library ([libraryKey]); null = all of them, merged. */
    val filter: String? = null,
    val sort: BrowseSort = BrowseSort.ADDED,
    val genre: String? = null,
    val genres: List<String> = emptyList(),
    val filters: LibraryFilters = LibraryFilters.NONE,
    /** Where the A–Z listing starts ("M"); kept, but without effect, while sorted another way. */
    val letter: String? = null,
    val titles: List<MergedTitle> = emptyList(),
    val loading: Boolean = true,
    val exhausted: Boolean = false,
    /** Nothing could be loaded (every server failed). */
    val offline: Boolean = false,
    /** Bumped whenever filter / sort / genre change: the grid resets to the top. */
    val generation: Int = 0,
    val users: List<HeaderUser> = emptyList(),
    val writable: Set<String> = emptySet(),
) {
    val from: String? get() = letter?.takeIf { sort == BrowseSort.TITLE && !kind.isList }
    /** The servers of the library (or libraries) shown. */
    val shownServers: List<ServerKind> get() = libraries.filter { filter == null || BrowseViewModel.libraryKey(it) == filter }.map { it.server.kind }
    /** Something "Clear" would undo. */
    val narrowed: Boolean get() = genre != null || !filters.isEmpty || from != null
}

/**
 * Movies / Shows: one merged grid over every library of the kind on every server (or one
 * chosen library), server-side sorted + paged through [LibraryPager]. Pagers are cached
 * process-wide per query ([BrowseCache]), so switching sort / filter back, or re-opening the
 * tab, is instant. Paging work runs off the main thread; the next page is prefetched while
 * the user is still a few rows away from the end.
 */
class BrowseViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    val kind = BrowseKind.of(handle[Routes.ARG_KIND])
    private val _state = MutableStateFlow(BrowseUiState(kind = kind, sort = BrowseCache.lastSort[kind] ?: if (kind.isList) BrowseSort.TITLE else BrowseSort.ADDED))
    // re-map only when the titles or the book change: the grid keys its rows on the list instance
    private var mappedFrom: Pair<List<MergedTitle>, ResumeBook>? = null
    private var mapped: List<MergedTitle> = emptyList()
    private var mappedAnywhere = false
    /** Grid state with local resume memory applied to the cards (progress bars, watched). */
    val state: StateFlow<BrowseUiState> = combine(_state, graph.resume.book, anywhere, ::withResume)
        .stateIn(viewModelScope, SharingStarted.Eagerly, withResume(_state.value, graph.resume.book.value, graph.settingsStore.state.value.home.watchedAnywhere))

    private val anywhere get() = graph.settingsStore.state.map { it.home.watchedAnywhere }.distinctUntilChanged()

    private fun withResume(s: BrowseUiState, b: ResumeBook, anywhere: Boolean): BrowseUiState {
        if (b.isEmpty && !anywhere) return s
        val from = mappedFrom
        if (from == null || from.first !== s.titles || from.second !== b || mappedAnywhere != anywhere) {
            // local memory, then (setting on) a title watched on either server is watched
            mapped = s.titles.map { t -> WatchedAnywhere.withLocal(t, b, anywhere) }
            mappedFrom = s.titles to b
            mappedAnywhere = anywhere
        }
        return s.copy(titles = mapped)
    }

    // ---- focus memory (read on (re)composition only) ----
    @Volatile var focusedIndex = 0
    var hasFocused = false
    /** Generations whose first rows already played the staggered reveal. */
    val revealed = HashSet<Int>()

    private var sources: List<LibrarySource> = emptyList()
    private var serversTag = ""
    @Volatile private var pager: LibraryPager? = null
    private var loadJob: Job? = null
    private val genreCache = HashMap<String, List<String>>()

    init {
        if (kind.isList) initFavorites() else initLibraries()
        // a match fixed (Identify / Refresh / Unmatch): titles and merges change → reload the grid
        viewModelScope.launch {
            graph.matchFixes.changes.collect {
                if (kind.isList) { graph.favorites.refresh(); return@collect }
                BrowseCache.clear()
                if (pager != null) apply(reset = false)
            }
        }
    }

    /**
     * Favorites: the favorites book (every participating server, merged), sorted on the device.
     * Opening the screen reads the servers again; a ♡ toggled anywhere shows here at once.
     */
    private fun initFavorites() {
        graph.favorites.refresh()
        viewModelScope.launch {
            val servers = graph.serverStore.servers.first()
            _state.update { it.copy(users = users(servers), writable = writable(servers)) }
        }
        viewModelScope.launch {
            // (an offline server's favorites leave the grid until it is back)
            combine(graph.favorites.book, graph.favorites.loading, _state.map { it.sort }.distinctUntilChanged(), graph.serverHealth.unavailable) { b, loading, sort, off ->
                Triple(b, loading, sort) to off
            }.collect { (t, off) ->
                val (b, loading, sort) = t
                val titles = shown(ServerHealth.onlineTitles(FavoritesPlan.sorted(b.titles(), sort), off))
                _state.update {
                    it.copy(titles = titles, loading = loading && titles.isEmpty(), exhausted = true, offline = false)
                }
            }
        }
        // watched from a card menu / deleted: the favorites' cards come from the servers again
        viewModelScope.launch { graph.watched.changes.collect { graph.favorites.refresh() } }
        viewModelScope.launch {
            graph.mediaDeletes.changes.collect { d -> _state.update { it.copy(titles = DeleteEdit.applyAll(d, it.titles)) } }
        }
    }

    private fun initLibraries() {
        viewModelScope.launch {
            val servers = graph.serverStore.servers.first()
            // (offline servers are left out: the cache key follows, so a grid cached while one was
            // up isn't reused with its titles once it is down, nor the other way round)
            sources = graph.sources(servers)
            // + the profile (as Home's tag): a cached pager holds the sessions (tokens) it was made
            // with, so another "Who's watching?" profile must never get it
            serversTag = sources.joinToString(",") { "${it.server.kind}:${it.server.id}" } + "|" + servers.profileId
            // genre, filters and letter as this tab was left, for the same servers and profile
            val last = BrowseCache.lastAsked[kind]?.takeIf { it.first == serversTag }?.second
            _state.update { it.copy(users = users(servers), writable = writable(servers), genre = last?.genre, filters = last?.filters ?: LibraryFilters.NONE, letter = last?.letter) }
            val libs = libraries()
            _state.update { it.copy(libraries = libs) }
            if (libs.isEmpty()) { _state.update { it.copy(loading = false, exhausted = true) }; return@launch }
            apply(reset = false)
            loadGenres()
        }
        // copies deleted (Delete…): they leave the grid at once (and every later page, see [shown])
        viewModelScope.launch {
            graph.mediaDeletes.changes.collect { d -> _state.update { it.copy(titles = DeleteEdit.applyAll(d, it.titles)) } }
        }
        // a watched state written from a card menu: the cached grids' copies change in place
        viewModelScope.launch(Dispatchers.Default) {
            graph.watched.changes.collect { c ->
                BrowseCache.pagers().forEach { it.apply(c) }
                val p = pager ?: return@collect
                val list = shown(p.titles)
                _state.update { if (it.titles === list) it else it.copy(titles = list) }
            }
        }
    }

    /** ♡ on / off (every participating server that has the title); [onFailed] gets the notice. */
    fun setFavorite(title: MergedTitle, on: Boolean, onFailed: (String) -> Unit) = graph.favorites.toggle(title, on, onFailed)

    /** Card menu "Mark as watched / unwatched" (every server that has the title); [onFailed] = the server refused it. */
    fun setWatched(item: MediaItem, played: Boolean, onFailed: () -> Unit) =
        graph.watched.request(item, played, onFailed)

    /** Home's snapshot already listed the libraries; otherwise ask every server. */
    private suspend fun libraries(): List<Library> {
        val known = graph.snapshot.value?.libraries.orEmpty()
        val all = if (known.isNotEmpty() && known.map { it.server }.toSet() == sources.map { it.server }.toSet()) known
        else sources.map { s -> viewModelScope.async { withTimeoutOrNull(15_000) { s.libraries() }?.getOrNull().orEmpty() } }.awaitAll().flatten()
        return all.filter { it.kind == kind.libraryKind }
    }

    fun setFilter(key: String?) {
        if (key == _state.value.filter) return
        _state.update { it.copy(filter = key) }
        // keep the genre only if the new selection has it
        val g = _state.value.genre
        val genres = genresFor(selected())
        _state.update { it.copy(genres = genres, genre = g?.takeIf { gg -> genres.isEmpty() || genres.any { it.equals(gg, ignoreCase = true) } }) }
        apply(reset = true)
    }

    fun setSort(sort: BrowseSort) {
        if (sort == _state.value.sort) return
        BrowseCache.lastSort[kind] = sort
        _state.update { it.copy(sort = sort, generation = if (kind.isList) it.generation + 1 else it.generation) }
        if (kind.isList) { focusedIndex = 0; return }
        apply(reset = true)
    }

    fun setGenre(genre: String?) {
        if (genre == _state.value.genre) return
        _state.update { it.copy(genre = genre) }
        apply(reset = true)
    }

    /** The Filter sheet closed with [filters]. */
    fun setFilters(filters: LibraryFilters) {
        if (filters == _state.value.filters) return
        _state.update { it.copy(filters = filters) }
        apply(reset = true)
    }

    /** Jump to [letter] in the A–Z listing; null = from the start. */
    fun setLetter(letter: String?) {
        if (letter == _state.value.letter) return
        _state.update { it.copy(letter = letter) }
        apply(reset = true)
    }

    /** "Clear": genre, filters and letter; the library and the sort stay. */
    fun clearFilters() {
        _state.update { it.copy(genre = null, filters = LibraryFilters.NONE, letter = null) }
        apply(reset = true)
    }

    /** The focused grid index moved: prefetch when it nears the loaded end. */
    fun onFocus(index: Int) {
        focusedIndex = index
        hasFocused = true
        val s = _state.value
        if (!s.exhausted && index >= s.titles.size - PREFETCH_AHEAD) loadMore()
    }

    /** Pull-to-refresh (phones): drop the cached pages of this grid and load it again. */
    fun refresh() {
        if (kind.isList) { graph.favorites.refresh(); return }
        if (_state.value.libraries.isEmpty()) return
        pager?.let(BrowseCache::drop)
        apply(reset = false)
    }

    /** Back on screen after a failure: try again. */
    fun retryIfFailed() {
        if (kind.isList) return
        val s = _state.value
        if (s.titles.isEmpty() && !s.loading && s.libraries.isNotEmpty()) {
            pager?.let { p -> if (p.failedStreams.isNotEmpty()) BrowseCache.drop(p) }
            apply(reset = false)
        }
    }

    /** [titles] without what was deleted this session (a server's listing can lag behind). */
    private fun shown(titles: List<MergedTitle>): List<MergedTitle> = graph.mediaDeletes.hide(titles)

    private fun selected(): List<Library> {
        val s = _state.value
        return if (s.filter == null) s.libraries else s.libraries.filter { libraryKey(it) == s.filter }
    }

    private fun apply(reset: Boolean) {
        val s = _state.value
        val query = BrowseQuery(s.sort, s.genre, s.filters, s.letter)
        BrowseCache.lastAsked[kind] = serversTag to query
        val libs = selected()
        val key = listOf(serversTag, kind.name, s.filter ?: "*", s.sort.name, s.genre?.lowercase() ?: "*", s.filters.toString(), s.from ?: "*").joinToString("|")
        val p = BrowseCache.get(key) {
            // watched to the end here while the server doesn't know (progress sync off) counts too
            LibraryPager(sources, libs, query, all = s.libraries, hide = { graph.resume.book.value[it.key]?.finished == true })
        }
        pager = p
        loadJob?.cancel()
        loadJob = null
        if (reset) { focusedIndex = 0 }
        _state.update {
            it.copy(
                titles = shown(p.titles),
                exhausted = p.exhausted,
                loading = p.titles.isEmpty() && !p.exhausted,
                offline = false,
                generation = if (reset) it.generation + 1 else it.generation,
            )
        }
        if (p.titles.isEmpty() && !p.exhausted) loadMore(INITIAL)
        else if (!p.exhausted && focusedIndex >= p.titles.size - PREFETCH_AHEAD) loadMore()
    }

    private fun loadMore(count: Int = PAGE) {
        if (loadJob?.isActive == true) return
        val p = pager ?: return
        loadJob = viewModelScope.launch(Dispatchers.Default) {
            val t0 = SystemClock.elapsedRealtime()
            val list = p.loadMore(count)
            if (p !== pager) return@launch
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "${kind.name} page: ${list.size} titles (exhausted=${p.exhausted}) in ${SystemClock.elapsedRealtime() - t0} ms")
            _state.update {
                it.copy(
                    titles = shown(p.titles), // = list, or newer (a watched change applied meanwhile)
                    exhausted = p.exhausted,
                    loading = false,
                    offline = list.isEmpty() && p.failedStreams.isNotEmpty(),
                )
            }
            // the user may already be past the threshold (fast scrolling): keep going
            if (!p.exhausted && focusedIndex >= list.size - PREFETCH_AHEAD && list.size > 0) {
                loadJob = null
                loadMore()
            }
        }
    }

    private suspend fun loadGenres() {
        val libs = _state.value.libraries
        libs.map { lib ->
            viewModelScope.async {
                val src = sources.firstOrNull { it.server == lib.server } ?: return@async
                withTimeoutOrNull(15_000) { src.genres(lib) }?.getOrNull()?.let { genreCache[libraryKey(lib)] = it }
            }
        }.awaitAll()
        val genres = genresFor(selected())
        val g = _state.value.genre
        // (a remembered genre that is gone from the libraries)
        val gone = g != null && genres.isNotEmpty() && genres.none { it.equals(g, ignoreCase = true) }
        _state.update { it.copy(genres = genres, genre = if (gone) null else it.genre) }
        if (gone) apply(reset = true)
    }

    private fun genresFor(libs: List<Library>): List<String> = mergeGenres(libs.mapNotNull { genreCache[libraryKey(it)] })

    private fun users(s: StoredServers): List<HeaderUser> = s.users.map { (server, user) -> HeaderUser(server, user) }

    private fun writable(s: StoredServers): Set<String> = s.writable.map { Routes.serverKey(it) }.toSet()

    companion object {
        private const val TAG = "LumenBrowse"
        /** 6 rows of the 9-column grid. */
        const val INITIAL = 54
        const val PAGE = 54
        /** Start loading the next page while the focus is 4 rows from the end. */
        const val PREFETCH_AHEAD = 36

        fun libraryKey(lib: Library) = "${lib.server.kind}:${lib.server.id}:${lib.id}"
    }
}

/** The grid's count line (TV and phone): "33 films" / "12 Action films · Unwatched · 4K"; [full] = false: without the filters. */
fun countLabel(ui: BrowseUiState, full: Boolean = true): String? =
    LibraryFilters.countLabel(ui.titles.size, ui.exhausted, ui.kind.noun, ui.genre, if (full) ui.filters else LibraryFilters.NONE, ui.from.takeIf { full })

/** An empty Movies / Shows grid: what was asked for, or that there is nothing. */
fun emptyText(ui: BrowseUiState): String =
    LibraryFilters.emptyText(ui.kind.noun, ui.genre, ui.filters, ui.from) ?: "Nothing here yet"

/**
 * Process-wide pager cache (LRU, 8 queries, 10 min): re-opening a tab or switching back to
 * a sort / filter shows the already-loaded titles at once. Titles + artwork paths only.
 */
object BrowseCache {
    private const val MAX = 8
    private const val TTL_MS = 10 * 60_000L

    private class Entry(val pager: LibraryPager, val at: Long)

    private val map = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX
    }
    val lastSort = HashMap<BrowseKind, BrowseSort>()
    /** What each tab last asked for, with the servers + profile it was for. */
    val lastAsked = HashMap<BrowseKind, Pair<String, BrowseQuery>>()

    @Synchronized
    fun get(key: String, create: () -> LibraryPager): LibraryPager {
        val now = SystemClock.elapsedRealtime()
        map[key]?.takeIf { now - it.at < TTL_MS && it.pager.failedStreams.isEmpty() }?.let { return it.pager }
        return create().also { map[key] = Entry(it, now) }
    }

    /** Forget every pager (a fixed match changes titles and how copies merge). */
    @Synchronized
    fun clear() = map.clear()

    /** Every cached pager (a watched change is applied to all of them). */
    @Synchronized
    fun pagers(): List<LibraryPager> = map.values.map { it.pager }

    @Synchronized
    fun drop(pager: LibraryPager) {
        map.entries.removeAll { it.value.pager === pager }
    }
}
