package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.PersonKind
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.runBlocking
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

class PersonPageTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    // ---- pure ---------------------------------------------------------------------------

    @Test fun refNeedsAnIdAndAServer() {
        assertNull(PersonPageBuilder.ref(Person("No Id", server = plex)))
        assertNull(PersonPageBuilder.ref(Person("No Server", id = "1")))
        val r = PersonPageBuilder.ref(Person("Dir", kind = PersonKind.DIRECTOR, id = "9", server = plex))!!
        assertEquals("director", r.role)
        assertEquals(plex, r.server)
        assertEquals("9", PersonPageBuilder.ref(Person("Fallback", id = "9"), fallbackServer = jf)!!.id)
    }

    @Test fun refsMatchOtherServersByNameOncePerServerAndDropPlexSections() {
        val start = PersonRef(jf, "p1", "Zendaya")
        val refs = PersonPageBuilder.refs(start, listOf(
            PersonRef(plex, "11", "ZENDAYA", sectionId = "1", role = "actor"),
            PersonRef(plex, "11", "Zendaya", sectionId = "2", role = "actor"),
            PersonRef(plex, "12", "Zendaya Double"),
            PersonRef(jf, "p9", "Zendaya"), // the start's own server: already known
        ))
        assertEquals(listOf(jf to "p1", plex to "11"), refs.map { it.server to it.id })
        assertNull(refs[1].sectionId)
    }

    @Test fun pageTakesTheFirstValueOfEachFieldAndBuildsLinks() {
        val refs = listOf(PersonRef(plex, "11", "Zendaya", photoUrl = "https://x/z.jpg"), PersonRef(jf, "p1", "Zendaya"))
        val d = PersonDetails(jf, "p1", "Zendaya", overview = "  Bio  ", birthDate = "1996-09-01", birthPlace = "Oakland, California, USA",
            ids = ExternalIds(imdb = "nm3918035", tmdb = "505710"))
        val p = PersonPageBuilder.page("Zendaya", refs, listOf(d), SearchGroups(), emptyList())
        assertEquals("Bio", p.overview)
        assertEquals("1996-09-01", p.birthDate)
        assertEquals("Oakland, California, USA", p.birthPlace)
        assertEquals("https://x/z.jpg", p.photoUrl) // details had no face: the ref's
        assertEquals(plex, p.photoServer)
        assertEquals(listOf("https://www.imdb.com/name/nm3918035", "https://www.themoviedb.org/person/505710"), p.links.map { it.url })
        assertEquals(listOf(plex, jf), p.servers)
    }

    @Test fun datesAndAge() {
        assertEquals("1 September 1996", PersonPageBuilder.formatDate("1996-09-01"))
        assertEquals("sometime", PersonPageBuilder.formatDate("sometime"))
        assertNull(PersonPageBuilder.formatDate(null))
        assertEquals(30, PersonPageBuilder.age("1996-09-01", null, "2026-12-12"))
        assertEquals(29, PersonPageBuilder.age("1996-12-13", null, "2026-12-12"))
        assertEquals(53, PersonPageBuilder.age("1926-06-01", "1979-08-31", "2026-12-12"))
        assertNull(PersonPageBuilder.age(null, null, "2026-12-12"))
    }

    @Test fun jellyfinPersonDetailsParse() {
        val d = JellyfinParser.personDetails(PERSON_JSON, jf)!!
        assertEquals("p1", d.id)
        assertEquals("Actor One", d.name)
        assertEquals("An actor.", d.overview)
        assertEquals("1970-02-03", d.birthDate)
        assertNull(d.deathDate) // "0001-…" = unknown
        assertEquals("Lyon, France", d.birthPlace)
        assertEquals("/Items/p1/Images/Primary", d.photo!!.path)
        assertEquals("nm0000001", d.ids.imdb)
        assertEquals("31", d.ids.tmdb)
    }

    // ---- repository against MockWebServer ---------------------------------------------

    // real I/O + timeouts: runBlocking (runTest would skip the timeout at once)
    @Test fun loadAsksBothServersForDetailsAndTitles() = runBlocking {
        val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val u = request.requestUrl!!
                val body = when (u.encodedPath) {
                    "/library/sections" -> Fixtures.read("plex_sections.json")
                    "/library/sections/1/all" -> Fixtures.read("plex_section_all.json")
                    "/library/sections/2/all" -> """{"MediaContainer":{"size":0}}"""
                    "/Persons" -> """{"Items":[{"Name":"Actor One","Id":"p1","Type":"Person"},{"Name":"Actor Two","Id":"p2","Type":"Person"}]}"""
                    "/Users/user-1/Items/p1" -> PERSON_JSON
                    "/Users/user-1/Items" -> Fixtures.read("jf_items.json")
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        srv.start()
        try {
            val base = srv.url("/").toString()
            val sources = listOf(
                PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY)),
                JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY)),
            )
            // a Details cast entry from the Plex copy: tag id, no section
            val start = PersonPageBuilder.ref(Person("Actor One", id = "30561", server = plex))!!
            val page = PersonRepository().load(sources, start)

            val urls = requests.map { it.requestUrl!! }
            assertEquals("Actor One", urls.single { it.encodedPath == "/Persons" }.queryParameter("searchTerm"))
            // every Plex movie + show section, by the tag id; never the music section
            val plexAsked = urls.filter { it.encodedPath.startsWith("/library/sections/") }
            assertEquals(setOf("/library/sections/1/all", "/library/sections/2/all"), plexAsked.map { it.encodedPath }.toSet())
            assertTrue(plexAsked.all { it.queryParameter("actor") == "30561" })
            assertEquals("PremiereDate,SortName", urls.single { it.encodedPath == "/Users/user-1/Items" && it.queryParameter("PersonIds") == "p1" }.queryParameter("SortBy"))
            assertTrue(urls.single { it.encodedPath == "/Users/user-1/Items/p1" }.queryParameter("Fields")!!.contains("ProductionLocations"))
            requests.forEach { r ->
                assertEquals("GET", r.method)
                assertFalse("token leaked into ${r.path}", r.path!!.contains(TOKEN))
            }

            assertEquals(listOf(plex to "30561", jf to "p1"), page.refs.map { it.server to it.id })
            assertEquals("An actor.", page.overview)
            assertEquals("Lyon, France", page.birthPlace)
            assertEquals(jf, page.photoServer)
            assertTrue(page.movies.isNotEmpty() || page.shows.isNotEmpty())
            assertTrue(page.failedServers.isEmpty())
        } finally { srv.shutdown() }
    }

    @Test fun aFailingServerStillShowsTheOthers() = runTest {
        val good = object : LibrarySource by NoopSource(jf) {
            override suspend fun personDetails(person: PersonRef) = Result.success<PersonDetails?>(PersonDetails(jf, "p1", "A", overview = "Bio"))
        }
        val bad = object : LibrarySource by NoopSource(plex) {
            override suspend fun findPeople(name: String) = Result.failure<List<PersonRef>>(IllegalStateException("down"))
        }
        val page = PersonRepository().load(listOf(good, bad), PersonRef(jf, "p1", "A"))
        assertEquals("Bio", page.overview)
        assertEquals(listOf(plex), page.failedServers)
    }

    private companion object {
        const val PERSON_JSON = """{"Name":"Actor One","Id":"p1","Type":"Person","Overview":"An actor.",
            "PremiereDate":"1970-02-03T00:00:00.0000000Z","EndDate":"0001-01-01T00:00:00.0000000Z",
            "ProductionLocations":["Lyon, France"],"ProviderIds":{"Imdb":"nm0000001","Tmdb":"31"},
            "ImageTags":{"Primary":"tag1"}}"""
    }
}
