package com.ribin.lumenplay.ui.person

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PersonPage
import com.ribin.lumenplay.core.library.PersonPageBuilder
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.PersonRepository
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.resume.ResumeBook
import com.ribin.lumenplay.core.resume.WatchedAnywhere
import com.ribin.lumenplay.ui.nav.PersonHandoff
import com.ribin.lumenplay.ui.nav.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class PersonUiState(
    /** The person as opened (name, face) — shown at once, before the servers answer. */
    val ref: PersonRef? = null,
    val name: String = "",
    val page: PersonPage? = null,
    val loading: Boolean = true,
    val error: Boolean = false,
) {
    val movies: List<MergedTitle> get() = page?.movies.orEmpty()
    val shows: List<MergedTitle> get() = page?.shows.orEmpty()

    /** "Born 1 September 1996 in Oakland, California · 30" / "1926 – 1979 · aged 53". */
    fun lifeLine(today: String = LocalDate.now().toString()): String? = lifeLine(page, today)
}

/** Shared by TV and phone: the line under the name. */
fun lifeLine(page: PersonPage?, today: String): String? {
    val p = page ?: return null
    val born = PersonPageBuilder.formatDate(p.birthDate)
    val died = PersonPageBuilder.formatDate(p.deathDate)
    val age = PersonPageBuilder.age(p.birthDate, p.deathDate, today)
    val parts = buildList {
        when {
            born != null -> add("Born $born" + (p.birthPlace?.let { " in $it" } ?: ""))
            p.birthPlace != null -> add("Born in ${p.birthPlace}")
        }
        if (died != null) add("Died $died" + (age?.let { " (aged $it)" } ?: ""))
        else if (age != null) add("Age $age")
    }
    return parts.joinToString(" · ").ifEmpty { null }
}

/** "ACTOR" / "DIRECTOR" / "WRITER" over the name (the ref's role; Jellyfin search refs have none). */
fun roleLabel(ref: PersonRef?): String = when (ref?.role) {
    "director" -> "DIRECTOR"
    "writer" -> "WRITER"
    "actor" -> "ACTOR"
    else -> "CAST & CREW"
}

/**
 * `person/{server}/{id}?name=&role=`: a cast / crew member opened from Details or Search —
 * at once from the ref handed over (name, face), then the servers' details (Jellyfin / Emby
 * bio, dates, birthplace) and their titles on every server, merged. GETs only.
 */
class PersonViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val serverKey: String = handle[Routes.ARG_SERVER] ?: ""
    private val personId: String = handle[Routes.ARG_ID] ?: ""
    private val routeName: String = handle.get<String>(Routes.ARG_NAME).orEmpty()
    private val routeRole: String? = handle.get<String>(Routes.ARG_ROLE)?.takeIf { it.isNotEmpty() }
    private val repo = PersonRepository()
    private val _state = MutableStateFlow(PersonHandoff.get(serverKey, personId).let { PersonUiState(ref = it, name = it?.name ?: routeName) })

    /** Titles with LumenPlay's local resume memory applied (progress bars), like Collection. */
    val state: StateFlow<PersonUiState> = combine(_state, graph.resume.book, graph.settingsStore.state, ::withResume)
        .stateIn(viewModelScope, SharingStarted.Eagerly, withResume(_state.value, graph.resume.book.value, graph.settingsStore.state.value))

    private fun withResume(s: PersonUiState, b: ResumeBook, prefs: AppSettings): PersonUiState {
        val page = s.page ?: return s
        val anywhere = prefs.home.watchedAnywhere
        if (b.isEmpty && !anywhere) return s
        fun apply(ts: List<MergedTitle>) = ts.map { t ->
            val r = if (b.isEmpty) t else b.apply(t)
            if (anywhere) WatchedAnywhere.title(r, emptyList(), b) else r
        }
        return s.copy(page = page.copy(movies = apply(page.movies), shows = apply(page.shows)))
    }

    init { viewModelScope.launch { load() } }

    private suspend fun load() {
        val sources = graph.sources(graph.serverStore.read())
        val server = sources.firstOrNull { Routes.serverKey(it.server) == serverKey }?.server
        val start = _state.value.ref?.takeIf { server != null }
            ?: server?.let { PersonRef(it, personId, routeName, role = routeRole) }
        if (start == null || start.name.isBlank()) { _state.update { it.copy(loading = false, error = true) }; return }
        _state.update { it.copy(ref = start) }
        // (a failed load says so, as on web: "Couldn't load their titles", not "No titles with …")
        val page = runCatching { withContext(Dispatchers.IO) { repo.load(sources, start) } }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
        _state.update { it.copy(page = page, loading = false, error = page == null) }
    }
}
