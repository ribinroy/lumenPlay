package com.ribin.lumenplay.music

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.Album
import com.ribin.lumenplay.core.music.AlbumOrder
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.Lyrics
import com.ribin.lumenplay.core.music.MusicHits
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.MusicOutput
import com.ribin.lumenplay.core.music.MusicPage
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicReport
import com.ribin.lumenplay.core.music.MusicSource
import com.ribin.lumenplay.core.music.MusicStream
import com.ribin.lumenplay.core.music.MusicType
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.music.Playlist
import com.ribin.lumenplay.core.music.QueueMemory
import com.ribin.lumenplay.core.music.Shelf
import com.ribin.lumenplay.core.music.SongFeed
import com.ribin.lumenplay.core.music.SongLibrary
import com.ribin.lumenplay.core.music.SongOrder
import com.ribin.lumenplay.core.music.SongPage
import com.ribin.lumenplay.core.music.TitleSort
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.ui.music.SongList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** The app's one music switch and what else silences it, against a fake server that counts what it is asked. */
class MusicKidsTest {
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val allowed = MutableStateFlow(true)
    private val away = MutableStateFlow(emptySet<String>())
    private val calls = Collections.synchronizedList(mutableListOf<String>())
    private val out = Out()
    private val memory = Memory()
    private val theme = ArrayList<String>()
    /** Whether the server has music; null = it doesn't answer. */
    @Volatile private var answer: Boolean? = true
    private lateinit var music: Music

    @After fun stop() { scope.cancel(); main.close() }

    private class Out : MusicOutput {
        lateinit var l: MusicOutput.Listener
        @Volatile var playing = false
        @Volatile var held = false
        override var positionMs = 0L
        override val durationMs: Long? = null
        override fun listen(listener: MusicOutput.Listener) { l = listener }
        override fun open(now: MusicOutput.Item, next: MusicOutput.Item?, atMs: Long, play: Boolean) { held = true; playing = play; positionMs = atMs; if (play) l.playing() }
        override fun setNext(next: MusicOutput.Item?) = Unit
        override fun play() { playing = true; l.playing() }
        override fun pause() { playing = false }
        override fun seek(ms: Long) { positionMs = ms }
        override fun mute(on: Boolean) = Unit
        override fun release() { held = false; playing = false }
    }

    private class Memory : QueueMemory {
        val kept = ConcurrentHashMap<QueueMemory.Part, String>()
        override suspend fun read(part: QueueMemory.Part) = kept[part]
        override suspend fun write(part: QueueMemory.Part, text: String?) { if (text == null) kept.remove(part) else kept[part] = text }
    }

    private val ref = MusicRef(ServerKind.JELLYFIN, "s", "t1")
    private val track = Track(listOf(ref), "One", "Her", "First", 100_000)

    private inner class Source : MusicSource {
        override val server = Server(ServerKind.JELLYFIN, "s", "S")
        private fun <T> asked(what: String, r: T): T { calls += what; return r }
        override suspend fun available() = asked("available", answer ?: throw java.io.IOException("away"))
        override suspend fun albums(order: AlbumOrder, start: Int, size: Int) = asked("albums", MusicPage(emptyList<Album>(), null))
        override suspend fun artists(start: Int, size: Int) = asked("artists", MusicPage(emptyList<Artist>(), null))
        override suspend fun playlists(start: Int, size: Int) = asked("playlists", MusicPage(emptyList<Playlist>(), null))
        override suspend fun find(type: MusicType, ref: MusicRef): MusicItem? = asked("find", null)
        override suspend fun albumTracks(ref: MusicRef) = asked("songs", listOf(track))
        override suspend fun playlistTracks(ref: MusicRef) = asked("songs", listOf(track))
        override suspend fun artistAlbums(ref: MusicRef) = asked("artist", emptyList<Album>())
        override suspend fun artistTracks(ref: MusicRef, limit: Int) = asked("artist", emptyList<Track>())
        override suspend fun search(text: String, limit: Int) = asked("search", MusicHits(songs = listOf(track)))
        override suspend fun lyrics(track: Track): Lyrics? = asked("lyrics", null)
        override val library = object : SongLibrary {
            override suspend fun shelves() = listOf(Shelf(MusicRef(server, "songs"), ""))
            override suspend fun sorts() = TitleSort.PLAIN
            override suspend fun songs(shelf: MusicRef, order: SongOrder?, start: Int, size: Int) =
                asked("library $start", SongPage((start until minOf(start + size, 5000)).map { Track(listOf(MusicRef(ServerKind.JELLYFIN, "s", "l$it")), "${'A' + it / 200} $it", "Her", "First", 100_000) }, 5000))
        }
        override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String) = MusicStream("http://s/${track.title}", converted)
        override suspend fun report(r: MusicReport) { calls += "report" }
    }

    private suspend fun <T> onMain(block: suspend () -> T): T = withContext(main) { block() }
    private suspend fun until(what: String, ok: () -> Boolean) =
        assertTrue(what, withTimeoutOrNull(5_000) { while (!onMain { ok() }) delay(10); true } == true)

    private fun user(id: String) = StoredServers(listOf(JellyfinConfig("http://s", "tok-$id", id, id, "s", "S")))

    private suspend fun started(servers: Flow<StoredServers> = flowOf(user("u1")), allowed: StateFlow<Boolean> = this.allowed) {
        music = onMain {
            Music(
                scope, servers, away, allowed, { AppSettings() }, { _, _ -> listOf(Source()) }, out, memory,
                object : Music.ThemeHold { override fun hold() { theme += "hold" } override fun free() { theme += "free" } },
            )
        }
    }
    private suspend fun playing() {
        started()
        until("offered") { music.active.value }
        onMain { music.player.play(listOf(track), 0) }
        until("playing") { out.playing }
        until("kept") { memory.kept.containsKey(QueueMemory.Part.QUEUE) }
    }

    @Test fun theLongListReadsWhatIsInViewAndPlaysOnFromThere() = runBlocking {
        started()
        until("offered") { music.active.value }
        val list = onMain { SongList(music, scope) }
        until("total") { list.total == 5000 && list[0] != null }
        onMain { assertNull(list[3000]); list.want(3000, 3012) }
        until("far down") { list[3011]?.title == "P 3011" }
        onMain { list.jump("C") {} }
        until("the letter") { list.target == 400 }
        onMain { list.play(3005) }
        until("plays") { music.player.track?.title == "P 3005" }
        onMain { repeat(18) { music.player.next() } }
        until("fed") { music.player.queue.value.run { current?.track?.title == "P 3023" && entries.getOrNull(at + 30)?.track?.title == "P 3053" } }
        assertTrue("${calls.size}", calls.count { it.startsWith("library") } < 25)
        allowed.value = false
        until("Kids") { music.player.queue.value.isEmpty }
        calls.clear()
        assertEquals(SongFeed.Started.NONE, onMain { music.feed.shuffleAll() })
        // (that the songs ended may still be on its way to the server)
        assertEquals(emptyList<String>(), calls.toList().filter { it != "report" })
    }

    @Test fun switchingToKidsSilencesItAndKeepsTheQueueForLater() = runBlocking {
        playing()
        onMain { music.player.seek(40_000) }
        allowed.value = false
        until("silent") { !out.held && music.player.state.value == PlayState.IDLE && !music.active.value }
        assertNull("nothing on the bar", music.player.now.value)
        assertTrue(memory.kept.containsKey(QueueMemory.Part.QUEUE))
        allowed.value = true
        until("there again, paused") { music.player.state.value == PlayState.PAUSED }
        assertEquals(40_000L, onMain { music.player.positionMs })
        assertFalse(out.playing)
    }

    @Test fun inKidsNothingIsAskedListedOrPlayed() = runBlocking {
        playing()
        allowed.value = false
        until("silent") { !out.held && !music.active.value }
        delay(50)
        val before = calls.size
        // a page, a key or a search that still runs
        onMain {
            music.player.play(listOf(track), 0); music.player.add(listOf(track), true); music.player.resume(); music.undoStop()
            assertTrue(music.sources.isEmpty())
            assertNull(music.search("one")); assertNull(music.found("one")); assertNull(music.lyricsOf(track))
            assertFalse(music.playItem(Album(listOf(ref), "First", "Her", null, null, null, null)))
            assertFalse(music.canHeart(listOf(ref)))
        }
        delay(200)
        assertEquals(calls.toString(), before, calls.size)
        assertFalse(out.held)
        assertTrue(onMain { music.player.queue.value.isEmpty })
    }

    @Test fun startedInKidsNothingIsAskedOrBroughtBack() = runBlocking {
        playing()
        onMain { music.player.giveWay() }
        val first = music
        calls.clear()
        allowed.value = false
        started()
        delay(300)
        assertFalse(first === music)
        assertEquals(emptyList<String>(), calls.filter { it != "report" })
        assertTrue(onMain { music.player.queue.value.isEmpty })
    }

    @Test fun aVideoSilencesItAndItStaysSilent() = runBlocking {
        playing()
        onMain { music.videoUp() }
        assertEquals(listOf(false, PlayState.PAUSED), listOf(out.held, onMain { music.player.state.value }))
        onMain { music.player.resume(); music.player.play(listOf(track), 0) }
        assertFalse("no double sound", out.held)
        onMain { music.videoDown() }
        assertFalse("not by itself", out.held)
        onMain { music.player.resume() }
        assertTrue(out.playing)
        until("hold") { theme.last() == "hold" } // (told by a collector, right after the song starts)
    }

    @Test fun stopCanBeUndone() = runBlocking {
        playing()
        onMain { music.player.seek(20_000); music.stop() }
        until("forgotten") { memory.kept.isEmpty() }
        assertFalse(out.held)
        onMain { music.undoStop() }
        assertEquals(listOf(PlayState.PAUSED, 20_000L), onMain { listOf(music.player.state.value, music.player.positionMs) })
        assertFalse("paused, as it says", out.held)
        onMain { music.player.resume() }
        assertEquals(listOf(true, 20_000L), listOf(out.playing, onMain { music.player.positionMs }))
        until("seen") { music.stopped.value == null }
    }

    /** The launch's "Who's watching?" is up: the owner's sign-ins are in place, but nobody was picked. */
    private val ready = MutableStateFlow(false)
    private val gate = MutableStateFlow(false)
    private suspend fun atThePicker(servers: MutableStateFlow<StoredServers>) {
        calls.clear()
        started(servers, onMain { musicAllowed(scope, MutableStateFlow(true), ready, gate) })
        delay(50)
        gate.value = true
        ready.value = true
    }

    @Test fun nothingOfTheOwnersPlaysBehindThePicker() = runBlocking {
        playing()
        onMain { music.leaving(); music.player.giveWay() }
        atThePicker(MutableStateFlow(user("u1")))
        delay(300)
        onMain { music.player.resume() }
        assertEquals(emptyList<String>(), calls.filter { it != "report" })
        assertTrue(onMain { music.player.queue.value.isEmpty && !music.active.value })
        gate.value = false // picked: theirs is there again, paused
        until("there again") { music.player.state.value == PlayState.PAUSED }
        assertFalse(out.playing)
    }

    @Test fun anotherUsersQueueOutlivesThePicker() = runBlocking {
        started(flowOf(user("u2")))
        until("offered") { music.active.value }
        onMain { music.player.play(listOf(track), 0) }
        until("kept") { memory.kept.containsKey(QueueMemory.Part.QUEUE) }
        onMain { music.leaving(); music.player.giveWay() }
        val servers = MutableStateFlow(user("u1"))
        atThePicker(servers)
        delay(2_300) // longer than a change of profile takes to settle
        assertTrue("not the owner's to delete", memory.kept.containsKey(QueueMemory.Part.QUEUE))
        servers.value = user("u2")
        gate.value = false
        until("there again") { music.player.state.value == PlayState.PAUSED }
    }

    /** LumenMusic opens on the Music page whatever the servers have: it must know what to say there. */
    @Test fun saysWhyThereIsNoMusic() = runBlocking {
        answer = false
        started()
        until("no music library") { music.look.value == Music.Look.NONE }
        answer = null
        onMain { music.lookAgain() }
        until("no answer") { music.look.value == Music.Look.AWAY }
        answer = true
        onMain { music.lookAgain() }
        until("there") { music.look.value == Music.Look.THERE && music.active.value }
        away.value = setOf("JELLYFIN:s")
        until("known to be away") { music.look.value == Music.Look.AWAY }
    }

    /** One connection for every server's songs: each gets its own sign-in only. */
    @Test fun aServersSignInGoesToItAlone() {
        val a = MockWebServer(); val b = MockWebServer(); val other = MockWebServer()
        val all = listOf(a, b, other)
        try {
            all.forEach { it.enqueue(MockResponse()); it.start() }
            fun session(s: MockWebServer, tok: String) = JellyfinSession(Server(ServerKind.JELLYFIN, tok, tok), s.url("/").toString(), tok, "u")
            val c = streamClient(listOf(session(a, "secretA"), session(b, "secretB")), ClientIdentity("dev", "1"))
            all.forEach { c.newCall(Request.Builder().url(it.url("/Audio/1/stream")).build()).execute().close() }
            val sent = all.map { it.takeRequest().run { "$requestUrl $headers" } }
            assertEquals(listOf(true, false, false), sent.map { "secretA" in it })
            assertEquals(listOf(false, true, false), sent.map { "secretB" in it })
        } finally { all.forEach { it.shutdown() } }
    }
}
