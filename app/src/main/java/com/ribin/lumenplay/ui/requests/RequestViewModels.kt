package com.ribin.lumenplay.ui.requests

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.requests.MyRequest
import com.ribin.lumenplay.core.requests.RequestConnection
import com.ribin.lumenplay.core.requests.RequestQuotas
import com.ribin.lumenplay.core.requests.RequestRef
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestTitle
import com.ribin.lumenplay.core.requests.Requests
import com.ribin.lumenplay.data.RequestsHub
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RequestTitleUi(
    /** Shown at once from the card that was opened; [title] brings the rest. */
    val item: MediaItem? = null,
    val title: RequestTitle? = null,
    val connection: RequestConnection? = null,
    val quotas: RequestQuotas? = null,
    /** The user's own copy, when one of their servers has the title after all. */
    val owned: MergedTitle? = null,
    val loading: Boolean = true,
    val error: String? = null,
    /** A request or a cancel is on its way: the buttons do nothing until it is answered. */
    val busy: Boolean = false,
) {
    fun offers(is4k: Boolean): Boolean = title != null && connection != null && RequestRules.offers(title, connection, is4k)

    /** The one request the user may take back here; with several, "My requests" is the place. */
    val cancellable: Int? get() {
        val c = connection ?: return null
        return title?.requests.orEmpty().filter { RequestRules.cancellable(it, c.user) }.singleOrNull()?.id
    }

    /** Whose request it will be, and how many are left. */
    val hint: String? get() {
        val c = connection ?: return null
        val t = title ?: return null
        if (t.state != RequestState.BLOCKED && !offers(false) && RequestRules.open(t.state) && !RequestRules.allowed(c.user.permissions, t.ref.type, false, c.info)) {
            return "Your account on ${c.info.name} may not request ${if (t.ref.isTv) "shows" else "movies"}."
        }
        if (!offers(false) && !offers(true)) return null
        return listOfNotNull("Requests go to ${c.info.name} as ${c.user.name}", quotas?.let { RequestRules.quotaLine(if (t.ref.isTv) it.series else it.movies, t.ref.isTv) }).joinToString(" · ")
    }
}

/** A title the user's servers don't have: its page on the request server, and Request. */
class RequestTitleViewModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    private val graph = (app as LumenPlayApp).graph
    private val hub = graph.requests
    private val ref: RequestRef? = RequestRef.parse(saved.get<String>(Routes.ARG_ID).orEmpty())
    private val _state = MutableStateFlow(
        RequestTitleUi(item = ref?.let { TitleIndex.find("${Requests.SERVER.key}:${it.id}")?.primary }, connection = hub.connection.value),
    )
    val state: StateFlow<RequestTitleUi> = _state.asStateFlow()
    /** A line at the bottom of the page: what came of a press. */
    val notice = MutableStateFlow<String?>(null)
    private var loadJob: Job? = null

    init {
        load()
        // requested / cancelled on another screen
        viewModelScope.launch { hub.changes.collect { if (!_state.value.busy) load() } }
        viewModelScope.launch { hub.connection.collect { c -> _state.update { it.copy(connection = c) } } }
    }

    fun load() {
        val r = ref ?: run { _state.update { it.copy(loading = false, error = "This title couldn't be opened.") }; return }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            launch { hub.quotas().getOrNull()?.let { q -> _state.update { it.copy(quotas = q) } } }
            val res = hub.details(r)
            val t = res.getOrNull()
            _state.update { s ->
                if (t != null) s.copy(item = t.item, title = t, loading = false)
                else s.copy(loading = false, error = RequestsHub.errorText(res.exceptionOrNull()))
            }
            if (t != null) {
                val own = hub.owned(t.item, graph, graph.sources(graph.serverStore.read()))
                _state.update { it.copy(owned = own) }
            }
        }
    }

    /** One press = one request. [seasons]: shows only. */
    fun request(seasons: List<Int>, is4k: Boolean) {
        val t = _state.value.title ?: return
        if (_state.value.busy || !_state.value.offers(is4k)) return
        run("Requested${if (is4k) " in 4K" else ""}. It's in My requests.") { hub.request(t, seasons, is4k) }
    }

    fun cancel(id: Int) = run("Request cancelled.") { hub.cancel(id) }

    private fun run(done: String, call: suspend () -> Result<Unit>?) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val r = call()
            // what the server says now, before the buttons work again (a refused one may have changed too)
            ref?.let { hub.details(it).getOrNull() }?.let { t -> _state.update { it.copy(item = t.item, title = t) } }
            hub.quotas().getOrNull()?.let { q -> _state.update { it.copy(quotas = q) } }
            _state.update { it.copy(busy = false) }
            if (r != null) notice.value = if (r.isSuccess) done else RequestsHub.errorText(r.exceptionOrNull())
        }
    }
}

data class RequestsUi(
    val name: String? = null,
    val requests: List<MyRequest> = emptyList(),
    val quotas: String? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

/** "My requests": the signed-in user's own, newest first. */
class RequestsViewModel(app: Application) : AndroidViewModel(app) {
    private val hub = (app as LumenPlayApp).graph.requests
    private val _state = MutableStateFlow(RequestsUi(name = hub.name))
    val state: StateFlow<RequestsUi> = _state.asStateFlow()
    val notice = MutableStateFlow<String?>(null)
    private var job: Job? = null
    private val cancelling = HashSet<Int>()

    /** The row focus returns to. */
    var focusedId: Int? = null

    init {
        load()
        viewModelScope.launch { hub.changes.collect { load() } }
        viewModelScope.launch { hub.refresh() }
    }

    fun load() {
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val r = hub.mine()
            _state.update { s ->
                r.fold({ s.copy(requests = it, loading = false, error = null, name = hub.name) }, { s.copy(loading = false, error = RequestsHub.errorText(it)) })
            }
            val q = hub.quotas().getOrNull() ?: return@launch
            _state.update { it.copy(quotas = listOfNotNull(RequestRules.quotaLine(q.movies, false), RequestRules.quotaLine(q.series, true)).joinToString(" · ").ifEmpty { null }) }
        }
    }

    fun cancel(r: MyRequest) {
        if (!cancelling.add(r.id)) return
        viewModelScope.launch {
            val res = hub.cancel(r.id)
            cancelling.remove(r.id)
            notice.value = if (res.isSuccess) "Request cancelled." else RequestsHub.errorText(res.exceptionOrNull())
        }
    }
}

/** The dot beside a request's state. */
internal fun stateColor(s: RequestState): Color = when (s) {
    RequestState.AVAILABLE, RequestState.PARTIAL -> LumenColors.On
    RequestState.REQUESTED, RequestState.PROCESSING -> LumenColors.Wait
    RequestState.DECLINED, RequestState.FAILED, RequestState.BLOCKED -> LumenColors.Danger
    RequestState.NONE -> LumenColors.Muted2
}

/** "Movie · 2024 · Seasons 1–2 · 4K". */
internal fun requestSub(r: MyRequest): String =
    listOfNotNull(RequestRules.cardLine(r.item.type, r.item.year, null), RequestRules.requestLine(r.seasons, r.is4k)).joinToString(" · ")
