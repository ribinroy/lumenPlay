package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

/** URL building (never a token in a URL) + the Plex read-only guarantee at the HTTP layer. */
class StreamUrlsTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private val caps = DeviceCaps(
        video = mapOf("h264" to VideoDecoder("h264", 1920, 1088), "hevc" to VideoDecoder("hevc", 3840, 2160, tenBit = true)),
        displayHdr = setOf(HdrKind.HDR10),
        audioDecoders = DeviceCaps.DEFAULT_AUDIO + setOf("ac3", "eac3"),
    )

    private fun plexItem() = PlexPlaybackParser.item(Fixtures.read("plex_play_episode.json"), Fixtures.PLEX)!!
    private fun jfItem() = JellyfinPlaybackParser.item(Fixtures.read("jf_play_item.json"), Fixtures.JELLYFIN, Fixtures.read("jf_segments.json"))!!

    private fun request(item: PlaybackItem, method: PlayMethod, sub: SubtitleTrack? = null, kind: ServerKind = ServerKind.PLEX): StreamRequest {
        val src = item.sources.first()
        val input = DecisionInput(kind, src, src.audio.first(), sub, caps)
        val plan = PlaybackDecider.plan(input)
        val attempt = plan.firstOrNull { it.method == method }
            ?: plan.first().copy(method = method, copyVideo = method != PlayMethod.TRANSCODE, copyAudio = method == PlayMethod.DIRECT_PLAY)
        return StreamRequest(item, src, attempt, src.audio.first(), sub, startMs = 61_500L, sessionId = "sess-1", isLocal = true)
    }

    @Test fun plexDirectPlayIsThePartFileWithoutToken() {
        val spec = StreamPlanner.build(Fixtures.plexSession(), request(plexItem(), PlayMethod.DIRECT_PLAY), "dev")
        assertEquals("http://192.168.1.20:32400/library/parts/9301/1793561935/file.mkv", spec.url)
        assertFalse(spec.isHls)
        assertFalse(spec.url.contains(TOKEN))
    }

    @Test fun plexExternalSubtitleIsASidecar() {
        val item = plexItem()
        val ext = item.sources.first().subtitles.single { it.external }
        val spec = StreamPlanner.build(Fixtures.plexSession(), request(item, PlayMethod.DIRECT_PLAY, ext), "dev")
        val sc = spec.sidecars.single()
        assertEquals("http://192.168.1.20:32400/library/streams/206", sc.url)
        assertEquals("application/x-subrip", sc.mimeType)
        assertEquals("206", sc.trackId)
    }

    @Test fun plexTranscodeSelectsStreamsInQueryAndRestartsOnSeek() {
        val spec = StreamPlanner.build(Fixtures.plexSession(), request(plexItem(), PlayMethod.TRANSCODE), "dev")
        val u = spec.url.toHttpUrl()
        assertEquals("/video/:/transcode/universal/start.m3u8", u.encodedPath)
        assertEquals("/library/metadata/601", u.queryParameter("path"))
        assertEquals("201", u.queryParameter("audioStreamID"))
        assertEquals("61", u.queryParameter("offset"))
        assertEquals("0", u.queryParameter("directPlay"))
        assertEquals("sess-1", u.queryParameter("session"))
        assertTrue(spec.isHls)
        assertTrue(spec.seekByRestart)
        assertEquals(61_000L, spec.startOffsetMs)
        assertFalse(spec.url.contains(TOKEN))
        assertFalse(UrlSafety.hasCredentials(spec.url))
    }

    @Test fun plexBurnInGoesInTheQuery() {
        val item = plexItem()
        val pgs = item.sources.first().subtitles.single { it.id == "205" }
        val src = item.sources.first()
        val attempt = PlaybackDecider.plan(DecisionInput(ServerKind.PLEX, src, src.audio[0], pgs, caps, subtitlePrefs = com.ribin.lumenplay.core.prefs.SubtitleSettings(burnIn = com.ribin.lumenplay.core.prefs.BurnInPolicy.ALWAYS))).first()
        assertEquals(PlayMethod.TRANSCODE, attempt.method)
        val u = PlexStreams.transcode(Fixtures.plexSession().baseUrl, "601", src, attempt, src.audio[0], "s", 0, true).toString().toHttpUrl()
        assertEquals("burn", u.queryParameter("subtitles"))
        assertEquals("205", u.queryParameter("subtitleStreamID"))
    }

    @Test fun jellyfinUrls() {
        val item = jfItem()
        val dp = StreamPlanner.build(Fixtures.jellyfinSession(), request(item, PlayMethod.DIRECT_PLAY, kind = ServerKind.JELLYFIN), "dev")
        val du = dp.url.toHttpUrl()
        assertEquals("/Videos/ep1/stream", du.encodedPath)
        assertEquals("true", du.queryParameter("static"))
        assertEquals("ms1", du.queryParameter("MediaSourceId"))
        assertEquals("etag1", du.queryParameter("Tag"))

        val srt = item.sources.first().subtitles.first()
        val hls = StreamPlanner.build(Fixtures.jellyfinSession(), request(item, PlayMethod.TRANSCODE, srt, ServerKind.JELLYFIN), "dev-42")
        val hu = hls.url.toHttpUrl()
        assertEquals("/Videos/ep1/master.m3u8", hu.encodedPath)
        assertEquals("dev-42", hu.queryParameter("DeviceId"))
        assertEquals("sess-1", hu.queryParameter("PlaySessionId"))
        assertEquals("1", hu.queryParameter("AudioStreamIndex"))
        assertNull(hu.queryParameter("api_key"))
        assertNull(hu.queryParameter("ApiKey"))
        assertFalse(hls.seekByRestart)
        val sc = hls.sidecars.single()
        assertTrue(sc.url.endsWith("/Videos/ep1/ms1/Subtitles/3/0/Stream.srt"))
        for (u in listOf(dp.url, hls.url, sc.url)) assertFalse(u.contains(TOKEN))
    }

    @Test fun credentialUrlsAreRefused() {
        assertTrue(UrlSafety.hasCredentials("http://h/x?X-Plex-Token=abc"))
        assertTrue(UrlSafety.hasCredentials("http://h/x?api_key=abc"))
        assertTrue(UrlSafety.hasCredentials("http://h/x?ApiKey=abc"))
        assertEquals("http://h/x?a=1", UrlSafety.strip("http://h/x?a=1&ApiKey=abc".toHttpUrl()).toString())
        try {
            StreamSpec("http://h/x?X-Plex-Token=abc", PlayMethod.DIRECT_PLAY, false)
            fail("token URL accepted")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun plexPartKeyOnAnotherHostIsRejected() {
        val src = PlaybackSource("1", 0, partKey = "http://evil.example.com/file.mkv")
        assertNull(PlexStreams.directPlay("http://192.168.1.20:32400", src))
    }

    @Test fun authHeadersOnlyGoToTheServerHost() {
        val session = Fixtures.plexSession(base)
        val client = StreamHttp.client(session, Fixtures.IDENTITY)
        server.enqueue(MockResponse().setBody("ok"))
        client.newCall(Request.Builder().url(server.url("/library/parts/1/2/file.mkv")).build()).execute().close()
        val r = server.takeRequest()
        assertEquals(TOKEN, r.getHeader("X-Plex-Token"))
        assertNull(r.getHeader("Accept")) // never JSON for media
        assertFalse(r.path!!.contains(TOKEN))
        // another host (same IP, different port) gets no token
        val other = MockWebServer().apply { start() }
        try {
            other.enqueue(MockResponse().setBody("ok"))
            client.newCall(Request.Builder().url(other.url("/x")).build()).execute().close()
            assertNull(other.takeRequest().getHeader("X-Plex-Token"))
        } finally {
            other.shutdown()
        }
    }

    @Test fun plexReadOnlyGuardBlocksEveryWrite() {
        val client: OkHttpClient = StreamHttp.client(Fixtures.plexSession(base), Fixtures.IDENTITY)
        val blocked = listOf(
            Request.Builder().url(server.url("/:/timeline?ratingKey=1&state=playing")).build(),
            Request.Builder().url(server.url("/:/scrobble?key=1")).build(),
            Request.Builder().url(server.url("/:/progress?key=1")).build(),
            Request.Builder().url(server.url("/library/parts/1?audioStreamID=2")).put("".toRequestBody()).build(),
            Request.Builder().url(server.url("/library/metadata/1")).delete().build(),
            Request.Builder().url(server.url("/library/metadata/1")).post("x".toRequestBody()).build(),
        )
        for (req in blocked) {
            try {
                client.newCall(req).execute().close()
                fail("write was sent: ${req.method} ${req.url}")
            } catch (_: IOException) {
            }
        }
        assertEquals(0, server.requestCount)
        assertTrue(PlexReadOnlyGuard.isAllowed("GET", "/video/:/transcode/universal/start.m3u8"))
        assertTrue(PlexReadOnlyGuard.isAllowed("GET", "/library/parts/1/2/file.mkv"))
    }

    @Test fun plexPlaybackApiOnlyIssuesGets() = runTest {
        server.enqueue(MockResponse().setBody(Fixtures.read("plex_play_episode.json")))
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"generalDecisionCode":2000,"generalDecisionText":"Neither direct play nor conversion is available.","transcodeDecisionCode":4002,"transcodeDecisionText":"Not enough CPU for conversion of this item."}}"""))
        server.enqueue(MockResponse().setBody(Fixtures.read("plex_season_children.json")))
        val session = Fixtures.plexSession(base)
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        val item = repo.load(session, "601").getOrThrow()
        val src = item.sources.first()
        val attempt = PlaybackDecider.plan(DecisionInput(ServerKind.PLEX, src, src.audio[1], null, caps)).first { it.method == PlayMethod.TRANSCODE }
        val pre = repo.preflight(session, StreamRequest(item, src, attempt, src.audio[1], null, 0, "s1", true))
        assertTrue(pre.exceptionOrNull() is ServerRefusedException)
        assertEquals("Not enough CPU for conversion of this item.", pre.exceptionOrNull()?.message)
        val next = repo.nextEpisode(session, item.item.copy(episodeNumber = 2)).getOrThrow()
        assertEquals(3, next?.episodeNumber)
        assertEquals(3, server.requestCount)
        repeat(3) {
            val r = server.takeRequest()
            assertEquals("GET", r.method)
            assertFalse(r.path!!.startsWith("/:/"))
            assertFalse(r.path!!.contains(TOKEN))
            assertEquals(TOKEN, r.getHeader("X-Plex-Token"))
        }
        // no reporter exists for Plex, whatever the setting says
        assertNull(repo.reporter(session, enabled = true))
    }

    @Test fun jellyfinReporterOnlyWhenEnabled() {
        val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))
        assertNull(repo.reporter(Fixtures.jellyfinSession(), enabled = false))
        assertTrue(repo.reporter(Fixtures.jellyfinSession(), enabled = true) != null)
        val body = JellyfinReporter.body(JellyfinReporter.State("ep1", "ms1", "ps", 1234L, true, PlayMethod.DIRECT_PLAY, 1, null))
        assertEquals("12340000", body["PositionTicks"].toString())
        assertEquals("\"DirectPlay\"", body["PlayMethod"].toString())
        assertEquals("-1", body["SubtitleStreamIndex"].toString())
    }

    @Test fun bifIndexParsing() {
        val count = 3
        val bytes = ByteArray(Bif.HEADER_SIZE + (count + 1) * 8)
        byteArrayOf(0x89.toByte(), 0x42, 0x49, 0x46, 0x0d, 0x0a, 0x1a, 0x0a).copyInto(bytes)
        fun put(p: Int, v: Long) { for (i in 0..3) bytes[p + i] = ((v shr (8 * i)) and 0xFF).toByte() }
        put(12, count.toLong()); put(16, 0)
        val entries = listOf(0L to 100L, 2L to 600L, 4L to 1100L, 0xFFFFFFFFL to 1500L)
        entries.forEachIndexed { i, (t, o) -> put(64 + i * 8, t); put(64 + i * 8 + 4, o) }
        val h = Bif.header(bytes)!!
        assertEquals(3, h.count)
        assertEquals(1000L, h.intervalMs)
        val idx = Bif.index(bytes, h)!!
        assertEquals(listOf(0L, 2000L, 4000L), idx.timestampsMs.toList())
        assertEquals(0, idx.frameAt(1999))
        assertEquals(1, idx.frameAt(2000))
        assertEquals(2, idx.frameAt(999_999))
        assertEquals(600L..1099L, idx.range(1))
        assertEquals(1100L..1499L, idx.range(2))
        assertNull(Bif.header(ByteArray(64)))
    }
}
