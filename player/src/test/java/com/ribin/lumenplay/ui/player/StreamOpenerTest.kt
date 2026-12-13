package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.NowPlaying
import com.ribin.lumenplay.core.player.PlaybackSession
import com.ribin.lumenplay.core.player.ProgressReporter
import com.ribin.lumenplay.core.player.PlayerUi
import com.ribin.lumenplay.core.player.PlayerLog
import androidx.media3.common.Tracks
import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.AudioTrack
import com.ribin.lumenplay.core.playback.DeviceCaps
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.PlaybackSource
import com.ribin.lumenplay.core.playback.StreamSpec
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.VideoDecoder
import com.ribin.lumenplay.core.playback.VideoInfo
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.ui.player.engine.StreamEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * The stream opener's attempt walk, driven against a fake engine and a canned server: direct
 * play, falling back when the server refuses a conversion, a seek that arrives while a
 * server-offset stream resolves, a background mid-resolve, and track switching in-stream vs
 * re-plan. No network, no Android player.
 */
class StreamOpenerTest {
    private data class Opened(val spec: StreamSpec, val positionMs: Long, val playWhenReady: Boolean)

    private class FakeEngine : StreamEngine {
        val opens = mutableListOf<Opened>()
        val applied = mutableListOf<Tracks>()
        var applyResult = true
        override var currentTracks: Tracks = Tracks.EMPTY
        override var playWhenReady = true
        override fun open(spec: StreamSpec, positionMs: Long, playWhenReady: Boolean, subtitle: SubtitleTrack?, audio: AudioTrack?) {
            opens += Opened(spec, positionMs, playWhenReady)
            this.playWhenReady = playWhenReady
        }
        override fun applyTracks(tracks: Tracks, audio: AudioTrack?, subtitle: SubtitleTrack?): Boolean {
            applied += tracks
            return applyResult
        }
    }

    // ---- canned server: every request is recorded and answered by [answer] ----
    private val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
    private var answer: (Request) -> String = { DECISION_OK }
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        requests += req
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(answer(req).toResponseBody("application/json".toMediaType())).build()
    }.build()

    private val identity = ClientIdentity(deviceId = "dev", version = "test")
    private val repo = PlaybackRepository(identity, PlexClient(identity, http), http)

    // ---- the opener, its session and callbacks ----
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Unconfined)
    private val engines = mutableListOf<FakeEngine>()
    private val playback = PlaybackSession(scope, createEngine = { FakeEngine().also { engines += it } }, releaseEngine = {})
    private val ui = MutableStateFlow(PlayerUi())
    private val notices = mutableListOf<String>()
    private val failures = mutableListOf<String>()
    private var openedCount = 0
    private val now = NowPlaying()
    private val opener = StreamOpener(
        now, playback, ProgressReporter(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)) { 0L }, ui, clock = { 0L },
        notice = { notices += it }, fail = { failures += it }, opened = { openedCount++ },
    )

    init {
        PlayerLog.sink = null // (android.util.Log isn't mocked on the JVM)
    }

    private val caps = DeviceCaps(video = mapOf("h264" to VideoDecoder("h264", 1920, 1088)))
    private val audio = AudioTrack(id = "a1", ordinal = 0, codec = "aac", channels = 2, serverIndex = 1)

    private fun load(session: ServerSession, partKey: String?) {
        val src = PlaybackSource(
            id = "src1", index = 0, container = "mkv", durationMs = 3_600_000L,
            video = VideoInfo("h264", width = 1920, height = 1080), audio = listOf(audio),
            partId = "p1", partKey = partKey,
        )
        now.session = session
        now.repo = repo
        now.caps = caps
        now.client = http
        now.item = PlaybackItem(MediaItem(session.server, "42", MediaType.MOVIE, "Film"), listOf(src))
        now.source = src
        now.audio = audio
    }

    private fun jellyfin() = load(JellyfinSession(Server(ServerKind.JELLYFIN, "jf", "JF"), "http://192.168.1.30:8096", "tok", "user"), partKey = null)

    /** A Plex title whose file can't be direct-played (no part key): the server converts it. */
    private fun plexConverting() = load(PlexSession(Server(ServerKind.PLEX, "px", "PX"), "http://192.168.1.20:32400", "tok"), partKey = null)

    /** Wait until every open launched in [scope] has finished (they hop onto OkHttp / Default threads). */
    private fun settle() = runBlocking {
        while (true) {
            val active = scopeJob.children.filter { it.isActive }.toList()
            if (active.isEmpty()) break
            active.forEach { it.join() }
        }
    }

    private fun decisions() = requests.filter { it.url.encodedPath.endsWith("/decision") }

    @Test fun `direct play opens the engine at the start position`() {
        jellyfin()
        opener.play(61_500L)
        settle()
        val e = engines.single()
        val o = e.opens.single()
        assertEquals(PlayMethod.DIRECT_PLAY, o.spec.method)
        assertEquals(61_500L, o.positionMs)
        assertTrue(o.playWhenReady)
        assertEquals(o.spec, opener.spec)
        assertNull(opener.plexStreamSession)
        assertEquals(1, openedCount)
        assertNotNull(ui.value.tech)
        assertTrue(notices.isEmpty())
        assertTrue(failures.isEmpty())
        assertTrue("direct play needs no server call", requests.isEmpty())
    }

    @Test fun `a refused conversion falls through to the next method and says so`() {
        plexConverting()
        var n = 0
        answer = { if (it.url.encodedPath.endsWith("/decision") && n++ == 0) DECISION_REFUSED else DECISION_OK }
        opener.play(0L)
        settle()
        // direct play impossible (no file), direct stream refused, transcode accepted
        assertEquals(listOf("1", "0"), decisions().map { it.url.queryParameter("directStream") })
        val o = engines.single().opens.single()
        assertEquals(PlayMethod.TRANSCODE, o.spec.method)
        assertEquals(o.spec.sessionId, opener.plexStreamSession)
        assertEquals(listOf("Switched to Transcode"), notices)
        assertTrue(failures.isEmpty())
    }

    @Test fun `nothing playable fails once with the reason and opens no engine`() {
        plexConverting()
        answer = { DECISION_REFUSED }
        opener.play(0L)
        settle()
        assertTrue(engines.isEmpty())
        assertEquals(1, failures.size)
        assertEquals(0, openedCount)
        assertNull(opener.spec)
    }

    @Test fun `a seek while a server-offset stream resolves re-asks the server at the seek target`() {
        plexConverting()
        var first = true
        answer = { req ->
            if (req.url.encodedPath.endsWith("/decision") && first) {
                first = false
                playback.deferSeek(600_000L) // the user seeks while the server answers
            }
            DECISION_OK
        }
        opener.play(61_500L)
        settle()
        assertEquals(listOf("61", "600"), decisions().map { it.url.queryParameter("offset") })
        val o = engines.single().opens.single()
        assertEquals(600_000L, o.spec.startOffsetMs)
        assertEquals("opens at the stream's own start", 0L, o.positionMs)
        assertNull(playback.pendingSeekMs)
        // the transcode started for the old position is ended (sent in the background)
        val firstSession = decisions().first().url.queryParameter("session")
        val deadline = System.currentTimeMillis() + 5_000L
        while (requests.none { it.url.encodedPath.endsWith("/stop") } && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals(firstSession, requests.single { it.url.encodedPath.endsWith("/stop") }.url.queryParameter("session"))
    }

    @Test fun `backgrounded while the server answers - no engine, no failure`() {
        plexConverting()
        answer = { req ->
            if (req.url.encodedPath.endsWith("/decision")) playback.stop { 0L }
            DECISION_OK
        }
        opener.play(30_000L)
        settle()
        assertTrue(engines.isEmpty())
        assertTrue(failures.isEmpty())
        assertTrue(notices.isEmpty())
        assertEquals(30_000L, playback.resumeAtMs)
    }

    @Test fun `track changes switch in-stream when they can, else re-open at the position`() {
        jellyfin()
        opener.play(0L)
        settle()
        val e = engines.single()
        opener.applyOrReload(e, 5_000L)
        settle()
        assertEquals(1, e.applied.size)
        assertEquals(1, e.opens.size)

        // the wanted track isn't in this stream: re-plan, keeping the paused state
        e.applyResult = false
        e.playWhenReady = false
        opener.applyOrReload(e, 5_000L)
        settle()
        assertEquals(2, e.opens.size)
        assertEquals(5_000L, e.opens[1].positionMs)
        assertEquals(false, e.opens[1].playWhenReady)
    }

    @Test fun `tracks are not mapped before the stream knows them`() {
        jellyfin()
        opener.play(0L)
        settle()
        val e = engines.single()
        opener.onTracksChanged(e, Tracks.EMPTY)
        assertTrue(e.applied.isEmpty())
    }

    @Test fun `the Jellyfin report describes the open stream`() {
        jellyfin()
        assertNull(opener.report("ps", 0L, paused = false))
        opener.play(12_000L)
        settle()
        val r = opener.report("ps", 13_000L, paused = true)!!
        assertEquals("42", r.itemId)
        assertEquals("src1", r.mediaSourceId)
        assertEquals("ps", r.playSessionId)
        assertEquals(13_000L, r.positionMs)
        assertTrue(r.paused)
        assertEquals(PlayMethod.DIRECT_PLAY, r.method)
        assertEquals(1, r.audioIndex)
        opener.switchedServer()
        assertNull(opener.report("ps", 0L, paused = false))
    }

    private companion object {
        const val DECISION_OK = """{"MediaContainer":{"generalDecisionCode":1000,"transcodeDecisionCode":1001}}"""
        const val DECISION_REFUSED =
            """{"MediaContainer":{"generalDecisionCode":2000,"transcodeDecisionCode":4005,"transcodeDecisionText":"Codec not supported"}}"""
    }
}
