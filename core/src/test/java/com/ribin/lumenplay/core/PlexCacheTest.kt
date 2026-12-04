package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.library.PlexLibrarySource
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.util.TtlCache
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class PlexCacheTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()
    private var now = 0L
    private val paths = mutableListOf<String>()

    private val sections = """{"MediaContainer":{"Directory":[{"key":"1","title":"Films","type":"movie"}]}}"""

    private fun episodes(vararg eps: Pair<Int, Boolean>) = """{"MediaContainer":{"Metadata":[${
        eps.joinToString(",") { (n, watched) ->
            """{"ratingKey":"e$n","type":"episode","title":"Ep $n","index":$n,"parentIndex":1,"parentRatingKey":"s1","grandparentRatingKey":"show","grandparentTitle":"Show"${if (watched) ""","viewCount":1""" else ""}}"""
        }
    }]}}"""

    @Before fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.requestUrl!!.encodedPath
                    synchronized(paths) { paths += path }
                    return when (path) {
                        "/library/sections" -> MockResponse().setBody(sections)
                        "/library/metadata/s1/children" -> MockResponse().setBody(episodes(1 to true, 2 to false, 3 to false))
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
    }

    @After fun tearDown() { server.shutdown() }

    private fun client() = PlexClient(Fixtures.IDENTITY, clock = { now })

    @Test fun librariesAreReusedWithinTheTtlAndRefetchedAfter() = runTest {
        val c = client()
        val s = Fixtures.plexSession(base)
        repeat(3) { assertEquals(1, c.cachedLibraries(s).getOrThrow().size) }
        assertEquals(1, paths.count { it == "/library/sections" })
        now += PlexClient.LIBRARIES_TTL_MS
        c.cachedLibraries(s).getOrThrow()
        assertEquals(2, paths.count { it == "/library/sections" })
    }

    @Test fun anotherTokenOrAddressNeverSeesTheEntry() = runTest {
        val c = client()
        c.cachedLibraries(Fixtures.plexSession(base)).getOrThrow()
        c.cachedLibraries(Fixtures.plexSession(base).copy(token = "other-profile")).getOrThrow()
        val otherAddress = server.url("/").newBuilder().host(if (server.hostName == "localhost") "127.0.0.1" else "localhost").build()
        c.cachedLibraries(Fixtures.plexSession(otherAddress.toString())).getOrThrow()
        assertEquals(3, paths.count { it == "/library/sections" })
    }

    @Test fun clearCacheForgetsEverything() = runTest {
        val c = client()
        val s = Fixtures.plexSession(base)
        c.cachedLibraries(s).getOrThrow()
        c.clearCache()
        c.cachedLibraries(s).getOrThrow()
        assertEquals(2, paths.count { it == "/library/sections" })
    }

    @Test fun forgetDropsOneTitleAndTheSeasonListings() = runTest {
        val c = client()
        val s = Fixtures.plexSession(base)
        c.cachedLibraries(s).getOrThrow()
        c.cachedChildren(s, "s1").getOrThrow()
        c.forget(s, "show")
        c.cachedLibraries(s).getOrThrow() // untouched
        c.cachedChildren(s, "s1").getOrThrow()
        assertEquals(1, paths.count { it == "/library/sections" })
        assertEquals(2, paths.count { it == "/library/metadata/s1/children" })
    }

    @Test fun failuresAreNotCached() = runTest {
        val c = client()
        val s = Fixtures.plexSession(base)
        repeat(2) { c.cachedShow(s, "missing") }
        assertEquals(2, paths.count { it == "/library/metadata/missing" })
    }

    private val inProgressEp1 = MediaItem(
        server = Fixtures.PLEX, id = "e1", type = MediaType.EPISODE, title = "Ep 1",
        seasonId = "s1", seasonNumber = 1, episodeNumber = 1, seriesId = "show", seriesTitle = "Show",
    )

    @Test fun homeFollowUpsReuseSeasonListingsButThePlayerAsksFresh() = runTest {
        val c = client()
        val s = Fixtures.plexSession(base)
        val src = PlexLibrarySource(s, ServerCapabilities.READ_ONLY, c)
        repeat(3) { assertEquals("e2", src.nextEpisodeAfter(inProgressEp1).getOrThrow()?.id) }
        assertEquals(1, paths.count { it == "/library/metadata/s1/children" })
        // the player's "next episode" is never served from the cache
        repeat(2) { assertEquals("e2", c.nextEpisode(s, inProgressEp1).getOrThrow()?.id) }
        assertEquals(3, paths.count { it == "/library/metadata/s1/children" })
    }

    @Test fun homeFollowUpSkipsAWatchedNextEpisode() = runTest {
        val src = PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, client())
        val ep0 = inProgressEp1.copy(id = "e0", episodeNumber = 0)
        assertNull(src.nextEpisodeAfter(ep0).getOrThrow()) // e1 is watched → no follow-up
    }

    @Test fun ttlCacheExpiresAndEvictsLeastRecentlyUsed() {
        var t = 0L
        val cache = TtlCache<String, Int>(ttlMs = 100, maxEntries = 2, clock = { t })
        cache.put("a", 1)
        cache.put("b", 2)
        cache.get("a") // a is now the most recently used
        cache.put("c", 3) // evicts b
        assertNull(cache.get("b"))
        assertEquals(1, cache.get("a"))
        t = 100
        assertNull(cache.get("a"))
        assertEquals(1, cache.size()) // expired entry removed on read
    }
}
