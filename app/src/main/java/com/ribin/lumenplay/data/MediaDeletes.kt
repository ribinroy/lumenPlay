package com.ribin.lumenplay.data

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.delete.CrossServerDelete
import com.ribin.lumenplay.core.delete.DeleteAccess
import com.ribin.lumenplay.core.delete.DeleteCopies
import com.ribin.lumenplay.core.delete.DeleteCopy
import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.core.delete.DeleteOutcome
import com.ribin.lumenplay.core.delete.DeletePlanner
import com.ribin.lumenplay.core.delete.DeleteReason
import com.ribin.lumenplay.core.delete.DeleteService
import com.ribin.lumenplay.core.delete.JellyfinDeleteService
import com.ribin.lumenplay.core.delete.PlexDeleteService
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.data.demo.DemoDeleteService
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
 * Delete (admins only) for the app: one [DeleteService] per signed-in server, each server's
 * [DeleteAccess] for the menus' synchronous check ([access]), the copies of what is deleted with
 * their verdicts ([copiesOf]), the delete itself ([run]) and the feed screens drop deleted copies
 * from ([changes]; [gone] = everything deleted this session, so a stale server listing or cache
 * can't bring a deleted copy back).
 *
 * Runs in its own scope: a delete the user confirmed finishes even if they leave the screen.
 */
class MediaDeletes(private val graph: AppGraph) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _access = MutableStateFlow<Map<String, DeleteAccess>>(emptyMap())

    /** Server key ("KIND:id") → what the user may delete there (see [prime]). */
    val access: StateFlow<Map<String, DeleteAccess>> = _access.asStateFlow()

    private val _gone = MutableStateFlow<List<MediaItem>>(emptyList())

    /** Every copy deleted this session. */
    val gone: StateFlow<List<MediaItem>> = _gone.asStateFlow()

    private val _changes = MutableSharedFlow<List<MediaItem>>(extraBufferCapacity = 4)

    /** The copies a delete just removed (screens take them out at once). */
    val changes: SharedFlow<List<MediaItem>> = _changes.asSharedFlow()

    private val services = HashMap<ServerSession, DeleteService>()

    /** Ask every signed-in server (once per session) what the user may delete there. */
    fun prime() {
        scope.launch {
            val all = services()
            _access.value = CrossServerDelete(all::get).access(all.keys).mapKeys { key(it.key) }
        }
    }

    /** The menus' check: may Delete be offered for [item] (a copy on a server that lets the user delete)? */
    fun canDelete(item: MediaItem, access: Map<String, DeleteAccess> = this.access.value): Boolean =
        !graph.kids.active && DeletePlanner.deletable(item.type) && DeletePlanner.mayOffer(access[key(item.server)], item.libraryId)

    /** …for any copy of [title] at its card's level. */
    fun canDelete(title: MergedTitle, access: Map<String, DeleteAccess> = this.access.value): Boolean =
        (title.versions + title.primary).any { it.type == title.primary.type && canDelete(it, access) }

    /** Every server's copy of [item] (the level it is: movie, show, season, episode) with its verdict. */
    suspend fun copiesOf(item: MediaItem, known: List<MediaItem>): List<DeleteCopy> {
        val all = services()
        val copies = runSuspendCatching {
            withContext(Dispatchers.IO) {
                DeleteCopies(graph.homeRepository).resolve(item, known, graph.sources(graph.serverStore.read()))
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(DeleteCopy(item, DeleteReason.UNREAD))
        return CrossServerDelete(all::get).check(copies)
    }

    /** Delete the [ticked] (item keys) copies; announces the deleted ones. Never throws. */
    suspend fun run(copies: List<DeleteCopy>, ticked: Set<String>): DeleteOutcome {
        check(!graph.kids.active) { "not in Kids" } // (no menu offers it there: [canDelete])
        val all = services()
        val outcome = CrossServerDelete(all::get).run(copies, ticked)
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "delete ${outcome.summary} ${outcome.results.mapNotNull { it.error }}")
        val deleted = outcome.deleted
        if (deleted.isNotEmpty()) {
            _gone.update { it + deleted }
            TitleIndex.clear()
            graph.snapshot.update { s -> s?.let { DeleteEdit.apply(deleted, it) } }
            _changes.tryEmit(deleted)
        }
        return outcome
    }

    /** [snap] without anything deleted this session. */
    fun hide(snap: HomeSnapshot): HomeSnapshot = gone.value.let { if (it.isEmpty()) snap else DeleteEdit.apply(it, snap) }

    /** [list] without anything deleted this session. */
    fun hide(list: List<MergedTitle>): List<MergedTitle> = gone.value.let { if (it.isEmpty()) list else DeleteEdit.applyAll(it, list) }

    private suspend fun services(): Map<Server, DeleteService> {
        val sessions = graph.serverStore.read().sessions
        val identity = graph.identity()
        val plex = graph.plexClient()
        return synchronized(services) {
            services.keys.retainAll(sessions.toSet())
            sessions.associate { s ->
                s.server to services.getOrPut(s) {
                    // demo mode: fake servers that never touch the network or a disk (debug builds only)
                    if (DemoMode.active) DemoDeleteService(s.server)
                    else when (s) {
                        is PlexSession -> PlexDeleteService(identity, s, plex)
                        is JellyfinSession -> JellyfinDeleteService(identity, s)
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "LumenDelete"
        fun key(server: Server) = server.key
    }
}
