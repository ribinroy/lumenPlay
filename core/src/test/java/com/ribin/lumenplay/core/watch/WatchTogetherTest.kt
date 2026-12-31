package com.ribin.lumenplay.core.watch

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hub over a fake server, on virtual time (web test/watchTogether.test.ts "the hub"). */
@OptIn(ExperimentalCoroutinesApi::class)
class WatchTogetherTest {
    private val server = Server(ServerKind.JELLYFIN, "s", "Den")
    private val movie = MediaItem(server = server, id = "a1", type = MediaType.MOVIE, title = "Paper Lanterns")

    private inner class Rig(test: TestScope, access: GroupAccess = GroupAccess(true, true), joinFails: Boolean = false) {
        val calls = ArrayList<String>()
        val said = ArrayList<String>()
        lateinit var events: SocketEvents
        val scope = CoroutineScope(StandardTestDispatcher(test.testScheduler) + SupervisorJob())
        val clock = { test.testScheduler.currentTime.toDouble() + 1_000_000 }
        fun joined(state: GroupState = GroupState.Playing) =
            events.message(GroupMessage.Joined(GroupInfo("g", "n", state, listOf("mia"), clock() - 1)))
        val client = object : GroupClient {
            override val serverId = "s"
            override val userName = "mia"
            override suspend fun access() = access
            override suspend fun groups(): List<GroupInfo> { calls += "list"; return listOf(GroupInfo("g", "n", GroupState.Playing, listOf("jo"), 0.0)) }
            override suspend fun time() = clock() to clock()
            override suspend fun create(name: String) { calls += "create $name"; joined(GroupState.Idle) }
            override suspend fun join(groupId: String) {
                calls += "join $groupId"
                if (joinFails) events.message(GroupMessage.Error(GroupError.Gone)) else joined()
            }
            override suspend fun leave() { calls += "leave" }
            override suspend fun setQueue(ids: List<String>, startMs: Double) { calls += "queue ${ids.joinToString()} ${startMs.toLong()}" }
            override suspend fun setItem(playlistItemId: String) { calls += "item $playlistItemId" }
            override suspend fun next(playlistItemId: String) { calls += "next $playlistItemId" }
            override suspend fun pause() { calls += "pause" }
            override suspend fun unpause() { calls += "unpause" }
            override suspend fun seek(posMs: Double) { calls += "seek ${posMs.toLong()}" }
            override suspend fun ping(ms: Long) = Unit
            override suspend fun report(ready: Boolean, serverNow: Double, posMs: Double, playing: Boolean, playlistItemId: String) {
                calls += "${if (ready) "ready" else "buffering"} ${posMs.toLong()} $playing"
            }
            override suspend fun episodesFrom(seriesId: String, episodeId: String) = listOf(episodeId, "e2")
            override fun connect(events: SocketEvents): GroupSocket {
                calls += "connect"
                this@Rig.events = events
                events.open(30_000)
                return object : GroupSocket {
                    override fun keepAlive() { calls += "alive" }
                    override fun close() { calls += "close" }
                }
            }
        }
        var view = PlayerView(null, 5000.0, 600_000.0, playing = true, ready = true, canRate = true)
        val port = object : PlayerPort {
            override val item = movie
            override fun view() = view
            override fun play() { view = view.copy(playing = true); calls += "▶" }
            override fun pause() { view = view.copy(playing = false); calls += "‖" }
            override fun seek(ms: Long) { view = view.copy(posMs = ms.toDouble()); calls += "→$ms" }
            override fun rate(r: Float) { calls += "×$r" }
            override fun notice(text: String) { said += text }
            override fun open(item: MediaItem, startMs: Long) { calls += "open ${item.id}" }
            override fun close() { calls += "close player" }
        }
        val hub = WatchTogether(object : TogetherHost {
            override suspend fun clients() = listOf(client)
            override suspend fun item(serverId: String, id: String) = movie.copy(id = id)
            override fun openPlayer(item: MediaItem, startMs: Long) { calls += "player ${item.id} $startMs" }
            override fun say(text: String) { said += text }
        }, scope, clock)

        fun queue() = events.message(
            GroupMessage.Queue(GroupQueue("NewPlaylist", clock(), listOf(GroupQueueItem("a1", "p1"), GroupQueueItem("a2", "p2")), 0, 5000.0)),
        )
        /** What was called since the last time. */
        fun took(): List<String> = calls.toList().also { calls.clear() }
    }

    private fun rig(access: GroupAccess = GroupAccess(true, true), joinFails: Boolean = false, block: suspend TestScope.(Rig) -> Unit) = runTest {
        val r = Rig(this, access, joinFails)
        try { block(r) } finally { r.scope.cancel() }
    }

    private fun TestScope.go(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private val open = OpenGroup("s", GroupInfo("g", "n", GroupState.Playing, emptyList(), 0.0))

    @Test fun createsAGroupForWhatPlaysAndTheControlsGoToIt() = rig { r ->
        r.hub.attach(r.port)
        r.hub.create(movie) { 5000 }
        go(10)
        assertEquals(listOf("connect", "create mia · Paper Lanterns", "queue a1 5000"), r.took())
        assertEquals(GroupLink.ON, r.hub.state.value.link)
        r.queue()
        go(300)
        assertEquals(listOf("‖", "ready 5000 false"), r.took())
        assertEquals("a2", r.hub.state.value.nextId)
        assertTrue(r.hub.toggle()) // (it waits: play starts it without the others)
        assertTrue(r.hub.seek(9000))
        assertTrue(r.hub.next())
        assertTrue(r.hub.playItem(movie.copy(id = "a2"), 0))
        assertTrue(r.hub.playItem(movie.copy(id = "zz"), 0))
        assertEquals(listOf("unpause", "seek 9000", "next p1", "item p2", "queue zz 0"), r.took())
        r.hub.detach(r.port) // the player closed
        go(1)
        assertEquals(listOf("leave", "close"), r.took())
        assertFalse(r.hub.active)
    }

    @Test fun joinsOpensThePlayerAndJoinsAgainAfterADrop() = rig { r ->
        r.hub.refresh()
        assertEquals(1, r.hub.state.value.groups.size)
        r.hub.join(r.hub.state.value.groups[0])
        go(10)
        r.queue()
        go(10)
        assertEquals(listOf("list", "connect", "join g", "player a1 5000"), r.took())
        r.hub.attach(r.port)
        go(1200)
        r.took()
        r.events.down()
        go(1)
        assertEquals(GroupLink.RECONNECTING, r.hub.state.value.link)
        assertEquals(listOf(WatchTogether.LOST), r.said)
        assertTrue(r.hub.toggle()) // no request while away
        assertEquals(listOf("close"), r.took().filter { it != "‖" })
        go(600)
        assertTrue("join g" in r.took())
        assertEquals(GroupLink.ON, r.hub.state.value.link)
        assertEquals(WatchTogether.BACK, r.said.last())
    }

    @Test fun aSilentConnectionIsDead() = rig { r ->
        r.hub.join(open)
        go(10)
        go(30_000)
        assertTrue("alive" in r.took())
        r.events.message(null) // any word will do
        go(29_000)
        assertEquals(GroupLink.ON, r.hub.state.value.link)
        go(12_000) // the next KeepAlive stays unanswered: gone, and joined again
        assertTrue("join g" in r.took())
        assertTrue(WatchTogether.LOST in r.said)
    }

    @Test fun aGroupThatIsGone() = rig(joinFails = true) { r ->
        r.hub.attach(r.port)
        r.hub.join(open)
        go(10)
        assertFalse(r.hub.active)
        assertEquals(listOf(WatchTogether.JOIN_FAILED), r.said)
        assertFalse("‖" in r.calls)
    }

    @Test fun leavingWhileItStillStarts() = rig { r ->
        r.hub.create(movie) { 0 }
        r.hub.leave()
        go(10)
        assertFalse(r.hub.active)
        assertEquals(emptyList<String>(), r.took())
    }

    @Test fun whoMayNotJoinIsOfferedNothing() = rig(access = GroupAccess(false, false)) { r ->
        r.hub.refresh()
        assertEquals(emptyList<OpenGroup>(), r.hub.state.value.groups)
        assertEquals(emptyList<String>(), r.took())
        assertNull(r.hub.state.value.offer(listOf(movie)))
    }

    @Test fun joinOnlyIsOfferedOnlyWithAGroupOpen() = rig(access = GroupAccess(false, true)) { r ->
        r.hub.prime()
        assertNull(r.hub.state.value.offer(listOf(movie)))
        r.hub.refresh()
        val plex = movie.copy(server = Server(ServerKind.PLEX, "p", "Plex"))
        assertEquals(movie, r.hub.state.value.offer(listOf(plex, movie))) // the Jellyfin copy
        assertNull(r.hub.state.value.offer(listOf(plex)))
    }

    @Test fun looksGroupsUpOnlyWhileFollowed() = rig { r ->
        val job = launch { r.hub.follow() }
        go(61_000)
        assertEquals(listOf("list", "list", "list"), r.took())
        job.cancel()
        go(120_000)
        assertEquals(emptyList<String>(), r.took())
    }

    @Test fun aGroupWithoutATitleGetsWhatIsOpenedHere() = rig { r ->
        r.hub.join(open.copy(info = open.info.copy(state = GroupState.Idle)))
        go(1)
        r.joined(GroupState.Idle)
        r.view = r.view.copy(ready = false)
        r.hub.attach(r.port)
        go(300)
        r.took()
        assertFalse(r.hub.toggle())
        assertFalse(r.hub.seek(1))
        r.view = r.view.copy(ready = true)
        go(500)
        assertEquals(listOf("queue a1 5000"), r.took())
    }

    @Test fun groupNames() {
        assertEquals("mia · Northern Static", WatchTogether.groupName("mia", movie.copy(type = MediaType.EPISODE, title = "Pilot", seriesTitle = "Northern Static")))
        assertEquals(60, WatchTogether.groupName("mia", movie.copy(title = "x".repeat(90))).length)
    }
}
