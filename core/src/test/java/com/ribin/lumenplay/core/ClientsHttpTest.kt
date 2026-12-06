package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.playback.PlexTimelineState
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

    @Test fun oversizedBodyIsRejected() = runTest {
        server.enqueue(MockResponse().setBody("x".repeat((Http.MAX_JSON_BYTES + 10).toInt())))
        val r = PlexClient(Fixtures.IDENTITY).libraries(Fixtures.plexSession(base))
        assertTrue(r.exceptionOrNull()?.message.orEmpty().contains("too large"))
    }

    @Test fun plexTimelineQueryAndHeaders() = runTest {
        server.enqueue(MockResponse())
        PlexWrites(Fixtures.IDENTITY).timeline(Fixtures.plexSession(base), "101", PlexTimelineState.PAUSED, 61_000, 7_200_000).getOrThrow()
        val req = server.takeRequest()
        val url = req.requestUrl!!
        assertEquals("GET", req.method)
        assertEquals("/:/timeline", url.encodedPath)
        assertEquals("101", url.queryParameter("ratingKey"))
        assertEquals("/library/metadata/101", url.queryParameter("key"))
        assertEquals("paused", url.queryParameter("state"))
        assertEquals("61000", url.queryParameter("time"))
        assertEquals("7200000", url.queryParameter("duration"))
        assertEquals(TOKEN, req.getHeader("X-Plex-Token"))
        assertEquals("lumenplay-test-device", req.getHeader("X-Plex-Client-Identifier"))
        assertTrue(req.getHeader("X-Plex-Product").orEmpty().isNotBlank())
        assertFalse("the token never goes in the URL", url.toString().contains(TOKEN))
    }

    @Test fun plexScrobbleAndUnscrobble() = runTest {
        repeat(2) { server.enqueue(MockResponse()) }
        val w = PlexWrites(Fixtures.IDENTITY)
        w.setPlayed(Fixtures.plexSession(base), "101", played = true).getOrThrow()
        w.setPlayed(Fixtures.plexSession(base), "102", played = false).getOrThrow()
        for ((path, key) in listOf("/:/scrobble" to "101", "/:/unscrobble" to "102")) {
            val url = server.takeRequest().requestUrl!!
            assertEquals(path, url.encodedPath)
            assertEquals(key, url.queryParameter("key"))
            assertEquals("com.plexapp.plugins.library", url.queryParameter("identifier"))
        }
    }

    @Test fun plexWriteFailureIsAResultNotACrash() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        assertTrue(PlexWrites(Fixtures.IDENTITY).setPlayed(Fixtures.plexSession(base), "101", true).isFailure)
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
