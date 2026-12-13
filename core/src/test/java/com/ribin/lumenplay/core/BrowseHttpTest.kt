package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.BrowseQuery
import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.library.JellyfinLibrarySource
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.PlexLibrarySource
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections

/** Browse / search wiring against a local MockWebServer: GETs only, token in a header, server-side sort + filters. */
class BrowseHttpTest {
    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val base get() = server.url("/").toString()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.requestUrl!!.encodedPath
                val body = when {
                    path == "/library/sections/1/genre" -> Fixtures.read("plex_genres.json")
                    path == "/library/sections/1/all" -> Fixtures.read("plex_section_all.json")
                    path == "/library/sections/2/all" -> """{"MediaContainer":{"size":3,"totalSize":3,"Metadata":[
                        {"ratingKey":"10","type":"movie","title":"Alien"},
                        {"ratingKey":"c1","type":"collection","title":"X-Men Collection"},
                        {"ratingKey":"11","type":"movie","title":"Blade"}]}}"""
                    path == "/hubs/search" -> Fixtures.read("plex_hubs_search.json")
                    path == "/Persons" -> Fixtures.read("jf_persons.json")
                    path == "/Genres" -> """{"Items":[{"Name":"Action"},{"Name":"Drama"}]}"""
                    path.endsWith("/Items") -> Fixtures.read("jf_items.json")
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown() }

    private fun plexSource() = PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
    private fun jfSource() = JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))
    private val films = Library(Fixtures.PLEX, "1", "Films", LibraryKind.MOVIES)
    private val jfMovies = Library(Fixtures.JELLYFIN, "jm", "Movies", LibraryKind.MOVIES)

    private fun assertReadOnlyWithHeaderToken() {
        assertTrue(requests.isNotEmpty())
        requests.forEach { r ->
            assertEquals("GET", r.method)
            assertFalse("token leaked into ${r.path}", r.path!!.contains(TOKEN))
        }
    }

    @Test fun plexBrowseMapsEachSortAndPagesWithHeaders() = runTest {
        val expected = mapOf(
            BrowseSort.ADDED to "addedAt:desc",
            BrowseSort.TITLE to "titleSort",
            BrowseSort.YEAR to "originallyAvailableAt:desc",
            BrowseSort.RATING to "audienceRating:desc",
            BrowseSort.LAST_PLAYED to "lastViewedAt:desc",
        )
        val src = plexSource()
        expected.forEach { (sort, plexSort) ->
            requests.clear()
            val page = src.browse(films, BrowseQuery(sort), start = 60, size = 30).getOrThrow()
            assertEquals(120, page.total)
            assertTrue(page.items.all { it.libraryId == "1" })
            val r = requests.single()
            assertEquals(plexSort, r.requestUrl!!.queryParameter("sort"))
            assertEquals("60", r.getHeader("X-Plex-Container-Start"))
            assertEquals("30", r.getHeader("X-Plex-Container-Size"))
            assertEquals(TOKEN, r.getHeader("X-Plex-Token"))
            assertNull(r.requestUrl!!.queryParameter("genre"))
            // titles, never collection cards (a section set to "hide items in collections")
            assertEquals("1", r.requestUrl!!.queryParameter("type"))
            assertEquals("0", r.requestUrl!!.queryParameter("includeCollections"))
        }
        assertReadOnlyWithHeaderToken()
    }

    @Test fun plexCollectionCardsAreDroppedButStillCountForPaging() = runTest {
        val page = plexSource().browse(Library(Fixtures.PLEX, "2", "Films 2", LibraryKind.MOVIES), BrowseQuery(BrowseSort.TITLE), 0, 50).getOrThrow()
        assertEquals(listOf("Alien", "Blade"), page.items.map { it.title })
        assertEquals(3, page.scanned)
        assertFalse(page.hasMore)
    }

    @Test fun plexGenreFilterUsesTheTagIdLookedUpOnce() = runTest {
        val src = plexSource()
        assertEquals(listOf("Action", "Crime"), src.genres(films).getOrThrow())
        requests.clear()
        src.browse(films, BrowseQuery(BrowseSort.TITLE, genre = "crime"), 0, 50).getOrThrow()
        src.browse(films, BrowseQuery(BrowseSort.TITLE, genre = "Action"), 50, 50).getOrThrow()
        assertEquals(listOf("2818", "8"), requests.map { it.requestUrl!!.queryParameter("genre") })
        assertReadOnlyWithHeaderToken()
    }

    @Test fun plexGenreTheSectionLacksYieldsAnEmptyPageWithoutListing() = runTest {
        val page = plexSource().browse(films, BrowseQuery(genre = "Western"), 0, 50).getOrThrow()
        assertTrue(page.items.isEmpty())
        assertEquals(0, page.total)
        assertEquals(listOf("/library/sections/1/genre"), requests.map { it.requestUrl!!.encodedPath })
    }

    @Test fun plexSearchParsesHubsIntoItemsAndPeople() = runTest {
        val hits = plexSource().search("fant", 15).getOrThrow()
        val r = requests.single()
        assertEquals("fant", r.requestUrl!!.queryParameter("query"))
        assertEquals("15", r.requestUrl!!.queryParameter("limit"))
        assertEquals(listOf(MediaType.MOVIE, MediaType.SERIES, MediaType.EPISODE), hits.items.map { it.type })
        val movie = hits.items[0]
        assertEquals("Fantastic Four: First Steps", movie.sortTitle)
        assertEquals(8.1, movie.rating!!, 0.001)
        assertEquals("tt10676052", movie.ids.imdb)
        assertEquals("IT: Welcome to Derry", hits.items[2].seriesTitle)
        // the malformed actor id is dropped; music hubs are ignored
        val p = hits.people.single()
        assertEquals("Charlize Theron", p.name)
        assertEquals("27719", p.id)
        assertEquals("1", p.sectionId)
        assertEquals("actor", p.role)
        assertEquals("https://metadata-static.plex.tv/1/people/1ce5.jpg", p.photoUrl)
        assertReadOnlyWithHeaderToken()
    }

    @Test fun plexPersonTitlesFilterTheSectionByRole() = runTest {
        plexSource().personTitles(PersonRef(Fixtures.PLEX, "27719", "Charlize Theron", sectionId = "1", role = "actor")).getOrThrow()
        val r = requests.single()
        assertEquals("/library/sections/1/all", r.requestUrl!!.encodedPath)
        assertEquals("27719", r.requestUrl!!.queryParameter("actor"))
        assertReadOnlyWithHeaderToken()
    }

    @Test fun jellyfinBrowseSendsSortTypeGenreAndPaging() = runTest {
        val page = jfSource().browse(jfMovies, BrowseQuery(BrowseSort.RATING, genre = "Drama"), start = 40, size = 20).getOrThrow()
        assertTrue(page.items.all { it.libraryId == "jm" })
        val u = requests.single().requestUrl!!
        assertEquals("/Users/user-1/Items", u.encodedPath)
        assertEquals("jm", u.queryParameter("ParentId"))
        assertEquals("Movie", u.queryParameter("IncludeItemTypes"))
        assertEquals("CommunityRating,SortName", u.queryParameter("SortBy"))
        assertEquals("Descending", u.queryParameter("SortOrder"))
        assertEquals("Drama", u.queryParameter("Genres"))
        assertEquals("40", u.queryParameter("StartIndex"))
        assertEquals("20", u.queryParameter("Limit"))
        assertEquals("false", u.queryParameter("CollapseBoxSetItems"))
        assertTrue(u.queryParameter("Fields")!!.contains("SortName"))
        assertTrue(requests.single().getHeader("X-Emby-Authorization")!!.contains(TOKEN))
        assertReadOnlyWithHeaderToken()
    }

    @Test fun jellyfinTitleSortIsAscendingAndShowsAskForSeries() = runTest {
        jfSource().browse(Library(Fixtures.JELLYFIN, "js", "Shows", LibraryKind.SHOWS), BrowseQuery(BrowseSort.TITLE), 0, 50).getOrThrow()
        val u = requests.single().requestUrl!!
        assertEquals("SortName", u.queryParameter("SortBy"))
        assertEquals("Ascending", u.queryParameter("SortOrder"))
        assertEquals("Series", u.queryParameter("IncludeItemTypes"))
        assertNull(u.queryParameter("Genres"))
    }

    @Test fun jellyfinSearchAsksTitlesEpisodesAndPeople() = runTest {
        val hits = jfSource().search("zen", 20).getOrThrow()
        val asked = requests.map { it.requestUrl!! }
        val types = asked.filter { it.encodedPath.endsWith("/Items") }.map { it.queryParameter("IncludeItemTypes") }.toSet()
        assertEquals(setOf("Movie,Series", "Episode"), types)
        assertTrue(asked.filter { it.encodedPath.endsWith("/Items") }.all { it.queryParameter("searchTerm") == "zen" })
        assertEquals("zen", asked.single { it.encodedPath == "/Persons" }.queryParameter("searchTerm"))
        assertEquals(listOf("Zendaya", "Zendaya Double"), hits.people.map { it.name })
        assertEquals("/Items/p1/Images/Primary", hits.people[0].photo!!.path)
        assertNull(hits.people[1].photo)
        assertTrue(hits.items.isNotEmpty())
        assertReadOnlyWithHeaderToken()
    }

    @Test fun jellyfinGenresAndPersonTitles() = runTest {
        val src = jfSource()
        assertEquals(listOf("Action", "Drama"), src.genres(jfMovies).getOrThrow())
        src.personTitles(PersonRef(Fixtures.JELLYFIN, "p1", "Zendaya")).getOrThrow()
        val u = requests.last().requestUrl!!
        assertEquals("p1", u.queryParameter("PersonIds"))
        assertEquals("Movie,Series", u.queryParameter("IncludeItemTypes"))
        assertReadOnlyWithHeaderToken()
    }
}
