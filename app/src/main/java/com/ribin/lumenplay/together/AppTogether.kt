package com.ribin.lumenplay.together

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.watch.GroupClient
import com.ribin.lumenplay.core.watch.SyncPlayClient
import com.ribin.lumenplay.core.watch.TogetherHost
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.demo.DemoGroupClient
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The app's one [WatchTogether] (web watchTogether/appHub.ts): its Jellyfin servers, the player it
 * opens and notices over whatever page is up ([opens] / [notices], see ui/together), out of the
 * group when the app leaves the screen.
 */
class AppTogether(private val graph: AppGraph) : TogetherHost {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val hub = WatchTogether(this, scope)

    /** Open the player on [item]; [start]: and make it a new group (Details → Watch together). */
    data class Open(val item: MediaItem, val startMs: Long, val start: Boolean)

    val opens = MutableSharedFlow<Open>(extraBufferCapacity = 4)
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val demo by lazy { DemoGroupClient(scope) }
    private var left = false

    init {
        // Kids started / left, or its setup has been read
        scope.launch { graph.kids.state.map { blocked() }.distinctUntilChanged().collect { left = false; hub.blockChanged() } }
        // another profile / sign-in: what the user before could do or see is no longer true
        scope.launch {
            runSuspendCatching {
                graph.serverStore.servers.map { s -> s.configs.filterIsInstance<JellyfinConfig>().map { it.baseUrl to it.token } }
                    .distinctUntilChanged().drop(1).collect { hub.forget() }
            }
        }
    }

    private suspend fun configs(): List<JellyfinConfig> = graph.serverStore.read().configs.filterIsInstance<JellyfinConfig>()

    override suspend fun clients(): List<GroupClient> {
        if (DemoMode.active) return listOf(demo)
        val id = graph.identity()
        return configs().map { SyncPlayClient(id, it.toSession(), it.userName) }
    }

    override suspend fun item(serverId: String, id: String): MediaItem? {
        if (DemoMode.active) return DemoGroupClient.item(id)
        val c = configs().firstOrNull { it.serverId == serverId } ?: return null
        return graph.jellyfinClient().item(c.toSession(), id).getOrNull()
    }

    override fun openPlayer(item: MediaItem, startMs: Long) { opens.tryEmit(Open(item, startMs, start = false)) }
    override fun say(text: String) { notices.tryEmit(text) }

    /** Kids is on; until its setup has been read from disk it counts as on, as everywhere. */
    override fun blocked(): Boolean = graph.kids.activeOrUnknown

    /** Details → Watch together: play [item] and invite the others. */
    fun start(item: MediaItem, startMs: Long) { if (!blocked()) opens.tryEmit(Open(item, startMs, start = true)) }

    /** The app is no longer on the screen: nothing plays, so out of the group. */
    fun background() { if (hub.active) { left = true; hub.leave() } }
    fun foreground() { if (left) { left = false; hub.say(WatchTogether.LEFT) } }
}
