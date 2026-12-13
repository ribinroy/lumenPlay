package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.PersonKind
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** Scriptable in-memory source; records which calls were made. */
internal class FakeSource(
    override val server: Server,
    val libs: List<Library> = emptyList(),
    val cw: List<MediaItem> = emptyList(),
    val next: List<MediaItem> = emptyList(),
    val recent: List<MediaItem> = emptyList(),
    val items: Map<String, List<MediaItem>> = emptyMap(),
    val fail: Boolean = false,
    val gate: CompletableDeferred<Unit>? = null,
) : LibrarySource {
    val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    override val session: ServerSession get() = error("unused")
    override val capabilities = ServerCapabilities.READ_ONLY

    private suspend fun <T> r(name: String, v: T): Result<T> {
        calls += name
        gate?.await()
        return if (fail) Result.failure(RuntimeException("down")) else Result.success(v)
    }

    override suspend fun libraries() = r("libraries", libs)
    override suspend fun watching() = r("watching", Watching(cw, next))
    override suspend fun recentlyAdded(limit: Int) = r("recent", recent)
    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int) = r("items:${library.id}:$sort", items[library.id].orEmpty())
    override suspend fun details(id: String): Result<MediaItem> = Result.failure(UnsupportedOperationException())
    override suspend fun children(parentId: String) = r("children", emptyList<MediaItem>())
    override suspend fun findSame(item: MediaItem, series: MediaItem?) = r("findSame", emptyList<MediaItem>())
    override suspend fun trailer(item: MediaItem) = r("trailer", null as String?)
}

class HomeRepositoryTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN
    private val films = Library(plex, "1", "Films", LibraryKind.MOVIES)
    private val jfMovies = Library(jf, "jm", "Movies", LibraryKind.MOVIES)
    private val jfShows = Library(jf, "js", "Shows", LibraryKind.SHOWS)

    @Test fun buildsConfiguredRowsFromBothServersConcurrently() = runTest {
        // both sources block until both have been asked → proves the calls run concurrently
        val gate = CompletableDeferred<Unit>()
        val p = FakeSource(plex, libs = listOf(films), gate = gate,
            cw = listOf(item(plex, "p-dune", imdb = "tt15239678", resume = 5, lastPlayed = 1)),
            recent = listOf(item(plex, "p-new", added = 5)),
            items = mapOf("1" to listOf(item(plex, "p-film", release = "2020-01-01"))))
        val j = FakeSource(jf, libs = listOf(jfMovies, jfShows), gate = gate,
            cw = listOf(item(jf, "j-dune", imdb = "tt15239678", resume = 5, lastPlayed = 2)),
            next = listOf(item(jf, "j-next", MediaType.EPISODE, series = "Andor")),
            recent = listOf(item(jf, "j-new", added = 9)),
            items = mapOf("jm" to listOf(item(jf, "j-film", release = "2024-01-01")),
                "js" to listOf(item(jf, "j-show", MediaType.SERIES))))
        val repo = HomeRepository(clock = { 42L })
        val load = async { repo.load(listOf(p, j), HomeRowsConfig()) }
        while (!(p.calls.contains("libraries") && j.calls.contains("libraries"))) delay(1)
        gate.complete(Unit)
        val snap: HomeSnapshot = load.await()

        assertEquals(listOf("continue_watching", "up_next", "recently_added", "movies", "shows"), snap.rows.map { it.key })
        val cw = snap.rows[0]
        assertEquals("Plex + Jellyfin", cw.subtitle)
        assertEquals(1, cw.items.size) // Dune once…
        assertEquals(listOf("j-dune", "p-dune"), cw.items[0].versions.map { it.id }) // …with both versions
        assertEquals(listOf("j-new", "p-new"), snap.rows[2].items.map { it.primary.id })
        assertEquals(listOf("j-film", "p-film"), snap.rows[3].items.map { it.primary.id })
        assertEquals(CardStyle.LANDSCAPE, cw.style)
        assertEquals(CardStyle.PORTRAIT, snap.rows[2].style)
        assertEquals(3, snap.libraries.size)
        assertTrue(snap.failedServers.isEmpty())
        assertEquals(42L, snap.loadedAtMs)
        // Movies / Shows rows ask for newest releases; per-library rows are off by default
        assertTrue("items:1:NEWEST_RELEASE" in p.calls)
        assertTrue(snap.find(item(plex, "p-dune").key) != null)
    }

    @Test fun aFailingServerOnlyLosesItsOwnRows() = runTest {
        val p = FakeSource(plex, fail = true)
        val j = FakeSource(jf, libs = listOf(jfMovies), cw = listOf(item(jf, "j1", resume = 3, lastPlayed = 1)))
        val snap = HomeRepository().load(listOf(p, j), HomeRowsConfig())
        assertEquals(listOf(plex), snap.failedServers)
        assertEquals(listOf("j1"), snap.rows.first { it.kind == HomeRowKind.CONTINUE_WATCHING }.items.map { it.primary.id })
    }

    @Test fun disabledRowsAreNotFetchedAndEmptyRowsHidden() = runTest {
        val p = FakeSource(plex, libs = listOf(films), cw = emptyList(), recent = listOf(item(plex, "r", added = 1)))
        val cfg = HomeRowsConfig(listOf(
            RowSetting(HomeRowKeys.RECENTLY_ADDED, true),
            RowSetting(HomeRowKeys.CONTINUE_WATCHING, false), RowSetting(HomeRowKeys.UP_NEXT, false),
            RowSetting(HomeRowKeys.MOVIES, false), RowSetting(HomeRowKeys.SHOWS, false),
            RowSetting(HomeRowKeys.library(films), true),
        ))
        val snap = HomeRepository().load(listOf(p), cfg)
        assertFalse("watching" in p.calls)
        assertTrue("items:1:NEWEST_ADDED" in p.calls)
        assertFalse("items:1:NEWEST_RELEASE" in p.calls)
        // the library row is empty → hidden; only Recently Added remains
        assertEquals(listOf(HomeRowKeys.RECENTLY_ADDED), snap.rows.map { it.key })
    }

    @Test fun libraryRowUsesLibraryTitleAndServer() = runTest {
        val p = FakeSource(plex, libs = listOf(films), items = mapOf("1" to listOf(item(plex, "f1"))))
        val cfg = HomeRowsConfig(listOf(RowSetting(HomeRowKeys.library(films), true)) +
            HomeRowKeys.BUILT_IN.map { RowSetting(it, false) })
        // two servers connected: the row names its server
        val row = HomeRepository().load(listOf(p, FakeSource(jf)), cfg).rows.single()
        assertEquals("Films", row.title)
        assertEquals("Plex", row.subtitle)
        assertEquals(HomeRowKind.LIBRARY, row.kind)
        // only that server connected: no subtitle (ServerMarks — every title is evidently from it)
        assertEquals(null, HomeRepository().load(listOf(p), cfg).rows.single().subtitle)
    }

    @Test fun versionsOfAddsMatchesFromOtherServers() = runTest {
        val dunePlex = item(plex, "p", imdb = "tt15239678")
        val duneJf = item(jf, "j", imdb = "tt15239678")
        val j = object : LibrarySource by FakeSource(jf) {
            override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(listOf(duneJf))
        }
        val versions = HomeRepository().versionsOf(dunePlex, null, listOf(FakeSource(plex), j))
        assertEquals(listOf("p", "j"), versions.map { it.id })
        // no provider ids → nothing to look up
        assertEquals(listOf("x"), HomeRepository().versionsOf(item(plex, "x"), null, listOf(j)).map { it.id })
    }

    @Test fun matchTargetsOfACardWithOneCopyFindsEveryServer() = runTest {
        // a Continue Watching card knows only its in-progress Plex copy; Jellyfin has it too
        val orchardPlex = item(plex, "p", imdb = "tt9000101", resume = 5)
        val orchardJf = item(jf, "j", imdb = "tt9000101")
        val j = object : LibrarySource by FakeSource(jf) {
            override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(listOf(orchardJf))
        }
        val sources = listOf(FakeSource(plex), j)
        val targets = HomeRepository().matchTargetsOf(MergedTitle(orchardPlex), sources)
        assertEquals(listOf(plex, jf), targets.map { it.server })
        // …so every action plans one step per server, not just the card's
        val steps = com.ribin.lumenplay.core.identify.MatchPlanner.plan(
            com.ribin.lumenplay.core.identify.MatchAction.REFRESH, targets, { true })
        assertEquals(listOf(plex, jf), steps.map { it.target.server })
    }

    @Test fun matchTargetsOfAnEpisodeCardReadsItsShowAndFindsItElsewhere() = runTest {
        // an Up Next episode: its show (no ids on the card) is read in full, then found on Jellyfin
        val ep = item(plex, "e1", MediaType.EPISODE, series = "Andor").copy(seriesId = "s1")
        val showPlex = item(plex, "s1", MediaType.SERIES, title = "Andor", imdb = "tt9253284")
        val showJf = item(jf, "js", MediaType.SERIES, title = "Andor", imdb = "tt9253284")
        val p = object : LibrarySource by FakeSource(plex) {
            override suspend fun details(id: String) = if (id == "s1") Result.success(showPlex) else Result.failure(NoSuchElementException(id))
        }
        val j = object : LibrarySource by FakeSource(jf) {
            override suspend fun findSame(item: MediaItem, series: MediaItem?) =
                Result.success(if (item.ids.matches(showJf.ids)) listOf(showJf) else emptyList())
        }
        val targets = HomeRepository().matchTargetsOf(MergedTitle(ep), listOf(p, j))
        assertEquals(listOf("s1", "js"), targets.map { it.id })
        assertTrue(targets.all { it.type == MediaType.SERIES })
        // nothing identifiable → nothing to do
        assertTrue(HomeRepository().matchTargetsOf(MergedTitle(item(plex, "c", MediaType.COLLECTION)), listOf(p, j)).isEmpty())
    }

    @Test fun copiesOfAMovieCardFindsEveryServerOwnCopyFirst() = runTest {
        // "Mark as watched" on a Plex card: the Jellyfin copy gets it too
        val moviePlex = item(plex, "p", imdb = "tt9000101")
        val movieJf = item(jf, "j", imdb = "tt9000101")
        val j = object : LibrarySource by FakeSource(jf) {
            override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(listOf(movieJf))
        }
        assertEquals(listOf("p", "j"), HomeRepository().copiesOf(moviePlex, null, listOf(FakeSource(plex), j)).map { it.id })
        // a copy Home already merged is reused, and one copy per server
        assertEquals(listOf("p", "j"), HomeRepository().copiesOf(moviePlex, MergedTitle(moviePlex, listOf(moviePlex, movieJf)), listOf(FakeSource(plex), FakeSource(jf))).map { it.id })
    }

    @Test fun copiesOfAnEpisodeWithoutIdsReadsItAndKeepsTheType() = runTest {
        val epCard = item(plex, "e1", MediaType.EPISODE, series = "Andor")
        val epFull = item(plex, "e1", MediaType.EPISODE, series = "Andor", tvdb = "777")
        val epJf = item(jf, "je", MediaType.EPISODE, series = "Andor", tvdb = "777")
        val showJf = item(jf, "js", MediaType.SERIES, title = "Andor", tvdb = "777")
        val p = object : LibrarySource by FakeSource(plex) {
            override suspend fun details(id: String) = Result.success(epFull)
        }
        val j = object : LibrarySource by FakeSource(jf) {
            override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(listOf(showJf, epJf))
        }
        val copies = HomeRepository().copiesOf(epCard, null, listOf(p, j))
        assertEquals(listOf("e1", "je"), copies.map { it.id })
        // the lookup finds nothing → just the card's own copy
        assertEquals(listOf("e1"), HomeRepository().copiesOf(epCard, null, listOf(FakeSource(plex), FakeSource(jf))).map { it.id })
    }
}

/** Sources against a MockWebServer: real parsing, and proof that only GETs are sent. */
class LibrarySourceHttpTest {
    private fun server(routes: Map<String, String>): MockWebServer = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                return routes[path]?.let { MockResponse().setBody(Fixtures.read(it)) } ?: MockResponse().setResponseCode(404)
            }
        }
        start()
    }

    @Test fun plexWatchingSplitsDeckAndFindsTheNextEpisode() = runTest {
        val srv = server(mapOf(
            "/library/onDeck" to "plex_ondeck_mixed.json",
            "/library/metadata/201/children" to "plex_season_children.json",
        ))
        try {
            val src = PlexLibrarySource(Fixtures.plexSession(srv.url("/").toString()), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
            val w = src.watching().getOrThrow()
            assertEquals(listOf("303", "501"), w.continueWatching.map { it.id })
            // Plex's own unstarted pick + the episode after the in-progress S1E2
            assertEquals(listOf("404", "304"), w.upNext.map { it.id })
            val e3 = w.upNext.last()
            assertEquals("Example Show", e3.seriesTitle)
            assertEquals("/library/metadata/202/thumb/1", e3.poster?.path) // inherited show poster
            assertEquals(1_700_000_300_000L, w.continueWatching.first().lastPlayedAtMs)
            repeat(srv.requestCount) { assertEquals("GET", srv.takeRequest().method) }
        } finally { srv.shutdown() }
    }

    @Test fun plexNextEpisodeNoneWhenLastAndNoNextSeason() = runTest {
        val srv = server(mapOf("/library/metadata/201/children" to "plex_season_children.json"))
        try {
            val src = PlexLibrarySource(Fixtures.plexSession(srv.url("/").toString()), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
            val last = item(Fixtures.PLEX, "304", MediaType.EPISODE, series = "Example Show", season = 1, episode = 3)
                .copy(seasonId = "201", seriesId = "202")
            // show children → 404 → failure is contained, result is null-or-failure, never a crash
            assertNull(src.nextEpisodeAfter(last).getOrNull())
        } finally { srv.shutdown() }
    }

    @Test fun jellyfinWatchingUsesResumeAndNextUp() = runTest {
        val srv = server(mapOf(
            "/Users/user-1/Items/Resume" to "jf_resume_episode.json",
            "/Shows/NextUp" to "jf_items.json",
        ))
        try {
            val src = JellyfinLibrarySource(Fixtures.jellyfinSession(srv.url("/").toString()), ServerCapabilities(), JellyfinClient(Fixtures.IDENTITY))
            val w = src.watching().getOrThrow()
            assertEquals(listOf("e1"), w.continueWatching.map { it.id })
            assertTrue(w.upNext.isNotEmpty())
            val reqs = List(srv.requestCount) { srv.takeRequest() }
            assertTrue(reqs.all { it.method == "GET" })
            val nextUp = reqs.first { it.requestUrl!!.encodedPath == "/Shows/NextUp" }
            assertEquals("false", nextUp.requestUrl!!.queryParameter("EnableResumable"))
            assertFalse(nextUp.path!!.contains(Fixtures.TOKEN))
            // defaults: no look-back cutoff, no rewatching
            assertNull(nextUp.requestUrl!!.queryParameter("NextUpDateCutoff"))
            assertEquals("false", nextUp.requestUrl!!.queryParameter("EnableRewatching"))
        } finally { srv.shutdown() }
    }

    @Test fun jellyfinNextUpFollowsTheHomeSettings() = runTest {
        val srv = server(mapOf(
            "/Users/user-1/Items/Resume" to "jf_resume_episode.json",
            "/Shows/NextUp" to "jf_items.json",
        ))
        try {
            val src = JellyfinLibrarySource(
                Fixtures.jellyfinSession(srv.url("/").toString()), ServerCapabilities(), JellyfinClient(Fixtures.IDENTITY),
                NextUpOptions(maxDays = 30, rewatching = true),
            )
            src.watching().getOrThrow()
            val reqs = List(srv.requestCount) { srv.takeRequest() }
            val nextUp = reqs.first { it.requestUrl!!.encodedPath == "/Shows/NextUp" }.requestUrl!!
            assertEquals("true", nextUp.queryParameter("EnableRewatching"))
            val cutoff = java.time.Instant.parse(nextUp.queryParameter("NextUpDateCutoff"))
            val days = java.time.Duration.between(cutoff, java.time.Instant.now()).toDays()
            assertTrue("cutoff ~30 days back, was $days", days in 29..30)
        } finally { srv.shutdown() }
    }
}

class DetailsParsingTest {
    @Test fun plexMetadataVersionsPeopleAndTrailer() {
        val m = PlexParser.metadata(Fixtures.read("plex_metadata_movie_full.json"), Fixtures.PLEX)!!
        assertEquals(listOf("Science Fiction", "Adventure"), m.genres)
        assertEquals("PG-13", m.contentRating)
        assertEquals("2024-03-01", m.releaseDate)
        assertEquals(1_700_000_000_000L, m.addedAtMs)
        assertEquals(1_700_500_000_000L, m.lastPlayedAtMs)
        assertEquals("777", m.trailerId)
        assertEquals("1", m.libraryId)
        val v4k = m.versions[0]
        assertEquals("4K", v4k.resolution)
        assertEquals("HDR10", v4k.hdr)
        assertEquals("Atmos", v4k.audio)
        assertEquals(58_200_000_000L, v4k.sizeBytes)
        assertEquals("1080p", m.versions[1].resolution)
        assertEquals("5.1", m.versions[1].audio)
        assertNull(m.versions[1].hdr)
        assertEquals(listOf("Actor One", "Actor Two", "Some Director"), m.people.map { it.name })
        assertEquals("https://metadata-static.plex.tv/a.jpg", m.people[0].photoUrl)
        assertNull(m.people[1].photoUrl) // server-relative people paths are never used as public URLs
        assertEquals(PersonKind.DIRECTOR, m.people[2].kind)
        // person ids: the tag id (number or string in the JSON), none when PMS sent none
        assertEquals(listOf("30561", null, "4242"), m.people.map { it.id })
        assertTrue(m.people.all { it.server == Fixtures.PLEX })
    }

    @Test fun jellyfinDetailsVersionsPeopleAndDates() {
        val m = JellyfinParser.itemDetails(Fixtures.read("jf_item_details.json"), Fixtures.JELLYFIN)!!
        assertEquals(listOf("Sci-Fi", "Adventure"), m.genres)
        assertEquals("PG-13", m.contentRating)
        assertEquals("2024-03-01", m.releaseDate)
        assertTrue(m.hasLocalTrailer)
        assertEquals(java.time.Instant.parse("2024-06-01T10:00:00Z").toEpochMilli(), m.lastPlayedAtMs)
        assertEquals(java.time.Instant.parse("2024-05-01T18:22:03.1234567Z").toEpochMilli(), m.addedAtMs)
        val v = m.versions.single()
        assertEquals("1080p", v.resolution)
        assertEquals("5.1", v.audio)
        assertEquals(14_600_000_000L, v.sizeBytes)
        assertEquals("/Items/p1/Images/Primary", m.people[0].photo?.path)
        assertEquals("Director", m.people[1].role)
        assertEquals(listOf("p1", "p2"), m.people.map { it.id })
        assertTrue(m.people.all { it.server == Fixtures.JELLYFIN })
    }

    @Test fun jellyfinIsoEdgeCases() {
        assertNull(JellyfinParser.isoMillis("0001-01-01T00:00:00.0000000Z"))
        assertNull(JellyfinParser.isoMillis("not a date"))
        assertEquals(0L, JellyfinParser.isoMillis("1970-01-01T00:00:00"))
    }
}
