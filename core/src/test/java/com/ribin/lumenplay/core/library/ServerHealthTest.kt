package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.net.HttpStatusException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

class ServerHealthTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN
    private fun movie(server: Server, id: String) = MediaItem(server = server, id = id, title = "Dune", type = MediaType.MOVIE)

    @Test fun onlyANetworkFailureMeansOffline() {
        assertTrue(ServerHealth.unreachable(null)) // timed out
        assertTrue(ServerHealth.unreachable(ConnectException("refused")))
        assertTrue(ServerHealth.unreachable(IllegalStateException("wrapped", IOException("reset"))))
        assertFalse(ServerHealth.unreachable(HttpStatusException(401, "unauthorized")))
        assertFalse(ServerHealth.unreachable(HttpStatusException(500, "boom")))
        assertFalse(ServerHealth.unreachable(IllegalArgumentException("bad json")))
    }

    @Test fun offlineUntilTheNextSuccess() {
        val h = ServerHealth()
        h.failed(plex, HttpStatusException(401, "no"))
        assertFalse(h.isOffline(plex)) // up, just refusing
        h.failed(plex, ConnectException("refused"))
        assertTrue(h.isOffline(plex))
        assertEquals(listOf(jf), ServerHealth.online(listOf(plex, jf), h.offline.value))
        h.reachable(plex)
        assertFalse(h.isOffline(plex))
        h.failed(jf, null)
        h.retain(listOf(plex)) // signed out of Jellyfin: never stays "offline"
        assertTrue(h.offline.value.isEmpty())
    }

    @Test fun anOfflineServersCopiesLeaveTheListings() {
        val both = MergedTitle(movie(plex, "p1"), listOf(movie(plex, "p1"), movie(jf, "j1")))
        val plexOnly = MergedTitle(movie(plex, "p2"))
        val jfOnly = MergedTitle(movie(jf, "j3"))
        val titles = listOf(both, plexOnly, jfOnly)
        // nothing offline: the very same list
        assertSame(titles, ServerHealth.onlineTitles(titles, emptySet()))
        val off = setOf(ServerHealth.key(plex))
        val shown = ServerHealth.onlineTitles(titles, off)
        assertEquals(listOf("j1", "j3"), shown.map { it.primary.id }) // Plex-only title gone, Jellyfin copy becomes the card
        assertEquals(listOf("j1"), shown[0].versions.map { it.id })
        assertNull(ServerHealth.onlineTitle(plexOnly, off))
        assertEquals(listOf("j1"), ServerHealth.onlineVersions(both.versions, off).map { it.id })
    }

    @Test fun homeLoadFindsAServerOfflineAndBack() = runBlocking {
        val health = ServerHealth()
        val repo = HomeRepository(health = health)
        // nothing listening on the port → connection refused → offline
        val dead = MockWebServer().apply { start() }
        val deadUrl = dead.url("/").toString()
        dead.shutdown()
        repo.load(listOf(source(deadUrl)), HomeRowsConfig())
        assertTrue(health.isOffline(jf))

        // it answers with an HTTP error: up (not offline), though nothing is listed
        val refusing = MockWebServer().apply { enqueue(MockResponse().setResponseCode(401)); start() }
        try {
            health.failed(jf, ConnectException("still down"))
            repo.load(listOf(source(refusing.url("/").toString())), HomeRowsConfig())
            assertTrue(health.isOffline(jf)) // a 401 neither marks it offline nor proves it back
        } finally { refusing.shutdown() }

        // it lists its libraries again → back
        val up = MockWebServer().apply {
            dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                    if (request.requestUrl!!.encodedPath.endsWith("/Views")) MockResponse().setBody(Fixtures.read("jf_views.json"))
                    else MockResponse().setBody("""{"Items":[],"TotalRecordCount":0}""")
            }
            start()
        }
        try {
            repo.load(listOf(source(up.url("/").toString())), HomeRowsConfig())
            assertFalse(health.isOffline(jf))
        } finally { up.shutdown() }
    }

    private fun source(base: String) =
        JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities(), JellyfinClient(Fixtures.IDENTITY))
}
