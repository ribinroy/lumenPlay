package com.ribin.lumenplay.core.watch

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The wire: paths, bodies, headers; the token never in an address. */
class SyncPlayClientTest {
    private val web = MockWebServer()
    @Before fun up() = web.start()
    @After fun down() = web.shutdown()

    private fun client(base: String = web.url("/jf").toString()) = SyncPlayClient(
        ClientIdentity("dev", "1"), JellyfinSession(Server(ServerKind.JELLYFIN, "s", "S"), base, TOKEN, "u"), "mia",
    )
    private fun json(s: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(s)

    @Test fun requests() = runBlocking {
        val c = client()
        suspend fun sent(path: String, body: String, call: suspend () -> Unit) {
            web.enqueue(MockResponse().setResponseCode(204))
            call()
            val r = web.takeRequest()
            assertEquals("POST /jf/SyncPlay/$path", "${r.method} ${r.path}")
            assertEquals(body, r.body.readUtf8())
            assertTrue(r.getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))
        }
        sent("New", """{"GroupName":"n"}""") { c.create("n") }
        sent("Join", """{"GroupId":"g"}""") { c.join("g") }
        sent("Leave", "{}") { c.leave() }
        sent("SetNewQueue", """{"PlayingQueue":["a","b"],"PlayingItemPosition":0,"StartPositionTicks":50000}""") { c.setQueue(listOf("a", "b"), 5.0) }
        sent("SetPlaylistItem", """{"PlaylistItemId":"p"}""") { c.setItem("p") }
        sent("NextItem", """{"PlaylistItemId":"p"}""") { c.next("p") }
        sent("Pause", "{}") { c.pause() }
        sent("Unpause", "{}") { c.unpause() }
        sent("Seek", """{"PositionTicks":15000000}""") { c.seek(1500.0) }
        sent("Ping", """{"Ping":12}""") { c.ping(12) }
        sent("Ready", """{"When":"2026-01-02T20:00:00.000Z","PositionTicks":10000,"IsPlaying":false,"PlaylistItemId":"p"}""") { c.report(true, 1767384000000.0, 1.0, false, "p") }
        sent("Buffering", """{"When":"2026-01-02T20:00:00.000Z","PositionTicks":10000,"IsPlaying":true,"PlaylistItemId":"p"}""") { c.report(false, 1767384000000.0, 1.0, true, "p") }
    }

    @Test fun answers() = runBlocking {
        val c = client()
        web.enqueue(json("""{"Name":"mia","Policy":{"SyncPlayAccess":"JoinGroups"}}"""))
        assertEquals(GroupAccess(create = false, join = true), c.access())
        web.enqueue(json("""[{"GroupId":"0A-b","GroupName":"n","State":"Paused","Participants":["jo"],"LastUpdatedAt":"2026-01-02T20:00:00.1234567Z"}]"""))
        assertEquals(listOf(GroupInfo("0ab", "n", GroupState.Paused, listOf("jo"), 1767384000123.0)), c.groups())
        web.enqueue(json("""{"RequestReceptionTime":"2026-01-02T20:00:00.0010000Z","ResponseTransmissionTime":"2026-01-02T20:00:00.0020000Z"}"""))
        assertEquals(1767384000001.0 to 1767384000002.0, c.time())
        web.enqueue(json("""{"Items":[{"Id":"e1"},{"Id":"e2"}]}"""))
        assertEquals(listOf("e1", "e2"), c.episodesFrom("show", "e1"))
        web.enqueue(MockResponse().setResponseCode(500))
        assertEquals(listOf("e1"), c.episodesFrom("show", "e1"))
    }

    private class Log : SocketEvents {
        val q = LinkedBlockingQueue<String>()
        override fun open(everyMs: Long) { q += "open $everyMs" }
        override fun message(m: GroupMessage?) { q += m?.javaClass?.simpleName ?: "other" }
        override fun down() { q += "down" }
        fun next(): String? = q.poll(5, TimeUnit.SECONDS)
    }

    @Test fun socket() {
        val heard = LinkedBlockingQueue<String>()
        web.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send("""{"MessageType":"ForceKeepAlive","Data":60}""") }
            override fun onMessage(webSocket: WebSocket, text: String) { heard += text; webSocket.close(1001, null) }
        }))
        val log = Log()
        val s = client().connect(log)
        assertEquals("open 30000", log.next())
        assertEquals("KeepAlive", log.next())
        s.keepAlive()
        assertEquals("""{"MessageType":"KeepAlive"}""", heard.poll(5, TimeUnit.SECONDS))
        assertEquals("down", log.next())
        val r = web.takeRequest()
        assertEquals("/jf/socket", r.path) // no token (nor anything else) in the address
        assertTrue(r.getHeader("Authorization")!!.contains(TOKEN))
    }

    @Test fun socketFollowsNoRedirect() {
        val other = MockWebServer().apply { start() }
        try {
            web.enqueue(MockResponse().setResponseCode(302).setHeader("Location", other.url("/socket")))
            val log = Log()
            client().connect(log)
            assertEquals("down", log.next())
            assertEquals(0, other.requestCount)
        } finally { other.shutdown() }
    }

    @Test fun socketNeverGoesOutInTheClearToAPublicHost() {
        val log = Log()
        client("http://jf.example.com").connect(log)
        assertEquals("down", log.next())
    }

    @Test fun closedByUsIsNotDown() {
        web.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send("""{"MessageType":"ForceKeepAlive","Data":60}""") }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }))
        val log = Log()
        val s = client().connect(log)
        log.next(); log.next()
        s.close()
        assertNull(log.q.poll(300, TimeUnit.MILLISECONDS))
        assertFalse("down" in log.q)
    }

    private companion object { const val TOKEN = "s3cret" }
}
