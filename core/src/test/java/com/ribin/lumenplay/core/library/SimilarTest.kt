package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.runBlocking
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
import java.util.Collections

/** "More like this": the pure merge (same cases as tv/web/test/similar.test.ts) and the HTTP wiring. */
class SimilarTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    // ---- SimilarTitles.build ------------------------------------------------------------

    @Test fun mergesAcrossServersAndInterleaves() {
        val title = listOf(item(plex, "p-dune", imdb = "tt9990001"), item(jf, "j-dune", imdb = "tt9990001"))
        val fromPlex = listOf(item(plex, "p-a", imdb = "tt9990002"), item(plex, "p-b", imdb = "tt9990003"), item(plex, "p-c", imdb = "tt9990004"))
        val fromJf = listOf(item(jf, "j-b", imdb = "tt9990003"), item(jf, "j-d", imdb = "tt9990005"))
        val out = SimilarTitles.build(title, listOf(fromPlex, fromJf))
        // round-robin: p-a, j-b, p-b(joins j-b), j-d, p-c
        assertEquals(listOf("p-a", "j-b", "j-d", "p-c"), out.map { it.primary.id })
        // one card with both versions, the version picker's input
        assertEquals(listOf("j-b", "p-b"), out[1].versions.map { it.id })
        assertEquals(listOf(plex), out[1].alsoOn)
    }

    @Test fun dropsTheTitleItselfOnEveryServer() {
        val title = listOf(item(plex, "p-dune", imdb = "tt9990001"))
        val fromPlex = listOf(item(plex, "p-dune", imdb = "tt9990001"), item(plex, "p-a", imdb = "tt9990002"))
        // the Jellyfin copy of the title (same id → same title) is dropped too, though Jellyfin isn't a version yet
        val fromJf = listOf(item(jf, "j-dune", imdb = "tt9990001"), item(jf, "j-x", title = "Dune").copy(year = 2021))
        val t = title.map { it.copy(title = "Dune", year = 2021) }
        val out = SimilarTitles.build(t, listOf(fromPlex, fromJf))
        assertEquals(listOf("p-a"), out.map { it.primary.id })
    }

    @Test fun keepsOnlyTheTitlesOwnTypeAndCaps() {
        val movie = listOf(item(plex, "m", imdb = "tt9990001"))
        val mixed = listOf(
            item(plex, "s", type = MediaType.SERIES, imdb = "tt9990009"),
            item(plex, "e", type = MediaType.EPISODE),
        ) + (1..30).map { item(plex, "m$it", imdb = "tt10$it") }
        val out = SimilarTitles.build(movie, listOf(mixed))
        assertEquals(SimilarTitles.LIMIT, out.size)
        assertTrue(out.all { it.primary.type == MediaType.MOVIE })
        assertEquals("m1", out.first().primary.id)
        // shows get similar shows
        val show = listOf(item(jf, "show", type = MediaType.SERIES, imdb = "tt9990007"))
        assertEquals(listOf("s"), SimilarTitles.build(show, listOf(mixed)).map { it.primary.id })
    }

    @Test fun episodesAndEmptyAnswersGiveNoRow() {
        val ep = listOf(item(plex, "e", type = MediaType.EPISODE))
        assertTrue(SimilarTitles.build(ep, listOf(listOf(item(plex, "x")))).isEmpty())
        assertTrue(SimilarTitles.build(listOf(item(plex, "m")), listOf(emptyList(), emptyList())).isEmpty())
        assertTrue(SimilarTitles.build(emptyList(), listOf(listOf(item(plex, "x")))).isEmpty())
    }

    // ---- HTTP: Plex /similar + Jellyfin /Items/{id}/Similar -------------------------------

    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val base get() = server.url("/").toString()
    @Volatile private var plexSimilar: MockResponse? = null

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return when (request.requestUrl!!.encodedPath) {
                    "/library/metadata/101/similar" -> plexSimilar ?: MockResponse().setBody(PLEX_SIMILAR)
                    "/Items/m1/Similar" -> MockResponse().setBody(JF_SIMILAR)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown() }

    private fun sources() = listOf(
        PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY)),
        JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY)),
    )

    private val versions = listOf(
        item(plex, "101", title = "Example Movie", imdb = "tt9990000000001"),
        item(jf, "m1", title = "Example Movie", imdb = "tt9990000000001"),
    )

    @Test fun fetchesEveryServerReadOnlyAndMerges() = runBlocking {
        val out = SimilarRepository().similar(versions, sources())
        // Plex: Alpha (tt2), Beta (tt3), the title itself and a show → dropped; Jellyfin: Beta (tt3), Gamma (tt4)
        assertEquals(listOf("Alpha", "Beta", "Gamma"), out.map { it.primary.title })
        val beta = out[1]
        assertEquals(setOf(plex, jf), beta.versions.map { it.server }.toSet())
        assertTrue(out.first { it.primary.title == "Gamma" }.primary.played)

        val plexReq = requests.first { it.requestUrl!!.encodedPath.endsWith("/similar") }
        assertEquals("1", plexReq.requestUrl!!.queryParameter("includeGuids"))
        val jfReq = requests.first { it.requestUrl!!.encodedPath.endsWith("/Similar") }
        assertEquals("user-1", jfReq.requestUrl!!.queryParameter("UserId"))
        assertTrue(jfReq.requestUrl!!.queryParameter("Fields")!!.contains("ProviderIds"))
        requests.forEach { r ->
            assertEquals("GET", r.method)
            assertFalse("token leaked into ${r.path}", r.path!!.contains(TOKEN))
        }
    }

    @Test fun aPlexServerWithoutTheEndpointFallsBackQuietly() = runBlocking {
        plexSimilar = MockResponse().setResponseCode(404)
        val out = SimilarRepository().similar(versions, sources())
        assertEquals(listOf("Beta", "Gamma"), out.map { it.primary.title })
        // and an empty container is simply nothing
        plexSimilar = MockResponse().setBody("""{"MediaContainer":{"size":0}}""")
        assertEquals(listOf("Beta", "Gamma"), SimilarRepository().similar(versions, sources()).map { it.primary.title })
    }

    @Test fun onlyServersThatHaveTheTitleAreAsked() = runBlocking {
        val out = SimilarRepository().similar(versions.take(1), sources())
        assertEquals(listOf("Alpha", "Beta"), out.map { it.primary.title })
        assertTrue(requests.none { it.requestUrl!!.encodedPath.endsWith("/Similar") })
    }

    private companion object {
        val PLEX_SIMILAR = """
            {"MediaContainer":{"size":4,"Metadata":[
             {"ratingKey":"301","type":"movie","title":"Alpha","year":2001,"Guid":[{"id":"imdb://tt0000002"}]},
             {"ratingKey":"302","type":"movie","title":"Beta","year":2002,"Guid":[{"id":"imdb://tt0000003"}]},
             {"ratingKey":"101","type":"movie","title":"Example Movie","year":2010,"Guid":[{"id":"imdb://tt0000001"}]},
             {"ratingKey":"303","type":"show","title":"A Show","year":2003}]}}
        """.trimIndent()
        val JF_SIMILAR = """
            {"Items":[
             {"Id":"j-beta","Name":"Beta","Type":"Movie","ProductionYear":2002,"ProviderIds":{"Imdb":"tt0000003"}},
             {"Id":"j-gamma","Name":"Gamma","Type":"Movie","ProductionYear":2004,"ProviderIds":{"Imdb":"tt0000004"},"UserData":{"Played":true}}],
             "TotalRecordCount":2}
        """.trimIndent()
    }
}
