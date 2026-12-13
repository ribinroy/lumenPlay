package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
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
import java.util.Collections

/**
 * Details' Trailer button: the trailer each server names for a title (Plex `primaryExtraKey`, else
 * its first trailer extra; Jellyfin / Emby LocalTrailers) — against MockWebServer, never a real server.
 */
class TrailerTest {
    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val base get() = server.url("/").toString()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.requestUrl!!.encodedPath) {
                    "/library/metadata/101/extras" -> MockResponse().setBody(PLEX_EXTRAS)
                    "/library/metadata/102/extras" -> MockResponse().setBody("""{"MediaContainer":{"size":0}}""")
                    "/Users/user-1/Items/m1/LocalTrailers" -> MockResponse().setBody(JF_TRAILERS)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown() }

    private fun plex() = PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
    private fun jellyfin() = JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))

    private fun item(server: com.ribin.lumenplay.core.model.Server, id: String, type: MediaType = MediaType.MOVIE) =
        MediaItem(server = server, id = id, type = type, title = "Example Movie")

    @Test fun plexPrimaryExtraKeyNeedsNoRequest() = runBlocking {
        assertEquals("777", plex().trailer(item(Fixtures.PLEX, "101").copy(trailerId = "777")).getOrThrow())
        assertTrue(requests.isEmpty())
    }

    @Test fun plexFallsBackToTheFirstTrailerExtra() = runBlocking {
        // a behind-the-scenes extra first, then the trailer (extraType 1)
        assertEquals("502", plex().trailer(item(Fixtures.PLEX, "101")).getOrThrow())
        val r = requests.single()
        assertEquals("GET", r.method)
        assertFalse("token leaked into ${r.path}", r.path!!.contains(TOKEN))
        // shows too; no extras → none
        assertNull(plex().trailer(item(Fixtures.PLEX, "102", MediaType.SERIES)).getOrThrow())
    }

    @Test fun plexAsksOnlyForMoviesAndShows() = runBlocking {
        assertNull(plex().trailer(item(Fixtures.PLEX, "101", MediaType.EPISODE)).getOrThrow())
        assertNull(plex().trailer(item(Fixtures.JELLYFIN, "101")).getOrThrow())
        assertTrue(requests.isEmpty())
    }

    @Test fun plexExtrasParsing() {
        assertEquals("502", PlexParser.trailerExtraId(PLEX_EXTRAS))
        // subtype alone (extraType as a string on some PMS versions)
        assertEquals("9", PlexParser.trailerExtraId("""{"MediaContainer":{"Metadata":[{"ratingKey":"9","type":"clip","subtype":"trailer","extraType":"1"}]}}"""))
        assertNull(PlexParser.trailerExtraId("""{"MediaContainer":{"size":0}}"""))
    }

    @Test fun jellyfinLocalTrailers() = runBlocking {
        val withTrailer = item(Fixtures.JELLYFIN, "m1").copy(hasLocalTrailer = true)
        assertEquals("t1", jellyfin().trailer(withTrailer).getOrThrow())
        assertEquals("/Users/user-1/Items/m1/LocalTrailers", requests.single().requestUrl!!.encodedPath)
        // no LocalTrailerCount → no request, no button
        requests.clear()
        assertNull(jellyfin().trailer(item(Fixtures.JELLYFIN, "m1")).getOrThrow())
        assertTrue(requests.isEmpty())
    }

    private companion object {
        val PLEX_EXTRAS = """{"MediaContainer":{"size":2,"Metadata":[
            {"ratingKey":"501","key":"/library/metadata/501","type":"clip","subtype":"behindTheScenes","extraType":5,"title":"Making of"},
            {"ratingKey":"502","key":"/library/metadata/502","type":"clip","subtype":"trailer","extraType":1,"title":"Trailer"}
        ]}}"""
        val JF_TRAILERS = """[{"Id":"t1","Name":"Trailer","Type":"Trailer","RunTimeTicks":1500000000}]"""
    }
}
