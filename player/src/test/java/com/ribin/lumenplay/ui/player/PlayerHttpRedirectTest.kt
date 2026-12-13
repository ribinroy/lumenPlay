package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.StreamHttp
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * The player's OkHttp client (built like PlayerViewModel.newEngine: StreamHttp.client + the
 * per-stream [PlayerHttp.headersFor] interceptor; ExoPlayer's OkHttpDataSource reads through it)
 * must not carry the tokens onto a redirect to another host. "localhost" = the server,
 * "127.0.0.1" = somewhere else.
 */
class PlayerHttpRedirectTest {
    private lateinit var a: MockWebServer
    private lateinit var b: MockWebServer
    private val identity = ClientIdentity(deviceId = "test-device", version = "0.1.0")

    @Before fun setUp() {
        val lo = InetAddress.getByName("127.0.0.1")
        a = MockWebServer().apply { start(lo, 0) }
        b = MockWebServer().apply { start(lo, 0) }
    }

    @After fun tearDown() { a.shutdown(); b.shutdown() }

    private fun aUrl(path: String): HttpUrl = a.url(path).newBuilder().host("localhost").build()
    private fun bUrl(path: String): HttpUrl = b.url(path).newBuilder().host("127.0.0.1").build()
    private fun base() = aUrl("/").toString().trimEnd('/')

    private fun play(session: ServerSession, path: String) {
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", bUrl("/cdn/video.mkv").toString()))
        b.enqueue(MockResponse().setBody("ok"))
        val client = StreamHttp.client(session, identity).newBuilder()
            .addInterceptor(PlayerHttp.headersFor({ session.baseUrl }, { mapOf("X-Plex-Session-Identifier" to "s1") }))
            .build()
        client.newCall(Request.Builder().url(aUrl(path)).build()).execute().close()
    }

    @Test fun plexStreamRedirectDropsTheToken() {
        play(PlexSession(Server(ServerKind.PLEX, "m", "P"), base(), TOKEN), "/library/parts/1/file.mkv")
        assertEquals(TOKEN, a.takeRequest().getHeader("X-Plex-Token"))
        val r = requireNotNull(b.takeRequest(2, TimeUnit.SECONDS))
        assertNull(r.getHeader("X-Plex-Token"))
        assertEquals("/cdn/video.mkv", r.path)
    }

    @Test fun jellyfinStreamRedirectDropsTheToken() {
        play(JellyfinSession(Server(ServerKind.JELLYFIN, "j", "J"), base(), TOKEN, "u"), "/Videos/1/stream")
        assertEquals(TOKEN, a.takeRequest().getHeader("X-Emby-Token"))
        val r = requireNotNull(b.takeRequest(2, TimeUnit.SECONDS))
        assertNull(r.getHeader("X-Emby-Token"))
        assertNull(r.getHeader("X-Emby-Authorization"))
    }

    @Test fun jellyfinStreamRedirectToTheSameServerKeepsAuthorization() {
        // OkHttp drops Authorization when the port (or scheme) changes; legacy-off Jellyfin needs it
        val sameServer = b.url("/Videos/1/stream").newBuilder().host("localhost").build()
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", sameServer.toString()))
        b.enqueue(MockResponse().setBody("ok"))
        val session = JellyfinSession(Server(ServerKind.JELLYFIN, "j", "J"), base(), TOKEN, "u")
        val client = StreamHttp.client(session, identity).newBuilder()
            .addInterceptor(PlayerHttp.headersFor({ session.baseUrl }, { emptyMap() }))
            .build()
        client.newCall(Request.Builder().url(aUrl("/Videos/1/stream")).build()).execute().close()
        a.takeRequest()
        val r = requireNotNull(b.takeRequest(2, TimeUnit.SECONDS))
        assertEquals(true, r.getHeader("Authorization")?.contains("Token=\"$TOKEN\""))
    }

    private companion object { const val TOKEN = "SECRET-PLAYER-TOKEN" }
}
