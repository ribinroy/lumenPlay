package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The Fix Match endpoints of each server, against a mock server: method, path, query, body, token. */
class MatchServicesHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var base: String

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        base = server.url("/").toString()
    }

    @After fun tearDown() { server.shutdown() }

    private fun plex() = PlexMatchService(Fixtures.IDENTITY, Fixtures.plexSession(base), PlexClient(Fixtures.IDENTITY))
    private fun jellyfin(kind: ServerKind = ServerKind.JELLYFIN): JellyfinMatchService {
        val s = JellyfinSession(Server(kind, "srv", kind.name), base, TOKEN, "user-1")
        return JellyfinMatchService(Fixtures.IDENTITY, s, JellyfinClient(Fixtures.IDENTITY))
    }

    private val plexMovie = MediaItem(Fixtures.PLEX, "77", MediaType.MOVIE, "Indian Soldier", year = 2012)
    private val jfShow = MediaItem(Fixtures.JELLYFIN, "show-1", MediaType.SERIES, "Dark", year = 2017)

    private fun ok(body: String = "") = MockResponse().setBody(body)

    private fun RecordedRequest.assertTokenInHeaderOnly() {
        assertFalse("token leaked into $path", path!!.contains(TOKEN))
        assertTrue(getHeader("X-Plex-Token") == TOKEN || getHeader("X-Emby-Token") == TOKEN)
    }

    // ---- Plex ------------------------------------------------------------------------------

    @Test fun plexSearchByTitleAndYear() = runTest {
        server.enqueue(ok("""{"MediaContainer":{"SearchResult":[{"guid":"plex://movie/a","name":"Thuppakki","year":2012}]}}"""))
        val got = plex().search(plexMovie, MatchQuery("Thuppakki", 2012)).getOrThrow()
        assertEquals(listOf("plex://movie/a"), got.map { it.ref })
        val r = server.takeRequest()
        assertEquals("GET", r.method)
        assertEquals("/library/metadata/77/matches", r.requestUrl!!.encodedPath)
        assertEquals("1", r.requestUrl!!.queryParameter("manual"))
        assertEquals("Thuppakki", r.requestUrl!!.queryParameter("title"))
        assertEquals("2012", r.requestUrl!!.queryParameter("year"))
        r.assertTokenInHeaderOnly()
    }

    @Test fun plexSearchByIdUsesPlexIdSyntax() = runTest {
        server.enqueue(ok("""{"MediaContainer":{}}"""))
        plex().search(plexMovie, MatchQuery(ids = ExternalIds(tmdb = "136835"))).getOrThrow()
        val url = server.takeRequest().requestUrl!!
        assertEquals("tmdb-136835", url.queryParameter("title"))
        assertEquals(null, url.queryParameter("year"))
    }

    @Test fun plexApplyRefreshUnmatchArePuts() = runTest {
        repeat(3) { server.enqueue(ok()) }
        val c = MatchCandidate(Fixtures.PLEX, "Thuppakki", 2012, source = "Plex", ref = "plex://movie/a")
        assertTrue(plex().apply(plexMovie, c).isSuccess)
        assertTrue(plex().refresh(plexMovie).isSuccess)
        assertTrue(plex().unmatch(plexMovie).isSuccess)
        val match = server.takeRequest()
        assertEquals("PUT", match.method)
        assertEquals("/library/metadata/77/match", match.requestUrl!!.encodedPath)
        assertEquals("plex://movie/a", match.requestUrl!!.queryParameter("guid"))
        assertEquals("Thuppakki", match.requestUrl!!.queryParameter("name"))
        assertEquals("2012", match.requestUrl!!.queryParameter("year"))
        match.assertTokenInHeaderOnly()
        server.takeRequest().let { assertEquals("PUT", it.method); assertEquals("/library/metadata/77/refresh", it.requestUrl!!.encodedPath) }
        server.takeRequest().let { assertEquals("PUT", it.method); assertEquals("/library/metadata/77/unmatch", it.requestUrl!!.encodedPath) }
    }

    @Test fun plexCanEditOnlyForAdminsAndRemembersTheAnswer() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val p = plex()
        assertFalse(p.canEdit())
        assertFalse(p.canEdit()) // remembered: no second probe
        assertEquals(1, server.requestCount)
        assertEquals("/:/prefs", server.takeRequest().requestUrl!!.encodedPath)

        server.enqueue(ok("""{"MediaContainer":{"Setting":[]}}"""))
        assertTrue(plex().canEdit())
    }

    @Test fun anOutageIsNotRemembered() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(ok("{}"))
        val p = plex()
        assertFalse(p.canEdit())
        assertTrue(p.canEdit())
    }

    // ---- Jellyfin / Emby ---------------------------------------------------------------------

    @Test fun jellyfinSearchPostsASearchInfo() = runTest {
        server.enqueue(ok("""[{"Name":"Dark","ProductionYear":2017,"ProviderIds":{"Tvdb":"334824"},"SearchProviderName":"TheTVDB"}]"""))
        val got = jellyfin().search(jfShow, MatchQuery("Dark", 2017)).getOrThrow()
        assertEquals(ExternalIds(tvdb = "334824"), got.single().ids)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/Items/RemoteSearch/Series", r.requestUrl!!.encodedPath)
        val body = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
        val info = body.getValue("SearchInfo").jsonObject
        assertEquals("Dark", info.getValue("Name").jsonPrimitive.content)
        assertEquals("2017", info.getValue("Year").jsonPrimitive.content)
        assertEquals("show-1", body.getValue("ItemId").jsonPrimitive.content)
        r.assertTokenInHeaderOnly()
    }

    @Test fun jellyfinSearchByIdSendsProviderIdsOnly() = runTest {
        server.enqueue(ok("[]"))
        val movie = jfShow.copy(type = MediaType.MOVIE)
        jellyfin().search(movie, MatchQuery(ids = ExternalIds(imdb = "tt2349460", tmdb = "136835"))).getOrThrow()
        val r = server.takeRequest()
        assertEquals("/Items/RemoteSearch/Movie", r.requestUrl!!.encodedPath)
        val info = Json.parseToJsonElement(r.body.readUtf8()).jsonObject.getValue("SearchInfo").jsonObject
        assertFalse(info.containsKey("Name"))
        val ids = info.getValue("ProviderIds").jsonObject
        assertEquals("tt2349460", ids.getValue("Imdb").jsonPrimitive.content)
        assertEquals("136835", ids.getValue("Tmdb").jsonPrimitive.content)
    }

    @Test fun jellyfinApplyPostsTheResultObjectBack() = runTest {
        server.enqueue(ok())
        val raw = """{"Name":"Dark","ProviderIds":{"Tvdb":"334824"}}"""
        val c = JellyfinMatchParser.candidates("[$raw]", Fixtures.JELLYFIN).single()
        assertTrue(jellyfin().apply(jfShow, c).isSuccess)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/Items/RemoteSearch/Apply/show-1", r.requestUrl!!.encodedPath)
        assertEquals("true", r.requestUrl!!.queryParameter("ReplaceAllImages"))
        assertEquals(Json.parseToJsonElement(raw), Json.parseToJsonElement(r.body.readUtf8()))
        assertTrue(r.getHeader("Content-Type").orEmpty().startsWith("application/json"))
    }

    @Test fun jellyfinRefreshIsAFullRecursiveRefresh() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(jellyfin(ServerKind.EMBY).refresh(jfShow).isSuccess)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/Items/show-1/Refresh", r.requestUrl!!.encodedPath)
        val q = r.requestUrl!!
        assertEquals("true", q.queryParameter("Recursive"))
        assertEquals("FullRefresh", q.queryParameter("MetadataRefreshMode"))
        assertEquals("FullRefresh", q.queryParameter("ImageRefreshMode"))
        assertEquals("true", q.queryParameter("ReplaceAllMetadata"))
    }

    @Test fun jellyfinUnmatchSavesTheItemWithEmptyProviderIds() = runTest {
        server.enqueue(ok("""{"Id":"show-1","Name":"Dark","Genres":["Drama"],"ProviderIds":{"Tvdb":"334824","Imdb":"tt5753856"}}"""))
        server.enqueue(MockResponse().setResponseCode(204))
        assertTrue(jellyfin().unmatch(jfShow).isSuccess)
        val read = server.takeRequest()
        assertEquals("GET", read.method)
        assertEquals("/Users/user-1/Items/show-1", read.requestUrl!!.encodedPath)
        val save = server.takeRequest()
        assertEquals("POST", save.method)
        assertEquals("/Items/show-1", save.requestUrl!!.encodedPath)
        val body = Json.parseToJsonElement(save.body.readUtf8()).jsonObject
        assertEquals(0, body.getValue("ProviderIds").jsonObject.size)
        assertEquals("Dark", body.getValue("Name").jsonPrimitive.content) // everything else kept
        assertTrue(body.containsKey("Genres"))
    }

    @Test fun jellyfinUnmatchSendsNothingWhenTheReadFails() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        assertTrue(jellyfin().unmatch(jfShow).isFailure)
        assertEquals(1, server.requestCount)
    }

    @Test fun jellyfinCanEditReadsTheAdminPolicy() = runTest {
        server.enqueue(ok("""{"Name":"Anna","Policy":{"IsAdministrator":false}}"""))
        assertFalse(jellyfin().canEdit())
        assertEquals("/Users/user-1", server.takeRequest().requestUrl!!.encodedPath)
        server.enqueue(ok("""{"Name":"Ribin","Policy":{"IsAdministrator":true}}"""))
        assertTrue(jellyfin().canEdit())
    }

    @Test fun adminRefusalReadsAsAClearError() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        val e = jellyfin().refresh(jfShow).exceptionOrNull()!!
        assertEquals("Your Jellyfin user isn't an administrator.", MatchErrors.message(e, Fixtures.JELLYFIN))
    }
}
