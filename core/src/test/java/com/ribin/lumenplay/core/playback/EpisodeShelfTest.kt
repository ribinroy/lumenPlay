package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The episode shelf's order (more in spec/cases/episode-shelf.json) and its GETs. */
class EpisodeShelfTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun ep(id: String, s: Int?, e: Int?, played: Boolean = false) = MediaItem(
        Fixtures.PLEX, id, MediaType.EPISODE, "Ep $id", seriesId = "show", seasonNumber = s, episodeNumber = e, played = played,
    )

    @Test fun thePlayingOneIsTheCallersItem() {
        // the player passes its own item (e.g. with the live position for the progress bar)
        val live = ep("a2", 1, 2).copy(resumePositionMs = 61_000L, durationMs = 600_000L)
        val cards = EpisodeShelf.order(listOf(ep("a1", 1, 1), ep("a2", 1, 2), ep("a3", 1, 3, played = true)), live)
        assertSame(live, cards[0])
        assertEquals(listOf("a2", "a3"), cards.map { it.id })
        assertTrue(cards[1].played)
    }

    @Test fun limitNeverDropsThePlayingOne() {
        assertEquals(listOf("a1"), EpisodeShelf.order(listOf(ep("a1", 1, 1), ep("a2", 1, 2)), ep("a1", 1, 1), limit = 0).map { it.id })
    }

    @Test fun longShowsAreCapped() {
        val all = (1..120).map { ep("e$it", 1 + (it - 1) / 24, 1 + (it - 1) % 24) }
        val cards = EpisodeShelf.order(all, all[10])
        assertEquals(EpisodeShelf.MAX_CARDS, cards.size)
        assertEquals("e11", cards.first().id)
        assertEquals("e60", cards.last().id)
    }

    @Test fun plexEpisodesAreTheShowsLeavesOneGet() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"MediaContainer":{"Metadata":[
              {"ratingKey":"11","type":"episode","title":"One","grandparentRatingKey":"7","grandparentTitle":"Show","parentIndex":1,"index":1,"viewCount":1},
              {"ratingKey":"12","type":"episode","title":"Two","grandparentRatingKey":"7","grandparentTitle":"Show","parentIndex":1,"index":2,"viewOffset":120000,"duration":2400000},
              {"ratingKey":"21","type":"episode","title":"Three","grandparentRatingKey":"7","grandparentTitle":"Show","parentIndex":2,"index":1}
            ]}}""",
        ))
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val playing = MediaItem(Fixtures.PLEX, "11", MediaType.EPISODE, "One", seriesId = "7", seasonNumber = 1, episodeNumber = 1)
        val got = repo.episodes(Fixtures.plexSession(base), playing).getOrThrow()
        val cards = EpisodeShelf.order(got, playing)
        assertEquals(listOf("11", "12", "21"), cards.map { it.id })
        assertEquals(120_000L, cards[1].resumePositionMs)
        assertEquals(listOf("Season 1", null, "Season 2"), EpisodeShelf.seasonLabels(cards))
        val r = server.takeRequest()
        assertEquals("GET", r.method)
        assertEquals("/library/metadata/7/allLeaves", r.requestUrl!!.encodedPath)
        assertFalse(r.path!!.contains(TOKEN))
        assertEquals(TOKEN, r.getHeader("X-Plex-Token"))
    }

    @Test fun jellyfinEpisodesStartAtThePlayingOne() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"Items":[
              {"Id":"e2","Type":"Episode","Name":"Two","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":2},
              {"Id":"e3","Type":"Episode","Name":"Three","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":3,"UserData":{"Played":true}}
            ],"TotalRecordCount":2}""",
        ))
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val playing = MediaItem(Fixtures.JELLYFIN, "e2", MediaType.EPISODE, "Two", seriesId = "s", seasonNumber = 1, episodeNumber = 2)
        val cards = EpisodeShelf.order(repo.episodes(Fixtures.jellyfinSession(base), playing).getOrThrow(), playing)
        assertEquals(listOf("e2", "e3"), cards.map { it.id })
        assertTrue(cards[1].played)
        val r = server.takeRequest()
        assertEquals("GET", r.method)
        assertEquals("/Shows/s/Episodes", r.requestUrl!!.encodedPath)
        assertEquals("e2", r.requestUrl!!.queryParameter("StartItemId"))
        assertEquals("user-1", r.requestUrl!!.queryParameter("UserId"))
        assertFalse(r.path!!.contains(TOKEN))
    }

    @Test fun noShowNoRequest() = runTest {
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val lone = MediaItem(Fixtures.PLEX, "1", MediaType.EPISODE, "Lone")
        assertTrue(repo.episodes(Fixtures.plexSession(base), lone).getOrThrow().isEmpty())
        assertEquals(0, server.requestCount)
    }
}
