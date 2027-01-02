package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.kids.KidsBlockedException
import com.ribin.lumenplay.core.store.KidsState
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.RequestRowSource
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.requests.MyRequest
import com.ribin.lumenplay.core.requests.RequestBackend
import com.ribin.lumenplay.core.requests.RequestClient
import com.ribin.lumenplay.core.requests.RequestConnection
import com.ribin.lumenplay.core.requests.RequestException
import com.ribin.lumenplay.core.requests.RequestQuotas
import com.ribin.lumenplay.core.requests.RequestRef
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestStore
import com.ribin.lumenplay.core.requests.RequestTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The connected request server (Seerr / Jellyseerr / Overseerr) for the whole app: the active
 * profile's connection, its calls, and the feed screens reload from after a request or cancel.
 * Without one, [connected] is false and nothing about requests shows outside Settings.
 *
 * THE Kids choke point for requests: while Kids is watching — and until its setup was read from
 * disk — this answers as if no server were connected ([connected], [connection], [name]) and
 * every call fails before anything is sent ([ask]). Only Settings (behind the PIN) still sees and
 * changes the connection: [stored], [connect], [disconnect].
 */
class RequestsHub(private val store: RequestStore, private val scope: CoroutineScope, private val kids: StateFlow<KidsState?>) : RequestRowSource {
    /** null = not read from disk yet. */
    private class Loaded(val backend: RequestBackend?)

    private val demo = MutableStateFlow<Loaded?>(null)
    private val loaded: StateFlow<Loaded?> = combine(store.connection, demo) { c, d -> d ?: Loaded(c?.let { RequestClient(it) }) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The connection as saved, in Kids too: for Settings only. */
    val stored: StateFlow<RequestConnection?> =
        loaded.map { it?.backend?.connection }.stateIn(scope, SharingStarted.Eagerly, null)

    /** The connection screens may use (null in Kids). */
    val connection: StateFlow<RequestConnection?> =
        combine(loaded, kids) { l, k -> if (access(k) == RequestAccess.OPEN) l?.backend?.connection else null }.stateIn(scope, SharingStarted.Eagerly, null)

    private val _signedOut = MutableStateFlow(false)
    /** The server refused our sign-in: Settings asks to connect again. */
    val signedOut: StateFlow<Boolean> = _signedOut.asStateFlow()

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    /** A request was made or cancelled. */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    private val open: Boolean get() = access(kids.value) == RequestAccess.OPEN
    private val backend: RequestBackend? get() = if (open) loaded.value?.backend else null
    override val connected: Boolean get() = backend != null
    override val name: String? get() = backend?.connection?.info?.name

    /** Waits until the Kids setup and the stored connection were read (Home's first load must know whether there is one). */
    suspend fun awaitLoaded() { kids.filterNotNull().first(); loaded.filterNotNull().first() }

    /** Debug demo mode: [backend] instead of the stored connection, nothing is written. */
    fun useDemo(backend: RequestBackend?) { demo.value = Loaded(backend) }

    private suspend fun <T> ask(call: suspend (RequestBackend) -> Result<T>): Result<T> {
        awaitLoaded()
        if (!open) return Result.failure(KidsBlockedException())
        val b = backend ?: return Result.failure(RequestException(0, "No request server is connected."))
        val answer = call(b)
        if (!open) return Result.failure(KidsBlockedException()) // Kids began meanwhile: nothing of it is shown
        return answer.also { r ->
            if (b !== backend) return@also // disconnected or replaced meanwhile
            if (r.isSuccess) _signedOut.value = false
            else if ((r.exceptionOrNull() as? RequestException)?.signedOut == true) _signedOut.value = true
        }
    }

    suspend fun search(query: String): Result<List<MediaItem>> = ask { it.search(query) }
    suspend fun details(ref: RequestRef): Result<RequestTitle> = ask { it.details(ref) }
    suspend fun mine(): Result<List<MyRequest>> = ask { it.mine() }
    suspend fun quotas(): Result<RequestQuotas> = ask { it.quotas() }

    override suspend fun row(key: String): Result<List<MediaItem>> = when (key) {
        HomeRowKeys.REQUESTS_TRENDING -> ask { it.trending() }
        // one card per title, however many requests it has
        HomeRowKeys.REQUESTS_MINE -> mine().map { l -> l.map { it.item }.distinctBy { it.id } }
        else -> Result.success(emptyList())
    }

    private val sending: MutableSet<RequestRef> = ConcurrentHashMap.newKeySet()

    /**
     * Ask the server for [title] — it may start a download. Null = a request for this title is
     * still on its way (a second press, another screen): nothing is sent.
     */
    suspend fun request(title: RequestTitle, seasons: List<Int>, is4k: Boolean): Result<Unit>? {
        if (!sending.add(title.ref)) return null
        // runs to its end even if the page is left: the server has it by then
        val job = scope.launchResult { ask { it.request(title, seasons, is4k) } }
        return job.await().also { sending.remove(title.ref); if (it.isSuccess) _changes.tryEmit(Unit) }
    }

    suspend fun cancel(requestId: Int): Result<Unit> = ask { it.cancel(requestId) }.onSuccess { _changes.tryEmit(Unit) }

    /** Permissions and the server's switches as they are now (they may have changed since sign-in). */
    suspend fun refresh() {
        val fresh = ask { it.refreshed() }.getOrNull() ?: return
        if (demo.value == null && fresh != stored.value && fresh.info.url == stored.value?.info?.url && fresh.user.id == stored.value?.user?.id) store.save(fresh)
    }

    suspend fun connect(c: RequestConnection) {
        _signedOut.value = false
        if (demo.value != null) return
        val old = loaded.value?.backend
        store.save(c)
        loaded.first { it?.backend?.connection == c }
        if (old != null) scope.launch { old.signOut() }
    }

    /** [connect] from a tap (outlives the sheet). */
    fun connectLater(c: RequestConnection) { scope.launch { connect(c) } }

    suspend fun disconnect() {
        val old = loaded.value?.backend ?: return
        _signedOut.value = false
        if (demo.value != null) { demo.value = Loaded(null); return }
        store.clear()
        scope.launch { old.signOut() }
    }

    /** "Forgot PIN?": every profile's request server is signed out, like the media servers. */
    suspend fun forgetAll(profiles: Collection<String>) {
        val old = loaded.value?.backend
        _signedOut.value = false
        store.clearAll(profiles)
        if (demo.value != null) demo.value = Loaded(null) else if (old != null) scope.launch { old.signOut() }
    }

    /** The user's own copies of a request title, on the servers in [sources]; null = none has it. */
    suspend fun owned(item: MediaItem, graph: AppGraph, sources: List<LibrarySource>): MergedTitle? {
        val copies = graph.homeRepository.versionsOf(item, null, sources).filter { it.server.id != item.server.id }
        return copies.firstOrNull()?.let { MergedTitle(it, copies) }
    }

    companion object {
        fun errorText(e: Throwable?): String = (e as? RequestException)?.message ?: (e as? KidsBlockedException)?.message ?: RequestRules.UNREACHABLE

        /** May request pages show for the Kids setup [k] (null = not read yet: treated as on, nothing shows)? */
        fun access(k: KidsState?): RequestAccess = if (k == null) RequestAccess.WAIT else if (k.active) RequestAccess.BLOCKED else RequestAccess.OPEN
    }
}

/** What a request page does ([RequestsHub.access]). */
enum class RequestAccess { OPEN, BLOCKED, WAIT }

private fun <T> CoroutineScope.launchResult(block: suspend () -> Result<T>) = kotlinx.coroutines.CompletableDeferred<Result<T>>().also { d ->
    launch { d.complete(runCatching { block() }.getOrElse { Result.failure(it) }) }
}
