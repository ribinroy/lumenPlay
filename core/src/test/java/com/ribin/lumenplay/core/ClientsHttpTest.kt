package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.WriteDisabledException
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexWrites
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Clients against a local MockWebServer (127.0.0.1 is private, so CleartextGuard allows it). */
class ClientsHttpTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    @Test fun plexSectionItemsPagingAndTokenHeader() = runTest {
        server.enqueue(MockResponse().setBody(Fixtures.read("plex_section_all.json")))
        val page = PlexClient(Fixtures.IDENTITY).libraryItems(Fixtures.plexSession(base), "1", start = 50, size = 25).getOrThrow()
        assertEquals(2, page.items.size)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/library/sections/1/all", req.requestUrl!!.encodedPath)
        assertEquals("1", req.requestUrl!!.queryParameter("includeGuids"))
        assertEquals("50", req.getHeader("X-Plex-Container-Start"))
        assertEquals("25", req.getHeader("X-Plex-Container-Size"))
        assertEquals(TOKEN, req.getHeader("X-Plex-Token"))
        assertFalse(req.path!!.contains(TOKEN))
    }

    @Test fun plexHttpErrorIsAFailureNotACrash() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        assertTrue(PlexClient(Fixtures.IDENTITY).libraries(Fixtures.plexSession(base)).isFailure)
    }

    @Test fun plexBrowseClientRefusesARedirectToAWriteEndpoint() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/:/scrobble?key=1"))
        val r = PlexClient(Fixtures.IDENTITY).libraries(Fixtures.plexSession(base))
        assertTrue(r.exceptionOrNull()?.message.orEmpty().contains("read-only Plex"))
        assertEquals(1, server.requestCount) // the scrobble was never sent
    }

    @Test fun oversizedBodyIsRejected() = runTest {
        server.enqueue(MockResponse().setBody("x".repeat((Http.MAX_JSON_BYTES + 10).toInt())))
        val r = PlexClient(Fixtures.IDENTITY).libraries(Fixtures.plexSession(base))
        assertTrue(r.exceptionOrNull()?.message.orEmpty().contains("too large"))
    }

    @Test fun plexWritesOffByDefaultSendNothing() = runTest {
        val w = PlexWrites(Fixtures.IDENTITY, Fixtures.plexSession(base))
        assertFalse(w.enabled)
        assertTrue(w.markWatched("101").exceptionOrNull() is WriteDisabledException)
        assertTrue(w.reportTimeline("101", PlexWrites.PlaybackState.STOPPED, 1, 2).exceptionOrNull() is WriteDisabledException)
        assertEquals(0, server.requestCount)
    }

    @Test fun plexWritesTripAfterFirstFailure() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        val w = PlexWrites(Fixtures.IDENTITY, Fixtures.plexSession(base), ServerCapabilities(canWrite = true))
        assertTrue(w.markWatched("101").isFailure)
        assertTrue(w.markWatched("101").exceptionOrNull() is WriteDisabledException)
        assertEquals(1, server.requestCount)
        assertFalse(w.enabled)
    }

    @Test fun plexTimelineThrottled() = runTest {
        repeat(3) { server.enqueue(MockResponse()) }
        var now = 0L
        val w = PlexWrites(Fixtures.IDENTITY, Fixtures.plexSession(base), ServerCapabilities(canWrite = true), clock = { now })
        w.reportTimeline("1", PlexWrites.PlaybackState.PLAYING, 0, 100).getOrThrow()
        now = 5_000
        w.reportTimeline("1", PlexWrites.PlaybackState.PLAYING, 5, 100).getOrThrow() // throttled
        w.reportTimeline("1", PlexWrites.PlaybackState.STOPPED, 6, 100).getOrThrow() // always sent
        assertEquals(2, server.requestCount)
    }

    @Test fun jellyfinItemsQueryAndAuthHeader() = runTest {
        server.enqueue(MockResponse().setBody(Fixtures.read("jf_items.json")))
        val page = JellyfinClient(Fixtures.IDENTITY).libraryItems(Fixtures.jellyfinSession(base), "v1", start = 50, limit = 20).getOrThrow()
        assertEquals(120, page.total)
        val req = server.takeRequest()
        val url = req.requestUrl!!
        assertEquals("/Users/user-1/Items", url.encodedPath)
        assertEquals("v1", url.queryParameter("ParentId"))
        assertEquals("true", url.queryParameter("Recursive"))
        assertEquals("Movie,Series", url.queryParameter("IncludeItemTypes"))
        assertTrue(url.queryParameter("Fields")!!.contains("ProviderIds"))
        assertEquals("50", url.queryParameter("StartIndex"))
        assertEquals("20", url.queryParameter("Limit"))
        assertTrue(req.getHeader("X-Emby-Authorization")!!.contains("Token=\"$TOKEN\""))
        assertFalse(req.path!!.contains(TOKEN))
    }
}
