package com.ribin.lumenplay.data

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.library.WatchedChange
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first

/**
 * The card menu's "Mark as watched / unwatched" (Plex, Jellyfin and Emby): the write goes to
 * every server that has the title, each through its [com.ribin.lumenplay.core.library.LibrarySource]
 * (in demo mode the in-memory demo data). On success the local resume memory for it is
 * dropped (so the server's new state shows) and [changes] tells every screen to patch its
 * cards — Home also reloads, grids / Search / Details update the card in place.
 */
class WatchedWrites(private val graph: AppGraph) {
    private val _changes = MutableSharedFlow<WatchedChange>(extraBufferCapacity = 8)
    val changes: SharedFlow<WatchedChange> = _changes.asSharedFlow()

    /** The write outlives the screen that asked for it (the menu closes at once). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** [set] in the background; [onFailed] runs on the main thread if the server refused it. */
    fun request(item: MediaItem, played: Boolean, onFailed: () -> Unit) {
        scope.launch {
            val ok = runCatching { set(item, played) }.getOrDefault(false)
            if (!ok) withContext(Dispatchers.Main) { onFailed() }
        }
    }

    /**
     * Write [played] for [item] on EVERY server that has the title (TODO item 8's rule, as
     * Identify does): a card knows only the copies its row loaded, so the other servers'
     * copies are looked up first ([com.ribin.lumenplay.core.library.HomeRepository.copiesOf]).
     * Each server that took it patches the screens; true = every server took it.
     */
    suspend fun set(item: MediaItem, played: Boolean): Boolean {
        val servers = graph.serverStore.servers.first()
        val writable = servers.writable.toSet()
        val sources = graph.sources(servers).filter { it.server in writable || DemoMode.active }
        if (sources.none { it.server == item.server }) return false
        val copies = runSuspendCatching {
            val known = graph.snapshot.value?.find(item.key) ?: TitleIndex.find(item.key)
            graph.homeRepository.copiesOf(item, known, sources)
        }.getOrNull() ?: listOf(item) // (the lookup failed: the card's own server)
        val results = copies.map { c ->
            val src = sources.firstOrNull { it.server == c.server }
            val ok = src != null && src.setPlayed(c, played).isSuccess
            if (BuildConfig.DEV_LOGS) Log.i(TAG, "${if (played) "watched" else "unwatched"} ${c.server.kind} ${c.type} ok=$ok")
            if (ok) {
                val change = WatchedChange.of(c, played)
                graph.resume.forget { WatchedEdit.covers(change, it.item) }
                _changes.tryEmit(change)
            }
            ok
        }
        return results.all { it }
    }

    private companion object {
        const val TAG = "LumenWatched"
    }
}
