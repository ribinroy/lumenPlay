package com.ribin.lumenplay.core.net

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.StreamHttp
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * A redirect to ANOTHER host must not carry the server tokens (headers or query). Two
 * MockWebServers on different host names: "localhost" (the configured server) and "127.0.0.1"
 * (somewhere else). Same-host redirects keep them.
 */
class TokenRedirectTest {
    private lateinit var a: MockWebServer
    private lateinit var b: MockWebServer

    @Before fun setUp() {
        val lo = InetAddress.getByName("127.0.0.1")
        a = MockWebServer().apply { start(lo, 0) }
        b = MockWebServer().apply { start(lo, 0) }
        TokenHosts.setServers(emptyList())
    }

    @After fun tearDown() {
        a.shutdown(); b.shutdown()
        TokenHosts.setServers(emptyList())
    }

    /** Server A as "localhost" (the configured server). */
    private fun aUrl(path: String): HttpUrl = a.url(path).newBuilder().host("localhost").build()
    /** Server B as "127.0.0.1": another host. */
    private fun bUrl(path: String): HttpUrl = b.url(path).newBuilder().host("127.0.0.1").build()

    private fun redirectAToB(path: String = "/elsewhere") {
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", bUrl(path).toString()))
        b.enqueue(MockResponse().setBody("ok"))
    }

    private fun takeB(): RecordedRequest = requireNotNull(b.takeRequest(2, TimeUnit.SECONDS)) { "B saw no request" }

    private fun assertNoTokens(r: RecordedRequest) {
        assertNull(r.getHeader("X-Plex-Token"))
        assertNull(r.getHeader("X-Emby-Token"))
        assertNull(r.getHeader("X-Emby-Authorization"))
        assertNull(r.getHeader("Authorization"))
        assertTrue("token in ${r.requestUrl}", r.requestUrl?.toString()?.contains(TOKEN) != true)
    }

    private fun get(client: OkHttpClient, req: Request) = client.newCall(req).execute().use { it.body?.string() }

    @Test fun apiHeadersAreNotSentToAnotherHost() {
        redirectAToB()
        get(Http.client, Request.Builder().url(aUrl("/library/sections")).header("X-Plex-Token", TOKEN).build())
        assertEquals(TOKEN, a.takeRequest().getHeader("X-Plex-Token"))
        assertNoTokens(takeB())
    }

    @Test fun jellyfinHeadersAreNotSentToAnotherHost() {
        redirectAToB()
        get(Http.client, Request.Builder().url(aUrl("/Users/Me")).jellyfinHeaders(Fixtures.IDENTITY, TOKEN, ServerKind.JELLYFIN).build())
        val first = a.takeRequest()
        assertEquals(TOKEN, first.getHeader("X-Emby-Token"))
        assertTrue(first.getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))
        val r = takeB()
        assertNoTokens(r)
        // the request itself still goes through (only the tokens are dropped)
        assertEquals("/elsewhere", r.path)
    }

    @Test fun plexClientCallIsCovered() = runTest {
        a.enqueue(MockResponse().setResponseCode(301).setHeader("Location", bUrl("/identity").toString()))
        b.enqueue(MockResponse().setBody("""{"MediaContainer":{"machineIdentifier":"m1"}}"""))
        PlexClient(Fixtures.IDENTITY).identify(aUrl("/").toString(), TOKEN)
        assertEquals(TOKEN, a.takeRequest().getHeader("X-Plex-Token"))
        assertNoTokens(takeB())
    }

    @Test fun streamClientHeadersAreNotSentToAnotherHost() {
        redirectAToB("/video.mkv")
        val client = StreamHttp.client(Fixtures.plexSession(aUrl("/").toString().trimUrl()), Fixtures.IDENTITY)
        get(client, Request.Builder().url(aUrl("/library/parts/1/file.mkv")).build())
        assertEquals(TOKEN, a.takeRequest().getHeader("X-Plex-Token"))
        assertNoTokens(takeB())
    }

    @Test fun jellyfinStreamClientHeadersAreNotSentToAnotherHost() {
        redirectAToB("/video.mkv")
        val client = StreamHttp.client(Fixtures.jellyfinSession(aUrl("/").toString().trimUrl()), Fixtures.IDENTITY)
        get(client, Request.Builder().url(aUrl("/Videos/1/stream")).build())
        assertEquals(TOKEN, a.takeRequest().getHeader("X-Emby-Token"))
        assertNoTokens(takeB())
    }

    @Test fun onlyMediaBrowserAuthorizationCountsAsAServerToken() {
        assertTrue(TokenRedirectGuard.isJellyfinAuthorization("MediaBrowser Client=\"LumenPlay\", Token=\"t\""))
        assertTrue(TokenRedirectGuard.isJellyfinAuthorization("mediabrowser Token=\"t\""))
        assertTrue(TokenRedirectGuard.isJellyfinAuthorization("Emby Token=\"t\""))
        assertFalse(TokenRedirectGuard.isJellyfinAuthorization("Bearer ghp_abc"))
        assertFalse(TokenRedirectGuard.isJellyfinAuthorization("token ghp_abc"))
        assertFalse(TokenRedirectGuard.isJellyfinAuthorization(null))
    }

    @Test fun tokenQueryEchoedIntoAnotherHostIsDropped() {
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", bUrl("/x?X-Plex-Token=$TOKEN&api_key=$TOKEN&ApiKey=$TOKEN&keep=1").toString()))
        b.enqueue(MockResponse().setBody("ok"))
        get(Http.client, Request.Builder().url(aUrl("/a")).header("X-Plex-Token", TOKEN).build())
        a.takeRequest()
        val r = takeB()
        assertNoTokens(r)
        assertEquals("1", r.requestUrl?.queryParameter("keep"))
    }

    @Test fun sameHostRedirectKeepsTokens() {
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", aUrl("/moved").toString()))
        a.enqueue(MockResponse().setBody("ok"))
        get(Http.client, Request.Builder().url(aUrl("/a")).header("X-Plex-Token", TOKEN).header("X-Emby-Token", TOKEN).build())
        a.takeRequest()
        val r = a.takeRequest()
        assertEquals("/moved", r.path)
        assertEquals(TOKEN, r.getHeader("X-Plex-Token"))
        assertEquals(TOKEN, r.getHeader("X-Emby-Token"))
    }

    @Test fun redirectToAnotherConfiguredServerDropsTheToken() {
        // "127.0.0.1" is the configured Plex server: a Jellyfin token never goes there
        TokenHosts.setServers(listOf(ServerKind.JELLYFIN to aUrl("/").toString(), ServerKind.PLEX to "http://127.0.0.1:32400"))
        redirectAToB()
        get(Http.client, Request.Builder().url(aUrl("/a")).header("X-Emby-Token", TOKEN).build())
        a.takeRequest()
        assertNoTokens(takeB())
    }

    @Test fun plexTokenDoesNotFollowFromAnotherServersHostToThePlexServer() {
        // "localhost" is the Jellyfin server, "127.0.0.1" the Plex one: a Plex token sent to
        // Jellyfin's host (and redirected) isn't Plex's to forward
        TokenHosts.setServers(listOf(ServerKind.JELLYFIN to aUrl("/").toString(), ServerKind.PLEX to "http://127.0.0.1:32400"))
        redirectAToB()
        get(Http.client, Request.Builder().url(aUrl("/a")).header("X-Plex-Token", TOKEN).build())
        a.takeRequest()
        assertNoTokens(takeB())
    }

    @Test fun directRequestToTheSameHostIsUntouched() {
        a.enqueue(MockResponse().setBody("ok"))
        get(Http.client, Request.Builder().url(aUrl("/a?X-Plex-Token=$TOKEN")).header("X-Plex-Token", TOKEN).build())
        val r = a.takeRequest()
        assertEquals(TOKEN, r.getHeader("X-Plex-Token"))
        assertEquals(TOKEN, r.requestUrl?.queryParameter("X-Plex-Token"))
    }

    @Test fun requestsWithoutTokensAreUntouched() {
        // e.g. the updater: github.com -> objects.githubusercontent.com with signed query params
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", bUrl("/asset?token=sig&X-Amz-Signature=s").toString()))
        b.enqueue(MockResponse().setBody("ok"))
        get(Http.client, Request.Builder().url(aUrl("/release")).header("Accept", "application/octet-stream").build())
        a.takeRequest()
        val r = takeB()
        assertEquals("sig", r.requestUrl?.queryParameter("token"))
        assertEquals("s", r.requestUrl?.queryParameter("X-Amz-Signature"))
        assertEquals("application/octet-stream", r.getHeader("Accept"))
    }

    // ── allow-list (MockWebServer can't be *.plex.direct / plex.tv) ──

    @Test fun plexTokensMayGoToPlexDirectAndPlexTv() {
        val origin = "192.168.0.5"
        assertTrue(TokenHosts.allows(TokenFamily.PLEX, "192-168-0-5.0123456789abcdef.plex.direct", origin))
        assertTrue(TokenHosts.allows(TokenFamily.PLEX, "plex.tv", origin))
        assertTrue(TokenHosts.allows(TokenFamily.PLEX, "clients.plex.tv", origin))
        assertTrue(TokenHosts.allows(TokenFamily.PLEX, "PLEX.TV.", origin))
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "evilplex.tv", origin))
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "plex.tv.example.com", origin))
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "plex.direct", origin))
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "sso.example.com", origin))
    }

    @Test fun jellyfinTokensDoNotGoToPlexHosts() {
        assertFalse(TokenHosts.allows(TokenFamily.JELLYFIN, "192-168-0-5.0123456789abcdef.plex.direct", "192.168.0.5"))
        assertFalse(TokenHosts.allows(TokenFamily.JELLYFIN, "plex.tv", "192.168.0.5"))
    }

    @Test fun configuredServerHostsAreScopedPerServerAndFamily() {
        TokenHosts.setServers(listOf(
            ServerKind.PLEX to "http://192.168.0.5:32400/",
            ServerKind.JELLYFIN to " https://jf.example.com/jellyfin ",
            ServerKind.EMBY to "http://192.168.0.9:8096",
        ))
        // the origin is always allowed
        assertTrue(TokenHosts.allows(TokenFamily.JELLYFIN, "Other.Host", "other.host"))
        // Plex token: to the Plex server from plex.tv / plex.direct, not from another server's host
        assertTrue(TokenHosts.allows(TokenFamily.PLEX, "192.168.0.5", "plex.tv"))
        assertTrue(TokenHosts.allows(TokenFamily.PLEX, "192.168.0.5", "192-168-0-5.0123456789abcdef.plex.direct"))
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "192.168.0.5", "jf.example.com"))
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "jf.example.com", "192.168.0.5"))
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "192.168.0.9", "192.168.0.5"))
        // Jellyfin / Emby tokens: never to another configured server
        assertFalse(TokenHosts.allows(TokenFamily.JELLYFIN, "jf.example.com", "192.168.0.30"))
        assertFalse(TokenHosts.allows(TokenFamily.JELLYFIN, "jf.example.com", "192.168.0.9"))
        assertFalse(TokenHosts.allows(TokenFamily.JELLYFIN, "192.168.0.9", "jf.example.com"))
        assertFalse(TokenHosts.allows(TokenFamily.JELLYFIN, "192.168.0.5", "jf.example.com"))
        assertFalse(TokenHosts.allows(TokenFamily.JELLYFIN, "auth.example.com", "jf.example.com"))
        TokenHosts.setServers(emptyList())
        assertFalse(TokenHosts.allows(TokenFamily.PLEX, "192.168.0.5", "plex.tv"))
    }

    @Test fun everySharedClientCarriesTheGuard() {
        assertTrue(TokenRedirectGuard in Http.client.networkInterceptors)
        assertTrue(TokenRedirectGuard in Http.probe.networkInterceptors)
        val stream = StreamHttp.client(Fixtures.plexSession(), Fixtures.IDENTITY)
        assertTrue(TokenRedirectGuard in stream.networkInterceptors)
    }
}
