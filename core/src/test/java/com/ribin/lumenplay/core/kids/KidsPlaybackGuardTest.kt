package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The last guard, where playback opens: player, next episode, episode shelf and casting all load through it. */
class KidsPlaybackGuardTest {
    private lateinit var web: MockWebServer
    private val server = Server(ServerKind.PLEX, "p", "Plex")
    private var gate: KidsGate? = null

    private fun episode(n: Int, rating: String?) =
        """{"ratingKey":"e$n","type":"episode","title":"E$n","grandparentRatingKey":"show","parentRatingKey":"s1","index":$n,"parentIndex":1${rating?.let { ",\"contentRating\":\"$it\"" } ?: ""},"Media":[{"id":$n,"Part":[{"id":$n,"key":"/library/parts/$n/f.mkv"}]}]}"""

    @Before fun setUp() {
        web = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path!!.substringBefore('?')
                    val items = when {
                        path.endsWith("/children") || path.endsWith("/allLeaves") -> listOf(episode(1, null), episode(2, "TV-MA"), episode(3, "TV-Y"))
                        path.endsWith("/bad") -> listOf("""{"ratingKey":"bad","type":"movie","title":"Bad","contentRating":"R","Media":[{"id":9,"Part":[{"id":9,"key":"/library/parts/9/f.mkv"}]}]}""")
                        path.endsWith("/e1") -> listOf(episode(1, null))
                        else -> return MockResponse().setResponseCode(404)
                    }
                    return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"MediaContainer":{"Metadata":[${items.joinToString(",")}]}}""")
                }
            }
            start()
        }
    }

    @After fun tearDown() = web.shutdown()

    private fun repo(): PlaybackRepository {
        val id = ClientIdentity(deviceId = "d", version = "1")
        return PlaybackRepository(id, PlexClient(id), guard = {
            gate?.let { g ->
                object : TitleGuard {
                    override suspend fun allowed(session: ServerSession, items: List<MediaItem>) =
                        g.allowed(items) { show -> MediaItem(server = session.server, id = show, type = MediaType.SERIES, title = show, contentRating = "TV-Y") }
                }
            }
        })
    }

    @Test fun aBlockedTitleDoesNotLoad() = runBlocking {
        val s = PlexSession(server, web.url("/").toString().trimEnd('/'), "t")
        assertTrue(repo().load(s, "bad").isSuccess)
        gate = KidsGate(KidsFilter(6))
        assertTrue(repo().load(s, "bad").exceptionOrNull() is KidsBlockedException)
        assertTrue(repo().load(s, "e1").isSuccess) // no rating of its own: its show's
    }

    @Test fun nextEpisodeAndShelfKeepOnlyAllowedOnes() = runBlocking {
        val s = PlexSession(server, web.url("/").toString().trimEnd('/'), "t")
        val first = MediaItem(server = server, id = "e1", type = MediaType.EPISODE, title = "E1", seriesId = "show", seasonId = "s1", seasonNumber = 1, episodeNumber = 1)
        assertNotNull(repo().nextEpisode(s, first).getOrThrow())
        gate = KidsGate(KidsFilter(6))
        assertNull(repo().nextEpisode(s, first).getOrThrow())
        assertEquals(listOf("e1", "e3"), repo().episodes(s, first).getOrThrow().map { it.id })
    }
}
