package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Plex "now playing" reports: /:/timeline per event, a finished stop scrobbles (MockWebServer). */
class PlexReporterTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun state(pos: Long, paused: Boolean = false, buffering: Boolean = false, duration: Long? = 100_000L) =
        ReportState("101", "m1", "ps", pos, paused, PlayMethod.DIRECT_PLAY, null, null, duration, buffering)

    private fun repo() = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))

    private fun reporter(): PlaybackReporter {
        val r = repo().reporter(Fixtures.plexSession(base), enabled = true)
        assertTrue(r is PlexReporter)
        return r!!
    }

    private fun next(): RecordedRequest = server.takeRequest(1, TimeUnit.SECONDS)!!
    private fun RecordedRequest.q(k: String) = requestUrl!!.queryParameter(k)

    @Test fun startProgressStopSendTheTimeline() = runTest {
        repeat(4) { server.enqueue(MockResponse()) }
        val r = reporter()
        r.started(state(0)).getOrThrow()
        r.progress(state(20_000, buffering = true)).getOrThrow()
        r.progress(state(30_000, paused = true)).getOrThrow()
        r.stopped(state(40_000, paused = true)).getOrThrow()
        val sent = List(4) { next() }
        assertTrue(sent.all { it.requestUrl!!.encodedPath == "/:/timeline" && it.q("ratingKey") == "101" && it.q("key") == "/library/metadata/101" })
        assertEquals(listOf("playing", "buffering", "paused", "stopped"), sent.map { it.q("state") })
        assertEquals(listOf("0", "20000", "30000", "40000"), sent.map { it.q("time") })
        assertTrue(sent.all { it.q("duration") == "100000" })
        assertEquals(4, server.requestCount) // under 90 %: no scrobble
    }

    @Test fun aStopPastTheFinishedThresholdScrobblesOnce() = runTest {
        repeat(4) { server.enqueue(MockResponse()) }
        val r = reporter()
        r.stopped(state(90_000)).getOrThrow()
        assertEquals("/:/timeline", next().requestUrl!!.encodedPath)
        val s = next()
        assertEquals("/:/scrobble", s.requestUrl!!.encodedPath)
        assertEquals("101", s.q("key"))
        assertEquals("com.plexapp.plugins.library", s.q("identifier"))
        r.stopped(state(99_000)).getOrThrow() // the same title again (Up Next / onCleared): no second scrobble
        assertEquals("/:/timeline", next().requestUrl!!.encodedPath)
        assertEquals(3, server.requestCount)
    }

    @Test fun noDurationNeverScrobbles() = runTest {
        server.enqueue(MockResponse())
        reporter().stopped(state(5_000_000, duration = null)).getOrThrow()
        assertNull(next().q("duration"))
        assertEquals(1, server.requestCount)
    }

    @Test fun aFailedReportIsAResult() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        assertTrue(reporter().progress(state(1_000)).isFailure)
    }

    @Test fun syncOffMeansNoReporter() {
        assertNull(repo().reporter(Fixtures.plexSession(base), enabled = false))
        assertNull(repo().reporter(Fixtures.jellyfinSession(base), enabled = false))
        assertTrue(repo().reporter(Fixtures.jellyfinSession(base), enabled = true) is JellyfinReporter)
    }
}
