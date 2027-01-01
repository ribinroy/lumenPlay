package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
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

/** Details' "Extras": the calls and fields of each server (the merge: spec/cases/extras.json). Fakes only. */
class ExtrasTest {
    private lateinit var server: MockWebServer
    private val requests: MutableList<RecordedRequest> = Collections.synchronizedList(mutableListOf())
    private val answers = mutableMapOf(
        "/library/metadata/101/extras" to PLEX,
        "/Users/user-1/Items/m1/SpecialFeatures" to FEATURES,
        "/Users/user-1/Items/m1/LocalTrailers" to """[{"Id":"t1","Name":"Teaser","Type":"Trailer","RunTimeTicks":600000000}]""",
    )

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return answers[request.requestUrl!!.encodedPath]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown() }

    private fun sources() = server.url("/").toString().let { base ->
        listOf(
            PlexLibrarySource(Fixtures.plexSession(base), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY)),
            JellyfinLibrarySource(Fixtures.jellyfinSession(base), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY)),
        )
    }

    private val film = MediaItem(server = Fixtures.PLEX, id = "101", type = MediaType.MOVIE, title = "Example Movie", backdrop = Artwork("/art/101"))
    private val versions = listOf(film, film.copy(server = Fixtures.JELLYFIN, id = "m1", hasLocalTrailer = true, backdrop = Artwork("/Items/m1/Images/Backdrop")))

    @Test fun everyServerIsAskedAndTheAnswersMerge() = runBlocking {
        val out = ExtrasRepository().extras(versions, sources())
        assertEquals(
            listOf("Making Of" to ExtraKind.BEHIND_THE_SCENES, "The Pier" to ExtraKind.DELETED_SCENE, "The Director" to ExtraKind.INTERVIEW, "Trailer" to ExtraKind.TRAILER, "Teaser" to ExtraKind.TRAILER),
            out.map { it.title to it.kind },
        )
        // playable like a trailer, from the start, with nothing of the title's state
        assertTrue(out.all { it.item.type == MediaType.OTHER && it.item.resumePositionMs == 0L && !it.item.played })
        assertEquals("Behind the scenes · 10:00", out[0].line)
        assertEquals("/library/metadata/501/thumb/1", out[0].item.poster?.path)
        assertEquals("no picture of its own: the title's", "/art/101", out[1].item.poster?.path)
        requests.forEach { r ->
            assertEquals("GET", r.method)
            assertFalse("token leaked into ${r.path}", r.path!!.contains(TOKEN))
        }
    }

    @Test fun noLocalTrailersIsNotAskedFor() = runBlocking {
        ExtrasRepository().extras(listOf(versions[1].copy(hasLocalTrailer = false)), sources())
        assertEquals(listOf("/Users/user-1/Items/m1/SpecialFeatures"), requests.map { it.requestUrl!!.encodedPath })
    }

    @Test fun aFailingServerOrListLeavesTheRest() = runBlocking {
        answers.remove("/library/metadata/101/extras")
        answers.remove("/Users/user-1/Items/m1/LocalTrailers")
        assertEquals(listOf("Making of", "The Director"), ExtrasRepository().extras(versions, sources()).map { it.title })
        answers.clear()
        assertEquals(emptyList<Extra>(), ExtrasRepository().extras(versions, sources()))
    }

    @Test fun episodesAskNobody() = runBlocking {
        assertEquals(emptyList<Extra>(), ExtrasRepository().extras(listOf(film.copy(type = MediaType.EPISODE)), sources()))
        assertTrue(requests.isEmpty())
    }

    private companion object {
        const val PLEX = """{"MediaContainer":{"size":4,"Metadata":[
            {"ratingKey":"500","type":"clip","subtype":"trailer","extraType":1,"title":"Trailer","duration":120000,"Media":[{"id":1,"Part":[{"key":"/p/0"}]}]},
            {"ratingKey":"501","type":"clip","subtype":"behindTheScenes","title":"Making Of","duration":600000,"viewOffset":9000,"viewCount":1,"thumb":"/library/metadata/501/thumb/1","art":"/art/x","Media":[{"id":2,"Part":[{"key":"/p/1"}]}]},
            {"ratingKey":"502","type":"clip","subtype":"deletedScene","title":"The Pier","duration":90000,"Media":[{"id":3,"Part":[{"key":"/p/2"}]}]},
            {"ratingKey":"503","type":"clip","subtype":"interview","title":"No file"}]}}"""
        const val FEATURES = """[
            {"Id":"f1","Name":"Making of","Type":"Video","ExtraType":"BehindTheScenes","RunTimeTicks":6010000000,"UserData":{"Played":true,"PlaybackPositionTicks":50000000}},
            {"Id":"f2","Name":"The Director","Type":"Video","ExtraType":"Interview","RunTimeTicks":2000000000},
            {"Id":"f3","Name":"Sample","Type":"Video","ExtraType":"Sample","RunTimeTicks":300000000}]"""
    }
}
