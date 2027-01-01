package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.ReportEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** The player's head against an output that does what it is told. */
@OptIn(ExperimentalCoroutinesApi::class)
class MusicPlayerTest {
    private class Out : MusicOutput {
        lateinit var l: MusicOutput.Listener
        var now: MusicOutput.Item? = null
        @JvmField var next: MusicOutput.Item? = null
        var playing = false
        var opened = 0
        override var positionMs = 0L
        override var durationMs: Long? = null
        override fun listen(listener: MusicOutput.Listener) { l = listener }
        override fun open(now: MusicOutput.Item, next: MusicOutput.Item?, atMs: Long, play: Boolean) {
            opened++; this.now = now; this.next = next; positionMs = atMs; playing = play
            if (play) l.playing()
        }
        override fun setNext(next: MusicOutput.Item?) { this.next = next }
        override fun play() { playing = true; l.playing() }
        override fun pause() { playing = false }
        override fun seek(ms: Long) { positionMs = ms }
        var silent = false
        override fun mute(on: Boolean) { silent = on }
        override fun release() { now = null; next = null; playing = false; positionMs = 0 }
        /** The song runs out. */
        fun end() {
            val n = next
            if (n == null) return l.ended()
            now = n; next = null; positionMs = 0
            l.movedOn(n.id)
        }
        fun sounding() = now?.takeIf { playing }?.stream?.url
    }

    private inner class Source(kind: ServerKind) : MusicSource {
        override val server = Server(kind, "s", kind.name)
        override suspend fun available() = true
        override suspend fun albums(order: AlbumOrder, start: Int, size: Int) = MusicPage(emptyList<Album>(), null)
        override suspend fun artists(start: Int, size: Int) = MusicPage(emptyList<Artist>(), null)
        override suspend fun playlists(start: Int, size: Int) = MusicPage(emptyList<Playlist>(), null)
        override suspend fun find(type: MusicType, ref: MusicRef): MusicItem? = null
        override suspend fun albumTracks(ref: MusicRef) = emptyList<Track>()
        override suspend fun playlistTracks(ref: MusicRef) = emptyList<Track>()
        override suspend fun artistAlbums(ref: MusicRef) = emptyList<Album>()
        override suspend fun artistTracks(ref: MusicRef, limit: Int) = emptyList<Track>()
        override suspend fun search(text: String, limit: Int) = MusicHits()
        override suspend fun lyrics(track: Track): Lyrics? = null
        override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String): MusicStream? {
            val r = track.refs.firstOrNull { it.serverKey == server.key }?.takeIf { it.id !in gone } ?: return null
            val name = if (server.kind == ServerKind.PLEX) r.id else "${r.id}(jf)"
            return if (converted) MusicStream("$name-mp3@$fromMs", true, fromMs) else MusicStream(name, false)
        }
        override suspend fun report(r: MusicReport) { if (r.event != ReportEvent.PROGRESS) log += "${r.event.name.lowercase()} ${r.track.title}@${r.positionMs / 1000}" }
    }

    private val out = Out()
    private val log = ArrayList<String>()
    private val gone = HashSet<String>()
    private var blocked = false
    private val both = ServerKind.entries.take(2).map { Source(it) }

    private fun song(id: String, kinds: List<ServerKind> = listOf(ServerKind.PLEX)) = Track(kinds.map { MusicRef(it, "s", id) }, id, "A", "B", 100_000)
    private val abcd = "abcd".map { song(it.toString()) }
    private fun TestScope.player() = MusicPlayer(backgroundScope, out, { t -> t.refs.mapNotNull { r -> both.firstOrNull { it.server.key == r.serverKey } } }, { blocked }, { true })
    private fun names(p: MusicPlayer) = p.queue.value.entries.joinToString("") { it.track.title }

    @Test fun playsOnWithoutAGapAndTellsTheServerEachPlay() = runTest {
        val p = player()
        p.play(abcd, 2)
        assertEquals("c" to "d", out.sounding() to out.next?.stream?.url)
        out.end()
        assertEquals(listOf("d", 3, null, 1), listOf(out.sounding(), p.queue.value.at, out.next, p.now.value!!.way))
        out.end()
        runCurrent()
        assertEquals(listOf(PlayState.PAUSED, "d", 0L, null), listOf(p.state.value, p.track!!.title, p.positionMs, out.now))
        assertEquals(listOf("start c@0", "stop c@100", "start d@0", "stop d@100"), log)
        p.resume()
        assertEquals("d", out.sounding())
    }

    @Test fun mutedForTheNextSongsTooUntilItIsStopped() = runTest {
        val p = player()
        p.play(abcd, 0)
        p.mute(true)
        p.next()
        p.giveWay()
        p.toggle()
        assertEquals(listOf(true, true), listOf(p.muted.value, out.silent))
        p.stop()
        assertEquals(listOf(false, false), listOf(p.muted.value, out.silent))
    }

    @Test fun aSongsOtherWaysAreTriedInTurn() = runTest {
        val p = player()
        p.play(listOf(song("a", listOf(ServerKind.PLEX, ServerKind.JELLYFIN))), 0)
        val seen = mutableListOf(out.sounding())
        out.positionMs = 40_000
        repeat(3) { out.l.failed(out.now!!.id); seen += out.sounding() }
        assertEquals(listOf<String?>("a", "a(jf)", "a-mp3@40000", "a(jf)-mp3@40000"), seen)
        assertEquals("the place is kept", 40_000L, p.positionMs)
        p.seek(50_000)
        assertEquals("a(jf)-mp3@50000" to 50_000L, out.sounding() to p.positionMs)
        out.l.failed(out.now!!.id)
        assertEquals(PlayState.FAILED, p.state.value)
    }

    @Test fun theNextOneFailingDoesntTouchThisOne() = runTest {
        val p = player()
        p.play(abcd, 0)
        out.positionMs = 30_000
        out.l.failed(out.next!!.id)
        assertEquals(listOf("a", 30_000L, "b-mp3@0"), listOf(out.sounding(), out.positionMs, out.next!!.stream.url))
        out.l.failed(out.next!!.id)
        assertNull(out.next)
        val said = ArrayList<String>()
        backgroundScope.launch { p.skipped.collect { said += it } }
        runCurrent()
        out.end() // b can't be played at all: c
        runCurrent()
        assertEquals("c" to listOf("b"), out.sounding() to said)
        assertEquals(PlayState.PLAYING, p.state.value)
    }

    @Test fun threeInARowAndItGivesUp() = runTest {
        gone += listOf("a", "b", "c", "d")
        val p = player()
        p.play(abcd, 0)
        assertEquals(PlayState.FAILED to "c", p.state.value to p.track!!.title)
        gone.clear()
        p.resume()
        assertEquals("c", out.sounding())
    }

    @Test fun aNewOrderChangesOnlyWhatFollows() = runTest {
        val p = player()
        p.play(abcd, 0)
        p.move(1, 3)
        assertEquals("a" to "c", out.sounding() to out.next!!.stream.url)
        p.move(0, 1)
        assertEquals(listOf("a", "d", 1), listOf(out.sounding(), out.next!!.stream.url, p.queue.value.at))
        p.cycleRepeat(); p.cycleRepeat()
        assertEquals("one again", "a", out.next!!.stream.url)
        assertEquals("it was never opened anew", 1, out.opened)
        p.add(listOf(song("x")), next = true)
        p.cycleRepeat()
        assertEquals("x", out.next!!.stream.url)
    }

    @Test fun repeatOneReportsEachPlay() = runTest {
        val p = player()
        p.play(abcd, 0)
        p.cycleRepeat(); p.cycleRepeat()
        out.end()
        runCurrent()
        assertEquals(listOf("start a@0", "stop a@100", "start a@0"), log)
        assertEquals("a", out.next!!.stream.url)
    }

    @Test fun givesWayAndKeepsItsPlace() = runTest {
        val p = player()
        p.play(abcd, 0)
        out.positionMs = 12_000
        p.giveWay()
        blocked = true
        assertNull("the decoder is free", out.now)
        p.resume(); p.play(abcd, 1); p.next(); p.add(abcd, true)
        assertEquals(listOf(null, "a", 12_000L, PlayState.PAUSED, "abcd"), listOf(out.sounding(), p.track!!.title, p.positionMs, p.state.value, names(p)))
        blocked = false
        p.resume()
        assertEquals("a" to 12_000L, out.sounding() to p.positionMs)
    }

    @Test fun copiesFoundLaterCountFromTheNextSongOn() = runTest {
        val jfFirst = MusicPlayer(backgroundScope, out, { t -> t.refs.sortedByDescending { it.kind }.mapNotNull { r -> both.firstOrNull { it.server.key == r.serverKey } } }, { blocked }, { true })
        jfFirst.play(abcd, 0)
        val now = jfFirst.now.value!!.entry.id
        jfFirst.learn { refs -> refs + MusicRef(ServerKind.JELLYFIN, "s", refs[0].id) }
        assertEquals("a" to "b(jf)", out.sounding() to out.next!!.stream.url)
        assertEquals(listOf(1, 2) to now, listOf(out.opened, jfFirst.now.value!!.track.refs.size) to jfFirst.now.value!!.entry.id)
        out.l.failed(out.now!!.id)
        assertEquals("a(jf)", out.sounding())
    }

    @Test fun previousGoesToTheStartFirst() = runTest {
        val p = player()
        p.play(abcd, 1)
        out.positionMs = 5_000
        p.prev()
        assertEquals("b" to 0L, p.track!!.title to p.positionMs)
        p.prev()
        assertEquals("a" to -1, p.track!!.title to p.now.value!!.way)
    }

    @Test fun aServerSignedOutTakesItsSongsAlong() = runTest {
        val p = player()
        p.play(listOf(song("a"), song("j", listOf(ServerKind.JELLYFIN)), song("b")), 1)
        p.restrict { it.kind == ServerKind.PLEX }
        assertEquals(listOf("ab", "b", PlayState.PAUSED, null), listOf(names(p), p.track!!.title, p.state.value, out.sounding()))
        p.restrict { false }
        assertEquals(PlayState.IDLE to null, p.state.value to p.now.value)
    }

    private class Memory : QueueMemory {
        val kept = HashMap<QueueMemory.Part, String?>()
        override suspend fun read(part: QueueMemory.Part) = kept[part]
        override suspend fun write(part: QueueMemory.Part, text: String?) { kept[part] = text }
    }

    private val own = listOf(MusicOwner(ServerKind.PLEX, "s", "ann"), MusicOwner(ServerKind.JELLYFIN, "s", "1"))
    private fun kept(m: Memory) = SavedQueue.read(m.kept[QueueMemory.Part.QUEUE], m.kept[QueueMemory.Part.PLACE], own)?.let { r -> "${r.queue.entries.joinToString("") { it.track.title }}@${r.queue.at} ${r.positionMs}" }

    @Test fun theQueueOutlivesTheAppSilently() = runTest {
        val m = Memory()
        val p = player()
        QueueKeeper(backgroundScope, p, m, { own }, EmptyCoroutineContext)
        p.play(abcd, 1)
        out.positionMs = 40_000
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals("abcd@1 40000", kept(m))
        log.clear(); out.release()

        val q = player()
        val k = QueueKeeper(backgroundScope, q, m, { own }, EmptyCoroutineContext)
        assertFalse("its server isn't there", k.restore { false })
        assertTrue(k.restore { true })
        runCurrent()
        assertEquals(listOf("b", 40_000L, PlayState.PAUSED, null), listOf(q.track!!.title, q.positionMs, q.state.value, out.now))
        assertEquals(emptyList<String>(), log)
        q.resume()
        runCurrent()
        assertEquals(listOf("start b@40"), log)

        k.suspendQueue()
        runCurrent()
        assertEquals(PlayState.IDLE to "abcd@1 40000", q.state.value to kept(m))
        assertTrue(k.restore { true })
        q.stop()
        runCurrent()
        assertNull("Stop forgets it", kept(m))
    }

    @Test fun heldKeysMoveThePlaceAtOnceAndTheSoundOnce() = runTest {
        val p = player()
        p.play(abcd, 0)
        repeat(3) { p.step(MusicPlayer.SEEK_MS); advanceTimeBy(100) }
        assertEquals(listOf(30_000L, 0L, true), listOf(p.positionMs, out.positionMs, p.chosen))
        advanceTimeBy(300)
        assertEquals(30_000L, out.positionMs)
        p.step(-60_000)
        assertEquals(0L, p.positionMs)
        p.next()
        advanceTimeBy(300)
        assertEquals("the next song isn't sought in", "b" to 0L, out.sounding() to out.positionMs)
        out.positionMs = 2_000
        repeat(1) { p.prev() }
        p.prev()
        assertEquals("back to the start isn't a place on the line", listOf("a", false), listOf(out.sounding(), p.chosen))
    }

    @Test fun someoneElseSigningInGetsNothing() = runTest {
        val m = Memory()
        val p = player()
        QueueKeeper(backgroundScope, p, m, { own }, EmptyCoroutineContext)
        p.play(listOf(song("a"), song("j", listOf(ServerKind.JELLYFIN))), 0)
        runCurrent()
        QueueKeeper(backgroundScope, player(), m, { listOf(own[1], own[0].copy(user = "bob")) }, EmptyCoroutineContext).prune()
        assertEquals("j@0 0", kept(m))
    }

    @Test fun anotherAppTakesTheSoundForAMoment() = runTest {
        val p = player()
        p.play(abcd, 0)
        out.l.paused()
        assertEquals(PlayState.PAUSED, p.state.value)
        out.l.playing() // the call is over: the output goes on by itself
        assertEquals(PlayState.PLAYING, p.state.value)
        out.l.paused()
        p.pause()
        assertFalse("paused by hand meanwhile: it stays so", out.playing)
    }
}
