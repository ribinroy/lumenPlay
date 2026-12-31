package com.ribin.lumenplay.data

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.identify.CrossServerMatch
import com.ribin.lumenplay.core.identify.JellyfinMatchService
import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.identify.MatchCandidate
import com.ribin.lumenplay.core.identify.MatchOutcome
import com.ribin.lumenplay.core.identify.MatchPlanner
import com.ribin.lumenplay.core.identify.MatchQuery
import com.ribin.lumenplay.core.identify.MatchService
import com.ribin.lumenplay.core.identify.PlexMatchService
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.data.demo.DemoMatchService
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A finished Identify / Refresh / Unmatch that at least one server took: [targets] are the
 * copies it acted on, [refreshed] those copies as the servers describe them now. Screens
 * showing one of them reload (Home re-merges its rows, Details re-reads its versions).
 */
data class MatchChange(val targets: List<MediaItem>, val refreshed: List<MediaItem>) {
    /** [item] is one of the changed titles, or an episode / season of a changed show. */
    fun touches(item: MediaItem): Boolean =
        targets.any { t -> t.server == item.server && (t.id == item.id || t.id == item.seriesId) }
}

/**
 * Identify / Fix Match for the app: one [MatchService] per signed-in server, the per-server
 * "may edit" answers the menus need synchronously ([editable]), and the change feed screens
 * reload from ([changes]).
 *
 * Runs in its own scope: a fix the user confirmed finishes even if they leave the screen.
 */
class MatchFixes(private val graph: AppGraph) {
    /** Main-thread scope: the work is non-blocking (OkHttp callbacks, parsing on Default). */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _editable = MutableStateFlow<Set<String>>(emptySet())

    /** Server keys ("KIND:id") whose signed-in user may change matches (see [prime]). */
    val editable: StateFlow<Set<String>> = _editable.asStateFlow()

    private val _changes = MutableSharedFlow<MatchChange>(extraBufferCapacity = 4)
    val changes: SharedFlow<MatchChange> = _changes.asSharedFlow()

    /** Services by session: each remembers its server's admin answer for the session's life. */
    private val services = HashMap<ServerSession, MatchService>()

    /** Ask every signed-in server (once per session) whether the user may fix matches there. */
    fun prime() {
        scope.launch {
            val all = services()
            _editable.value = CrossServerMatch(all::get).editable(all.keys).map(::key).toSet()
        }
    }

    /** The menus' check: does any server that has [title] let the user fix it? */
    fun canFix(title: MergedTitle, editable: Set<String> = this.editable.value): Boolean =
        !graph.kids.active && MatchPlanner.targets(title.versions).any { key(it.server) in editable }

    /**
     * What an action on [title] goes to: its movie / show on EVERY server that has it. A card
     * carries only the copies its row knew (Continue Watching: the one in progress), so the
     * copies Home merged elsewhere and the other servers' lookups are added — the way Details
     * finds its versions ([com.ribin.lumenplay.core.library.HomeRepository.matchTargetsOf]).
     * Falls back to the card's own copies when the lookup fails.
     */
    suspend fun targetsOf(title: MergedTitle): List<MediaItem> {
        val own = MatchPlanner.targets(title.versions)
        val key = title.primary.key
        val known = graph.snapshot.value?.find(key) ?: TitleIndex.find(key)
        val all = MergedTitle(title.primary, (title.versions + known?.versions.orEmpty()).distinctBy { it.key })
        val found = runSuspendCatching {
            withContext(Dispatchers.IO) { graph.homeRepository.matchTargetsOf(all, graph.sources(graph.serverStore.read())) }
        }.getOrNull()
        return found?.takeIf { it.isNotEmpty() } ?: own
    }

    /** Candidates for [targets] (from the lead server, see [MatchPlanner.lead]). */
    suspend fun search(targets: List<MediaItem>, query: MatchQuery): Result<List<MatchCandidate>> {
        val all = services()
        val engine = CrossServerMatch(all::get)
        return engine.search(targets, engine.editable(targets.map { it.server }), query)
    }

    /** [action] on every server that has the title; announces the change when any server took it. */
    suspend fun run(action: MatchAction, targets: List<MediaItem>, chosen: MatchCandidate? = null): MatchOutcome {
        check(!graph.kids.active) { "not in Kids" } // (no menu offers it there: [canFix])
        val all = services()
        val engine = CrossServerMatch(all::get)
        val editable = engine.editable(targets.map { it.server })
        _editable.update { it + editable.map(::key) }
        val outcome = engine.run(action, targets, editable, chosen)
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "$action ${outcome.summary} ${outcome.results.mapNotNull { it.error }}")
        if (outcome.anyOk) {
            // merged groupings built before the fix may pair (or split) the copies wrongly now
            TitleIndex.clear()
            _changes.tryEmit(MatchChange(targets, outcome.refreshed))
        }
        return outcome
    }

    /** One service per visible signed-in server; reused while the session (token, address) stays. */
    private suspend fun services(): Map<Server, MatchService> {
        val sessions = graph.serverStore.read().sessions
        val identity = graph.identity()
        val plex = graph.plexClient()
        val jellyfin = graph.jellyfinClient()
        return synchronized(services) {
            services.keys.retainAll(sessions.toSet())
            sessions.associate { s ->
                s.server to services.getOrPut(s) {
                    // demo mode: fake servers that never touch the network (debug builds only)
                    if (DemoMode.active) DemoMatchService(s.server)
                    else when (s) {
                        is PlexSession -> PlexMatchService(identity, s, plex)
                        is JellyfinSession -> JellyfinMatchService(identity, s, jellyfin)
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "LumenMatch"
        fun key(server: Server) = server.key
    }
}
