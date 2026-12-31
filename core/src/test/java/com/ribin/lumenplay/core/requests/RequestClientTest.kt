package com.ribin.lumenplay.core.requests

import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.library.HomeRepository
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.RequestRowSource
import com.ribin.lumenplay.core.library.RowSetting
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.security.Secrets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RequestClientTest {
    private lateinit var server: MockWebServer
    private val answers = HashMap<String, MockResponse>()
    private val seen = java.util.Collections.synchronizedList(ArrayList<RecordedRequest>())
    private val url get() = server.url("/").toString().trimEnd('/')

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                return answers["${request.method} ${request.requestUrl!!.encodedPath}"] ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        json("GET /api/v1/status", """{"version":"3.5.2"}""")
        json("GET /api/v1/settings/public", """{"initialized":true,"applicationTitle":"Night","mediaServerType":2,"localLogin":true}""")
        json("GET /api/v1/auth/me", """{"id":7,"displayName":"Alex","permissions":32}""")
    }

    @After fun tearDown() { server.shutdown() }

    private fun json(key: String, body: String, code: Int = 200) { answers[key] = MockResponse().setResponseCode(code).setBody(body) }
    private fun session(key: String) { answers[key] = MockResponse().setBody("{}").addHeader("Set-Cookie", "connect.sid=s%3Aabc.def; Path=/; HttpOnly; SameSite=Lax") }
    private fun posts() = seen.filter { it.method == "POST" }
    private fun connection(auth: RequestAuth = RequestAuth.Session("s%3Aabc")) =
        RequestConnection(RequestServerInfo(url, "Night", "3.5.2", RequestMediaServer.JELLYFIN), RequestUser(7, "Alex", 32), auth)
    private val movie = RequestTitle(MediaItem(Requests.SERVER, "movie:603", MediaType.MOVIE, "Night Signal"), RequestRef(MediaType.MOVIE, 603), RequestState.NONE)

    @Test fun findsTheServerAndExplainsWhatIsWrong() = runTest {
        val signIn = RequestSignIn()
        val info = signIn.find("$url/").getOrThrow()
        assertEquals("Night", info.name)
        assertEquals(RequestMediaServer.JELLYFIN, info.mediaServer)
        json("GET /api/v1/settings/public", """{"initialized":false}""")
        assertTrue(signIn.find(url).exceptionOrNull()!!.message!!.contains("isn't set up"))
        json("GET /api/v1/status", "<html>")
        json("GET /api/v1/settings/public", "<html>")
        assertEquals(RequestSignIn.NOT_ONE, signIn.find(url).exceptionOrNull()!!.message)
        assertTrue(signIn.find("http://requests.example.com").exceptionOrNull()!!.message!!.contains("https://"))
    }

    @Test fun credentialsNeverFollowARedirect() = runTest {
        val other = MockWebServer().apply { start() }
        try {
            answers["POST /api/v1/auth/jellyfin"] = MockResponse().setResponseCode(307).addHeader("Location", other.url("/api/v1/auth/jellyfin").toString())
            answers["GET /api/v1/search"] = MockResponse().setResponseCode(302).addHeader("Location", other.url("/").toString())
            assertTrue(RequestSignIn().withMediaServer(connection().info, "alex", "pw").isFailure)
            assertTrue(RequestClient(connection()).search("night").isFailure)
            assertEquals(0, other.requestCount)
        } finally { other.shutdown() }
    }

    @Test fun passwordSignInKeepsOnlyTheSession() = runTest {
        session("POST /api/v1/auth/jellyfin")
        val c = RequestSignIn().withMediaServer(connection().info, " alex ", "secret pw").getOrThrow()
        assertEquals(RequestAuth.Session("s%3Aabc.def"), c.auth)
        assertEquals("Alex", c.user.name)
        assertEquals("""{"username":"alex","password":"secret pw"}""", posts().single().body.readUtf8())
        assertEquals("connect.sid=s%3Aabc.def", seen.last().getHeader("Cookie"))
        assertFalse("$c".contains("abc"))
        json("POST /api/v1/auth/jellyfin", """{"message":"INVALID_CREDENTIALS"}""", 401)
        assertEquals("Wrong username or password.", RequestSignIn().withMediaServer(connection().info, "a", "b").exceptionOrNull()!!.message)
    }

    @Test fun quickConnectApprovesTheServersCode() = runTest {
        json("POST /api/v1/auth/jellyfin/quickconnect/initiate", """{"code":"482913","secret":"abcdef"}""")
        json("GET /api/v1/auth/jellyfin/quickconnect/check", """{"authenticated":true}""")
        session("POST /api/v1/auth/jellyfin/quickconnect/authenticate")
        var approved: String? = null
        val c = RequestSignIn().withQuickConnect(connection().info) { approved = it; null }.getOrThrow()
        assertEquals("482913", approved)
        assertEquals("Alex", c.user.name)
        // refused by Jellyfin: nothing is signed in
        seen.clear()
        assertEquals("No.", RequestSignIn().withQuickConnect(connection().info) { "No." }.exceptionOrNull()!!.message)
        assertEquals(1, seen.size)
        // an older Jellyseerr
        answers.remove("POST /api/v1/auth/jellyfin/quickconnect/initiate")
        assertEquals(RequestSignIn.NO_QUICK_CONNECT, RequestSignIn().withQuickConnect(connection().info) { null }.exceptionOrNull()!!.message)
    }

    @Test fun apiKeyActsAsTheChosenUser() = runTest {
        json("GET /api/v1/user", """{"results":[{"id":7,"displayName":"Alex","permissions":32},{"id":1,"email":"admin","permissions":2}]}""")
        val users = RequestSignIn().usersFor(connection().info, " key123 ").getOrThrow()
        assertEquals(listOf("admin", "Alex"), users.map { it.name })
        val c = RequestSignIn().withApiKey(connection().info, " key123 ", users[1])
        json("GET /api/v1/discover/trending", """{"results":[]}""")
        RequestClient(c).trending().getOrThrow()
        assertEquals("key123", seen.last().getHeader("X-API-Key"))
        assertEquals("7", seen.last().getHeader("X-API-User"))
        assertNull(seen.last().getHeader("Cookie"))
        json("GET /api/v1/user", "{}", 403)
        assertEquals(RequestSignIn.WRONG_KEY, RequestSignIn().usersFor(connection().info, "key123").exceptionOrNull()!!.message)
    }

    @Test fun searchEncodesTheWholeQuery() = runTest {
        json("GET /api/v1/search", """{"results":[{"id":603,"mediaType":"movie","title":"Night Signal"}]}""")
        assertEquals(listOf("movie:603"), RequestClient(connection()).search(" Mission: Impossible! ").getOrThrow().map { it.id })
        assertTrue(seen.last().path!!.contains("query=Mission%3A%20Impossible%21&"))
    }

    @Test fun requestIsSentOnceAndA202IsNotASuccess() = runTest {
        val client = RequestClient(connection())
        json("POST /api/v1/request", """{"id":5}""", 201)
        client.request(movie, emptyList(), is4k = true).getOrThrow()
        assertEquals("""{"mediaType":"movie","mediaId":603,"is4k":true}""", posts().single().body.readUtf8())
        json("POST /api/v1/request", """{"message":"No seasons available to request"}""", 202)
        assertEquals("There are no seasons left to request.", client.request(movie, emptyList(), false).exceptionOrNull()!!.message)
        // the connection dies after the server got it: never sent again
        seen.clear()
        answers["POST /api/v1/request"] = MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        assertEquals(RequestRules.UNREACHABLE, client.request(movie, emptyList(), false).exceptionOrNull()!!.message)
        assertEquals(1, posts().size)
    }

    @Test fun showRequestNamesItsSeasons() = runTest {
        json("POST /api/v1/request", "{}", 201)
        val show = RequestTitle(movie.item.copy(id = "tv:1399", ids = com.ribin.lumenplay.core.model.ExternalIds(tvdb = "121361")), RequestRef(MediaType.SERIES, 1399), RequestState.NONE)
        RequestClient(connection()).request(show, listOf(3, 1), false).getOrThrow()
        assertEquals("""{"mediaType":"tv","mediaId":1399,"is4k":false,"tvdbId":121361,"seasons":[1,3]}""", posts().single().body.readUtf8())
    }

    @Test fun myRequestsLookTheirTitlesUpOnce() = runTest {
        json("GET /api/v1/request", """{"results":[
            {"id":3,"status":1,"requestedBy":{"id":7},"type":"movie","media":{"tmdbId":603,"status":2}},
            {"id":2,"status":3,"requestedBy":{"id":7},"type":"movie","media":{"tmdbId":603,"status":1}},
            {"id":1,"status":2,"requestedBy":{"id":7},"type":"tv","media":{"tmdbId":9,"status":3}}]}""")
        json("GET /api/v1/movie/603", """{"id":603,"title":"Night Signal"}""")
        val client = RequestClient(connection())
        val mine = client.mine().getOrThrow() // the show's lookup fails: left out
        assertEquals(listOf(3, 2), mine.map { it.id })
        assertEquals(listOf(RequestState.REQUESTED, RequestState.DECLINED), mine.map { it.state })
        assertEquals(listOf(true, false), mine.map { it.cancellable })
        assertEquals("7", seen.first { it.requestUrl!!.encodedPath == "/api/v1/request" }.requestUrl!!.queryParameter("requestedBy"))
        seen.clear()
        client.mine().getOrThrow()
        assertFalse(seen.any { it.requestUrl!!.encodedPath == "/api/v1/movie/603" })
    }

    @Test fun cancelAndSignedOut() = runTest {
        val client = RequestClient(connection())
        answers["DELETE /api/v1/request/3"] = MockResponse().setResponseCode(204)
        client.cancel(3).getOrThrow()
        client.cancel(4).getOrThrow() // 404: already gone
        json("GET /api/v1/discover/trending", """{"status":403,"error":"You do not have permission to access this endpoint"}""", 403)
        assertTrue((client.trending().exceptionOrNull() as RequestException).signedOut)
    }

    private object Fake : Secrets {
        override fun isEncrypted(value: String) = value.startsWith("enc:")
        override fun encrypt(plain: String) = "enc:" + plain.reversed()
        override fun decrypt(stored: String) = stored.removePrefix("enc:").reversed()
    }

    @Test fun storedEncryptedAndPerProfile() = runTest {
        val kv = InMemoryKeyValueStore()
        val profile = MutableStateFlow("owner")
        val store = RequestStore(kv, Fake, profile)
        for (c in listOf(connection(), connection(RequestAuth.ApiKey("key123")))) {
            store.save(c)
            assertEquals(c, store.connection.first())
        }
        assertTrue(kv.data.first().asMap().values.all { (it as String).startsWith("enc:") })
        profile.value = "p_kid"
        assertNull(store.connection.first())
        profile.value = "owner"
        store.clear()
        assertNull(store.connection.first())
    }

    @Test fun homeRowsOnlyWhileConnected() = runTest {
        val item = movie.item.copy(request = RequestState.REQUESTED)
        val source = object : RequestRowSource {
            override var connected = true
            override val name = "Night"
            override suspend fun row(key: String) = if (key == HomeRowKeys.REQUESTS_MINE) Result.success(listOf(item)) else Result.failure(Exception())
        }
        val config = HomeRowsConfig(HomeRowKeys.REQUESTS.map { RowSetting(it, true) })
        val home = HomeRepository(requests = source).load(emptyList(), config)
        assertEquals(listOf("My requests"), home.rows.map { it.title })
        assertTrue(home.failedServers.isEmpty())
        assertEquals(home, home.onlyFrom(emptyList()))
        source.connected = false
        assertTrue(HomeRepository(requests = source).load(emptyList(), config).rows.isEmpty())
        // off by default; offered only while connected; a stored choice survives a disconnect
        assertFalse(HomeRowsConfig().resolve(emptyList()).any { HomeRowKeys.isRequests(it.key) })
        assertEquals(listOf(false, false), HomeRowsConfig().resolve(emptyList(), requests = true).filter { HomeRowKeys.isRequests(it.key) }.map { it.enabled })
        assertEquals(2, config.resolve(emptyList()).count { HomeRowKeys.isRequests(it.key) && it.enabled })
    }
}
