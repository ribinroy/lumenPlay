package com.ribin.lumenplay.core.favorites

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.library.JellyfinLibrarySource
import com.ribin.lumenplay.core.library.PlexLibrarySource
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.WriteDisabledException
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexDiscover
import com.ribin.lumenplay.core.plex.PlexParser
import kotlinx.coroutines.test.runTest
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
 * The ♡ toggle's server calls — Jellyfin / Emby FavoriteItems and the plex.tv Watchlist —
 * against MockWebServer only (never a real server or account).
 */
class FavoritesHttpTest {
    private lateinit var server: MockWebServer
    private val seen = mutableListOf<RecordedRequest>()
    private val base get() = server.url("/").toString()
    private val discoverBase get() = server.url("/").toString().trimEnd('/')

    @Before fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    seen += request
                    val path = request.requestUrl!!.encodedPath
                    return when {
                        path == "/library/sections/watchlist/all" -> MockResponse().setBody(Fixtures.read("plex_watchlist.json"))
                        // PMS: the local copies of the Watchlist's GUIDs (Dune: Part Two + Severance)
                        path == "/library/all" -> MockResponse().setBody(LOCAL_BY_GUID)
                        path.startsWith("/actions/") -> MockResponse().setResponseCode(200)
                        path.contains("/FavoriteItems/") -> MockResponse().setBody("""{"IsFavorite":${request.method == "POST"}}""")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start()
        }
    }

    @After fun tearDown() { server.shutdown() }

    private fun jellyfin(caps: ServerCapabilities = ServerCapabilities(canWrite = true)) =
        JellyfinLibrarySource(Fixtures.jellyfinSession(base), caps, JellyfinClient(Fixtures.IDENTITY))

    private fun plex(caps: ServerCapabilities = ServerCapabilities(canWrite = true)) =
        PlexLibrarySource(Fixtures.plexSession(base), caps, PlexClient(Fixtures.IDENTITY), PlexDiscover(Fixtures.IDENTITY, base = discoverBase), accountToken = "ACCOUNT-TOKEN")

    private fun movie(s: Server, id: String = "m1", guid: String? = null) = MediaItem(s, id, MediaType.MOVIE, "M", plexGuid = guid)

    @Test fun jellyfinAddPostsAndRemoveDeletesFavoriteItems() = runTest {
        val src = jellyfin()
        src.setFavorite(movie(Fixtures.JELLYFIN, "item-9"), true).getOrThrow()
        src.setFavorite(movie(Fixtures.JELLYFIN, "item-9"), false).getOrThrow()
        val (add, remove) = seen
        assertEquals("POST", add.method)
        assertEquals("/Users/user-1/FavoriteItems/item-9", add.requestUrl!!.encodedPath)
        assertTrue(add.getHeader("X-Emby-Authorization")!!.contains("Token=\"$TOKEN\""))
        assertFalse(add.path!!.contains(TOKEN))
        assertEquals("DELETE", remove.method)
        assertEquals("/Users/user-1/FavoriteItems/item-9", remove.requestUrl!!.encodedPath)
    }

    @Test fun embyUsesTheSameCall() = runTest {
        val emby = Server(ServerKind.EMBY, "emby-1", "Attic")
        val src = JellyfinLibrarySource(JellyfinSession(emby, base, TOKEN, "u-emby"), ServerCapabilities(), JellyfinClient(Fixtures.IDENTITY))
        src.setFavorite(movie(emby), true).getOrThrow()
        assertEquals("/Users/u-emby/FavoriteItems/m1", seen.single().requestUrl!!.encodedPath)
    }

    @Test fun jellyfinFavoritesListAsksForIsFavoriteMoviesAndShows() = runTest {
        jellyfin().favourites()
        val req = seen.single()
        assertEquals("GET", req.method)
        assertEquals("/Users/user-1/Items", req.requestUrl!!.encodedPath)
        assertEquals("true", req.requestUrl!!.queryParameter("IsFavorite"))
        assertEquals("Movie,Series", req.requestUrl!!.queryParameter("IncludeItemTypes"))
        assertEquals("200", req.requestUrl!!.queryParameter("Limit"))
    }

    @Test fun plexAddsAndRemovesByTheGuidKeyWithTheAccountToken() = runTest {
        val src = plex()
        src.setFavorite(movie(Fixtures.PLEX, "101", "plex://movie/5d776a8b9ab544002150aa01"), true).getOrThrow()
        src.setFavorite(movie(Fixtures.PLEX, "101", "plex://movie/5d776a8b9ab544002150aa01"), false).getOrThrow()
        val (add, remove) = seen
        assertEquals("PUT", add.method)
        assertEquals("/actions/addToWatchlist", add.requestUrl!!.encodedPath)
        assertEquals("5d776a8b9ab544002150aa01", add.requestUrl!!.queryParameter("ratingKey"))
        assertEquals("ACCOUNT-TOKEN", add.getHeader("X-Plex-Token"))
        assertFalse(add.path!!.contains("ACCOUNT-TOKEN"))
        assertEquals("PUT", remove.method)
        assertEquals("/actions/removeFromWatchlist", remove.requestUrl!!.encodedPath)
    }

    @Test fun aPlexTitleWithoutAPlexGuidIsRefusedLocally() = runTest {
        assertTrue(plex().setFavorite(movie(Fixtures.PLEX, "101", "com.plexapp.agents.imdb://tt0113277"), true).isFailure)
        assertEquals(0, seen.size)
    }

    @Test fun plexFavoritesAreTheWatchlistTitlesInTheLibrary() = runTest {
        val favs = plex().favourites().getOrThrow()
        assertEquals(listOf("201", "202"), favs.map { it.id }) // Watchlist order; I.S.S. isn't in the library
        assertEquals("plex://movie/5d776a8b9ab544002150aa01", favs[0].plexGuid)
        val wl = seen.first { it.requestUrl!!.encodedPath == "/library/sections/watchlist/all" }
        assertEquals("ACCOUNT-TOKEN", wl.getHeader("X-Plex-Token"))
        assertEquals("200", wl.getHeader("X-Plex-Container-Size"))
        val lookup = seen.first { it.requestUrl!!.encodedPath == "/library/all" }
        assertEquals(TOKEN, lookup.getHeader("X-Plex-Token"))
        assertTrue(seen.none { it.method != "GET" })
    }

    @Test fun useFavoritesOffNeitherReadsNorWrites() = runTest {
        val off = ServerCapabilities(canWrite = true, favorites = false)
        assertTrue(jellyfin(off).favourites().getOrThrow().isEmpty())
        assertTrue(plex(off).favourites().getOrThrow().isEmpty())
        assertTrue(jellyfin(off).setFavorite(movie(Fixtures.JELLYFIN), true).exceptionOrNull() is WriteDisabledException)
        assertTrue(plex(off).setFavorite(movie(Fixtures.PLEX, guid = "plex://movie/abc"), true).exceptionOrNull() is WriteDisabledException)
        assertEquals(0, seen.size)
    }

    @Test fun anotherServersItemIsRefused() = runTest {
        assertTrue(jellyfin().setFavorite(movie(Server(ServerKind.JELLYFIN, "elsewhere", "X")), true).isFailure)
        assertTrue(plex().setFavorite(movie(Server(ServerKind.PLEX, "other", "X"), guid = "plex://movie/abc"), true).isFailure)
        assertEquals(0, seen.size)
    }

    @Test fun serverErrorIsAFailure() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500)
        }
        assertTrue(jellyfin().setFavorite(movie(Fixtures.JELLYFIN), true).isFailure)
        assertTrue(plex().setFavorite(movie(Fixtures.PLEX, guid = "plex://movie/abc"), true).isFailure)
    }

    @Test fun parsersKeepThePlexGuidAndJellyfinIsFavorite() {
        val p = PlexParser.items(LOCAL_BY_GUID, Fixtures.PLEX).items
        assertEquals("plex://show/5d9c086c46115600200aa2fe", p[1].plexGuid)
        val legacy = PlexParser.items("""{"MediaContainer":{"Metadata":[{"ratingKey":"1","type":"movie","title":"X","guid":"com.plexapp.agents.imdb://tt1"}]}}""", Fixtures.PLEX).items
        assertEquals(null, legacy.single().plexGuid)
        val j = JellyfinParser.items("""{"Items":[{"Id":"a","Type":"Movie","Name":"A","UserData":{"IsFavorite":true}},{"Id":"b","Type":"Movie","Name":"B","UserData":{"IsFavorite":false}}]}""", Fixtures.JELLYFIN).items
        assertEquals(listOf(true, false), j.map { it.favorite })
    }

    private companion object {
        val LOCAL_BY_GUID = """
            {"MediaContainer":{"Metadata":[
              {"ratingKey":"201","type":"movie","title":"Dune: Part Two","year":2024,"guid":"plex://movie/5d776a8b9ab544002150aa01","Guid":[{"id":"imdb://tt15239678"}]},
              {"ratingKey":"202","type":"show","title":"Severance","year":2022,"guid":"plex://show/5d9c086c46115600200aa2fe"}
            ]}}
        """.trimIndent()
    }
}
