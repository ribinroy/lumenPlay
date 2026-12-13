package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.core.subtitles.ServerSubtitlesUnavailable
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** "Search online…" → a result: the playing version's server downloads it, then lists the new stream. */
class ServerSubtitleDownloadTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()
    private val repo get() = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private val movie = Fixtures.read("plex_play_movie.json")
    /** The same answer once Plex lists the downloaded sidecar (stream 106). */
    private val withSidecar = movie.replace(
        "{\"id\":105,",
        "{\"id\":106,\"streamType\":3,\"key\":\"/library/streams/106\",\"codec\":\"srt\",\"languageCode\":\"eng\",\"language\":\"English\",\"displayTitle\":\"English (SRT External)\"}, {\"id\":105,",
    )

    @Test fun plexDownloadsThenSelectsTheNewSidecar() = runTest {
        assertTrue("fixture shape changed", withSidecar != movie)
        val session = Fixtures.plexSession(base)
        server.enqueue(MockResponse().setBody(movie))
        val item = repo.load(session, "501").getOrThrow()
        server.takeRequest()
        val source = item.sources.first()

        server.enqueue(MockResponse().setResponseCode(200)) // PUT: Plex downloads in the background
        server.enqueue(MockResponse().setBody(movie)) // not listed yet
        server.enqueue(MockResponse().setBody(withSidecar))
        val r = OnlineSubtitle(id = "/library/streams/x?provider=os", languageCode = "eng", language = "eng", release = "R")
        val added = repo.downloadServerSubtitle(session, item.item, source, r)

        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/library/metadata/501/subtitles", put.requestUrl!!.encodedPath)
        assertEquals(r.id, put.requestUrl!!.queryParameter("key"))
        assertEquals("/library/metadata/501", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals("/library/metadata/501", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals("106", added.track.id)
        assertTrue(added.track.external)
        assertEquals("/library/streams/106", added.track.externalPath)
        assertTrue(added.subtitles.any { it.id == "106" })
    }

    @Test fun jellyfinNeverListingItIsAFailure() = runTest {
        val session = Fixtures.jellyfinSession(base)
        server.enqueue(MockResponse().setResponseCode(204))
        repeat(10) { server.enqueue(MockResponse().setResponseCode(500)) }
        val item = com.ribin.lumenplay.core.model.MediaItem(
            id = "item-9", server = Fixtures.JELLYFIN, type = com.ribin.lumenplay.core.model.MediaType.MOVIE, title = "M",
        )
        val src = PlaybackSource(id = "src-1", index = 0, container = "mkv")
        val e = runCatching { repo.downloadServerSubtitle(session, item, src, OnlineSubtitle("os-1", "eng", "eng", "R")) }.exceptionOrNull()
        assertEquals(ServerSubtitlesUnavailable.Reason.FAILED, (e as ServerSubtitlesUnavailable).reason)
        assertEquals("POST", server.takeRequest().method)
    }
}
