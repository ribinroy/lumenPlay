package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.livetv.LiveCaps
import com.ribin.lumenplay.core.livetv.LiveTvClient
import com.ribin.lumenplay.core.livetv.TunerState
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.ui.live.LivePlayerViewModel
import com.ribin.lumenplay.ui.live.LivePlayerUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The app's one Live TV switch, against a fake Jellyfin that counts who holds its tuner. */
class LiveTvKidsTest {
    private val server = MockWebServer()
    private val open = Collections.synchronizedList(mutableListOf<String>())
    private val calls = Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var tuneMs = 0L
    private var n = 0

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    /** KidsManager.liveTv. */
    private val allowed = MutableStateFlow(true)
    private lateinit var live: LiveTv
    private val me = Any()

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                calls += "${request.method} $path"
                val body = request.body.readUtf8()
                val json = when {
                    path == "/Users/u1" -> """{"Policy":{"EnableLiveTvAccess":true}}"""
                    path == "/LiveTv/Channels" -> """{"TotalRecordCount":2,"Items":[{"Id":"c1","Name":"One","ChannelNumber":"1"},{"Id":"c2","Name":"Two","ChannelNumber":"2"}]}"""
                    path == "/LiveTv/Programs" -> """{"Items":[]}"""
                    path.endsWith("/PlaybackInfo") -> {
                        val id = "ls${++n}"
                        open += id
                        return MockResponse().setBodyDelay(tuneMs, TimeUnit.MILLISECONDS)
                            .setBody("""{"PlaySessionId":"ps$n","MediaSources":[{"Id":"m","LiveStreamId":"$id","TranscodingUrl":"/videos/c/master.m3u8?LiveStreamId=$id","MediaStreams":[]}]}""")
                    }
                    path == "/Sessions/Playing/Stopped" -> { open.removeAll { it in body }; "" }
                    else -> "{}"
                }
                return MockResponse().setBody(json)
            }
        }
        server.start()
    }
    @After fun stop() { scope.cancel(); main.close(); server.shutdown() }

    private fun session() = JellyfinSession(Server(ServerKind.JELLYFIN, "s", "S"), server.url("/").toString(), "tok", "u1")
    private suspend fun <T> onMain(block: () -> T): T = withContext(main) { block() }
    private suspend fun until(what: String, ok: () -> Boolean) =
        assertTrue(what, withTimeoutOrNull(5_000) { while (!onMain(ok)) delay(10); true } == true)

    private suspend fun started() {
        val client = LiveTvClient(ClientIdentity("dev", "1"), Http.client)
        live = onMain { LiveTv(scope, MutableStateFlow(listOf(session())), allowed, { client }, { LiveCaps(false, false, false) }) }
    }
    private suspend fun ready() {
        until("offered") { live.active.value }
        onMain { live.refresh() }
        until("channels") { live.channels.value?.size == 2 }
    }
    private suspend fun watching() {
        started(); ready()
        onMain { live.watching(live.channels.value!![0].key); live.tune(me, live.channels.value!![0]) }
        until("playing") { live.tuner.state.value is TunerState.Open }
        assertEquals(1, open.size)
    }

    @Test fun switchingToKidsGivesTheTunerBackAndForgetsLiveTv() = runBlocking {
        watching()
        allowed.value = false
        until("tuner free") { open.isEmpty() }
        until("nothing left") { !live.active.value && live.channels.value == null && live.tuner.state.value == TunerState.Idle }
        assertNull(live.current)
        assertTrue(live.guide.channels.isEmpty())
    }

    @Test fun switchingToKidsWhileTuning() = runBlocking {
        started(); ready()
        tuneMs = 400
        onMain { live.tune(me, live.channels.value!![0]) }
        until("asked") { open.size == 1 }
        allowed.value = false
        until("closed once it had answered") { open.isEmpty() }
    }

    @Test fun nothingIsAskedListedOrTunedInKids() = runBlocking {
        watching()
        val c = live.channels.value!![1]
        allowed.value = false
        until("tuner free") { open.isEmpty() && !live.active.value }
        val before = calls.size
        // a player, the Live TV page or a CH key that still runs
        onMain { live.tune(me, c); live.refresh(force = true); live.needAround(0, 0L) }
        delay(300)
        assertEquals(before, calls.size)
        assertEquals(TunerState.Idle, live.tuner.state.value)
        assertNull(live.channels.value)
    }

    @Test fun startedInKidsOrBeforeTheSetupIsReadTheServerIsNotEvenAsked() = runBlocking {
        allowed.value = false
        started()
        onMain { live.refresh() }
        delay(300)
        assertFalse(live.active.value)
        assertTrue(calls.toString(), calls.isEmpty())
        allowed.value = true
        ready()
    }

    @Test fun leavingKidsBringsItBack() = runBlocking {
        watching()
        allowed.value = false
        until("gone") { !live.active.value && open.isEmpty() }
        allowed.value = true
        ready()
        onMain { live.tune(me, live.channels.value!![0]) }
        until("plays again") { live.tuner.state.value is TunerState.Open }
    }

    /** Films only: the live player (one new engine per stream, at normal speed) has no way to set either. */
    @Test fun aChannelHasNoSpeedAndNoSubtitleTiming() {
        val names = (LivePlayerViewModel::class.java.declaredMethods.map { it.name } + LivePlayerUi::class.java.declaredFields.map { it.name }).map { it.lowercase() }
        assertTrue(names.isNotEmpty())
        assertEquals(emptyList<String>(), names.filter { "speed" in it || "offset" in it || "timing" in it })
    }
}
