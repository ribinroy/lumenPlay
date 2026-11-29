package com.ribin.lumenplay.data

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.library.WatchedChange
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.model.MediaItem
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
 * The card menu's "Mark as watched / unwatched" (Jellyfin / Emby only; Plex stays read-only):
 * the write goes to the item's own server through its [com.ribin.lumenplay.core.library.LibrarySource]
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

    /** Write [played] for [item]. True = the server took it. */
    suspend fun set(item: MediaItem, played: Boolean): Boolean {
        val servers = graph.serverStore.servers.first()
        val src = graph.sources(servers).firstOrNull { it.server.kind == item.server.kind && it.server.id == item.server.id }
            ?: return false
        val ok = src.setPlayed(item, played).isSuccess
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "${if (played) "watched" else "unwatched"} ${item.server.kind} ${item.type} ok=$ok")
        if (!ok) return false
        val change = WatchedChange.of(item, played)
        graph.resume.forget { WatchedEdit.covers(change, it.item) }
        _changes.tryEmit(change)
        return true
    }

    private companion object {
        const val TAG = "LumenWatched"
    }
}
