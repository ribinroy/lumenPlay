package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.playback.JellyfinPlaybackApi
import com.ribin.lumenplay.core.playback.JellyfinReporter
import com.ribin.lumenplay.core.playback.JellyfinStreams
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackAuth
import com.ribin.lumenplay.core.playback.ReportState
import com.ribin.lumenplay.core.playback.StreamHttp
import kotlinx.coroutines.test.runTest
import okhttp3.Request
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

/**
 * Jellyfin with "Enable legacy authorization" OFF (the default on current Jellyfin) reads the
 * token ONLY from `Authorization: MediaBrowser …, Token="…"` or the `ApiKey` query parameter;
 * `X-Emby-Authorization`, `X-Emby-Token` and `api_key` are ignored, so a request relying on them
 * is anonymous → 401. This fake server does the same; browse, playback, progress and images
 * must all get through. Emby keeps its own headers.
 */
class JellyfinModernAuthTest {
    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val base get() = server.url("/").toString().trimUrl()
    private val session get() = Fixtures.jellyfinSession(base)

    /** What a legacy-off Jellyfin (AuthorizationContext) accepts as the request's token. */
    private fun modernToken(r: RecordedRequest): String? {
        r.requestUrl?.queryParameter("ApiKey")?.let { return it }
        val auth = r.getHeader("Authorization") ?: return null
        val scheme = auth.substringBefore(' ')
        if (!scheme.equals("MediaBrowser", ignoreCase = true)) return null
        return Regex("""\bToken="([^"]*)"""").find(auth)?.groupValues?.get(1)
    }

    private fun anonymousOk(path: String) = path == "/System/Info/Public" || path.startsWith("/QuickConnect/")

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.requestUrl!!.encodedPath
                if (!anonymousOk(path)) {
                    // anonymous requests still need the client fields in `Authorization`
                    if (modernToken(request) != TOKEN) return MockResponse().setResponseCode(401)
                }
                val body = when {
                    path == "/System/Info/Public" -> Fixtures.read("jf_public_info.json")
                    path == "/QuickConnect/Enabled" -> "true"
                    path == "/Users/Me" -> Fixtures.read("jf_users_me.json")
                    path.endsWith("/Views") -> Fixtures.read("jf_views.json")
                    path == "/Users/user-1/Items/Resume" -> Fixtures.read("jf_resume_episode.json")
                    path == "/Users/user-1/Items/ep1" -> Fixtures.read("jf_play_item.json")
                    path.startsWith("/MediaSegments/") -> Fixtures.read("jf_segments.json")
                    path.startsWith("/Sessions/Playing") -> return MockResponse().setResponseCode(204)
                    path.startsWith("/Users/user-1/PlayedItems/") -> "{}"
                    path == "/Videos/ep1/stream" -> "video-bytes"
                    path.startsWith("/Items/") && path.contains("/Images/") -> "jpeg"
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setBody(body)
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown() }

    @Test fun browseSendsTheStandardAuthorizationHeader() = runTest {
        val c = JellyfinClient(Fixtures.IDENTITY)
        assertTrue(c.me(session).isSuccess)
        assertTrue(c.libraries(session).getOrThrow().isNotEmpty())
        assertTrue(c.resume(session).isSuccess)
        assertTrue(c.setPlayed(session, "ep1", true).isSuccess)
        val r = requests.first { it.requestUrl!!.encodedPath == "/Users/Me" }
        val auth = r.getHeader("Authorization")!!
        assertTrue(auth, auth.startsWith("MediaBrowser Client=\"LumenPlay\", Device=\""))
        assertTrue(auth, auth.contains("DeviceId=\"lumenplay-test-device\""))
        assertTrue(auth, auth.endsWith("Token=\"$TOKEN\""))
        // the legacy headers still ride along (servers with legacy authorization on)
        assertEquals(auth, r.getHeader("X-Emby-Authorization"))
        assertEquals(TOKEN, r.getHeader("X-Emby-Token"))
        assertFalse(requests.any { it.requestUrl.toString().contains(TOKEN) })
    }

    @Test fun anonymousCallsNameTheDeviceWithoutAToken() = runTest {
        assertTrue(JellyfinClient(Fixtures.IDENTITY).publicInfo(base).isSuccess)
        assertTrue(JellyfinAuth(Fixtures.IDENTITY).quickConnectEnabled(base))
        requests.forEach { r ->
            val auth = r.getHeader("Authorization")!!
            assertTrue(auth, auth.startsWith("MediaBrowser Client=\"LumenPlay\""))
            assertFalse(auth, auth.contains("Token="))
            assertNull(r.getHeader("X-Emby-Token"))
        }
    }

    @Test fun playbackLoadStreamAndProgressGetThrough() = runTest {
        val item = JellyfinPlaybackApi(Fixtures.IDENTITY).load(session, "ep1").getOrThrow()
        val url = JellyfinStreams.directPlay(base, "ep1", item.sources.first())
        assertFalse(url.contains(TOKEN))
        val client = StreamHttp.client(session, Fixtures.IDENTITY)
        val code = client.newCall(Request.Builder().url(url).build()).execute().use { it.code }
        assertEquals(200, code)
        val stream = requests.last()
        assertEquals("/Videos/ep1/stream", stream.requestUrl!!.encodedPath)
        assertTrue(stream.getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))

        val state = ReportState("ep1", "ms1", "ps1", 1_000, false, PlayMethod.DIRECT_PLAY, null, null)
        assertTrue(JellyfinReporter(Fixtures.IDENTITY, session).progress(state).isSuccess)
        assertTrue(requests.last().getHeader("Authorization")!!.contains("Token=\"$TOKEN\""))
    }

    @Test fun imagesCarryTheStandardAuthorizationHeader() {
        val img = ArtworkUrls.request(session, Artwork("/Items/m1/Images/Primary", "t"), 100, 150)!!
        assertFalse(img.url.contains(TOKEN))
        val req = Request.Builder().url(img.url).apply { img.headers.forEach { (k, v) -> addHeader(k, v) } }.build()
        val code = Http.client.newCall(req).execute().use { it.code }
        assertEquals(200, code)
    }

    @Test fun embyKeepsItsOwnHeaders() = runTest {
        val emby = JellyfinSession(Fixtures.EMBY, base, TOKEN, "user-1")
        // this legacy-off fake refuses the legacy headers alone (proves the fake checks them)
        assertTrue(JellyfinClient(Fixtures.IDENTITY).me(emby).isFailure)
        val r = requests.single()
        assertNull(r.getHeader("Authorization"))
        assertTrue(r.getHeader("X-Emby-Authorization")!!.endsWith("Token=\"$TOKEN\""))
        assertEquals(TOKEN, r.getHeader("X-Emby-Token"))
        val stream = PlaybackAuth.headers(emby, Fixtures.IDENTITY)
        assertEquals(setOf("X-Emby-Authorization", "X-Emby-Token"), stream.keys)
        assertEquals(ServerKind.EMBY, emby.server.kind)
    }
}
