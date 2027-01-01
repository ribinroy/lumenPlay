package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.HttpStatusException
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
                return if (hit.second.length == 3) MockResponse().setResponseCode(hit.second.toInt()) else MockResponse().setBody(hit.second)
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

    @Test fun jellyfinFolders() = runBlocking {
        val s = jellyfin()
        answers = listOf(
            "/Views" to """{"Items":[{"Id":"m","Name":"Music","CollectionType":"music"},{"Id":"f","Name":"Films","CollectionType":"movies"}]}""",
            "ParentId=m" to """{"Items":[{"Id":"1","Type":"MusicAlbum","IsFolder":true,"Name":"Hits","Path":"/m/2010"},{"Id":"2","Type":"MusicArtist","IsFolder":true,"Name":"B","Path":"/m/b"},{"Id":"3","Type":"Playlist","IsFolder":true,"Name":"p","Path":"/m/p.m3u"},{"Id":"4","Type":"Photo","Name":"cover"}],"TotalRecordCount":4}""",
            "ParentId=alb" to """{"Items":[{"Id":"a","Type":"Audio","Name":"A","Path":"/m/x/CD1/2.mp3"},{"Id":"b","Type":"Audio","Name":"B","Path":"/m/x/CD1/1.mp3"},{"Id":"c","Type":"Audio","Name":"C","Path":"/m/x/3.mp3"}],"TotalRecordCount":3}""",
            "/Items/alb" to """{"Id":"alb","Type":"MusicAlbum","Path":"/m/x"}""",
            "ParentId=no" to "401",
        )
        assertEquals(listOf("Music"), s.folders.roots().map { it.title })
        // albums and artists are folders under their names on the disk; playlist files aren't any
        val top = Folders.read(s, MusicRef(s.server, "m"))
        assertEquals(listOf("2010", "b") to 0, top.folders.map { it.title } to top.songs.size)
        assertEquals("false", asked.last().requestUrl!!.queryParameterValues("Recursive").single())
        val album = Folders.read(s, MusicRef(s.server, "alb"))
        assertEquals(listOf("alb//CD1") to listOf("C"), album.folders.map { it.ref.id } to album.songs.map { it.title })
        assertEquals(listOf("B", "A"), Folders.read(s, album.folders[0].ref).songs.map { it.title })
        assertEquals("its path is asked once", 1, paths().count { it == "GET /Users/u/Items/alb" })
        // 401: the libraries tell whether it is the sign-in
        assertEquals(401, (runCatching { Folders.read(s, MusicRef(s.server, "no")) }.exceptionOrNull() as HttpStatusException).code)
        assertEquals("GET /Users/u/Views", paths().last())
        assertTrue(paths().all { it.startsWith("GET ") })
    }

    @Test fun largeFoldersComeInPages() = runBlocking {
        fun page(from: Int) = (from until minOf(from + 500, 1100)).joinToString(",", """{"Items":[""", """],"TotalRecordCount":1100}""") { """{"Id":"$it","Type":"Audio","Name":"x","Path":"/m/$it.mp3"}""" }
        answers = listOf("StartIndex=1000" to page(1000), "StartIndex=500" to page(500), "StartIndex=0" to page(0), "/Items/" to """{"Type":"CollectionFolder"}""")
        val heard = ArrayList<Int>()
        val l = Folders.read(jellyfin(), MusicRef(ServerKind.JELLYFIN, "j", "m")) { n, _ -> heard += n }
        assertEquals(listOf(1100, "1099", listOf(500, 1000), false), listOf(l.songs.size, l.songs.last().refs[0].id, heard, l.cut))
    }

    @Test fun plexFolders() = runBlocking {
        val s = plex()
        answers = listOf(
            "parent=12" to """{"MediaContainer":{"size":2,"totalSize":2,"Metadata":[{"key":"/library/sections/7/folder?parent=13","title":"2010"},{"type":"track","ratingKey":"3","key":"/library/metadata/3","title":"One","userRating":8,"Media":[{"Part":[{"key":"/library/parts/3/1/file.flac","file":"/m/Mixes/1.flac"}]}]}]}}""",
            "/library/sections/7/folder" to """{"MediaContainer":{"size":3,"Metadata":[{"key":"/library/sections/7/folder?parent=12","title":"Mixes"},{"key":"http://evil/library/sections/7/folder?parent=1","title":"no"},{"key":"/library/sections/7/folder?parent=../x","title":"no"}]}}""",
            "/library/sections" to """{"MediaContainer":{"Directory":[{"type":"movie","key":"1","title":"Films"},{"type":"artist","key":"7","title":"Music"}]}}""",
        )
        assertEquals(listOf("7" to "Music"), s.folders.roots().map { it.ref.id to it.title })
        // the addresses are made here, whatever a key says
        assertEquals(listOf("7/12" to "Mixes"), Folders.read(s, MusicRef(s.server, "7")).folders.map { it.ref.id to it.title })
        val l = Folders.read(s, MusicRef(s.server, "7/12"))
        assertEquals(listOf("7/13") to listOf("One"), l.folders.map { it.ref.id } to l.songs.map { it.title })
        assertTrue(paths().all { it.startsWith("GET ") })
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
