package com.ribin.lumenplay.core.net

import com.ribin.lumenplay.core.ArtworkUrls
import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.StreamHttp
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * OkHttp drops `Authorization` on a redirect that changes scheme, host or port. Jellyfin with
 * legacy authorization off reads only `Authorization`, so [JellyfinAuthRedirect] puts it back on
 * hops the token may go to. "localhost:<a>" is the configured server; "localhost:<b>" is the same
 * server on another port (as an http → https move would be); "127.0.0.1:<b>" is another host.
 * B is a legacy-off fake: 401 unless `Authorization` carries the token.
 */
class JellyfinAuthRedirectTest {
    private lateinit var a: MockWebServer
    private lateinit var b: MockWebServer

    @Before fun setUp() {
        val lo = InetAddress.getByName("127.0.0.1")
        a = MockWebServer().apply { start(lo, 0) }
        b = MockWebServer().apply { start(lo, 0) }
        b.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.getHeader("Authorization")?.contains("Token=\"$TOKEN\"") == true) {
                    MockResponse().setBody("""{"Name":"Ann","Id":"u1"}""")
                } else MockResponse().setResponseCode(401)
        }
        TokenHosts.setServers(emptyList())
    }

    @After fun tearDown() {
        a.shutdown(); b.shutdown()
        TokenHosts.setServers(emptyList())
    }

    private fun aUrl(path: String): HttpUrl = a.url(path).newBuilder().host("localhost").build()
    /** The same server on another port (stands in for its https address). */
    private fun bSameHost(path: String): HttpUrl = b.url(path).newBuilder().host("localhost").build()
    /** Another host. */
    private fun bOtherHost(path: String): HttpUrl = b.url(path).newBuilder().host("127.0.0.1").build()

    private fun redirectTo(url: HttpUrl) {
        a.enqueue(MockResponse().setResponseCode(301).setHeader("Location", url.toString()))
    }

    private fun takeB(): RecordedRequest = requireNotNull(b.takeRequest(2, TimeUnit.SECONDS)) { "B saw no request" }
    private fun base() = aUrl("/").toString().trimUrl()
    private fun status(client: OkHttpClient, req: Request) = client.newCall(req).execute().use { it.code }

    @Test fun browseFollowsARedirectToTheSameServer() = runTest {
        redirectTo(bSameHost("/Users/Me"))
        val user = JellyfinClient(Fixtures.IDENTITY).me(Fixtures.jellyfinSession(base())).getOrThrow()
        assertEquals("Ann", user.name)
        assertTrue(a.takeRequest().getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))
        val r = takeB()
        assertEquals(r.getHeader("X-Emby-Authorization"), r.getHeader("Authorization"))
    }

    @Test fun streamFollowsARedirectToTheSameServer() {
        redirectTo(bSameHost("/Videos/1/stream"))
        val client = StreamHttp.client(Fixtures.jellyfinSession(base()), Fixtures.IDENTITY)
        assertEquals(200, status(client, Request.Builder().url(aUrl("/Videos/1/stream")).build()))
        assertTrue(takeB().getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))
    }

    @Test fun imageFollowsARedirectToTheSameServer() {
        redirectTo(bSameHost("/Items/1/Images/Primary"))
        val img = ArtworkUrls.request(Fixtures.jellyfinSession(base()), Artwork("/Items/1/Images/Primary"), 300, 450)!!
        val req = Request.Builder().url(img.url).apply { img.headers.forEach { (k, v) -> header(k, v) } }.build()
        assertEquals(200, status(Http.images, req))
        assertTrue(takeB().getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))
    }

    @Test fun aRedirectToAnotherHostStillDropsEverything() {
        redirectTo(bOtherHost("/Users/Me"))
        val req = Request.Builder().url(aUrl("/Users/Me")).jellyfinHeaders(Fixtures.IDENTITY, TOKEN, ServerKind.JELLYFIN).build()
        assertEquals(401, status(Http.client, req))
        val r = takeB()
        assertNull(r.getHeader("Authorization"))
        assertNull(r.getHeader("X-Emby-Authorization"))
        assertNull(r.getHeader("X-Emby-Token"))
    }

    @Test fun anotherConfiguredJellyfinServerDoesNotGetIt() {
        TokenHosts.setServers(listOf(ServerKind.JELLYFIN to base(), ServerKind.JELLYFIN to bOtherHost("/").toString()))
        redirectTo(bOtherHost("/Videos/1/stream"))
        val client = StreamHttp.client(Fixtures.jellyfinSession(base()), Fixtures.IDENTITY)
        assertEquals(401, status(client, Request.Builder().url(aUrl("/Videos/1/stream")).build()))
        assertNull(takeB().getHeader("Authorization"))
    }

    @Test fun embyIsUnaffected() {
        redirectTo(bSameHost("/Users/Me"))
        val emby = JellyfinSession(Fixtures.EMBY, base(), TOKEN, "user-1")
        val req = Request.Builder().url(aUrl("/Users/Me")).jellyfinHeaders(Fixtures.IDENTITY, TOKEN, ServerKind.EMBY).build()
        status(Http.client, req)
        val stream = StreamHttp.client(emby, Fixtures.IDENTITY)
        redirectTo(bSameHost("/Videos/1/stream"))
        status(stream, Request.Builder().url(aUrl("/Videos/1/stream")).build())
        repeat(2) {
            val r = takeB()
            assertNull(r.getHeader("Authorization"))
            // the same-server hop keeps Emby's own headers
            assertEquals(TOKEN, r.getHeader("X-Emby-Token"))
        }
    }

    @Test fun otherAuthorizationSchemesAreNotReAdded() {
        // e.g. the updater's GitHub API call: OkHttp's own drop stands
        redirectTo(bSameHost("/asset"))
        status(Http.client, Request.Builder().url(aUrl("/release")).header("Authorization", "Bearer gh").header("X-Emby-Token", TOKEN).build())
        assertNull(takeB().getHeader("Authorization"))
    }

    @Test fun everySharedClientCarriesIt() {
        assertTrue(JellyfinAuthRedirect in Http.client.networkInterceptors)
        assertTrue(JellyfinAuthRedirect in Http.images.networkInterceptors)
        assertTrue(JellyfinAuthRedirect in StreamHttp.client(Fixtures.jellyfinSession(), Fixtures.IDENTITY).networkInterceptors)
        // after the guards: it sees what they let through
        val order = Http.client.networkInterceptors
        assertTrue(order.indexOf(TokenRedirectGuard) < order.indexOf(JellyfinAuthRedirect))
        assertTrue(order.indexOf(CleartextGuard) < order.indexOf(JellyfinAuthRedirect))
    }
}
