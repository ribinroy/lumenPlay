package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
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
import java.net.ConnectException

/** Signed-out detection end to end: the real clients on core's shared OkHttp client against MockWebServer. */
class ServerAuthStateTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString().trimEnd('/')
    private val health = ServerHealth()
    private val auth get() = health.auth
    private val jf = Fixtures.JELLYFIN
    private val plex = Fixtures.PLEX

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { ServerAuthWatch.reset(); server.shutdown() }

    private fun watch(kind: ServerKind, base: String = this.base, token: String = Fixtures.TOKEN) {
        val key = if (kind == ServerKind.PLEX) plex.key else jf.key
        ServerAuthWatch.setServers(listOf(ServerAuthWatch.Target(key, kind, base, token)), auth)
    }

    private fun answer(code: Int, body: String = "{}") { server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(code).setBody(body)
    } }

    @Test fun jellyfinRevokedTokenSignsOutOnTheViewsCall() = runBlocking {
        watch(ServerKind.JELLYFIN)
        answer(401)
        val c = JellyfinClient(Fixtures.IDENTITY)
        assertTrue(c.libraries(Fixtures.jellyfinSession(base)).isFailure)
        assertTrue("one 401 on the libraries call is enough", auth.isSignedOut(jf))
        assertEquals(setOf(jf.key), health.unavailable.value)
        assertFalse("signed out is not offline", health.isOffline(jf))
    }

    @Test fun theStandardAuthorizationHeaderCountsAsAToken() {
        fun req(vararg h: Pair<String, String>, url: String = "http://192.168.1.30:8096/Users/u/Views") =
            okhttp3.Request.Builder().url(url).apply { h.forEach { (k, v) -> header(k, v) } }.build()
        // Jellyfin with legacy authorization off: only Authorization / ApiKey carry the token
        assertTrue(ServerAuthWatch.carriesToken(req("Authorization" to "MediaBrowser Client=\"L\", Token=\"t\"")))
        assertTrue(ServerAuthWatch.carriesToken(req(url = "http://192.168.1.30:8096/Videos/1/stream?ApiKey=t")))
        // sign-in calls name the device without a token; other schemes aren't a server's
        assertFalse(ServerAuthWatch.carriesToken(req("Authorization" to "MediaBrowser Client=\"L\", DeviceId=\"d\"")))
        assertFalse(ServerAuthWatch.carriesToken(req("Authorization" to "Bearer abc")))
    }

    @Test fun twoBrowse401sInARowSignOut() = runBlocking {
        watch(ServerKind.JELLYFIN)
        answer(401)
        val c = JellyfinClient(Fixtures.IDENTITY)
        c.resume(Fixtures.jellyfinSession(base))
        assertFalse("one odd endpoint isn't enough", auth.isSignedOut(jf))
        c.latest(Fixtures.jellyfinSession(base))
        assertTrue(auth.isSignedOut(jf))
    }

    @Test fun aSuccessBetweenClearsTheCountAndBringsItBack() = runBlocking {
        watch(ServerKind.JELLYFIN)
        val c = JellyfinClient(Fixtures.IDENTITY)
        answer(401); c.resume(Fixtures.jellyfinSession(base))
        answer(200, """{"Items":[]}"""); c.latest(Fixtures.jellyfinSession(base))
        answer(401); c.resume(Fixtures.jellyfinSession(base))
        assertFalse(auth.isSignedOut(jf))
        c.libraries(Fixtures.jellyfinSession(base)) // decisive
        assertTrue(auth.isSignedOut(jf))
        answer(200, """{"Items":[]}"""); c.libraries(Fixtures.jellyfinSession(base))
        assertFalse("a later 2xx brings it back", auth.isSignedOut(jf))
        assertTrue(health.unavailable.value.isEmpty())
    }

    @Test fun forbiddenAndAdminCallsNeverSignOut() = runBlocking {
        watch(ServerKind.JELLYFIN)
        answer(403)
        val c = JellyfinClient(Fixtures.IDENTITY)
        repeat(3) { c.libraries(Fixtures.jellyfinSession(base)) }
        assertFalse("403 is a permission, not a sign-out", auth.isSignedOut(jf))
        answer(401)
        repeat(3) { c.setFavorite(Fixtures.jellyfinSession(base), "abc", true) } // a write (POST)
        assertFalse(auth.isSignedOut(jf))
    }

    @Test fun plexLibraries401SignsOutAndAnotherHostIsIgnored() = runBlocking {
        watch(ServerKind.PLEX, base = "http://192.168.9.9:32400") // a different server's address
        answer(401)
        val p = PlexClient(Fixtures.IDENTITY)
        p.libraries(Fixtures.plexSession(base))
        assertFalse("not a configured server: not looked at", auth.isSignedOut(plex))
        watch(ServerKind.PLEX)
        p.libraries(Fixtures.plexSession(base))
        assertTrue(auth.isSignedOut(plex))
    }

    @Test fun aPathPrefixIsStripped() = runBlocking {
        watch(ServerKind.JELLYFIN, base = "$base/jellyfin")
        answer(401)
        JellyfinClient(Fixtures.IDENTITY).libraries(Fixtures.jellyfinSession("$base/jellyfin"))
        assertTrue(auth.isSignedOut(jf))
    }

    @Test fun signingInAgainClearsIt() = runBlocking {
        watch(ServerKind.JELLYFIN)
        answer(401)
        JellyfinClient(Fixtures.IDENTITY).libraries(Fixtures.jellyfinSession(base))
        assertTrue(auth.isSignedOut(jf))
        watch(ServerKind.JELLYFIN) // same token: still signed out
        assertTrue(auth.isSignedOut(jf))
        watch(ServerKind.JELLYFIN, token = "NEW-TOKEN")
        assertFalse(auth.isSignedOut(jf))
        ServerAuthWatch.setServers(emptyList(), auth) // and a removed server never stays signed out
        auth.observe(jf.key, ServerAuthState.Signal.DECISIVE)
        ServerAuthWatch.setServers(emptyList(), auth)
        assertFalse(auth.isSignedOut(jf))
    }

    @Test fun unavailableIsOfflineAndSignedOutAlike() {
        health.failed(plex, ConnectException("refused"))
        auth.observe(jf.key, ServerAuthState.Signal.DECISIVE)
        assertEquals(setOf(plex.key, jf.key), health.unavailable.value)
        assertEquals(setOf(plex.key), health.offline.value)
        health.reachable(plex)
        assertEquals(setOf(jf.key), health.unavailable.value)
        val dune = MediaItem(server = jf, id = "j1", title = "Dune", type = MediaType.MOVIE)
        val p = MediaItem(server = plex, id = "p1", title = "Dune", type = MediaType.MOVIE)
        val left = ServerHealth.onlineTitles(listOf(MergedTitle(dune, listOf(dune, p))), health.unavailable.value)
        assertEquals(listOf("p1"), left.single().versions.map { it.id })
    }

    @Test fun classifyKeepsAdminAndMediaOut() {
        val c = ServerAuthState.Companion
        assertEquals(ServerAuthState.Signal.DECISIVE, c.classify(ServerKind.EMBY, "GET", "/Users/u/Views", 401))
        assertEquals(ServerAuthState.Signal.IGNORE, c.classify(ServerKind.PLEX, "GET", "/library/metadata/1/matches", 401))
        assertEquals(ServerAuthState.Signal.IGNORE, c.classify(ServerKind.JELLYFIN, "GET", "/Items/a/Images/Primary", 200))
        assertEquals(ServerAuthState.Signal.UNAUTHORIZED, c.classify(ServerKind.JELLYFIN, "get", "/Items/a/Similar/", 401))
    }
}
