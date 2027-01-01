package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.ReportEvent
import com.ribin.lumenplay.core.playback.UrlSafety
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** The music calls of both servers against a fake one: never a real server. */
class MusicClientsTest {
    private val web = MockWebServer()
    private val asked = CopyOnWriteArrayList<RecordedRequest>()
    private var answers: List<Pair<String, String>> = emptyList()
    private val id = ClientIdentity("dev", "1")
    private val book = HeartBook()

    @Before fun start() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request
                val hit = answers.firstOrNull { it.first in request.path.orEmpty() } ?: return MockResponse().setResponseCode(404)
                return if (hit.second == "500") MockResponse().setResponseCode(500) else MockResponse().setBody(hit.second)
            }
        }
        web.start()
    }

    @After fun stop() {
        // the token travels in headers only
        asked.forEach { assertFalse(it.path, "SECRET" in it.path.orEmpty()) }
        web.shutdown()
    }

    private fun base() = web.url("/").toString()
    private fun jellyfin(kind: ServerKind = ServerKind.JELLYFIN) = JellyfinMusic(JellyfinSession(Server(kind, "j", "J"), base(), "SECRET", "u"), id, book)
    private fun plex() = PlexMusic(PlexSession(Server(ServerKind.PLEX, "p", "P"), base(), "SECRET"), id)
    private fun paths() = asked.map { "${it.method} ${it.path!!.substringBefore('?')}" }

    @Test fun jellyfinReads() = runBlocking {
        val s = jellyfin()
        answers = listOf("/Views" to """{"Items":[{"CollectionType":"movies"}]}""")
        assertFalse(s.available())
        answers = listOf(
            "/Views" to """{"Items":[{"CollectionType":"music"}]}""",
            "IncludeItemTypes=Playlist" to """{"Items":[{"Id":"1","Name":"Songs","MediaType":"Audio"},{"Id":"2","Name":"Films","MediaType":"Video"}],"TotalRecordCount":2}""",
            "ParentId=alb" to """{"Items":[{"Id":"t","Type":"Audio","Name":"One","Artists":["X","Y"],"RunTimeTicks":300000000,"IndexNumber":1,"AlbumId":"alb","AlbumPrimaryImageTag":"tag","UserData":{"IsFavorite":true}}],"TotalRecordCount":1}""",
        )
        assertTrue(s.available())
        assertEquals(listOf("Songs"), s.playlists(0, 50).items.map { it.title })
        val t = s.albumTracks(MusicRef(s.server, "alb")).single()
        assertEquals(listOf("X, Y", 30_000L, 1), listOf(t.artist, t.durationMs, t.index))
        assertEquals("/Items/alb/Images/Primary" to "tag", t.pic!!.art.path to t.pic!!.art.tag)
        assertTrue(book.isHearted(t.refs[0]))
        val file = s.stream(t, converted = false, fromMs = 0, session = "s")!!
        val mp3 = s.stream(t, converted = true, fromMs = 5000, session = "s")!!
        assertTrue(file.url.endsWith("/Audio/t/stream?static=true"))
        assertTrue("/Audio/t/stream.mp3?" in mp3.url && "startTimeTicks=50000000" in mp3.url)
        assertEquals(5000L, mp3.offsetMs)
        for (u in listOf(file, mp3)) assertFalse(UrlSafety.hasCredentials(u.url))
        assertEquals("the sign-in is in a header", true, asked.last().getHeader("Authorization")?.contains("SECRET"))
    }

    @Test fun jellyfinSearchAndFavorites() = runBlocking {
        val s = jellyfin()
        answers = listOf(
            "FavoriteItems/t" to "{}",
            "IncludeItemTypes=MusicAlbum" to """{"Items":[{"Id":"al","Name":"Al"}]}""",
            "IncludeItemTypes=Playlist" to """{"Items":[{"Id":"p","Name":"Films","MediaType":"Video"}]}""",
            "IncludeItemTypes=Audio" to """{"Items":[{"Id":"t","Name":"One","UserData":{"IsFavorite":true}}],"TotalRecordCount":1}""",
        )
        val hits = s.search("o", 5) // the artists' call fails: the rest still comes
        assertEquals(listOf(1, 0, 1, 0), listOf(hits.albums.size, hits.artists.size, hits.songs.size, hits.playlists.size))
        assertEquals(1, s.favoriteTracks(0, 50).items.size)
        s.set(MusicRef(s.server, "t"), false)
        assertEquals("DELETE /Users/u/FavoriteItems/t", paths().last())
    }

    @Test fun jellyfinLyrics() = runBlocking {
        answers = listOf("/Audio/1/Lyrics" to """{"Lyrics":[{"Text":"a","Start":10000000}]}""", "/Audio/3/Lyrics" to "500")
        fun song(id: String, kind: ServerKind = ServerKind.JELLYFIN) = Track(listOf(MusicRef(kind, "j", id)), id, "A", "B", 1000)
        assertEquals(1000L, jellyfin().lyrics(song("1"))!!.lines[0].at)
        assertNull(jellyfin().lyrics(song("2")))
        assertTrue(runCatching { jellyfin().lyrics(song("3")) }.isFailure)
        val before = asked.size
        assertNull(jellyfin().lyrics(song("1").copy(words = false)))
        assertNull(jellyfin(ServerKind.EMBY).lyrics(song("1", ServerKind.EMBY)))
        assertEquals(before, asked.size)
    }

    @Test fun plexReads() = runBlocking {
        val s = plex()
        answers = listOf(
            "/library/sections/7/all" to """{"MediaContainer":{"totalSize":2,"Metadata":[{"ratingKey":"9","title":"Played","parentTitle":"X","lastViewedAt":5},{"ratingKey":"8","title":"Never"}]}}""",
            "/children" to """{"MediaContainer":{"totalSize":2,"Metadata":[{"type":"track","ratingKey":"3","title":"One","grandparentTitle":"X","duration":1000,"userRating":10,"Media":[{"Part":[{"key":"/library/parts/3/1/file.flac"}]}]},{"type":"track","ratingKey":"4","title":"Two","Media":[{"Part":[{"key":"//evil.example/x"}]}]}]}}""",
            "/library/sections" to """{"MediaContainer":{"Directory":[{"type":"movie","key":"1"},{"type":"artist","key":"7"}]}}""",
        )
        assertTrue(s.available())
        assertEquals(listOf("Played"), s.albums(AlbumOrder.PLAYED, 0, 10).items.map { it.title })
        val (one, two) = s.albumTracks(MusicRef(s.server, "9"))
        assertEquals(base() + "library/parts/3/1/file.flac", s.stream(one, false, 0, "s")!!.url)
        assertNull("never another host", s.stream(two, false, 0, "s"))
        val mp3 = s.stream(one, true, 61_500, "s")!!
        assertEquals(61_000L, mp3.offsetMs)
        assertFalse(UrlSafety.hasCredentials(mp3.url))
        assertNull("no favorites on Plex", (s as MusicSource).hearts)
        assertEquals("SECRET", asked.last().getHeader("X-Plex-Token"))
    }

    @Test fun plexSearchAndLyrics() = runBlocking {
        val s = plex()
        answers = listOf(
            "/hubs/search" to """{"MediaContainer":{"Hub":[{"type":"movie","Metadata":[{"ratingKey":"1"}]},{"type":"playlist","Metadata":[{"ratingKey":"5","playlistType":"video"}]},{"type":"track","Metadata":[{"ratingKey":"7","title":"Five","userRating":10}]}]}}""",
            "/library/metadata/7" to """{"MediaContainer":{"Metadata":[{"Media":[{"Part":[{"Stream":[{"streamType":2,"key":"/library/streams/1"},{"streamType":4,"key":"/library/streams/2","codec":"txt"},{"streamType":4,"key":"/library/streams/3","codec":"lrc","timed":"1"}]}]}]}]}}""",
            "/library/streams/3" to "[00:01]a", "/library/streams/2" to "b",
        )
        val hits = s.search("x", 5)
        assertEquals(listOf(1, 0), listOf(hits.songs.size, hits.playlists.size))
        assertEquals(Lyrics(true, listOf(LyricLine(1000, "a"))), s.lyrics(hits.songs[0]))
        assertEquals(listOf("GET /hubs/search", "GET /library/metadata/7", "GET /library/streams/3"), paths())
    }

    @Test fun eachPlayIsScrobbledAndNothingIsRated() = runBlocking {
        val s = plex()
        answers = listOf("/:/" to "{}")
        val t = Track(listOf(MusicRef(s.server, "7")), "One", "A", "B", 100_000)
        repeat(2) {
            s.report(MusicReport(ReportEvent.START, t, 0, false, "s$it", false))
            s.report(MusicReport(ReportEvent.STOP, t, 99_000, false, "s$it", false))
        }
        assertEquals(2, paths().count { it == "GET /:/scrobble" })
        assertTrue(paths().none { "rate" in it })
    }

    @Test fun find() = runBlocking {
        answers = listOf("/Users/u/Items/x" to """{"Id":"x","Type":"MusicArtist","Name":"N"}""")
        val s = jellyfin()
        assertNotNull(s.find(MusicType.ARTIST, MusicRef(s.server, "x")))
        assertNull(s.find(MusicType.ALBUM, MusicRef(s.server, "x")))
    }
}
