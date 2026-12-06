package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.JellyfinLibrarySource
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PlexLibrarySource
import com.ribin.lumenplay.core.library.WatchedChange
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.WriteDisabledException
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Card menu "Mark as watched / unwatched": the PlayedItems calls and the card patching. */
class WatchedWriteTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    @Test fun markWatchedPostsPlayedItems() = runTest {
        server.enqueue(MockResponse().setBody("""{"Played":true}"""))
        JellyfinClient(Fixtures.IDENTITY).setPlayed(Fixtures.jellyfinSession(base), "item-9", played = true).getOrThrow()
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/Users/user-1/PlayedItems/item-9", req.requestUrl!!.encodedPath)
        assertTrue(req.getHeader("X-Emby-Authorization")!!.contains("Token=\"$TOKEN\""))
        assertFalse(req.path!!.contains(TOKEN))
    }

    @Test fun markUnwatchedDeletesPlayedItems() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        JellyfinClient(Fixtures.IDENTITY).setPlayed(Fixtures.jellyfinSession(base), "item-9", played = false).getOrThrow()
        val req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/Users/user-1/PlayedItems/item-9", req.requestUrl!!.encodedPath)
    }

    @Test fun serverErrorIsAFailure() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        assertTrue(JellyfinClient(Fixtures.IDENTITY).setPlayed(Fixtures.jellyfinSession(base), "item-9", true).isFailure)
    }

    @Test fun embyUsesTheSameCallThroughItsSource() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        val emby = Server(ServerKind.EMBY, "emby-1", "Attic")
        val src = JellyfinLibrarySource(JellyfinSession(emby, base, TOKEN, "u-emby"), ServerCapabilities(canWrite = true), JellyfinClient(Fixtures.IDENTITY))
        src.setPlayed(MediaItem(emby, "m1", MediaType.MOVIE, "M"), played = false).getOrThrow()
        val req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/Users/u-emby/PlayedItems/m1", req.requestUrl!!.encodedPath)
    }

    @Test fun plexScrobblesThroughItsSource() = runTest {
        repeat(2) { server.enqueue(MockResponse()) }
        val src = PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities(canWrite = true), PlexClient(Fixtures.IDENTITY))
        src.setPlayed(movie(Fixtures.PLEX, "101"), played = true).getOrThrow()
        src.setPlayed(MediaItem(Fixtures.PLEX, "55", MediaType.SERIES, "Show"), played = false).getOrThrow()
        val watched = server.takeRequest()
        assertEquals("GET", watched.method)
        assertEquals("/:/scrobble", watched.requestUrl!!.encodedPath)
        assertEquals("101", watched.requestUrl!!.queryParameter("key"))
        assertEquals("com.plexapp.plugins.library", watched.requestUrl!!.queryParameter("identifier"))
        assertEquals(TOKEN, watched.getHeader("X-Plex-Token"))
        assertFalse(watched.path!!.contains(TOKEN))
        val unwatched = server.takeRequest()
        assertEquals("/:/unscrobble", unwatched.requestUrl!!.encodedPath)
        assertEquals("55", unwatched.requestUrl!!.queryParameter("key"))
    }

    @Test fun readOnlyServersSendNothing() = runTest {
        val jf = JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))
        assertTrue(jf.setPlayed(movie(Fixtures.JELLYFIN), true).exceptionOrNull() is WriteDisabledException)
        val plex = PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
        assertTrue(plex.setPlayed(movie(Fixtures.PLEX), true).exceptionOrNull() is WriteDisabledException)
        val plexRw = PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities(canWrite = true), PlexClient(Fixtures.IDENTITY))
        assertTrue(plexRw.setPlayed(movie(Server(ServerKind.PLEX, "other-machine", "X")), true).isFailure)
        // another server's item is refused
        val other = JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities(canWrite = true), JellyfinClient(Fixtures.IDENTITY))
        assertTrue(other.setPlayed(movie(Server(ServerKind.JELLYFIN, "elsewhere", "X")), true).isFailure)
        assertEquals(0, server.requestCount)
    }

    // ---- WatchedEdit ------------------------------------------------------------------

    private fun movie(s: Server, id: String = "m1") = MediaItem(s, id, MediaType.MOVIE, "M", durationMs = 100_000L)

    @Test fun watchedMeansPlayedOrAShowWithNothingLeft() {
        val jf = Fixtures.JELLYFIN
        assertFalse(WatchedEdit.isWatched(movie(jf)))
        assertTrue(WatchedEdit.isWatched(movie(jf).copy(played = true)))
        val show = MediaItem(jf, "s1", MediaType.SERIES, "S", unwatchedCount = 3)
        assertFalse(WatchedEdit.isWatched(show))
        assertTrue(WatchedEdit.isWatched(show.copy(unwatchedCount = 0)))
        assertFalse(WatchedEdit.isWatched(show.copy(unwatchedCount = null)))
    }

    @Test fun asWatchedClearsTheResumePoint() {
        val m = WatchedEdit.asWatched(movie(Fixtures.JELLYFIN).copy(resumePositionMs = 40_000L), true)
        assertTrue(m.played)
        assertEquals(0L, m.resumePositionMs)
        val show = MediaItem(Fixtures.JELLYFIN, "s1", MediaType.SERIES, "S", unwatchedCount = 3)
        assertEquals(0, WatchedEdit.asWatched(show, true).unwatchedCount)
        assertNull(WatchedEdit.asWatched(show.copy(unwatchedCount = 0, played = true), false).unwatchedCount)
    }

    @Test fun aShowChangeCoversItsEpisodesOnThatServerOnly() {
        val jf = Fixtures.JELLYFIN
        val change = WatchedChange(jf, "s1", MediaType.SERIES, played = true)
        val ep = MediaItem(jf, "e1", MediaType.EPISODE, "E", seriesId = "s1")
        assertTrue(WatchedEdit.apply(change, ep).played)
        val otherShow = ep.copy(seriesId = "s2")
        assertSame(otherShow, WatchedEdit.apply(change, otherShow))
        val sameIdOtherServer = ep.copy(server = Fixtures.PLEX)
        assertSame(sameIdOtherServer, WatchedEdit.apply(change, sameIdOtherServer))
        // an episode change leaves its siblings alone
        val epChange = WatchedChange.of(ep, true)
        val sibling = ep.copy(id = "e2")
        assertSame(sibling, WatchedEdit.apply(epChange, sibling))
    }

    @Test fun mergedTitlesPatchOnlyTheWrittenCopy() {
        val jfCopy = movie(Fixtures.JELLYFIN)
        val plexCopy = movie(Fixtures.PLEX)
        val t = MergedTitle(jfCopy, listOf(jfCopy, plexCopy), watched = listOf(ServerKind.PLEX))
        val u = WatchedEdit.apply(WatchedChange.of(jfCopy, true), t)
        assertTrue(u.primary.played)
        assertFalse(u.versions[1].played)
        assertEquals(listOf(ServerKind.JELLYFIN, ServerKind.PLEX), u.watchedOn)
        val back = WatchedEdit.apply(WatchedChange.of(jfCopy, false), u)
        assertEquals(listOf(ServerKind.PLEX), back.watchedOn)
        val untouched = listOf(MergedTitle(movie(Fixtures.JELLYFIN, "other")))
        assertSame(untouched, WatchedEdit.applyAll(WatchedChange.of(jfCopy, true), untouched))
    }
}
