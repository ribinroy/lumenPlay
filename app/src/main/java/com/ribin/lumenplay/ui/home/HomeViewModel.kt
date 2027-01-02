package com.ribin.lumenplay.ui.home

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.HomeLoadGate
import com.ribin.lumenplay.core.library.HomeLoadWindow
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.ServerHealth
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.screensaver.Idle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import com.ribin.lumenplay.core.library.ContinueRow
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.resume.HomeView
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.conflate
import com.ribin.lumenplay.ui.components.ArtworkResolver

data class HomeUiState(
    val snapshot: HomeSnapshot? = null,
    val users: List<HeaderUser> = emptyList(),
    val loading: Boolean = true,
    /** The last network load failed for every server (showing cached rows, if any). */
    val offline: Boolean = false,
    /** Which servers take progress / watched writes (not Plex yet), by server key. */
    val writable: Set<String> = emptySet(),
    /** Rows still loading (empty placeholders in [snapshot]: Home draws a skeleton row). */
    val pending: Set<String> = emptySet(),
    /** Up Next's episodes are in Continue Watching ([ContinueRow]): one row, one skeleton. */
    val oneContinueRow: Boolean = true,
)

/** Home as the servers (or the cache) gave it so far, and which rows are still loading. */
private data class Raw(val snap: HomeSnapshot? = null, val pending: Set<String> = emptySet(), val complete: Boolean = false)

/** What Home draws: [Raw] with everything local applied ([HomeUiState.oneContinueRow] = [one]). */
private data class Composed(val snap: HomeSnapshot?, val pending: Set<String>, val one: Boolean)

/**
 * Home data: last cached rows immediately, then a load ONE ROW AT A TIME, as you go
 * (HomeRepository.loadProgressively + [HomeLoadWindow]): Continue Watching / Up Next, then the
 * rows on screen + 2 from the focused row down, following focus ([focusedRowKey]); the rest
 * once input has rested 5 s. Each window row waits for its first screenful of art — [RowArt] —
 * before the next one starts; each row is swapped in place only if it changed. Rows not
 * loaded yet are skeleton rows ([HomeUiState.pending]). Post-load work (watched-anywhere
 * lookups, the cache write) starts once every row is in. Reloads when servers or the row
 * configuration change; [refreshIfStale] is called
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
    /** The focused row (also what the lazy load follows: its window starts here). */
    private val focusRow = MutableStateFlow<String?>(null)
    var focusedRowKey: String?
        get() = focusRow.value
        set(v) { focusRow.value = v }
    /** Rows on screen at once, the focused one included (the phone list reports its own). */
    @Volatile var visibleRows: Int = HomeLoadWindow.TV_VISIBLE
    val focusedItemByRow = HashMap<String, String>()
    var hasFocused = false
    /** Rows that already played their first-appearance stagger. */
    val revealedRows = HashSet<String>()

    /** Home as the servers (or the cache) gave it; [state] shows it with local resume memory applied. */
    private val raw = MutableStateFlow(Raw())
    private val rowArt = RowArt(app)

    /** The servers Home may show (hidden ones are already gone from [StoredServers]). */
    private val shown = MutableStateFlow<List<Server>?>(null)

    private var servers: StoredServers? = null
    @Volatile private var config: HomeRowsConfig = HomeRowsConfig() // (read where the rows compose: Dispatchers.Default)
    private var loadJob: Job? = null
    private var lastLoadAt = 0L
    /** The running load has the rows on screen; the rest wait for input to rest. */
    @Volatile private var settled = false
    /** What the lazy load follows: focus, the rows on screen, the last key press / touch. */
    private val gate = HomeLoadGate(
        focus = focusRow,
        visible = { visibleRows },
        lastInputAt = { Idle.lastInputAt },
        now = SystemClock::uptimeMillis,
    )

    /** Settings → Home → "Watched on any server counts as watched". */
    private val watchedAnywhere = graph.settingsStore.state.map { it.home.watchedAnywhere }.distinctUntilChanged()
    /** … with "Next episodes in Continue Watching": how the rows are composed. */
    private val rowPrefs = graph.settingsStore.state.map { it.home.watchedAnywhere to it.home.nextInContinue }.distinctUntilChanged()

    init {
        viewModelScope.launch {
            var first = true
            combine(graph.serverStore.servers, graph.homeRowsStore.config) { s, c -> s to c }.collect { (s, c) ->
                val old = servers
                val serversChanged = old?.let { tag(it) } != tag(s)
                servers = s
                config = if (graph.kids.liveTv.value) c else c.without(HomeRowKeys.ON_NOW)
                shown.value = s.sessions.map { it.server }
                _state.update { it.copy(users = users(s), writable = writable(s)) }
                if (first || serversChanged) {
                    val cached = graph.homeCache.read(tag(s))
                    when {
                        first -> if (cached != null && raw.value.snap == null) raw.value = Raw(cached)
                        // a server shown / hidden (same profile): keep the other server's rows
                        // on screen — a hidden server's titles drop out now — until the reload
                        old?.profileId == s.profileId && raw.value.snap != null -> raw.value = raw.value.copy(snap = raw.value.snap?.onlyFrom(shown.value.orEmpty()), complete = false)
                        // another profile's rows never stay on screen: replace them (even with nothing)
                        else -> raw.value = Raw(cached)
                    }
                    first = false
                }
                load()
            }
        }
        // server rows + local resume memory (progress, Continue Watching) → what Home shows
        viewModelScope.launch {
            // (local resume memory may hold titles of a hidden server: they're filtered out too)
            // "Watched on any server counts as watched": then drop / mark what any copy has watched
            // (an offline server counts as not connected: its titles leave the rows, cached ones too)
            val online = combine(shown, graph.serverHealth.unavailable) { sh, off -> sh?.let { ServerHealth.online(it, off) } }
            combine(raw, graph.resume.book, online, graph.watchedLookup.found, rowPrefs) { r, b, sh, found, (anywhere, nextInContinue) ->
                // (copies deleted this session stay out, even while a server's listing lags behind)
                // Kids: saved rows and the local resume memory don't come through a (filtered) source
                val snap = r.snap?.let { HomeView.compose(graph.mediaDeletes.hide(it), b, config, anywhere, found, sh) }
                    ?.let { graph.kids.gateNow()?.home(it, r.pending) ?: it }
                // last, for the screen only: Up Next's episodes go into Continue Watching
                val one = ContinueRow.applies(nextInContinue, config.enabledKeys(snap?.libraries.orEmpty()))
                if (snap == null || !one) Composed(snap, r.pending, one)
                else ContinueRow.merge(snap.rows, r.pending).let { (rows, pending) -> Composed(snap.copy(rows = rows), pending, true) }
            }
                // composing the rows walks every row: off the main thread. The player records
                // resume memory every 10 s, so this runs during playback too (it must: the player
                // reads graph.snapshot) — on Main it competed with the video's UI frames.
                // Conflated: a busy main thread only ever applies the newest result.
                .conflate()
                .flowOn(Dispatchers.Default)
                .collect { (snap, pending, one) ->
                graph.snapshot.value = snap
                _state.update { it.copy(snapshot = snap, pending = pending, oneContinueRow = one) }
            }
        }
        // the other servers' copies of Continue Watching / Up Next titles (are they watched
        // there?): cached answers apply at once; new lookups start only once EVERY row is in
        // (and its art has had its turn), applied when the answers arrive
        viewModelScope.launch {
            combine(raw, watchedAnywhere) { r, on -> r.takeIf { on } }.collectLatest { rr ->
                val s = servers ?: return@collectLatest
                graph.watchedLookup.use(tag(s))
                if (rr == null || !rr.complete) return@collectLatest
                val r = rr.snap ?: return@collectLatest
                delay(LOOKUP_DELAY_MS)
                val withLocal = HomeView.withLocalResume(r, graph.resume.book.value, config)
                val candidates = withLocal.rows
                    .filter { it.kind == HomeRowKind.CONTINUE_WATCHING || it.kind == HomeRowKind.UP_NEXT }
                    .flatMap { it.items }
                val sources = graph.sources(s).filter { src -> shown.value?.contains(src.server) != false }
                if (BuildConfig.DEV_LOGS) Log.i(TAG, "watched lookups: ${candidates.size} candidates on ${sources.size} servers")
                if (sources.size > 1) graph.watchedLookup.lookUp(tag(s), candidates, sources)
            }
        }
        // a watched state written from a card menu (here or on another screen): the cards
        // showing it change at once, then the rows reload (Continue Watching / Up Next move)
        viewModelScope.launch {
            graph.watched.changes.collect { c ->
                raw.update { r -> r.snap?.let { r.copy(snap = WatchedEdit.apply(c, it)) } ?: r }
                load()
            }
        }
        // a match fixed (Identify / Refresh / Unmatch): the copies may merge or split now
        viewModelScope.launch { graph.matchFixes.changes.collect { load() } }
        // a server found offline (the row subtitles recount) or back (its rows return) by the probe
        // or Settings: the rows load again. Not while Home's own load runs: that load is what
        // reported it (its end already has the server, or leaves it out); a server the probe
        // brought back meanwhile is caught when the load ends (see [load])
        viewModelScope.launch {
            var before = graph.serverHealth.offline.value
            graph.serverHealth.offline.collect { now ->
                val changed = now != before
                before = now
                if (changed && loadJob?.isActive != true) load()
            }
        }
        // a server signed out (its cards already left: [online]) or signed in again / accepting
        // us again (its rows return): the rows load again — without / with it
        viewModelScope.launch {
            graph.serverHealth.signedOut.drop(1).distinctUntilChanged().collect { load() }
        }
        // copies deleted (Delete…): their cards go at once, then the rows reload (a row refills)
        viewModelScope.launch {
            graph.mediaDeletes.changes.collect { d ->
                raw.update { r -> r.snap?.let { r.copy(snap = DeleteEdit.apply(d, it)) } ?: r }
                load()
            }
        }
        // a request server connected / disconnected, a title requested or a request cancelled
        viewModelScope.launch {
            graph.requests.awaitLoaded()
            graph.requests.connection.map { it?.info?.url to it?.user?.id }.distinctUntilChanged().drop(1).collect { if (config.showsRequests()) load() }
        }
        viewModelScope.launch { graph.requests.changes.collect { if (config.showsRequests()) load() } }
        // Settings → Home (Up Next look-back / rewatching) changes what the servers return
        viewModelScope.launch {
            graph.settingsStore.state.map { it.home.nextUpMaxDays to it.home.nextUpRewatching }
                .distinctUntilChanged().drop(1).collect { load() }
        }
    }

    /** Card menu "Mark as watched / unwatched" (every server that has the title); [onFailed] = the server refused it. */
    fun setWatched(item: MediaItem, played: Boolean, onFailed: () -> Unit) =
        graph.watched.request(item, played, onFailed)

    /** The signed-out banner's "Sign in": Settings → Servers opens on [kind] with its sign-in started. */
    fun requestSignIn(kind: ServerKind) { graph.signInRequest.value = kind }

    /** Pull-to-refresh (phones): reload now unless a load is still fetching the rows on screen. */
    fun refresh() {
        if (loadJob?.isActive == true && !settled) return
        load()
    }

    /** Called while Home is RESUMED: reload when older than [maxAgeMs]. */
    fun refreshIfStale(maxAgeMs: Long) {
        if (loadJob?.isActive == true) return
        if (SystemClock.elapsedRealtime() - lastLoadAt < maxAgeMs) return
        load()
    }

    private fun load() {
        val s = servers ?: return
        if (s.isEmpty) { raw.value = Raw(complete = true); _state.update { it.copy(loading = false) }; return }
        loadJob?.cancel()
        graph.matchFixes.prime() // which servers allow fixing matches (asked once per session)
        graph.mediaDeletes.prime() // … and deleting (admins only)
        settled = false
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            graph.requests.awaitLoaded() // is a request server connected? (its optional rows)
            val t0 = SystemClock.elapsedRealtime()
            val offAtStart = graph.serverHealth.offline.value
            // every server, offline ones included: this load is how one is found offline / back
            // (its titles are filtered out where Home composes them, see [shown])
            val sources = graph.homeSources(s)
            val resolver = ArtworkResolver(s.sessions.associateBy { ArtworkResolver.keyOf(it.server) })
            // what is on screen now (cache / last load) stays until each row's refresh lands
            // (rows of an interrupted load count; its placeholders don't)
            // (rows still skeletons when the last load stopped stay skeletons until they load)
            val previous = raw.value.let { r -> r.snap?.let { sn -> sn.copy(rows = sn.rows.filter { it.key !in r.pending }) } }
                ?.takeIf { !it.isEmpty }
            val unknown = raw.value.pending
            graph.homeRepository.loadProgressively(sources, config, previous, gate, unknown) { row ->
                rowArt.firstScreen(row, resolver, graph.settingsStore.state.value)
            }.flowOn(Dispatchers.Default).collect { p ->
                val snap = p.snapshot
                if (BuildConfig.DEV_LOGS) Log.i(TAG, "home +${SystemClock.elapsedRealtime() - t0} ms: " +
                    snap.rows.joinToString { "${it.key}=${if (it.key in p.pending) "…" else it.items.size}" } +
                    (if (p.done) " DONE failed=${snap.failedServers.map { it.kind }}" else ""))
                if (!p.done) {
                    raw.value = Raw(snap, p.pending)
                    // the rows on screen are in: Home is no longer "loading" (pull-to-refresh, the
                    // skeleton); the rest load once input rests
                    if (p.settled) { settled = true; _state.update { it.copy(loading = false) } }
                    return@collect
                }
                lastLoadAt = SystemClock.elapsedRealtime()
                val allFailed = p.allFailed || (sources.isNotEmpty() && snap.failedServers.size >= sources.size)
                val keepOld = allFailed && raw.value.snap?.isEmpty == false && raw.value.pending.isEmpty()
                raw.value = if (keepOld) raw.value.copy(complete = true) else Raw(snap, complete = true)
                if (!keepOld && !allFailed) graph.homeCache.write(tag(s), snap)
                _state.update { it.copy(loading = false, offline = allFailed) }
                // a server offline when this load began, left out by it, that the probe found
                // back meanwhile (its "back" came while this load ran): load once more for its rows
                if (snap.failedServers.any { it.key in offAtStart && !graph.serverHealth.isOffline(it) }) {
                    viewModelScope.launch { load() }
                }
            }
        }
    }

    /** Home reloads for the request server only when it shows one of its (optional) rows. */
    private fun HomeRowsConfig.showsRequests() = rows.any { it.enabled && HomeRowKeys.isRequests(it.key) }

    private fun tag(s: StoredServers) = s.homeCacheTag

    private fun users(s: StoredServers): List<HeaderUser> = s.users.map { (server, user) -> HeaderUser(server, user) }

    private fun writable(s: StoredServers): Set<String> = s.writable.map { key(it) }.toSet()

    companion object {
        private const val TAG = "LumenHome"
        /** Lookups wait until Home's first screen (and its posters) has had its turn. */
        private const val LOOKUP_DELAY_MS = 1_500L
        fun key(server: Server) = server.key
    }
}
