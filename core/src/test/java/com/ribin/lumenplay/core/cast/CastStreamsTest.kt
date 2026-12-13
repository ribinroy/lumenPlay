package com.ribin.lumenplay.core.cast

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.VideoInfo
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cast URLs: the right route per method, the token only in the query of the server's own URLs. */
class CastStreamsTest {
    private val identity = ClientIdentity("dev-1", "1.0")

    private fun item(server: Server, container: String = "mp4", video: String = "h264", height: Int = 1080, audio: String = "aac"): Pair<PlaybackItem, PlaybackSource> {
        val src = PlaybackSource(
            id = "src1", index = 0, container = container, durationMs = 7_200_000L,
            video = VideoInfo(video, width = height * 16 / 9, height = height),
            audio = listOf(AudioTrack("101", 0, audio, serverIndex = 1)),
            subtitles = listOf(SubtitleTrack("102", 0, "subrip", language = "eng", displayTitle = "English", serverIndex = 2)),
            partKey = "/library/parts/77/123/file.$container",
        )
        val m = MediaItem(server, "42", MediaType.MOVIE, "Dune")
        return PlaybackItem(m, listOf(src)) to src
    }

    private fun build(session: ServerSession, p: Pair<PlaybackItem, PlaybackSource>, sub: SubtitleTrack? = null, start: Long = 61_000L, token: String = TOKEN): CastMedia {
        val (it, src) = p
        val d = CastPlan.decide(CastPlan.input(session.server.kind, src, src.audio.first(), sub))
        return CastStreams.build(session, "k", it, src, src.audio.first(), sub, d, start, "sess-1", identity, token, isLocal = true)
    }

    @Test fun jellyfinDirectPlayCarriesApiKey() {
        val m = build(Fixtures.jellyfinSession(), item(Fixtures.JELLYFIN))
        val u = m.url.toHttpUrl()
        assertEquals("/Videos/42/stream", u.encodedPath)
        assertEquals(TOKEN, u.queryParameter("ApiKey"))
        assertNull(u.queryParameter("api_key"))
        assertEquals("video/mp4", m.contentType)
        assertEquals(61_000L, m.startMs)
        assertEquals(PlayMethod.DIRECT_PLAY, m.meta.method)
        assertFalse(m.toString().contains(TOKEN))
    }

    @Test fun embyUsesApiKeyUnderscore() {
        val emby = JellyfinSession(Server(ServerKind.EMBY, "e", "Emby"), "http://192.168.1.31:8096", TOKEN, "u")
        val m = build(emby, item(emby.server))
        assertEquals(TOKEN, m.url.toHttpUrl().queryParameter("api_key"))
    }

    @Test fun jellyfinMkvIsHlsRemuxWithAWebVttSidecar() {
        val p = item(Fixtures.JELLYFIN, container = "mkv")
        val sub = p.second.subtitles.first()
        val m = build(Fixtures.jellyfinSession(), p, sub)
        val u = m.url.toHttpUrl()
        assertEquals("/Videos/42/master.m3u8", u.encodedPath)
        assertEquals(CastStreams.HLS_TYPE, m.contentType)
        assertEquals("true", u.queryParameter("AllowVideoStreamCopy"))
        assertEquals("sess-1", u.queryParameter("PlaySessionId"))
        assertEquals(TOKEN, u.queryParameter("ApiKey"))
        assertNull(u.queryParameter("SubtitleMethod"))
        val t = m.textTracks.single()
        val tu = t.url.toHttpUrl()
        assertEquals("/Videos/42/src1/Subtitles/2/0/Stream.vtt", tu.encodedPath)
        assertEquals(TOKEN, tu.queryParameter("ApiKey"))
        assertEquals("eng", t.language)
        assertEquals(2, m.meta.subtitleIndex)
        assertEquals(PlayMethod.DIRECT_STREAM, m.meta.method)
    }

    @Test fun jellyfinPictureSubtitleIsBurnedIn() {
        val p = item(Fixtures.JELLYFIN)
        val pgs = SubtitleTrack("103", 1, "pgssub", serverIndex = 3)
        val m = build(Fixtures.jellyfinSession(), p, pgs)
        val u = m.url.toHttpUrl()
        assertEquals("Encode", u.queryParameter("SubtitleMethod"))
        assertEquals("3", u.queryParameter("SubtitleStreamIndex"))
        assertEquals("h264", u.queryParameter("VideoCodec"))
        assertEquals("false", u.queryParameter("AllowVideoStreamCopy"))
        assertTrue(m.textTracks.isEmpty())
    }

    @Test fun plexDirectPlayIsThePartWithTheToken() {
        val m = build(Fixtures.plexSession(), item(Fixtures.PLEX))
        val u = m.url.toHttpUrl()
        assertEquals("/library/parts/77/123/file.mp4", u.encodedPath)
        assertEquals(TOKEN, u.queryParameter("X-Plex-Token"))
    }

    @Test fun plexTranscodeAsksForTheChromecastProfileFromTheStart() {
        val p = item(Fixtures.PLEX, container = "mkv", video = "hevc", height = 2160, audio = "truehd")
        val m = build(Fixtures.plexSession(), p, p.second.subtitles.first())
        val u = m.url.toHttpUrl()
        assertEquals("/video/:/transcode/universal/start.m3u8", u.encodedPath)
        assertEquals("0", u.queryParameter("offset")) // the receiver seeks to the resume point itself
        assertEquals(61_000L, m.startMs)
        assertEquals("burn", u.queryParameter("subtitles"))
        assertEquals("102", u.queryParameter("subtitleStreamID"))
        assertEquals("1920x1080", u.queryParameter("videoResolution"))
        assertEquals("Chromecast", u.queryParameter("X-Plex-Platform"))
        assertTrue(u.queryParameter("X-Plex-Client-Profile-Extra")!!.contains("videoCodec=h264&audioCodec=aac"))
        assertEquals(TOKEN, u.queryParameter("X-Plex-Token"))
        assertEquals("0", u.queryParameter("directStream"))
        assertEquals(PlayMethod.TRANSCODE, m.meta.method)
    }

    @Test fun tokensGoOnlyToTheServersOwnHost() {
        assertTrue(CastStreams.ownServer("http://192.168.1.20:32400/x?X-Plex-Token=t", "http://192.168.1.20:32400/"))
        assertFalse(CastStreams.ownServer("http://192.168.1.20:8080/x", "http://192.168.1.20:32400"))
        assertFalse(CastStreams.ownServer("https://192.168.1.20:32400/x", "http://192.168.1.20:32400"))
        assertFalse(CastStreams.ownServer("http://evil.example/x", "http://192.168.1.20:32400"))
    }

    @Test fun metaRoundTripsThroughCustomData() {
        val meta = CastMeta("jellyfin:abc", "42", "src1", "sess-1", PlayMethod.DIRECT_STREAM, audioIndex = 1, subtitleIndex = null)
        assertEquals(meta, CastMeta.parse(meta.toJson()))
        assertFalse(meta.toJson().contains(TOKEN))
        assertNull(CastMeta.parse("""{"other":"app"}"""))
        assertNull(CastMeta.parse("not json"))
        assertNull(CastMeta.parse(null))
    }

    @Test fun plexTransientTokenIsFetchedWithHeadersNotQuery() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            server.enqueue(MockResponse().setBody("""{"MediaContainer":{"size":0,"token":"transient-abc"}}"""))
            val s = Fixtures.plexSession(server.url("/").toString())
            assertEquals("transient-abc", CastStreams.plexTransientToken(s, identity))
            val req = server.takeRequest()
            assertEquals("/security/token?type=delegation&scope=all", req.path)
            assertEquals(TOKEN, req.getHeader("X-Plex-Token"))
            assertEquals("GET", req.method)
            server.enqueue(MockResponse().setResponseCode(401))
            assertNull(CastStreams.plexTransientToken(s, identity))
        } finally {
            server.shutdown()
        }
    }
}
