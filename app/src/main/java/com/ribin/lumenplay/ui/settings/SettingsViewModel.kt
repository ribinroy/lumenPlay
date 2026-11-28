package com.ribin.lumenplay.ui.settings

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.RowSetting
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.Pref
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.core.store.StoredServers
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Reachability + library count of a configured server (Settings → Servers). */
data class ServerHealth(val checking: Boolean = true, val reachable: Boolean = false, val libraries: Int? = null)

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

    /** OpenSubtitles key / sign-in (Settings → Subtitles → Online subtitles). */
    val subtitleAccount: StateFlow<com.ribin.lumenplay.core.subtitles.OpenSubtitlesAccount> = graph.subtitleAccounts.account
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.ribin.lumenplay.core.subtitles.OpenSubtitlesAccount(""))

    /** Check with OpenSubtitles, then save. Null = saved, else what went wrong. */
    suspend fun saveSubtitleAccount(a: com.ribin.lumenplay.core.subtitles.OpenSubtitlesAccount): String? {
        if (a.apiKey.isBlank() && !graph.onlineSubtitles.hasBuiltInKey) return "Enter the API key."
        graph.onlineSubtitles.verify(a)?.let { return it }
        graph.subtitleAccounts.save(a)
        return null
    }

    val hasBuiltInSubtitleKey: Boolean get() = graph.onlineSubtitles.hasBuiltInKey

    fun removeSubtitleAccount() { viewModelScope.launch { graph.subtitleAccounts.clear() } }

    val plexConnect = PlexConnect(graph, viewModelScope)
    val jellyfinConnect = JellyfinConnect(graph, viewModelScope)

    private val _health = MutableStateFlow<Map<ServerKind, ServerHealth>>(emptyMap())
    val health: StateFlow<Map<ServerKind, ServerHealth>> = _health.asStateFlow()

    // ---- navigation memory (plain fields; survive Details/Back) ----
    /** Settings → Servers: the selected server tab (the card shown below the tabs). */
    var serversTab by androidx.compose.runtime.mutableStateOf(ServerKind.PLEX)
    var section: SettingsSection = SettingsSection.SERVERS
    val lastFocusedKey = HashMap<SettingsSection, String>()
    /** Card size preview: its row has focus / the size highlighted in its open picker. */
    val cardSizeRowFocused = androidx.compose.runtime.mutableStateOf(false)
    val cardSizeHighlight = androidx.compose.runtime.mutableStateOf<com.ribin.lumenplay.core.prefs.CardSize?>(null)
    /** Focus targets of the visible pane, by "<section>/<key>" (rows register themselves). */
    private val focusTargets = HashMap<String, androidx.compose.ui.focus.FocusRequester>()

    fun registerFocus(id: String, fr: androidx.compose.ui.focus.FocusRequester) { focusTargets[id] = fr }
    fun unregisterFocus(id: String, fr: androidx.compose.ui.focus.FocusRequester) { if (focusTargets[id] === fr) focusTargets.remove(id) }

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
        else -> com.ribin.lumenplay.core.prefs.SettingsCatalog.items(section).firstOrNull { it !is com.ribin.lumenplay.core.prefs.SettingItem.Header }?.id
    }

    private val listStates = HashMap<SettingsSection, androidx.compose.foundation.lazy.LazyListState>()

    /** Each pane's scroll position survives switching panes. */
    fun listState(section: SettingsSection) = listStates.getOrPut(section) { androidx.compose.foundation.lazy.LazyListState() }

    fun <T> set(pref: Pref<T>, value: T) = store.set(pref, value)

    // ---------------------------------------------------------------- servers

    private var healthJob: Job? = null

    /** (Re)check both servers: GET /identity (Plex) or /System/Info/Public (Jellyfin) + libraries. */
    fun checkServers() {
        healthJob?.cancel()
        healthJob = viewModelScope.launch {
            // a hidden server's card still shows its status (Settings only; no content is loaded)
            val s = graph.serverStore.readSignedIn()
            if (com.ribin.lumenplay.data.demo.DemoMode.active) {
                _health.value = buildMap {
                    if (s.plex != null) put(ServerKind.PLEX, ServerHealth(checking = false, reachable = true, libraries = com.ribin.lumenplay.data.demo.DemoMode.libraryCount(ServerKind.PLEX)))
                    if (s.jellyfin != null) put(ServerKind.JELLYFIN, ServerHealth(checking = false, reachable = true, libraries = com.ribin.lumenplay.data.demo.DemoMode.libraryCount(ServerKind.JELLYFIN)))
                }
                return@launch
            }
            // every saved server, whatever its kind: its library source answers "reachable + how many"
            _health.value = s.configs.associate { it.kind to ServerHealth(checking = true) }
            val checks = graph.sources(s).map { src ->
                async {
                    val libs = withTimeoutOrNull(8_000) { src.libraries().getOrNull() }
                    src.server.kind to ServerHealth(checking = false, reachable = libs != null, libraries = libs?.size)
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
    suspend fun connectEmby(address: String, user: String, password: String): String? {
        val url = com.ribin.lumenplay.ui.settings.connect.JellyfinConnect.normalize(address)
            ?: return "Enter the server address, e.g. 192.168.0.20:8096."
        if (user.isBlank()) return "Enter your Emby user name."
        val auth = com.ribin.lumenplay.core.emby.EmbyAuth(graph.identity())
        val server = auth.publicInfo(url).getOrElse { return "No Emby server answered at $url." }
        val session = auth.signIn(url, user.trim(), password).getOrElse { return it.message ?: "Emby sign-in failed." }
        graph.serverStore.save(
            com.ribin.lumenplay.core.store.EmbyConfig(
                baseUrl = url, token = session.token, userId = session.userId, userName = session.userName,
                serverId = session.serverId ?: server.id, serverName = server.name, avatarTag = session.avatarTag,
            ),
        )
        graph.homeCache.clear()
        checkServers()
        return null
    }

    fun signOut(kind: ServerKind) {
        viewModelScope.launch {
            when (kind) {
                ServerKind.PLEX -> { plexConnect.cancel(); graph.serverStore.clearPlex() }
                ServerKind.JELLYFIN -> { jellyfinConnect.cancel(); graph.serverStore.clearJellyfin() }
                ServerKind.EMBY -> graph.serverStore.clear(ServerKind.EMBY)
            }
            graph.homeCache.clear()
            _health.value = _health.value - kind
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
            com.ribin.lumenplay.data.TitleIndex.clear()
            withTimeoutOrNull(2_000) { servers.first { it?.isVisible(kind) == visible } }
            _genres.value = null
            // the Home-rows editor lists only the visible servers' libraries
            _libraries.value = _libraries.value.filter { it.server.kind != kind || visible }
            working = HomeRowsConfig(working).resolve(_libraries.value)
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

    init {
        viewModelScope.launch {
            val cfg = graph.homeRowsStore.read()
            _rowsConfig.value = cfg
            working = cfg.resolve(_libraries.value)
            publishRows()
            if (_libraries.value.isEmpty()) loadLibraries()
        }
    }

    private suspend fun loadLibraries() {
        val s = graph.serverStore.read()
        if (s.isEmpty) return
        val libs = withContext(Dispatchers.IO) {
            graph.sources(s).map { src -> async { withTimeoutOrNull(8_000) { src.libraries().getOrNull() }.orEmpty() } }
                .flatMap { it.await() }
        }
        if (libs.isEmpty()) return
        _libraries.value = libs
        working = HomeRowsConfig(working).resolve(libs)
        publishRows()
    }

    private fun publishRows() {
        val libs = _libraries.value
        val servers = servers.value?.visibleOnly() ?: StoredServers()
        val kinds = servers.configs.map { it.kind }
        val both = when {
            kinds.size > 2 -> "All servers"
            kinds.size == 2 -> "Both servers"
            else -> kinds.firstOrNull()?.label() ?: "Your servers"
        }
        _homeRows.value = working.map { r ->
            when (r.key) {
                HomeRowKeys.CONTINUE_WATCHING -> HomeRowItem(r.key, "Continue Watching", both, kinds, r.enabled, true)
                HomeRowKeys.UP_NEXT -> HomeRowItem(r.key, "Up Next", "Next episodes", kinds, r.enabled, true)
                HomeRowKeys.RECENTLY_ADDED -> HomeRowItem(r.key, "Recently Added", both, kinds, r.enabled, false)
                HomeRowKeys.MOVIES -> HomeRowItem(r.key, "Movies", if (kinds.size > 1) "Merged" else "All movie libraries", kinds, r.enabled, false)
                HomeRowKeys.SHOWS -> HomeRowItem(r.key, "Shows", if (kinds.size > 1) "Merged" else "All show libraries", kinds, r.enabled, false)
                HomeRowKeys.COLLECTIONS -> HomeRowItem(r.key, "Collections", if (kinds.size > 1) "Collections · box sets" else "Collections", kinds, r.enabled, false)
                HomeRowKeys.WATCHLIST -> HomeRowItem(r.key, "Watchlist", "Plex Watchlist", listOf(ServerKind.PLEX), r.enabled, false)
                HomeRowKeys.FAVOURITES -> {
                    val favKinds = kinds.filter { it.jellyfinApi }.ifEmpty { listOf(ServerKind.JELLYFIN) }
                    HomeRowItem(r.key, "Favourites", favKinds.joinToString(" + ") { it.label() } + " favourites", favKinds, r.enabled, false)
                }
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
        val j = i + delta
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
            val libs = _libraries.value.filter { it.kind == com.ribin.lumenplay.core.model.LibraryKind.MOVIES || it.kind == com.ribin.lumenplay.core.model.LibraryKind.SHOWS }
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
            working = HomeRowsConfig().resolve(_libraries.value)
            publishRows()
        }
    }

    // Debounced so a burst of edits reloads Home once, not per toggle.
    private fun scheduleCommit() {
        commitJob?.cancel()
        commitJob = viewModelScope.launch { delay(700); commitNow() }
    }

    private suspend fun commitNow() {
        val rows = working
        withContext(NonCancellable) { graph.homeRowsStore.save(rows) }
    }

    override fun onCleared() {
        if (commitJob?.isActive == true) {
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
