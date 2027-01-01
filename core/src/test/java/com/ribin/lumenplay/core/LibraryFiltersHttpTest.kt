package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.BrowseQuery
import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.library.JellyfinLibrarySource
import com.ribin.lumenplay.core.library.LibraryFilters
import com.ribin.lumenplay.core.library.LibraryPager
import com.ribin.lumenplay.core.library.PlexLibrarySource
import com.ribin.lumenplay.core.library.WatchFilter
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

/** The Movies / Shows filters as the servers are asked for them (the rules: spec/cases/library-filters.json). */
class LibraryFiltersHttpTest {
    private lateinit var server: MockWebServer
    private val asked: MutableList<HttpUrl> = Collections.synchronizedList(mutableListOf())
    private var answer: (HttpUrl) -> String = { "{}" }
    private val base get() = server.url("/").toString()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = request.requestUrl!!.let { asked += it; MockResponse().setBody(answer(it)) }
        }
        server.start()
    }
    @After fun tearDown() { server.shutdown() }

    private fun plex() = PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
    private fun jf() = JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))
    private val films = Library(Fixtures.PLEX, "1", "Films", LibraryKind.MOVIES)
    private val jfMovies = Library(Fixtures.JELLYFIN, "jm", "Movies", LibraryKind.MOVIES)
    private val jfShows = Library(Fixtures.JELLYFIN, "js", "Shows", LibraryKind.SHOWS)

    private fun plexRows(vararg rows: String, total: Int = rows.size) = """{"MediaContainer":{"size":${rows.size},"totalSize":$total,"Metadata":[${rows.joinToString(",")}]}}"""
    private fun jfRows(vararg rows: String, total: Int = rows.size) = """{"Items":[${rows.joinToString(",")}],"TotalRecordCount":$total}"""

    @Test fun plexSendsItsOwnFiltersAndTheLibrarysRatingLabels() = runTest {
        answer = { u ->
            if (u.encodedPath.endsWith("/contentRating")) """{"MediaContainer":{"Directory":[{"key":"PG","title":"PG"},{"key":"R","title":"R"},{"key":"de%2F12","title":"de/12"}]}}"""
            else plexRows("""{"ratingKey":"1","type":"movie","title":"A","year":2014,"contentRating":"PG"}""")
        }
        val src = plex()
        val f = LibraryFilters(WatchFilter.UNWATCHED, uhd = true, hdr = true, decade = 2010, maxAge = 12)
        assertEquals(listOf("1"), src.browse(films, BrowseQuery(filters = f), 0, 50).getOrThrow().items.map { it.id })
        src.browse(films, BrowseQuery(filters = f), 50, 50).getOrThrow()
        val u = asked.last()
        assertEquals(listOf("1", "4k", "1", "2010", "PG,de/12"), listOf("unwatched", "resolution", "hdr", "decade", "contentRating").map(u::queryParameter))
        assertEquals("the labels are read once", 1, asked.count { it.encodedPath.endsWith("/contentRating") })
    }

    @Test fun noRatingInTheLibraryFitsTheAgeMeansNothingNotEverything() = runTest {
        answer = { """{"MediaContainer":{"Directory":[{"title":"R"}]},"OfficialRatings":["R"]}""" }
        val q = BrowseQuery(filters = LibraryFilters(maxAge = 6))
        assertEquals(0, plex().browse(films, q, 0, 50).getOrThrow().total)
        assertEquals(0, jf().browse(jfMovies, q, 0, 50).getOrThrow().total)
        assertTrue(asked.none { it.encodedPath.endsWith("/all") || it.encodedPath.endsWith("/Items") })
    }

    @Test fun jellyfinHdrFilmsAreReadFromTheirFilesAndPagingGoesOn() = runTest {
        answer = { jfRows("""{"Id":"a","Type":"Movie","Name":"A","MediaSources":[{"Id":"a","MediaStreams":[{"Type":"Video","Width":3840,"Height":2160,"VideoRangeType":"HDR10"}]}]}""",
            """{"Id":"b","Type":"Movie","Name":"B","MediaSources":[{"Id":"b","MediaStreams":[{"Type":"Video","Width":3840,"Height":2160,"VideoRangeType":"SDR"}]}]}""", total = 300) }
        val p = jf().browse(jfMovies, BrowseQuery(filters = LibraryFilters(hdr = true)), 0, 60).getOrThrow()
        assertEquals(listOf("a"), p.items.map { it.id })
        assertEquals(2 to 300, p.scanned to p.total)
        assertTrue(asked.single().queryParameter("Fields")!!.contains("MediaSources"))
    }

    @Test fun jellyfin4kShowsComeFromTheir4kEpisodes() = runTest {
        answer = { u ->
            if (u.queryParameter("IncludeItemTypes") == "Episode") jfRows("""{"Id":"e1","SeriesId":"s2"}""", """{"Id":"e2","SeriesId":"s2"}""")
            else jfRows("""{"Id":"s1","Type":"Series","Name":"One"}""", """{"Id":"s2","Type":"Series","Name":"Two"}""")
        }
        assertEquals(listOf("s2"), jf().browse(jfShows, BrowseQuery(filters = LibraryFilters(uhd = true)), 0, 60).getOrThrow().items.map { it.id })
        assertEquals("true", asked.first().queryParameter("Is4K"))
        assertNull(asked.last().queryParameter("Is4K"))
    }

    @Test fun jellyfinShowsInProgressByTheirEpisodeCounts() = runTest {
        answer = { jfRows("""{"Id":"s1","Type":"Series","Name":"New","RecursiveItemCount":8,"UserData":{"UnplayedItemCount":8}}""",
            """{"Id":"s2","Type":"Series","Name":"Begun","RecursiveItemCount":8,"UserData":{"UnplayedItemCount":3}}""",
            """{"Id":"s3","Type":"Series","Name":"Seen","RecursiveItemCount":8,"UserData":{"UnplayedItemCount":0,"Played":true}}""") }
        assertEquals(listOf("s2"), jf().browse(jfShows, BrowseQuery(filters = LibraryFilters(WatchFilter.IN_PROGRESS)), 0, 60).getOrThrow().items.map { it.id })
        assertNull("10.11 counts a begun show as played", asked.single().queryParameter("IsPlayed"))
    }

    @Test fun aLetterStartsTheListingThereAndPagesOnFromIt() = runTest {
        val names = List(300) { "${'A' + it * 26 / 300}$it" }
        answer = { u ->
            val start = u.queryParameter("StartIndex")!!.toInt()
            jfRows(*names.drop(start).take(u.queryParameter("Limit")!!.toInt()).map { """{"Id":"$it","Type":"Movie","Name":"$it"}""" }.toTypedArray(), total = names.size)
        }
        val src = jf()
        val at = names.indexOfFirst { it.startsWith("M") }
        val q = BrowseQuery(BrowseSort.TITLE, letter = "M")
        val first = src.browse(jfMovies, q, 0, 50).getOrThrow()
        assertEquals(names[at], first.items.first().id)
        assertEquals(300 - at, first.total)
        asked.clear()
        assertEquals(names[at + 50], src.browse(jfMovies, q, 50, 50).getOrThrow().items.first().id)
        assertEquals("found once", 1, asked.size)
        src.browse(jfMovies, q.copy(sort = BrowseSort.ADDED), 0, 50).getOrThrow()
        assertEquals("another sort has no letters", "0", asked.last().queryParameter("StartIndex"))
    }

    @Test fun watchedOnPlexKeepsJellyfinsCopyOutOfUnwatched() = runBlocking {
        // (real time: the pager's timeouts would fire at once on the test clock)
        answer = { u ->
            when {
                u.queryParameter("unwatched") == "0" -> plexRows("""{"ratingKey":"1","type":"movie","title":"Dune","year":2021,"viewCount":1,"Guid":[{"id":"imdb://tt1"}]}""")
                u.encodedPath.endsWith("/all") -> plexRows()
                u.queryParameter("IsPlayed") == "true" -> jfRows()
                else -> jfRows("""{"Id":"a","Type":"Movie","Name":"Dune","ProductionYear":2021,"ProviderIds":{"Imdb":"tt1"}}""", """{"Id":"b","Type":"Movie","Name":"Heat","ProductionYear":1995}""")
            }
        }
        val q = BrowseQuery(filters = LibraryFilters(WatchFilter.UNWATCHED))
        val both = LibraryPager(listOf(plex(), jf()), listOf(films, jfMovies), q)
        assertEquals(listOf("b"), both.loadMore().map { it.primary.id })
        // the same with only the Jellyfin library shown
        assertEquals(listOf("b"), LibraryPager(listOf(plex(), jf()), listOf(jfMovies), q, all = listOf(films, jfMovies)).loadMore().map { it.primary.id })
    }
}
