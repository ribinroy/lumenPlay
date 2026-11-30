package com.ribin.lumenplay.mobile.ui.details

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.mobile.MobileApp
import com.ribin.lumenplay.mobile.MobileGraph
import com.ribin.lumenplay.mobile.ui.Routes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DetailsUi(
    val item: MediaItem? = null,
    /** The same title on the other servers (Home's merge), the opened one first. */
    val versions: List<MediaItem> = emptyList(),
    val seasons: List<MediaItem> = emptyList(),
    val season: MediaItem? = null,
    val episodes: List<MediaItem> = emptyList(),
    val loadingEpisodes: Boolean = false,
    val loading: Boolean = true,
    val error: String? = null,
    val sessions: List<ServerSession> = emptyList(),
) {
    /** What Play starts: the title itself; for a show its episode in progress, else the next unwatched. */
    val playTarget: MediaItem?
        get() {
            val it = item ?: return null
            if (it.type != MediaType.SERIES) return it
            return episodes.firstOrNull { e -> e.resumePositionMs > 0L && !e.played }
                ?: episodes.firstOrNull { e -> !e.played }
                ?: episodes.firstOrNull()
        }
}

/**
 * Details for one title on its own server (core LibrarySource.details / children), with local
 * resume memory applied. Shows: seasons + the chosen season's episodes; an episode: its season.
 */
class DetailsViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as MobileApp).graph
    private val serverKey: String = handle[Routes.ARG_SERVER] ?: ""
    private val id: String = handle[Routes.ARG_ID] ?: ""

    private val _ui = MutableStateFlow(DetailsUi())
    val ui: StateFlow<DetailsUi> = _ui.asStateFlow()
    private var source: LibrarySource? = null

    init { load() }

    fun load() {
        viewModelScope.launch {
            _ui.update { it.copy(loading = true, error = null) }
            val servers = graph.serverStore.read()
            val session = servers.sessions.firstOrNull { MobileGraph.serverKey(it.server) == serverKey }
                ?: return@launch _ui.update { it.copy(loading = false, error = "This server isn't set up any more.") }
            val src = graph.source(session.server) ?: return@launch _ui.update { it.copy(loading = false, error = "This server isn't set up any more.") }
            source = src
            val book = graph.resume.book.value
            val item = src.details(id).getOrNull()?.let(book::apply)
                ?: return@launch _ui.update { it.copy(loading = false, sessions = servers.sessions, error = "Couldn't load this title from ${session.server.name}.") }
            val known = graph.snapshot.value?.find("$serverKey:$id")
            val versions = (listOf(item) + known?.versions.orEmpty()).distinctBy { it.key }
            _ui.update { it.copy(item = item, versions = versions, loading = false, sessions = servers.sessions) }
            when (item.type) {
                MediaType.SERIES -> {
                    val seasons = src.children(item.id).getOrNull().orEmpty().filter { it.type == MediaType.SEASON }
                    // the first season with something left to watch, else the first
                    val pick = seasons.firstOrNull { (it.unwatchedCount ?: 1) > 0 && (it.seasonNumber ?: 1) > 0 } ?: seasons.firstOrNull()
                    _ui.update { it.copy(seasons = seasons) }
                    pick?.let { selectSeason(it) }
                }
                MediaType.EPISODE -> item.seasonId?.let { sid ->
                    _ui.update { it.copy(season = null) }
                    episodes(sid)
                }
                else -> Unit
            }
        }
    }

    fun selectSeason(season: MediaItem) {
        _ui.update { it.copy(season = season) }
        viewModelScope.launch { episodes(season.id) }
    }

    private suspend fun episodes(seasonId: String) {
        val src = source ?: return
        _ui.update { it.copy(loadingEpisodes = true) }
        val book = graph.resume.book.value
        val eps = src.children(seasonId).getOrNull().orEmpty().filter { it.type == MediaType.EPISODE }.map(book::apply)
        _ui.update { it.copy(episodes = eps, loadingEpisodes = false) }
    }
}
