package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.random.Random

/** The endless queue against servers of made-up songs. Web: tv/web/test/musicSongs.test.ts. */
@OptIn(ExperimentalCoroutinesApi::class)
class SongFeedTest {
    private class Out : MusicOutput {
        lateinit var l: MusicOutput.Listener
        override val positionMs = 0L
        override val durationMs: Long? = null
        override fun listen(listener: MusicOutput.Listener) { l = listener }
        override fun open(now: MusicOutput.Item, next: MusicOutput.Item?, atMs: Long, play: Boolean) { if (play) l.playing() }
        override fun setNext(next: MusicOutput.Item?) = Unit
        override fun play() { l.playing() }
        override fun pause() = Unit
        override fun seek(ms: Long) = Unit
        override fun mute(on: Boolean) = Unit
        override fun release() = Unit
    }

    private class Shop(val kind: ServerKind, val n: Int, val slow: Long = 0, val down: Boolean = false, val name: (Int) -> String = { "${kind.name} ${it.toString().padStart(5, '0')}" }) : MusicSource, SongLibrary {
        override val server = Server(kind, "s", kind.name)
        val asked = ArrayList<String>()
        fun track(i: Int) = Track(listOf(MusicRef(kind, "s", "$i")), name(i), "A", "B", 100_000)
        override val library: SongLibrary get() = this
        override suspend fun shelves() = listOf(Shelf(MusicRef(kind, "s", "1"), ""))
        override suspend fun sorts() = TitleSort.PLAIN
        override suspend fun songs(shelf: MusicRef, order: SongOrder?, start: Int, size: Int): SongPage {
            asked += "$order $start $size"
            if (slow > 0) delay(slow)
            if (down) throw IOException("down")
            return SongPage(if (order == null) (0 until n).shuffled(Random(asked.size)).take(size).map(::track) else (start until minOf(start + size, n)).map(::track), n)
        }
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
        override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String) = track.refs.firstOrNull { it.serverKey == server.key }?.let { MusicStream(it.id, false) }
        override suspend fun report(r: MusicReport) = Unit
    }

    private class Memory : QueueMemory {
        val kept = HashMap<QueueMemory.Part, String?>()
        override suspend fun read(part: QueueMemory.Part) = kept[part]
        override suspend fun write(part: QueueMemory.Part, text: String?) { kept[part] = text }
    }

    private inner class Set(val t: TestScope, val shops: List<Shop>, val memory: Memory = Memory()) {
        val player = MusicPlayer(t.backgroundScope, Out(), { x -> x.refs.mapNotNull { r -> shops.firstOrNull { it.server.key == r.serverKey } } }, { false }, { false })
        val feed = SongFeed(t.backgroundScope, player, { shops }, { null }, memory, EmptyCoroutineContext)
        val title get() = player.track!!.title
        suspend fun start(): SongFeed.Started { val r = t.async { feed.shuffleAll() }; t.advanceTimeBy(5_000); t.runCurrent(); return r.await() }
        /** Play through: every song's title, at most [n]. */
        fun listen(n: Int): List<String> {
            val out = arrayListOf(title)
            while (out.size < n) { val at = player.queue.value.current; player.next(); t.runCurrent(); if (player.queue.value.current == at) break; out += title }
            return out
        }
    }

    @Test fun everySongOnceBeforeAnyComesAgain() = runTest {
        val s = Set(this, listOf(Shop(ServerKind.PLEX, 90), Shop(ServerKind.JELLYFIN, 30)))
        assertEquals(SongFeed.Started.OK, s.start())
        val got = s.listen(120)
        assertEquals(120, got.distinct().size)
        assertTrue(s.player.queue.value.entries.size < 100)
        assertTrue("${got.take(60).count { it.startsWith("JELLYFIN") }}", got.take(60).count { it.startsWith("JELLYFIN") } in 4..28)
        assertEquals("a new round", 20, s.listen(20).size)
    }

    @Test fun aSongOnBothServersComesOnce() = runTest {
        val s = Set(this, listOf(Shop(ServerKind.PLEX, 40) { "s$it" }, Shop(ServerKind.JELLYFIN, 40) { "s$it" }))
        s.start()
        assertEquals(40, s.listen(40).distinct().size)
    }

    @Test fun startsWithWhoAnswers() = runTest {
        val s = Set(this, listOf(Shop(ServerKind.PLEX, 50, down = true), Shop(ServerKind.JELLYFIN, 50)))
        assertEquals(SongFeed.Started.OK, s.start())
        assertTrue(s.title.startsWith("JELLYFIN"))
        val slow = Set(this, listOf(Shop(ServerKind.PLEX, 50, slow = 4_000), Shop(ServerKind.JELLYFIN, 50)))
        val r = async { slow.feed.shuffleAll() }
        advanceTimeBy(1_600)
        assertEquals(SongFeed.Started.OK, r.await())
        assertEquals(SongFeed.Started.FAILED, Set(this, listOf(Shop(ServerKind.PLEX, 50, down = true))).start())
        assertEquals(SongFeed.Started.NONE, Set(this, listOf(Shop(ServerKind.PLEX, 0))).start())
    }

    @Test fun otherMusicStartedMeanwhileStays() = runTest {
        val shop = Shop(ServerKind.PLEX, 50, slow = 100)
        val s = Set(this, listOf(shop))
        val r = async { s.feed.shuffleAll() }
        runCurrent()
        s.player.play(listOf(shop.track(7)), 0)
        advanceTimeBy(5_000)
        assertEquals(SongFeed.Started.LATE to "PLEX 00007", r.await() to s.title)
    }

    @Test fun afterARestartNothingThatPlayedComesAgain() = runTest {
        val shop = Shop(ServerKind.PLEX, 60)
        val one = Set(this, listOf(shop))
        one.start()
        val first = one.listen(30)
        val two = Set(this, listOf(shop), one.memory)
        val asked = shop.asked.size
        two.player.restore(one.player.queue.value, 0)
        runCurrent()
        assertEquals("paused: nothing is asked", asked, shop.asked.size)
        two.player.resume()
        runCurrent()
        assertEquals(60, (first + two.listen(31)).distinct().size)
    }

    @Test fun shuffleOffGoesOnFromTheSongAndOnAgainMixes() = runTest {
        val shop = Shop(ServerKind.PLEX, 5000)
        val s = Set(this, listOf(shop))
        s.start()
        val now = s.title
        val at = now.substringAfter(' ').toInt()
        shop.asked.clear()
        s.player.setShuffle(false)
        runCurrent()
        assertEquals(now, s.title)
        assertEquals((at + 1..at + 3).filter { it < 5000 }, s.player.queue.value.entries.drop(1).take(3).map { it.track.title.substringAfter(' ').toInt() })
        assertTrue("${shop.asked.size}", shop.asked.size < 25)
        s.player.setShuffle(true)
        runCurrent()
        assertEquals(now, s.title)
        assertTrue(s.player.queue.value.run { feed!!.mix && !feed!!.stale && entries.size > 20 })
    }

    @Test fun theListGoesOnToItsEnd() = runTest {
        val shop = Shop(ServerKind.PLEX, 300)
        val s = Set(this, listOf(shop))
        s.feed.playList(MusicRef(ServerKind.PLEX, "s", "1"), SongOrder.TITLE, (220 until 250).map(shop::track), 10, 220)
        runCurrent()
        assertEquals("PLEX 00230", s.title)
        assertEquals((230 until 300).map { shop.track(it).title }, s.listen(200))
        assertTrue("${shop.asked}", shop.asked.size < 6)
        s.player.cycleRepeat()
        runCurrent()
        s.player.next()
        assertEquals("PLEX 00000", s.title)
    }
}
