package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MusicStateTest {
    private val ref = MusicRef(ServerKind.JELLYFIN, "j", "1")

    @Test fun aChangeShowsAtOnceAndNoOlderAnswerUndoesIt() = runTest {
        val b = HeartBook()
        val before = b.readStarts()
        val gate = CompletableDeferred<Unit>()
        val ok = async { b.change(ref, true) { gate.await() } }
        advanceUntilIdle()
        assertTrue(b.isHearted(ref))
        b.saw(mapOf(ref to false), b.readStarts()) // asked while the change was under way
        assertTrue(b.isHearted(ref))
        gate.complete(Unit)
        assertTrue(ok.await())
        b.saw(mapOf(ref to false), before)
        assertTrue(b.isHearted(ref))
        b.saw(mapOf(ref to false), b.readStarts())
        assertFalse(b.isHearted(ref))
    }

    @Test fun aRefusedChangeGoesBack() = runTest {
        val b = HeartBook()
        b.saw(mapOf(ref to true), b.readStarts())
        assertFalse(b.change(ref, false) { error("no") })
        assertTrue(b.isHearted(ref))
        // two quick ones: the newest is what shows, whatever the first one's end
        val first = CompletableDeferred<Unit>()
        val a = async { b.change(ref, false) { first.await() } }
        val c = async { b.change(ref, true) { } }
        advanceUntilIdle()
        assertTrue(b.isHearted(ref))
        first.completeExceptionally(IllegalStateException())
        assertFalse(a.await()); assertTrue(c.await())
        assertTrue(b.isHearted(ref))
    }

    @Test fun nothingWrittenDownIsAnAddressOrASignIn() {
        val t = Track(listOf(ref), "One", "A", "B", 1000, media = "/library/parts/1/file.flac", pic = MusicPic("JELLYFIN:j", Artwork("/Items/1/Images/Primary", "tag")))
        val own = listOf(MusicOwner(ServerKind.JELLYFIN, "j", "u"))
        val text = SavedQueue.write(PlayQueue().load(listOf(t), 0, from = QueueFrom.Favorites), 1, "S", own)!!
        assertFalse(Regex("http|token|key=", RegexOption.IGNORE_CASE).containsMatchIn(text))
        val r = SavedQueue.read(text, null, own)!!
        assertEquals(t, r.queue.current!!.track)
        assertEquals(QueueFrom.Favorites, r.queue.from)
        for (junk in listOf(null, "", "{", "[]", """{"v":1}""", """{"v":9,"songs":[]}""", """{"v":1,"servers":[null],"songs":[[[[0,"a"]],"a"],5,null]}""")) assertNull(junk, SavedQueue.read(junk, "}", own))
    }

    private class Shelf(override val server: Server, private val album: Album, private val songs: List<Track>) : MusicSource {
        var asked = 0
        var down = false
        override suspend fun available() = true
        override suspend fun albums(order: AlbumOrder, start: Int, size: Int) = MusicPage(listOf(album), null)
        override suspend fun artists(start: Int, size: Int) = MusicPage(emptyList<Artist>(), null)
        override suspend fun playlists(start: Int, size: Int) = MusicPage(emptyList<Playlist>(), null)
        override suspend fun find(type: MusicType, ref: MusicRef) = album
        override suspend fun albumTracks(ref: MusicRef) = songs
        override suspend fun playlistTracks(ref: MusicRef) = songs
        override suspend fun artistAlbums(ref: MusicRef) = listOf(album)
        override suspend fun artistTracks(ref: MusicRef, limit: Int) = songs
        override suspend fun search(text: String, limit: Int): MusicHits { asked++; if (down) error("down"); return MusicHits(albums = listOf(album)) }
        override suspend fun lyrics(track: Track): Lyrics? = null
        override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String): MusicStream? = null
        override suspend fun report(r: MusicReport) = Unit
    }

    @Test fun aSongFindsItsCopyOnTheOtherServer() = runTest {
        fun shelf(kind: ServerKind): Shelf {
            val s = Server(kind, "s", kind.name)
            val a = MusicRef(s, "al")
            return Shelf(s, Album(listOf(a), "Blue", "N"), List(2) { Track(listOf(MusicRef(s, "t$it")), "t$it", "N", "Blue", 60_000L + it, albumRef = a, index = it + 1) })
        }
        val plex = shelf(ServerKind.PLEX)
        val jf = shelf(ServerKind.JELLYFIN)
        var now = 0L
        val twins = Twins(this, { listOf(plex, jf) }) { now }
        val (one, two) = plex.albumTracks(MusicRef(plex.server, "al"))
        jf.down = true
        twins.want(one); advanceUntilIdle()
        assertEquals(1, twins.all(one.refs).size)
        jf.down = false
        now = 10_000; twins.want(one); advanceUntilIdle()
        assertEquals("a failed look isn't repeated at once", 1, jf.asked)
        now = 40_000; twins.want(one); twins.want(two); advanceUntilIdle()
        assertEquals(listOf("PLEX:s:t0", "JELLYFIN:s:t0"), twins.all(one.refs).map { it.key })
        assertEquals("one look for the album", 2, jf.asked)
        twins.forget()
        assertEquals(1, twins.all(one.refs).size)
    }
}
