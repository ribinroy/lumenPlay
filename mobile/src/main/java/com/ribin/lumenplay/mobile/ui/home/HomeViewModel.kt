package com.ribin.lumenplay.mobile.ui.home

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.resume.HomeView
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.mobile.MobileApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUi(
    val snapshot: HomeSnapshot? = null,
    /** Rows still loading (empty placeholders in [snapshot]: drawn as skeleton rows). */
    val pending: Set<String> = emptySet(),
    val loading: Boolean = true,
    /** Every server failed on the last load. */
    val offline: Boolean = false,
    val sessions: List<ServerSession> = emptyList(),
)

/**
 * Home: :core's [com.ribin.lumenplay.core.library.HomeRepository] loads the configured rows
 * from every server one row at a time (the same progressive load as the TV), then core
 * [HomeView] overlays this app's local resume memory. Reloads when servers / row settings
 * change, on pull-to-refresh, and when Home comes back after [STALE_MS].
 */
class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as MobileApp).graph
    private val _ui = MutableStateFlow(HomeUi())
    val ui: StateFlow<HomeUi> = _ui.asStateFlow()

    private data class Raw(val snap: HomeSnapshot? = null, val pending: Set<String> = emptySet())
    private val raw = MutableStateFlow(Raw())
    private var servers: StoredServers? = null
    private var config = HomeRowsConfig()
    private var job: Job? = null
    private var loadedAt = 0L

    init {
        viewModelScope.launch {
            combine(graph.serverStore.servers, graph.homeRowsStore.config) { s, c -> s to c }.collect { (s, c) ->
                val changed = servers?.sessions != s.sessions
                servers = s
                config = c
                _ui.update { it.copy(sessions = s.sessions) }
                if (changed) raw.value = Raw()
                load()
            }
        }
        viewModelScope.launch {
            combine(raw, graph.resume.book, graph.settings.state) { r, book, settings ->
                r.snap?.let { HomeView.compose(it, book, config, settings.home.watchedAnywhere, emptyMap(), servers?.sessions?.map { s -> s.server }) } to r.pending
            }.collect { (snap, pending) ->
                graph.snapshot.value = snap
                _ui.update { it.copy(snapshot = snap, pending = pending) }
            }
        }
    }

    fun refresh() = load()

    fun refreshIfStale() {
        if (job?.isActive == true) return
        if (SystemClock.elapsedRealtime() - loadedAt >= STALE_MS) load()
    }

    private fun load() {
        val s = servers ?: return
        if (s.isEmpty) { raw.value = Raw(); _ui.update { it.copy(loading = false) }; return }
        job?.cancel()
        job = viewModelScope.launch {
            _ui.update { it.copy(loading = true) }
            val sources = graph.sources(s)
            val previous = raw.value.let { r -> r.snap?.let { sn -> sn.copy(rows = sn.rows.filter { it.key !in r.pending }) } }?.takeIf { !it.isEmpty }
            graph.homeRepository.loadProgressively(sources, config, previous)
                .flowOn(Dispatchers.Default)
                .collect { p ->
                    if (!p.done) { raw.value = Raw(p.snapshot, p.pending); return@collect }
                    loadedAt = SystemClock.elapsedRealtime()
                    val allFailed = p.allFailed || (sources.isNotEmpty() && p.snapshot.failedServers.size >= sources.size)
                    if (!(allFailed && raw.value.snap?.isEmpty == false)) raw.value = Raw(p.snapshot)
                    _ui.update { it.copy(loading = false, offline = allFailed) }
                }
        }
    }

    private companion object {
        const val STALE_MS = 3 * 60_000L
    }
}
