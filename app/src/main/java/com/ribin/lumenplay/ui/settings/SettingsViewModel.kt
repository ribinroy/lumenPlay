package com.ribin.lumenplay.ui.settings

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.Application
import androidx.compose.ui.focus.FocusRequester
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil3.imageLoader
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.ContinueRow
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.RowSetting
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.CardSize
import com.ribin.lumenplay.core.prefs.Pref
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.core.weather.Place
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.settings.connect.EmbyConnect
import com.ribin.lumenplay.ui.settings.connect.JellyfinConnect
import com.ribin.lumenplay.ui.settings.connect.PlexConnect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reachability + library count of a configured server (Settings → Servers); [signedOut] = it
 * refuses our sign-in (core ServerAuthState): "Signed out — sign in again".
 */
data class ServerHealth(val checking: Boolean = true, val reachable: Boolean = false, val libraries: Int? = null, val signedOut: Boolean = false)

/** One row of the Home-screen editor. */
data class HomeRowItem(
    val key: String,
    val title: String,
    /** "Both servers" / "Plex library" / "Genre"… */
    val source: String,
    /** Which server mark(s) to show before [source]: empty = none. */
    val marks: List<ServerKind>,
    val enabled: Boolean,
    /** Mini-preview tile shape. */
    val landscape: Boolean,
    /** False = Home shows it inside another row (Up Next in Continue Watching): not in the preview. */
    val ownRow: Boolean = true,
)

/**
 * Settings state: preferences (optimistic, from the one SettingsStore), servers + health,
 * the two sign-in flows, and the Home-row editor working copy. Section switching never
 * loads anything — every section renders from state already in memory.
 */
class SettingsViewModel(app: Application) : AndroidViewModel(app) {
    val graph = (app as LumenPlayApp).graph
    private val store = graph.settingsStore

    val settings: StateFlow<AppSettings> = store.state

    /** Every signed-in server, hidden ones included (the server cards). */
    val servers: StateFlow<StoredServers?> = graph.serverStore.signedInServers
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Settings → Display → Weather location: the saved place (null = Automatic, from the network). */
    val weatherPlace: StateFlow<Place?> get() = graph.weather.savedPlace

    /** Places named like [query] (empty when none are found or the search fails). */
    suspend fun searchWeatherPlaces(query: String): List<Place> = graph.weather.search(query)

    /** Use [place] for the screensaver's weather (null = Automatic). Outlives the sheet that picked it. */
    fun setWeatherPlace(place: Place?) { viewModelScope.launch { graph.weather.setSavedPlace(place) } }

    val plexConnect = PlexConnect(graph, viewModelScope)
    val jellyfinConnect = JellyfinConnect(graph, viewModelScope)

    private val _health = MutableStateFlow<Map<ServerKind, ServerHealth>>(emptyMap())
    val health: StateFlow<Map<ServerKind, ServerHealth>> = _health.asStateFlow()

    // ---- navigation memory (plain fields; survive Details/Back) ----
    /** Settings → Servers: the selected server tab (the card shown below the tabs). */
    var serversTab by mutableStateOf(ServerKind.PLEX)
    var section: SettingsSection = SettingsSection.SERVERS
    /**
     * Home's signed-out banner asked to sign in to this server: Servers shows its tab and starts
     * its sign-in flow (Plex code, Jellyfin Quick Connect, Emby's sheet), then clears this.
     */
    var signInNow by mutableStateOf<ServerKind?>(null)
    /** … and focus starts in that server's card, not the section list (read once by SettingsScreen). */
    var focusCardOnOpen = false
    val lastFocusedKey = HashMap<SettingsSection, String>()
    /** Card size preview: its row has focus / the size highlighted in its open picker. */
    val cardSizeRowFocused = mutableStateOf(false)
    val cardSizeHighlight = mutableStateOf<CardSize?>(null)
    /** Focus targets of the visible pane, by "<section>/<key>" (rows register themselves). */
    private val focusTargets = HashMap<String, FocusRequester>()

    fun registerFocus(id: String, fr: FocusRequester) { focusTargets[id] = fr }
    fun unregisterFocus(id: String, fr: FocusRequester) { if (focusTargets[id] === fr) focusTargets.remove(id) }

    /** Focus [section]'s row [key], if it is on screen; true when the request went through. */
    fun requestFocus(section: SettingsSection, key: String): Boolean =
        focusTargets["${section.id}/$key"]?.let { runCatching { it.requestFocus() }.isSuccess } == true

    /** Focus [section]'s pane at the row last focused there (else its first row). */
    fun focusContent(section: SettingsSection): Boolean {
        fun tryKey(k: String?) = k != null && focusTargets["${section.id}/$k"]?.let { runCatching { it.requestFocus() }.isSuccess } == true
        return tryKey(lastFocusedKey[section]) || tryKey(defaultFocusKey(section)) ||
            focusTargets.entries.firstOrNull { it.key.startsWith("${section.id}/") }?.let { runCatching { it.value.requestFocus() }.isSuccess } == true
    }

    private fun defaultFocusKey(section: SettingsSection): String? = when (section) {
        SettingsSection.SERVERS -> tabKey(serversTab)
        SettingsSection.HOME -> _homeRows.value.firstOrNull()?.key
        SettingsSection.ABOUT -> "version"
        else -> SettingsCatalog.items(section).firstOrNull { it !is SettingItem.Header }?.id
    }

    private val listStates = HashMap<SettingsSection, LazyListState>()

    /** Each pane's scroll position survives switching panes. */
    fun listState(section: SettingsSection) = listStates.getOrPut(section) { LazyListState() }

    fun <T> set(pref: Pref<T>, value: T) = store.set(pref, value)

    // ---------------------------------------------------------------- servers

    private var healthJob: Job? = null

    init {
        // Home's "Sign in" on the signed-out banner: open on Servers, that server's tab, sign-in started
        viewModelScope.launch {
            graph.signInRequest.collect { k ->
                if (k == null) return@collect
                section = SettingsSection.SERVERS
                serversTab = k
                signInNow = k
                focusCardOnOpen = true
                lastFocusedKey[SettingsSection.SERVERS] = if (k == ServerKind.PLEX) "card.plex" else "card.jellyfin" // (ServersSection KEY_PLEX / KEY_JF)
                graph.signInRequest.value = null
            }
        }
        // a server signed out / back while Settings is open: its card says so at once
        viewModelScope.launch {
            graph.serverHealth.signedOut.collect { out ->
                val keys = servers.value?.sessions?.associate { it.server.kind to it.server.key }.orEmpty()
                _health.update { m -> m.mapValues { (k, h) -> h.copy(signedOut = keys[k]?.let { it in out } == true) } }
            }
        }
    }

    /** (Re)check both servers: GET /identity (Plex) or /System/Info/Public (Jellyfin) + libraries. */
    fun checkServers() {
        healthJob?.cancel()
        healthJob = viewModelScope.launch {
            // a hidden server's card still shows its status (Settings only; no content is loaded)
            val s = graph.serverStore.readSignedIn()
            if (DemoMode.active) {
                _health.value = buildMap {
                    fun out(k: ServerKind) = s.sessions.any { it.server.kind == k && graph.serverHealth.auth.isSignedOut(it.server) }
                    if (s.plex != null) put(ServerKind.PLEX, ServerHealth(checking = false, reachable = true, libraries = DemoMode.libraryCount(ServerKind.PLEX), signedOut = out(ServerKind.PLEX)))
                    if (s.jellyfin != null) put(ServerKind.JELLYFIN, ServerHealth(checking = false, reachable = true, libraries = DemoMode.libraryCount(ServerKind.JELLYFIN), signedOut = out(ServerKind.JELLYFIN)))
                }
                return@launch
            }
            // every saved server, whatever its kind: its library source answers "reachable + how many"
            _health.value = s.configs.associate { it.kind to ServerHealth(checking = true) }
            // (offline ones too: this is where the user checks them; an answer brings one back)
            val checks = graph.allSources(s).map { src ->
                async {
                    val r = withTimeoutOrNull(com.ribin.lumenplay.core.library.ServerHealth.CHECK_TIMEOUT_MS) { src.libraries() }
                    val libs = r?.getOrNull()
                    // an answer brings an offline server back, a network failure counts against it (as the probe)
                    if (libs != null) graph.serverHealth.reachable(src.server) else graph.serverHealth.failed(src.server, r?.exceptionOrNull())
                    // (a 401 here signs it out at once: core ServerAuthWatch heard the answer)
                    src.server.kind to ServerHealth(checking = false, reachable = libs != null, libraries = libs?.size, signedOut = graph.serverHealth.auth.isSignedOut(src.server))
                }
            }
            _health.value = checks.map { it.await() }.toMap()
        }
    }

    /**
     * Emby sign-in (no link code / Quick Connect on Emby): validate the address
     * (GET /System/Info/Public, must be Emby), sign in with the user name + password (used
     * once, never stored), save the token. Null = connected, else what went wrong.
     */
    suspend fun connectEmby(address: String, user: String, password: String): String? =
        EmbyConnect.connect(graph, address, user, password)
            .also { if (it == null) checkServers() }

    /**
     * Settings → Servers → Jellyfin → "Sign in a device": approve the Quick Connect [code] another
     * device shows, as the signed-in Jellyfin user. Debug demo: any code is approved, no network.
     */
    suspend fun approveQuickConnect(code: String): QuickConnectApproval.Result {
        if (DemoMode.active) {
            delay(700)
            val empty = QuickConnectApproval.normalize(code).isEmpty()
            return QuickConnectApproval.Result(if (empty) QuickConnectApproval.Outcome.EMPTY else QuickConnectApproval.Outcome.APPROVED)
        }
        val session = servers.value?.jellyfin?.toSession() as? JellyfinSession
            ?: return QuickConnectApproval.Result(QuickConnectApproval.Outcome.SIGNED_OUT)
        return JellyfinAuth(graph.identity()).approveQuickConnect(session, code)
    }

    fun signOut(kind: ServerKind) {
        viewModelScope.launch {
            when (kind) {
                ServerKind.PLEX -> { plexConnect.cancel(); graph.serverStore.clearPlex(); graph.plexClient().clearCache() }
                ServerKind.JELLYFIN -> { jellyfinConnect.cancel(); graph.serverStore.clearJellyfin() }
                ServerKind.EMBY -> graph.serverStore.clear(ServerKind.EMBY)
            }
            graph.homeCache.clear()
            _health.value = _health.value - kind
        }
    }

    /**
     * "Use favorites": with it off, this server's favorites (Plex: the plex.tv Watchlist) are
     * neither read nor written. The favorites book re-reads by itself; Home reloads its rows.
     */
    fun setServerFavorites(kind: ServerKind, on: Boolean) {
        viewModelScope.launch {
            graph.serverStore.setFavorites(kind, on)
            graph.homeCache.clear()
            withTimeoutOrNull(2_000) { servers.first { it?.usesFavorites(kind) == on } }
            publishRows()
        }
    }

    /**
     * "Show in LumenPlay": a hidden server stays signed in but disappears from every screen
     * (the filter is [StoredServers.visibleOnly]); Home reloads on the change by itself.
     */
    fun setServerVisible(kind: ServerKind, visible: Boolean) {
        viewModelScope.launch {
            if (!graph.serverStore.setVisible(kind, visible)) return@launch
            graph.homeCache.clear()
            TitleIndex.clear()
            withTimeoutOrNull(2_000) { servers.first { it?.isVisible(kind) == visible } }
            _genres.value = null
            // the Home-rows editor lists only the visible servers' libraries
            _libraries.value = _libraries.value.filter { it.server.kind != kind || visible }
            working = HomeRowsConfig(working).resolve(_libraries.value, requestsOn)
            publishRows()
            if (visible) loadLibraries()
        }
    }

    // ---------------------------------------------------------------- home rows

    private val _libraries = MutableStateFlow<List<Library>>(graph.snapshot.value?.libraries.orEmpty())
    private val _rowsConfig = MutableStateFlow<HomeRowsConfig?>(null)
    private val _homeRows = MutableStateFlow<List<HomeRowItem>>(emptyList())
    val homeRows: StateFlow<List<HomeRowItem>> = _homeRows.asStateFlow()

    /** Working order (keys) + enabled flags; committed to HomeRowsStore debounced. */
    private var working: List<RowSetting> = emptyList()
    private var commitJob: Job? = null
    /** Row edits not saved yet (scheduleCommit → commitNow). */
    @Volatile private var dirty = false

    init {
        viewModelScope.launch {
            val cfg = graph.homeRowsStore.read()
            _rowsConfig.value = cfg
            graph.requests.awaitLoaded()
            working = cfg.resolve(_libraries.value, requestsOn)
            publishRows()
            if (_libraries.value.isEmpty()) loadLibraries()
        }
    }

    /** A request server is connected: its rows can be added (without one the editor hides them). */
    private val requestsOn: Boolean get() = graph.requests.connected

    init {
        viewModelScope.launch {
            graph.requests.awaitLoaded()
            graph.requests.connection.map { it != null }.distinctUntilChanged().drop(1).collect {
                graph.homeCache.clear()
                working = HomeRowsConfig(working).resolve(_libraries.value, requestsOn)
                publishRows()
            }
        }
    }

    fun disconnectRequests() { viewModelScope.launch { graph.requests.disconnect() } }

    private suspend fun loadLibraries() {
        val s = graph.serverStore.read()
        if (s.isEmpty) return
        val libs = withContext(Dispatchers.IO) {
            graph.sources(s).map { src -> async { withTimeoutOrNull(8_000) { src.libraries().getOrNull() }.orEmpty() } }
                .flatMap { it.await() }
        }
        if (libs.isEmpty()) return
        _libraries.value = libs
        working = HomeRowsConfig(working).resolve(libs, requestsOn)
        publishRows()
    }

    /** "On now" is a choice only while a server offers Live TV. */
    private fun offered(key: String) = (key != HomeRowKeys.ON_NOW || graph.liveTv.active.value) && (requestsOn || !HomeRowKeys.isRequests(key))

    init { viewModelScope.launch { graph.liveTv.active.collect { publishRows() } } }
    init { viewModelScope.launch { store.state.map { it.home.nextInContinue }.distinctUntilChanged().drop(1).collect { publishRows() } } }

    private fun publishRows() {
        val libs = _libraries.value
        val servers = servers.value?.visibleOnly() ?: StoredServers()
        val kinds = servers.configs.map { it.kind }
        val both = when {
            kinds.size > 2 -> "All servers"
            kinds.size == 2 -> "Both servers"
            else -> kinds.firstOrNull()?.label() ?: "Your servers"
        }
        val oneRow = ContinueRow.applies(store.state.value.home.nextInContinue, working.filter { it.enabled }.map { it.key })
        _homeRows.value = working.filter { offered(it.key) }.map { r ->
            when (r.key) {
                HomeRowKeys.CONTINUE_WATCHING -> HomeRowItem(r.key, "Continue Watching", both, kinds, r.enabled, true)
                HomeRowKeys.UP_NEXT -> HomeRowItem(r.key, "Up Next", if (oneRow) ContinueRow.SHOWN_IN else "Next episodes", kinds, r.enabled, true, ownRow = !oneRow)
                HomeRowKeys.RECENTLY_ADDED -> HomeRowItem(r.key, "Recently Added", both, kinds, r.enabled, false)
                HomeRowKeys.MOVIES -> HomeRowItem(r.key, "Movies", if (kinds.size > 1) "Merged" else "All movie libraries", kinds, r.enabled, false)
                HomeRowKeys.SHOWS -> HomeRowItem(r.key, "Shows", if (kinds.size > 1) "Merged" else "All show libraries", kinds, r.enabled, false)
                HomeRowKeys.COLLECTIONS -> HomeRowItem(r.key, "Collections", if (kinds.size > 1) "Collections · box sets" else "Collections", kinds, r.enabled, false)
                HomeRowKeys.WATCHLIST -> HomeRowItem(r.key, "Watchlist", "Plex Watchlist", listOf(ServerKind.PLEX), r.enabled, false)
                HomeRowKeys.ON_NOW -> kinds.filter { it.jellyfinApi }.let { live -> HomeRowItem(r.key, "On now", "Live TV", live, r.enabled, false) }
                HomeRowKeys.FAVOURITES -> {
                    // the servers whose "Use favorites" is on (Plex: its Watchlist)
                    val favKinds = kinds.filter { servers.usesFavorites(it) }.ifEmpty { kinds }
                    HomeRowItem(r.key, "Favorites", favKinds.joinToString(" + ") { it.label() } + " favorites", favKinds, r.enabled, false)
                }
                HomeRowKeys.REQUESTS_TRENDING -> HomeRowItem(r.key, "Trending", "From ${graph.requests.name}", emptyList(), r.enabled, false)
                HomeRowKeys.REQUESTS_MINE -> HomeRowItem(r.key, "My requests", graph.requests.name.orEmpty(), emptyList(), r.enabled, false)
                else -> if (HomeRowKeys.isGenre(r.key)) {
                    HomeRowItem(r.key, HomeRowKeys.genreName(r.key).orEmpty(), "Genre", emptyList(), r.enabled, false)
                } else {
                    val lib = libs.firstOrNull { HomeRowKeys.library(it) == r.key }
                    if (lib != null) HomeRowItem(r.key, lib.title, "${lib.server.kind.label()} library", listOf(lib.server.kind), r.enabled, false)
                    else HomeRowItem(r.key, r.key.substringAfterLast(':'), "Library", emptyList(), r.enabled, false)
                }
            }
        }
    }

    fun toggleRow(key: String) {
        working = working.map { if (it.key == key) it.copy(enabled = !it.enabled) else it }
        publishRows(); scheduleCommit()
    }

    /** Live reorder (move mode): swap [key] with its neighbour; committed when placed. */
    fun moveRow(key: String, delta: Int): Boolean {
        val i = working.indexOfFirst { it.key == key }
        var j = i + delta
        while (j in working.indices && !offered(working[j].key)) j += delta // (a row the list doesn't show)
        if (i < 0 || j !in working.indices) return false
        val l = working.toMutableList()
        l[i] = l[j].also { l[j] = l[i] }
        working = l
        publishRows()
        return true
    }

    /** Move mode ended: OK keeps the order ([commit] = true), Back restores [original]. */
    fun endMove(original: List<String>?, commit: Boolean) {
        if (!commit && original != null) {
            val byKey = working.associateBy { it.key }
            working = original.mapNotNull { byKey[it] }
            publishRows()
        } else scheduleCommit()
    }

    fun rowOrder(): List<String> = working.map { it.key }

    private val _genres = MutableStateFlow<List<String>?>(null)
    /** Genres across every movie + show library (null = not loaded yet). */
    val genres: StateFlow<List<String>?> = _genres.asStateFlow()
    private var genresJob: Job? = null

    /** Load the genre list for "Add row" (GETs only; once per Settings visit). */
    fun loadGenres() {
        if (_genres.value != null || genresJob?.isActive == true) return
        genresJob = viewModelScope.launch {
            val s = graph.serverStore.read()
            if (s.isEmpty) { _genres.value = emptyList(); return@launch }
            if (_libraries.value.isEmpty()) loadLibraries()
            val libs = _libraries.value.filter { it.kind == LibraryKind.MOVIES || it.kind == LibraryKind.SHOWS }
            val sources = graph.sources(s)
            val names = libs.map { lib ->
                async { withTimeoutOrNull(8_000) { sources.firstOrNull { it.server == lib.server }?.genres(lib)?.getOrNull() }.orEmpty() }
            }.flatMap { it.await() }
            _genres.value = names.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
        }
    }

    /** "Add row": turn [key] on (adding it if it's a new genre row) and place it after the last enabled row. */
    fun addRow(key: String) {
        val row = working.firstOrNull { it.key == key } ?: if (HomeRowKeys.isGenre(key)) RowSetting(key, true) else return
        val rest = working.filter { it.key != key }
        val at = rest.indexOfLast { it.enabled } + 1
        working = rest.toMutableList().apply { add(at, row.copy(enabled = true)) }
        publishRows(); scheduleCommit()
    }

    fun resetRows() {
        viewModelScope.launch {
            graph.homeRowsStore.reset()
            working = HomeRowsConfig().resolve(_libraries.value, requestsOn)
            publishRows()
        }
    }

    // Debounced so a burst of edits reloads Home once, not per toggle.
    private fun scheduleCommit() {
        dirty = true
        commitJob?.cancel()
        commitJob = viewModelScope.launch { delay(700); commitNow() }
    }

    private suspend fun commitNow() {
        val rows = working
        dirty = false
        withContext(NonCancellable) { graph.homeRowsStore.save(rows) }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here (lifecycle 2.8 closes it before onCleared), so
        // commitJob is never "active" any more: the pending-edit flag says whether to save
        if (dirty) {
            dirty = false
            commitJob?.cancel()
            val rows = working
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { graph.homeRowsStore.save(rows) }
        }
        super.onCleared()
    }

    // ---------------------------------------------------------------- advanced

    fun clearImageCache() {
        val ctx = getApplication<Application>()
        ctx.imageLoader.memoryCache?.clear()
        viewModelScope.launch(Dispatchers.IO) { runCatching { ctx.imageLoader.diskCache?.clear() } }
    }

    /** Drop the on-disk Home snapshot (Home refreshes from the servers on its own schedule). */
    fun clearHomeCache() = graph.homeCache.clear()

    fun resetSettings() = store.resetAll()
}
