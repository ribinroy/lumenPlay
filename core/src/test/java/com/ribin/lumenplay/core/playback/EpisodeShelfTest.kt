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
        val row = EpisodeShelf.order(listOf(ep("a1", 1, 1), ep("a2", 1, 2), ep("a3", 1, 3, played = true)), live)
        assertEquals(1, row.playing)
        assertSame(live, row.cards[1])
        assertEquals(listOf("a1", "a2", "a3"), row.cards.map { it.id })
        assertTrue(row.cards[2].played)
    }

    @Test fun limitNeverDropsThePlayingOne() {
        val row = EpisodeShelf.order(listOf(ep("a1", 1, 1), ep("a2", 1, 2)), ep("a2", 1, 2), limit = 0)
        assertEquals(listOf("a2"), row.cards.map { it.id })
        assertEquals(0, row.playing)
    }

    @Test fun longShowsKeepAWindowAroundThePlayingOne() {
        val all = (1..120).map { ep("e$it", 1 + (it - 1) / 24, 1 + (it - 1) % 24) }
        // early: everything before it, the rest of the 50 after
        EpisodeShelf.order(all, all[10]).let { row ->
            assertEquals(EpisodeShelf.MAX_CARDS, row.cards.size)
            assertEquals("e1", row.cards.first().id)
            assertEquals(10, row.playing)
            assertEquals("e50", row.cards.last().id)
        }
        // mid-show: 15 before, 34 after
        EpisodeShelf.order(all, all[59]).let { row ->
            assertEquals(EpisodeShelf.MAX_CARDS, row.cards.size)
            assertEquals("e45", row.cards.first().id)
            assertEquals(EpisodeShelf.MAX_BEFORE, row.playing)
            assertEquals("e94", row.cards.last().id)
        }
        // the end: the window slides back so it stays full
        EpisodeShelf.order(all, all[119]).let { row ->
            assertEquals(EpisodeShelf.MAX_CARDS, row.cards.size)
            assertEquals("e71", row.cards.first().id)
            assertEquals(49, row.playing)
        }
    }

    @Test fun plexEpisodesWithoutASeasonAreTheShowsFirstPage() = runTest {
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
        val cards = EpisodeShelf.order(got, playing).cards
        assertEquals(listOf("11", "12", "21"), cards.map { it.id })
        assertEquals(120_000L, cards[1].resumePositionMs)
        assertEquals(listOf("Season 1", null, "Season 2"), EpisodeShelf.seasonLabels(cards))
        val r = server.takeRequest()
        assertEquals("GET", r.method)
        assertEquals("/library/metadata/7/allLeaves", r.requestUrl!!.encodedPath)
        assertEquals("0", r.getHeader("X-Plex-Container-Start"))
        assertEquals(EpisodeShelf.SEASON_PAGE.toString(), r.getHeader("X-Plex-Container-Size"))
        assertFalse(r.path!!.contains(TOKEN))
        assertEquals(TOKEN, r.getHeader("X-Plex-Token"))
    }

    private fun plexEp(id: Int, season: Int, n: Int) =
        """{"ratingKey":"$id","type":"episode","title":"E$n","grandparentRatingKey":"7","grandparentTitle":"Show","parentRatingKey":"s$season","parentIndex":$season,"index":$n}"""

    @Test fun plexReadsOnlyAWindowOfAHugeSeason() = runTest {
        // episode 400 of a 700-episode season: one page around it, never the whole season
        val start = 400 - 1 - EpisodeShelf.MAX_BEFORE - EpisodeShelf.WINDOW_SLACK
        val page = (start + 1..start + EpisodeShelf.SEASON_PAGE).joinToString(",") { plexEp(1000 + it, 1, it) }
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"offset":$start,"totalSize":700,"Metadata":[$page]}}"""))
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val playing = MediaItem(Fixtures.PLEX, "1400", MediaType.EPISODE, "E400", seriesId = "7", seasonId = "s1", seasonNumber = 1, episodeNumber = 400)
        val row = EpisodeShelf.order(repo.episodes(Fixtures.plexSession(base), playing).getOrThrow(), playing)
        assertEquals(EpisodeShelf.MAX_CARDS, row.cards.size)
        assertEquals(EpisodeShelf.MAX_BEFORE, row.playing)
        assertEquals("1400", row.cards[row.playing].id)
        assertEquals(1, server.requestCount)
        val r = server.takeRequest()
        assertEquals("/library/metadata/s1/children", r.requestUrl!!.encodedPath)
        assertEquals(start.toString(), r.getHeader("X-Plex-Container-Start"))
        assertEquals(EpisodeShelf.SEASON_PAGE.toString(), r.getHeader("X-Plex-Container-Size"))
    }

    @Test fun plexAddsTheNextSeasonWhenTheSeasonEndsInTheRow() = runTest {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                "/library/metadata/s1/children" -> MockResponse().setBody("""{"MediaContainer":{"totalSize":3,"Metadata":[${plexEp(11, 1, 1)},${plexEp(12, 1, 2)},${plexEp(13, 1, 3)}]}}""")
                "/library/metadata/7/children" -> MockResponse().setBody(
                    """{"MediaContainer":{"totalSize":3,"Metadata":[
                      {"ratingKey":"s0","type":"season","title":"Specials","index":0},
                      {"ratingKey":"s1","type":"season","title":"Season 1","index":1},
                      {"ratingKey":"s2","type":"season","title":"Season 2","index":2}]}}""",
                )
                "/library/metadata/s2/children" -> MockResponse().setBody("""{"MediaContainer":{"totalSize":2,"Metadata":[${plexEp(21, 2, 1)},${plexEp(22, 2, 2)}]}}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val playing = MediaItem(Fixtures.PLEX, "12", MediaType.EPISODE, "E2", seriesId = "7", seasonId = "s1", seasonNumber = 1, episodeNumber = 2)
        val row = EpisodeShelf.order(repo.episodes(Fixtures.plexSession(base), playing).getOrThrow(), playing)
        assertEquals(listOf("11", "12", "13", "21", "22"), row.cards.map { it.id })
        val reqs = List(server.requestCount) { server.takeRequest() }
        val next = reqs.first { it.requestUrl!!.encodedPath == "/library/metadata/s2/children" }
        assertEquals("0", next.getHeader("X-Plex-Container-Start"))
        assertEquals(EpisodeShelf.nextSeasonNeed(row.cards.take(3), playing).toString(), next.getHeader("X-Plex-Container-Size"))
        assertTrue(reqs.all { it.method == "GET" })
    }

    @Test fun jellyfinEpisodesAreTheSeasonWindowThenOnFromThePlayingOne() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"Items":[
              {"Id":"e1","Type":"Episode","Name":"One","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":1},
              {"Id":"e2","Type":"Episode","Name":"Two","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":2},
              {"Id":"e3","Type":"Episode","Name":"Three","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":3,"UserData":{"Played":true}}
            ],"TotalRecordCount":3}""",
        ))
        server.enqueue(MockResponse().setBody(
            """{"Items":[
              {"Id":"e2","Type":"Episode","Name":"Two","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":2},
              {"Id":"e3","Type":"Episode","Name":"Three","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":3,"UserData":{"Played":true}},
              {"Id":"f1","Type":"Episode","Name":"Four","SeriesId":"s","SeriesName":"Show","ParentIndexNumber":2,"IndexNumber":1}
            ],"TotalRecordCount":3}""",
        ))
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val playing = MediaItem(Fixtures.JELLYFIN, "e2", MediaType.EPISODE, "Two", seriesId = "s", seasonId = "s1", seasonNumber = 1, episodeNumber = 2)
        val row = EpisodeShelf.order(repo.episodes(Fixtures.jellyfinSession(base), playing).getOrThrow(), playing)
        assertEquals(listOf("e1", "e2", "e3", "f1"), row.cards.map { it.id })
        assertEquals(1, row.playing)
        assertTrue(row.cards[2].played)
        val season = server.takeRequest().requestUrl!!
        assertEquals("/Shows/s/Episodes", season.encodedPath)
        assertEquals("s1", season.queryParameter("SeasonId"))
        assertEquals("0", season.queryParameter("StartIndex"))
        assertEquals(EpisodeShelf.SEASON_PAGE.toString(), season.queryParameter("Limit"))
        assertEquals("user-1", season.queryParameter("UserId"))
        val on = server.takeRequest()
        assertEquals("e2", on.requestUrl!!.queryParameter("StartItemId"))
        assertEquals(EpisodeShelf.MAX_CARDS.toString(), on.requestUrl!!.queryParameter("Limit"))
        assertFalse(on.path!!.contains(TOKEN))
    }

    @Test fun windowHelpers() {
        assertEquals(0, EpisodeShelf.seasonStart(ep("x", 1, 20)))
        assertEquals(400 - 1 - EpisodeShelf.MAX_BEFORE - EpisodeShelf.WINDOW_SLACK, EpisodeShelf.seasonStart(ep("x", 1, 400)))
        val season = (1..10).map { ep("a$it", 1, it) }
        // 3 before, 6 after the playing one: room for 50 - 1 - 3 - 6 more
        assertEquals(40, EpisodeShelf.nextSeasonNeed(season, ep("a4", 1, 4)))
        val long = (1..80).map { ep("a$it", 1, it) }
        assertEquals(0, EpisodeShelf.nextSeasonNeed(long, ep("a20", 1, 20)))
    }

    @Test fun noShowNoRequest() = runTest {
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val lone = MediaItem(Fixtures.PLEX, "1", MediaType.EPISODE, "Lone")
        assertTrue(repo.episodes(Fixtures.plexSession(base), lone).getOrThrow().isEmpty())
        assertEquals(0, server.requestCount)
    }
}
