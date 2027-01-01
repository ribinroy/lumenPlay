package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.watch.CommandName
import com.ribin.lumenplay.core.watch.GroupAccess
import com.ribin.lumenplay.core.watch.GroupClient
import com.ribin.lumenplay.core.watch.GroupCommand
import com.ribin.lumenplay.core.watch.GroupInfo
import com.ribin.lumenplay.core.watch.GroupMessage
import com.ribin.lumenplay.core.watch.GroupQueue
import com.ribin.lumenplay.core.watch.GroupQueueItem
import com.ribin.lumenplay.core.watch.GroupSocket
import com.ribin.lumenplay.core.watch.GroupState
import com.ribin.lumenplay.core.watch.SocketEvents
import com.ribin.lumenplay.core.watch.SyncProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Demo mode's SyncPlay group: fictional members and no server — it answers as Jellyfin's would
 * (Waiting until the player is ready, then everyone starts half a second later). `--ez demo_together
 * true`: a group is already open (Home offers it). The web demo's demoGroup.ts.
 */
class DemoGroupClient(private val scope: CoroutineScope) : GroupClient {
    override val serverId: String = DemoCatalog.jellyfinServer.id
    override val userName = "Robin"
    private var events: SocketEvents? = null
    private var inside = false
    private var pos = 0.0
    private var from = 0.0
    private var playing = false
    private var resume = true
    private var seq = 0

    private fun now() = System.currentTimeMillis().toDouble()
    private fun entry() = "e$seq"
    private fun tell(m: GroupMessage) { events?.message(m) }

    override suspend fun access() = GroupAccess(create = true, join = true)
    override suspend fun groups(): List<GroupInfo> =
        if (DemoMode.openGroup && !inside) listOf(GroupInfo("demo", NAME, GroupState.Playing, listOf("Mia", "Jonas"), 0.0)) else emptyList()
    override suspend fun time(): Pair<Double, Double> = now().let { it to it }
    override suspend fun ping(ms: Long) = Unit
    override suspend fun episodesFrom(seriesId: String, episodeId: String) = listOf(episodeId)

    override fun connect(events: SocketEvents): GroupSocket {
        this.events = events
        scope.launch { delay(LATENCY_MS); events.open(30_000) }
        return object : GroupSocket {
            override fun keepAlive() { tell(GroupMessage.KeepAlive(60)) }
            override fun close() { this@DemoGroupClient.events = null }
        }
    }

    override suspend fun create(name: String) {
        delay(LATENCY_MS)
        enter(name, GroupState.Idle, listOf(userName))
        scope.launch { delay(3500); if (inside) tell(GroupMessage.UserJoined("Mia")) }
    }

    override suspend fun join(groupId: String) {
        delay(LATENCY_MS)
        enter(NAME, GroupState.Playing, listOf("Mia", "Jonas", userName))
        TITLE?.let { queue(it.id, 41 * 60_000.0) }
    }

    private fun enter(name: String, state: GroupState, people: List<String>) {
        inside = true
        tell(GroupMessage.Joined(GroupInfo("demo", name, state, people, now())))
    }

    override suspend fun leave() { inside = false; events = null }

    private fun queue(id: String, startMs: Double) {
        seq++
        pos = startMs
        playing = false
        resume = true
        tell(GroupMessage.State(GroupState.Waiting, "Play"))
        tell(GroupMessage.Queue(GroupQueue("NewPlaylist", now(), listOf(GroupQueueItem(SyncProtocol.guid(id), entry())), 0, startMs)))
    }

    private fun command(name: CommandName, at: Double = now()) = tell(GroupMessage.Command(GroupCommand("demo", entry(), at, pos, name, now())))
    private fun start() { playing = true; from = now() + 500; command(CommandName.Unpause, from) }

    override suspend fun setQueue(ids: List<String>, startMs: Double) { delay(LATENCY_MS); queue(ids.first(), startMs) }
    override suspend fun setItem(playlistItemId: String) = Unit
    override suspend fun next(playlistItemId: String) = Unit
    override suspend fun pause() {
        delay(LATENCY_MS)
        if (playing) pos += max(0.0, now() - from)
        playing = false
        resume = false
        command(CommandName.Pause)
        tell(GroupMessage.State(GroupState.Paused, "Pause"))
    }
    override suspend fun unpause() {
        delay(LATENCY_MS)
        if (playing) return
        resume = true
        start()
        tell(GroupMessage.State(GroupState.Playing, "Unpause"))
    }
    override suspend fun seek(posMs: Double) {
        delay(LATENCY_MS)
        resume = playing || resume
        playing = false
        pos = posMs
        command(CommandName.Seek)
        tell(GroupMessage.State(GroupState.Waiting, "Seek"))
    }
    override suspend fun report(ready: Boolean, serverNow: Double, posMs: Double, playing: Boolean, playlistItemId: String) {
        delay(LATENCY_MS)
        if (!ready || this.playing) return
        if (resume) { start(); tell(GroupMessage.State(GroupState.Playing, "Ready")) }
        else { command(CommandName.Pause); tell(GroupMessage.State(GroupState.Paused, "Ready")) }
    }

    companion object {
        private const val LATENCY_MS = 60L
        private const val NAME = "Mia · Paper Lanterns"
        private val TITLE: MediaItem? by lazy { DemoCatalog.data[ServerKind.JELLYFIN]?.movies?.firstOrNull { it.title == "Paper Lanterns" } }

        /** A Jellyfin demo title by its id (as the queue spells it). */
        fun item(id: String): MediaItem? = DemoCatalog.data[ServerKind.JELLYFIN]?.byId?.values?.firstOrNull { SyncProtocol.guid(it.id) == SyncProtocol.guid(id) }
    }
}
