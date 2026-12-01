package com.ribin.lumenplay.ui.collection

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.resume.ResumeBook
import com.ribin.lumenplay.core.resume.WatchedAnywhere
import com.ribin.lumenplay.ui.nav.Routes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CollectionUiState(
    /** The collection (every server's version of it, merged by name on Home). */
    val collection: MergedTitle? = null,
    val titles: List<MergedTitle> = emptyList(),
    val loading: Boolean = true,
    val error: Boolean = false,
)

/**
 * `collection/{server}/{id}`: the collection card Home opened (instantly, from Home's
 * snapshot), then its titles from every server that has it, merged like Home rows.
 * GETs only.
 */
class CollectionViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val serverKey: String = handle[Routes.ARG_SERVER] ?: ""
    private val itemId: String = handle[Routes.ARG_ID] ?: ""
    private val _state = MutableStateFlow(CollectionUiState(collection = graph.snapshot.value?.find("$serverKey:$itemId")))

    /** Titles with LumenPlay's local resume memory applied (progress bars). */
    val state: StateFlow<CollectionUiState> = combine(_state, graph.resume.book, graph.settingsStore.state, ::withResume)
        .stateIn(viewModelScope, SharingStarted.Eagerly, withResume(_state.value, graph.resume.book.value, graph.settingsStore.state.value))

    private fun withResume(s: CollectionUiState, b: ResumeBook, prefs: AppSettings): CollectionUiState {
        val anywhere = prefs.home.watchedAnywhere
        if (b.isEmpty && !anywhere) return s
        return s.copy(titles = s.titles.map { t ->
            val r = if (b.isEmpty) t else b.apply(t)
            if (anywhere) WatchedAnywhere.title(r, emptyList(), b) else r
        })
    }

    init { viewModelScope.launch { load() } }

    private suspend fun load() {
        val sources = graph.sources(graph.serverStore.read())
        val known = _state.value.collection ?: run {
            // not on Home (e.g. Home refreshed meanwhile): ask the owning server
            val src = sources.firstOrNull { Routes.serverKey(it.server) == serverKey }
            src?.details(itemId)?.getOrNull()?.let { MergedTitle(it) }
        }
        if (known == null) { _state.update { it.copy(loading = false, error = true) }; return }
        _state.update { it.copy(collection = known) }
        val titles = graph.homeRepository.collectionTitles(known, sources)
        _state.update { it.copy(titles = titles.orEmpty(), loading = false, error = titles == null) }
    }
}
