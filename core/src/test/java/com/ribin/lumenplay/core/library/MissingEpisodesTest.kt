package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.playback.EpisodeShelf
import com.ribin.lumenplay.core.playback.JellyfinPlaybackApi
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Missing / upcoming episodes: how Jellyfin / Emby are asked, and that an episode without a file
 * never reaches a listing, the next episode or the player's shelf — also when the user's "Display
 * missing episodes" makes the server mix them in.
 */
class MissingEpisodesTest {
    private val jf = MockWebServer()
    private val plex = MockWebServer()
    private val asked = ArrayList<HttpUrl>()
    private var jfFails: String? = null

    /** The user displays missing episodes (Series / Shows endpoints then list them). */
    private var display = false

    private data class E(val id: String, val season: Int, val n: Int, val virtual: Boolean = false, val end: Int? = null)
    private var episodes = listOf(E("e1", 1, 1), E("e2", 1, 2), E("v3", 1, 3, virtual = true), E("e4", 1, 4), E("v5", 1, 5, virtual = true))

    private fun json(e: E) = """{"Id":"${e.id}","Type":"Episode","Name":"${e.id}","SeriesId":"show","SeasonId":"s${e.season}","ParentIndexNumber":${e.season},"IndexNumber":${e.n},""" +
        (e.end?.let { """"IndexNumberEnd":$it,""" } ?: "") +
        """"PremiereDate":"2027-01-14T00:00:00.0000000Z","LocationType":"${if (e.virtual) "Virtual" else "FileSystem"}"}"""

    private fun list(l: List<String>) = MockResponse().setBody("""{"Items":[${l.joinToString(",")}],"TotalRecordCount":${l.size},"StartIndex":0}""")

    private fun season(n: Int, virtual: Boolean) = """{"Id":"s$n","Type":"Season","Name":"Season $n","IndexNumber":$n,"LocationType":"${if (virtual) "Virtual" else "FileSystem"}","UserData":{"UnplayedItemCount":3}}"""

    private val jellyfin = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val u = request.requestUrl!!
            synchronized(asked) { asked += u }
            val q = { n: String -> u.queryParameter(n) }
            if (jfFails != null && u.toString().contains(jfFails!!)) return MockResponse().setResponseCode(500)
            val numbers = episodes.map { it.season }.distinct()
            val real = { n: Int -> episodes.any { it.season == n && !it.virtual } }
            return when {
                u.encodedPath == "/Users/user-1/Items" && q("ParentId") == "show" || u.encodedPath == "/Shows/show/Seasons" ->
                    // season 1 has no folder of its own: "Virtual" although its episodes are there
                    list(numbers.filter { real(it) || display && q("IsMissing") != "false" }.map { season(it, it == 1 || !real(it)) })
                u.encodedPath == "/Users/user-1/Items" -> {
                    // (as Season.GetItemsInternal: every episode, filtered by location only — IsMissing is ignored)
                    val of = episodes.filter { "s${it.season}" == q("ParentId") }
                    list(of.filter { (q("LocationTypes") != "Virtual" || it.virtual) && (q("ExcludeLocationTypes") != "Virtual" || !it.virtual) }.map(::json))
                }
                u.encodedPath == "/Shows/show/Episodes" -> {
                    var l = episodes.filter { q("SeasonId") == null || "s${it.season}" == q("SeasonId") }
                    if (!display || q("IsMissing") == "false") l = l.filter { !it.virtual }
                    q("StartItemId")?.let { id -> l = l.dropWhile { it.id != id } }
                    list(l.take(q("Limit")?.toInt() ?: 999).map(::json))
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    @Before fun up() { jf.dispatcher = jellyfin; jf.start(); plex.start() }
    @After fun down() { jf.shutdown(); plex.shutdown() }

    private fun session() = Fixtures.jellyfinSession(jf.url("/").toString().trimEnd('/'))
    private fun source(s: JellyfinSession = session()) = JellyfinLibrarySource(s, ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))
    private fun plexSource() = PlexLibrarySource(Fixtures.plexSession(plex.url("/").toString().trimEnd('/')), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
    private val show get() = MediaItem(Fixtures.JELLYFIN, "show", MediaType.SERIES, "Show")
    private val plexShow = MediaItem(Fixtures.PLEX, "7", MediaType.SERIES, "Show")
    private fun ep(id: String, n: Int, season: Int = 1) =
        MediaItem(Fixtures.JELLYFIN, id, MediaType.EPISODE, id, seriesId = "show", seasonId = "s$season", seasonNumber = season, episodeNumber = n)

    /** A Plex server with these episodes of season 1. */
    private fun plexHas(vararg n: Int, fails: Boolean = false) {
        plex.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                "/library/metadata/7/children" -> MockResponse().setBody("""{"MediaContainer":{"totalSize":1,"Metadata":[{"ratingKey":"71","type":"season","index":1,"title":"Season 1"}]}}""")
                "/library/metadata/71/children" -> if (fails) MockResponse().setResponseCode(500) else MockResponse().setBody(
                    """{"MediaContainer":{"totalSize":${n.size},"Metadata":[${n.joinToString(",") { """{"ratingKey":"p$it","type":"episode","title":"P$it","parentIndex":1,"index":$it}""" }}]}}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
    }

    @Test fun aSeasonsMissingEpisodesAreAskedForByLocation() = runTest {
        val got = source().missingEpisodes("s1").getOrThrow()
        assertEquals(listOf("v3", "v5"), got.map { it.id })
        assertEquals("2027-01-14T00:00:00.0000000Z", got[0].premiere)
        assertEquals(1 to 3, got[0].seasonNumber to got[0].episodeNumber)
        val u = asked.single()
        assertEquals("/Users/user-1/Items", u.encodedPath)
        assertEquals("Virtual", u.queryParameter("LocationTypes"))
        assertEquals("true", u.queryParameter("IsMissing"))
        assertTrue(u.queryParameter("Fields")!!.contains("Overview"))
    }

    @Test fun anOrdinaryListingNeverHoldsOne() = runTest {
        // Jellyfin answers a season's /Items with its missing episodes whatever the user's setting
        assertEquals(listOf("e1", "e2", "e4"), source().children("s1").getOrThrow().map { it.id })
    }

    @Test fun nextEpisodeAndTheShelfSkipThem() = runTest {
        display = true
        val api = JellyfinPlaybackApi(Fixtures.IDENTITY)
        assertEquals("e4", api.nextEpisode(session(), ep("e2", 2)).getOrThrow()?.id)
        assertEquals("the last one there has no next", null, api.nextEpisode(session(), ep("e4", 4)).getOrThrow())
        val row = EpisodeShelf.order(api.episodes(session(), ep("e2", 2)).getOrThrow(), ep("e2", 2))
        assertEquals(listOf("e1", "e2", "e4"), row.cards.map { it.id })
        assertTrue(asked.all { it.queryParameter("IsMissing") == "false" })
    }

    @Test fun anEpisodeOnAnyServerIsntMissing() = runTest {
        plexHas(1, 2, 3)
        val copies = listOf(plexShow, show)
        val sources = listOf(plexSource(), source())
        assertEquals(listOf("v5"), MissingEpisodesLoader.episodes(1, copies, sources).map { it.id })
        // Jellyfin alone: both
        assertEquals(listOf("v3", "v5"), MissingEpisodesLoader.episodes(1, listOf(show), sources).map { it.id })
        // opened from an episode: its show
        assertEquals(listOf("v3", "v5"), MissingEpisodesLoader.episodes(1, listOf(ep("e1", 1)), sources).map { it.id })
    }

    @Test fun aServerThatCantAnswerMeansNoGuess() = runTest {
        plexHas(1, fails = true)
        assertTrue(MissingEpisodesLoader.episodes(1, listOf(show, plexShow), listOf(plexSource(), source())).isEmpty())
    }

    @Test fun aPlexOnlyShowAsksNothing() = runTest {
        assertTrue(MissingEpisodesLoader.episodes(1, listOf(plexShow), listOf(plexSource(), source())).isEmpty())
        assertTrue(MissingEpisodesLoader.seasons(listOf(plexShow), listOf(plexSource(), source())).missing.isEmpty())
        assertEquals(0, plex.requestCount + jf.requestCount)
    }

    @Test fun aMultiEpisodeFileCoversItsNumbers() = runTest {
        episodes = listOf(E("e1", 1, 1, end = 3), E("v2", 1, 2, virtual = true), E("v4", 1, 4, virtual = true))
        assertEquals(listOf("v4"), MissingEpisodesLoader.episodes(1, listOf(show), listOf(source())).map { it.id })
    }

    @Test fun entirelyMissingSeasonsAreToldFromFolderlessOnes() = runTest {
        episodes = episodes + E("w1", 2, 1, virtual = true)
        // the user doesn't display missing episodes: the server doesn't list season 2
        assertEquals(MissingEpisodesLoader.Seasons(), MissingEpisodesLoader.seasons(listOf(show), listOf(source())))
        display = true
        val got = MissingEpisodesLoader.seasons(listOf(show), listOf(source()))
        assertEquals(listOf("s2"), got.missing.map { it.id })
        val listed = SeasonTabs.tabs(source().children("show").getOrThrow())
        assertEquals(listOf("s1", "s2"), listed.map { it.id })
        assertEquals("off: the empty season's tab goes", listOf("s1"), got.tabs(listed, show = false).map { it.id })
        assertEquals(listOf("s1" to true, "s2" to false), got.tabs(listed, show = true).map { it.id to it.unwatched })
    }

    @Test fun aSeasonAnotherServerHasIsNotAMissingOne() = runTest {
        episodes = listOf(E("v1", 1, 1, virtual = true))
        display = true
        plexHas(1)
        val got = MissingEpisodesLoader.seasons(listOf(show, plexShow), listOf(plexSource(), source()))
        assertTrue(got.missing.isEmpty())
        assertEquals(setOf("s1"), got.emptyIds)
    }

    @Test fun aShowNeverOpensOnAMissingOrFinishedSeason() = runTest {
        val tabs = listOf(SeasonTabs.Tab("s1", 1, "Season 1", true), SeasonTabs.Tab("s2", 2, "Season 2", true), SeasonTabs.Tab("s3", 3, "Season 3", true))
        val seasons = mapOf("s1" to emptyList(), "s2" to listOf(ep("a", 1, 2).copy(played = true)), "s3" to listOf(ep("b", 1, 3)))
        assertEquals(2, SeasonTabs.opened(tabs, show) { seasons[it.id] })
        // everything there is watched: the first season with episodes
        assertEquals(1, SeasonTabs.opened(tabs, show) { t -> seasons[t.id]?.map { it.copy(played = true) } })
        // an episode opens on its own season; a failed listing changes nothing
        assertEquals(0, SeasonTabs.opened(tabs, ep("x", 1)) { emptyList() })
        assertEquals(0, SeasonTabs.opened(tabs, show) { null })
        assertEquals(-1, SeasonTabs.opened(emptyList(), show) { null })
        assertFalse(SeasonTabs.show(emptyList()))
    }
}
