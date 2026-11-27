package com.ribin.lumenplay.ui.home

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.ui.components.HeaderUser
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val snapshot: HomeSnapshot? = null,
    val users: List<HeaderUser> = emptyList(),
    val loading: Boolean = true,
    /** The last network load failed for every server (showing cached rows, if any). */
    val offline: Boolean = false,
    /** Which servers can take writes (Plex is read-only), by server key. */
    val writable: Set<String> = emptySet(),
)

/**
 * Home data: last cached rows immediately, then a concurrent load from every configured
 * server. Reloads when servers or the row configuration change; [refreshIfStale] is called
 * by the screen while it is RESUMED only. All I/O off the main thread.
 *
 * Also owns Home's focus memory (row + per-row focused card), so Back from Details restores
 * the exact card.
 */
class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    // ---- focus memory (plain fields: read on (re)composition only) ----
    var focusedRowKey: String? = null
    val focusedItemByRow = HashMap<String, String>()
    var hasFocused = false
    /** Rows that already played their first-appearance stagger. */
    val revealedRows = HashSet<String>()

    /** Home as the servers (or the cache) gave it; [state] shows it with local resume memory applied. */
    private val raw = MutableStateFlow<HomeSnapshot?>(null)

    private var servers: StoredServers? = null
    private var config: HomeRowsConfig = HomeRowsConfig()
    private var loadJob: Job? = null
    private var lastLoadAt = 0L

    init {
        viewModelScope.launch {
            var first = true
            combine(graph.serverStore.servers, graph.homeRowsStore.config) { s, c -> s to c }.collect { (s, c) ->
                val serversChanged = servers?.let { tag(it) } != tag(s)
                servers = s
                config = c
                _state.update { it.copy(users = users(s), writable = writable(s)) }
                if (first || serversChanged) {
                    val cached = graph.homeCache.read(tag(s))
                    // another profile's rows never stay on screen: replace them (even with nothing)
                    if (!first) raw.value = cached
                    else if (cached != null && raw.value == null) raw.value = cached
                    first = false
                }
                load()
            }
        }
        // server rows + local resume memory (progress, Continue Watching) → what Home shows
        viewModelScope.launch {
            combine(raw, graph.resume.book) { r, b -> r?.let { b.overlay(it, continueWatchingAt(it)) } }.collect { snap ->
                graph.snapshot.value = snap
                _state.update { it.copy(snapshot = snap) }
            }
        }
        // Settings → Home (Up Next look-back / rewatching) changes what the servers return
        viewModelScope.launch {
            graph.settingsStore.state.map { it.home.nextUpMaxDays to it.home.nextUpRewatching }
                .distinctUntilChanged().drop(1).collect { load() }
        }
    }

    /** Called while Home is RESUMED: reload when older than [maxAgeMs]. */
    fun refreshIfStale(maxAgeMs: Long) {
        if (loadJob?.isActive == true) return
        if (SystemClock.elapsedRealtime() - lastLoadAt < maxAgeMs) return
        load()
    }

    private fun load() {
        val s = servers ?: return
        if (s.isEmpty) { raw.value = null; _state.update { it.copy(loading = false) }; return }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val t0 = SystemClock.elapsedRealtime()
            val sources = graph.sources(s)
            val snap = graph.homeRepository.load(sources, config)
            lastLoadAt = SystemClock.elapsedRealtime()
            val allFailed = sources.isNotEmpty() && snap.failedServers.size >= sources.size
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "home loaded in ${lastLoadAt - t0} ms: " +
                snap.rows.joinToString { "${it.key}=${it.items.size}" } + " failed=${snap.failedServers.map { it.kind }}")
            val keepOld = allFailed && raw.value?.isEmpty == false
            if (!keepOld) {
                raw.value = snap
                if (!allFailed) graph.homeCache.write(tag(s), snap)
            }
            _state.update { it.copy(loading = false, offline = allFailed) }
        }
    }

    /** Where Continue Watching goes among [snap]'s rows (configured order), or null if it is off. */
    private fun continueWatchingAt(snap: HomeSnapshot): Int? {
        val keys = config.enabledKeys(snap.libraries)
        val at = keys.indexOf(HomeRowKeys.CONTINUE_WATCHING).takeIf { it >= 0 } ?: return null
        return snap.rows.count { r -> keys.indexOf(r.key).let { it in 0 until at } }
    }

    private fun tag(s: StoredServers) = s.sessions.joinToString(",") { "${it.server.kind}:${it.server.id}" } + "|" + s.profileId

    private fun users(s: StoredServers): List<HeaderUser> = buildList {
        s.plex?.let { add(HeaderUser(it.toSession().server, it.user ?: SignedInUser(it.serverName.ifBlank { "Plex" }))) }
        s.jellyfin?.let { add(HeaderUser(it.toSession().server, it.user)) }
    }

    private fun writable(s: StoredServers): Set<String> = buildSet {
        s.plex?.takeIf { it.capabilities.canWrite }?.let { add(key(it.toSession().server)) }
        s.jellyfin?.takeIf { it.capabilities.canWrite }?.let { add(key(it.toSession().server)) }
    }

    companion object {
        private const val TAG = "LumenHome"
        fun key(server: Server) = "${server.kind}:${server.id}"
    }
}
