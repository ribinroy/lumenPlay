package com.ribin.lumenplay.core.livetv

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.JellyfinLibrarySource
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

/** Live TV calls against a fake server (answers shaped like Jellyfin 10.10's). */
class LiveTvClientTest {
    private val server = MockWebServer()
    private val answers = LinkedHashMap<String, MockResponse>()
    private val seen = mutableListOf<Pair<RecordedRequest, String>>()
    private val client = LiveTvClient(ClientIdentity("dev", "1"), Http.client)
    private val channel get() = LiveChannel(session().server, "c1", "One", "1")

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                synchronized(seen) { seen += request to request.body.readUtf8() }
                val at = request.method + " " + request.requestUrl!!.encodedPath
                return answers.entries.firstOrNull { it.key == at }?.value?.clone() ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
    }

    @After fun stop() = server.shutdown()

    private fun session(kind: ServerKind = ServerKind.JELLYFIN) =
        JellyfinSession(Server(kind, "s", "S"), server.url("/").toString(), "tok", "u1")

    private fun answer(at: String, json: String = "", code: Int = 200) { answers[at] = MockResponse().setResponseCode(code).setBody(json) }
    private fun calls() = seen.map { it.first.method + " " + it.first.requestUrl!!.encodedPath }
    private fun query(at: String, name: String) = seen.last { it.first.method + " " + it.first.requestUrl!!.encodedPath == at }.first.requestUrl!!.queryParameter(name)
    private fun body(at: String) = Json.parseToJsonElement(seen.last { it.first.method + " " + it.first.requestUrl!!.encodedPath == at }.second).jsonObject

    private fun playback(url: String? = "/videos/c1/master.m3u8?DeviceId=dev&api_key=tok&PlaySessionId=ps&LiveStreamId=ls&AllowVideoStreamCopy=true&AudioStreamIndex=1") = """
        {"PlaySessionId":"ps","MediaSources":[{"Id":"m1","LiveStreamId":"ls"${url?.let { ",\"TranscodingUrl\":\"$it\"" }.orEmpty()},
        "MediaStreams":[{"Type":"Video","Codec":"h264","Index":0},{"Type":"Audio","Codec":"aac","Index":1,"Language":"eng"},{"Type":"Audio","Codec":"aac","Index":2,"Language":"deu"},{"Type":"Audio","Codec":"mp2","Index":-1}]}]}"""

    @Test fun offeredOnlyWithTheRightAndWithChannels() = runTest {
        answer("GET /Users/u1", """{"Policy":{"EnableLiveTvAccess":false}}""")
        assertFalse(client.available(session()).getOrThrow())
        assertEquals("channels aren't even asked for", listOf("GET /Users/u1"), calls())
        answer("GET /Users/u1", """{"Policy":{"EnableLiveTvAccess":true}}""")
        answer("GET /LiveTv/Channels", """{"Items":[],"TotalRecordCount":0}""")
        assertFalse(client.available(session()).getOrThrow())
        answer("GET /LiveTv/Channels", """{"Items":[{"Id":"c1","Name":"One"}],"TotalRecordCount":12}""")
        assertTrue(client.available(session()).getOrThrow())
        answer("GET /LiveTv/Channels", code = 500)
        assertTrue("unknown isn't 'no'", client.available(session()).isFailure)
    }

    @Test fun channelsSortedWithoutRadio() = runTest {
        answer("GET /LiveTv/Channels", """{"TotalRecordCount":4,"Items":[
            {"Id":"a","Name":"Ten","ChannelNumber":"10","ImageTags":{"Primary":"t"}},{"Id":"r","Name":"Radio","ChannelType":"Radio"},
            {"Id":"b","Name":"Two","Number":"2"},{"Id":"c","Name":"Fav","ChannelNumber":"30","UserData":{"IsFavorite":true}}]}""")
        val list = client.channels(session()).getOrThrow()
        assertEquals(listOf("Fav", "Two", "Ten"), list.map { it.name })
        assertEquals("/Items/a/Images/Primary", list.last().logo?.path)
        assertEquals("tok is a header, never in the address", null, query("GET /LiveTv/Channels", "api_key"))
    }

    @Test fun programsOfAWindow() = runTest {
        answer("GET /LiveTv/Programs", """{"Items":[{"Id":"p","ChannelId":"c1","Name":"News","EpisodeTitle":"Late","StartDate":"2026-12-31T20:00:00.0000000Z","EndDate":"2026-12-31T20:30:00.0000000Z"},{"Id":"bad","ChannelId":"c1","Name":"No times"}]}""")
        val p = client.programs(session(), listOf("c1", "c2"), 1_798_747_200_000, 1_798_758_000_000).getOrThrow().single()
        assertEquals("News" to 30 * 60_000L, p.title to p.endMs - p.startMs)
        assertEquals("c1,c2", query("GET /LiveTv/Programs", "ChannelIds"))
        assertEquals("2026-12-31T20:00:00Z", query("GET /LiveTv/Programs", "MinEndDate"))
        assertEquals("2026-12-31T23:00:00Z", query("GET /LiveTv/Programs", "MaxStartDate"))
    }

    @Test fun openReportsTheStartAndKeepsTheTokenOutOfTheAddress() = runTest {
        answer("POST /Items/c1/PlaybackInfo", playback()); answer("POST /Sessions/Playing", code = 204)
        val s = client.open(session(), channel, LiveCaps(hevc = true)).getOrThrow()
        assertTrue(s.url, s.url.startsWith(server.url("/videos/c1/master.m3u8").toString()) && "tok" !in s.url && "LiveStreamId=ls" in s.url)
        assertEquals("tracks the server knows by index", listOf("1", "2"), s.audio.map { it.id })
        val ask = body("POST /Items/c1/PlaybackInfo")
        assertEquals("true", ask["AutoOpenLiveStream"]!!.jsonPrimitive.content)
        assertEquals("h264,hevc", ask["DeviceProfile"]!!.jsonObject["TranscodingProfiles"]!!.jsonArray[0].jsonObject["VideoCodec"]!!.jsonPrimitive.content)
        assertEquals("only Emby reads the query", null, query("POST /Items/c1/PlaybackInfo", "AutoOpenLiveStream"))
        val report = body("POST /Sessions/Playing")
        assertEquals(listOf("ls", "ps", "true"), listOf("LiveStreamId", "PlaySessionId", "IsPaused").map { report[it]!!.jsonPrimitive.content })
        assertNull("a channel has no position", report["PositionTicks"])
    }

    @Test fun embyIsAskedInTheQuery() = runTest {
        answer("POST /Items/c1/PlaybackInfo", playback()); answer("POST /Sessions/Playing", code = 204)
        client.open(session(ServerKind.EMBY), channel, LiveCaps()).getOrThrow()
        assertEquals("true", query("POST /Items/c1/PlaybackInfo", "AutoOpenLiveStream"))
    }

    @Test fun aBusyTunerIsExplained() = runTest {
        answer("POST /Items/c1/PlaybackInfo", "Error processing request.", 500)
        assertEquals(LiveTvClient.TUNE_FAILED, client.open(session(), channel, LiveCaps()).exceptionOrNull()?.message)
        answer("POST /Items/c1/PlaybackInfo", """{"MediaSources":[],"ErrorCode":"RateLimitExceeded"}""")
        assertEquals("Too many streams are open for this account.", client.open(session(), channel, LiveCaps()).exceptionOrNull()?.message)
    }

    @Test fun anOpenedStreamWeCannotPlayIsGivenBack() = runTest {
        answer("POST /Sessions/Playing/Stopped", code = 204)
        for (url in listOf(null, "http://elsewhere.example/videos/c1/master.m3u8")) {
            seen.clear()
            answer("POST /Items/c1/PlaybackInfo", playback(url))
            assertTrue(client.open(session(), channel, LiveCaps()).isFailure)
            assertEquals(listOf("POST /Items/c1/PlaybackInfo", "DELETE /Videos/ActiveEncodings", "POST /Sessions/Playing/Stopped"), calls())
            assertEquals("ls", body("POST /Sessions/Playing/Stopped")["LiveStreamId"]!!.jsonPrimitive.content)
        }
    }

    @Test fun releaseClosesExactlyOnce() = runTest {
        val s = LiveStream(session(), channel, "http://x/", "m1", "ps", "ls")
        answer("POST /Sessions/Playing/Stopped", code = 204); answer("POST /LiveStreams/Close", code = 204)
        client.release(s)
        assertEquals(listOf("DELETE /Videos/ActiveEncodings", "POST /Sessions/Playing/Stopped"), calls())
        assertEquals("dev", query("DELETE /Videos/ActiveEncodings", "DeviceId"))
        seen.clear(); answer("POST /Sessions/Playing/Stopped", code = 500)
        client.release(s)
        assertEquals(listOf("DELETE /Videos/ActiveEncodings", "POST /Sessions/Playing/Stopped", "POST /LiveStreams/Close"), calls())
        assertEquals("ls" to "ps", query("POST /LiveStreams/Close", "LiveStreamId") to query("POST /LiveStreams/Close", "PlaySessionId"))
        seen.clear(); answer("POST /LiveStreams/Close", code = 500)
        client.release(s)
        assertEquals("tries again, then gives up", 3, calls().count { it == "POST /LiveStreams/Close" })
    }

    @Test fun anotherTrackKeepsTheTuner() = runTest {
        answer("POST /Items/c1/PlaybackInfo", playback()); answer("POST /Sessions/Playing", code = 204)
        val s = client.open(session(), channel, LiveCaps()).getOrThrow()
        val n = client.switchTracks(s, audioIndex = 2, subtitleIndex = 5, newSession = "ps2")
        assertEquals("ls" to "ps2", n.liveStreamId to n.playSessionId)
        for (part in listOf("AudioStreamIndex=2", "SubtitleStreamIndex=5", "SubtitleMethod=Encode", "PlaySessionId=ps2", "LiveStreamId=ls", "AllowVideoStreamCopy=false")) assertTrue(part, part in n.url)
        assertFalse("AudioStreamIndex=1" in n.url)
        assertEquals(1, calls().count { it.endsWith("PlaybackInfo") })
    }

    @Test fun onNowRowOfHome() = runTest {
        answer("GET /Users/u1", """{"Policy":{"EnableLiveTvAccess":true}}""")
        answer("GET /LiveTv/Channels", """{"Items":[{"Id":"c1","Name":"One","ChannelNumber":"1","CurrentProgram":{"Id":"p","Name":"News","StartDate":"2020-01-01T00:00:00Z","EndDate":"2020-01-01T01:00:00Z"}}]}""")
        val item = JellyfinLibrarySource(session(), ServerCapabilities.READ_ONLY, JellyfinClient(ClientIdentity("dev", "1"))).onNow().getOrThrow().single()
        assertEquals(listOf(MediaType.CHANNEL, "News", "1  One"), listOf(item.type, item.title, item.seriesTitle))
        assertEquals("never past its end", 3_600_000L, item.resumePositionMs)
        answer("GET /Users/u1", """{"Policy":{"EnableLiveTvAccess":false}}""")
        assertEquals(emptyList<Any>(), JellyfinLibrarySource(session(), ServerCapabilities.READ_ONLY, JellyfinClient(ClientIdentity("dev", "1"))).onNow().getOrThrow())
    }
}
