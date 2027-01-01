package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.JellyfinLibrarySource
import com.ribin.lumenplay.core.library.ShowFiles
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexParser
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Several files of one title, as the servers answer (shapes of a Jellyfin 10.10 and of python-plexapi's Media / MediaPart). */
class TitleFilesHttpTest {
    private val web = MockWebServer()
    private val asked = ArrayList<String>()
    private val answers = HashMap<String, String>()

    @Before fun up() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                synchronized(asked) { asked += path }
                return answers[path]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
            }
        }
        web.start()
    }
    @After fun down() = web.shutdown()
    private val base get() = web.url("/").toString().trimEnd('/')
    private val repo = PlaybackRepository(Fixtures.IDENTITY, PlexClient(Fixtures.IDENTITY))

    private val plexTwo = """{"MediaContainer":{"size":1,"Metadata":[{"ratingKey":"7","type":"movie","title":"Harbour Tale","year":2021,"duration":7200000,
        "Chapter":[{"index":1,"startTimeOffset":0,"endTimeOffset":600000,"tag":"One"},{"index":2,"startTimeOffset":600000,"endTimeOffset":7200000,"tag":"Two"}],
        "Media":[
          {"id":71,"duration":7200000,"bitrate":40000,"width":3840,"height":2160,"videoResolution":"4k","container":"mkv","videoCodec":"hevc","audioCodec":"eac3","audioChannels":6,
           "Part":[{"id":711,"key":"/library/parts/711/1/a.mkv","file":"/m/Harbour Tale - 2160p.mkv","size":1000,"duration":7200000,"Stream":[{"id":1,"streamType":1,"codec":"hevc"}]}]},
          {"id":72,"duration":8100000,"bitrate":9000,"width":1920,"height":1080,"videoResolution":"1080","container":"avi","videoCodec":"h264","audioCodec":"aac","audioChannels":2,
           "Part":[{"id":721,"key":"/library/parts/721/1/cd1.avi","file":"/m/Harbour Tale cd1.avi","size":300,"duration":4000000,"Stream":[{"id":2,"streamType":1,"codec":"h264"}]},
                   {"id":722,"key":"/library/parts/722/1/cd2.avi","file":"/m/Harbour Tale cd2.avi","size":400,"duration":4100000}]}]}]}}"""

    @Test fun plexMediaAreVersionsAndPartsAreNot() {
        val item = PlexParser.items(plexTwo, Fixtures.PLEX).items.single()
        assertEquals(listOf("71", "72"), item.versions.map { it.id })
        assertEquals("both parts' bytes", 700L, item.versions[1].sizeBytes)
        val entries = PlayableFiles.expand(listOf(item))
        assertEquals(listOf("71", "72"), entries.map { it.fileId })
        assertEquals(8_100_000L, entries[1].durationMs)
    }

    @Test fun anotherPlexFilePlaysByItsIndexAndKeepsNoForeignChapters() = runTest {
        answers["/library/metadata/7"] = plexTwo
        val s = Fixtures.plexSession(base)
        val p = repo.load(s, "7").getOrThrow()
        assertEquals(listOf(0, 1), p.sources.map { it.index })
        assertEquals("/library/parts/721/1/cd1.avi", p.sources[1].partKey)
        val first = repo.forSource(s, p, p.sources[0])
        assertEquals(2, first.chapters.size)
        val other = repo.forSource(s, p, p.sources[1])
        assertEquals("72", other.item.fileId)
        assertTrue("15 minutes longer: not its chapters", other.chapters.isEmpty())
    }

    private fun jf(id: String, sources: String, extra: String = "") =
        """{"Id":"$id","Type":"Movie","Name":"Harbour Tale","RunTimeTicks":72000000000,"MediaSources":[$sources]$extra}"""
    private fun src(id: String, name: String, ms: Long) =
        """{"Id":"$id","Name":"$name","Container":"mkv","RunTimeTicks":${ms * 10_000},"MediaStreams":[{"Type":"Video","Index":0,"Codec":"h264","Width":1920,"Height":1080}]}"""
    private fun chapter(name: String) = ""","Chapters":[{"Name":"$name","StartPositionTicks":0},{"Name":"End","StartPositionTicks":6000000000}]"""

    @Test fun aJellyfinFileBringsItsOwnChapters() = runTest {
        val s = Fixtures.jellyfinSession(base)
        val u = "/Users/${s.userId}/Items"
        answers["$u/a"] = jf("a", src("a", "2160p", 7_200_000) + "," + src("b", "Cut", 8_100_000) + "," + src("c", "Same", 7_200_500), chapter("First file"))
        answers["$u/b"] = jf("b", src("b", "Cut", 8_100_000), chapter("Cut"))
        answers["$u/c"] = jf("c", src("c", "Same", 7_200_500))
        val p = repo.load(s, "a").getOrThrow()
        assertEquals(listOf("a", "b", "c"), p.sources.map { it.id })
        assertEquals("Cut", repo.forSource(s, p, p.sources[1]).chapters.first().title)
        assertEquals("the same cut keeps the title's", "First file", repo.forSource(s, p, p.sources[2]).chapters.first().title)
        answers.remove("$u/b")
        assertTrue("a longer cut without its own: none", repo.forSource(s, p, p.sources[1]).chapters.isEmpty())
    }

    private fun ep(id: String, show: String, n: Int, source: String? = null) =
        """{"Id":"$id","Type":"Episode","Name":"Part $n","SeriesId":"$show","SeriesName":"Lantern Row","SeasonId":"$show-1","ParentIndexNumber":1,"IndexNumber":$n""" +
            (source?.let { ""","MediaSources":[$it]""" } ?: "") + "}"
    private fun list(vararg o: String) = """{"Items":[${o.joinToString(",")}],"TotalRecordCount":${o.size},"StartIndex":0}"""

    @Test fun theNextEpisodeIsNotTheSameEpisodesOtherFile() = runTest {
        answers["/Shows/s1/Episodes"] = list(ep("e1", "s1", 1), ep("e1b", "s1", 1), ep("e2", "s1", 2))
        val cur = MediaItem(Fixtures.JELLYFIN, "e1", MediaType.EPISODE, "Part 1", seriesTitle = "Lantern Row", seriesId = "s1", seasonNumber = 1, episodeNumber = 1)
        assertEquals("e2", JellyfinPlaybackApi(Fixtures.IDENTITY).nextEpisode(Fixtures.jellyfinSession(base), cur).getOrThrow()?.id)
    }

    @Test fun theSameShowInAnotherLibraryIsFoundAndAsksOnce() = runTest {
        val s = Fixtures.jellyfinSession(base)
        fun show(id: String, imdb: String) = """{"Id":"$id","Type":"Series","Name":"Lantern Row","ProductionYear":2020,"ProviderIds":{"Imdb":"$imdb"}}"""
        answers["/Users/${s.userId}/Items/s1"] = show("s1", "tt0000009")
        answers["/Users/${s.userId}/Items"] = list(show("s1", "tt0000009"), show("s2", "tt0000009"), show("s3", "tt0000008"))
        val src = JellyfinLibrarySource(s, ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))
        val files = ShowFiles()
        assertEquals("not the other show of that name", listOf("s2"), files.otherCopies(src, "s1").map { it.id })
        val n = asked.size
        assertNotNull(files.otherCopies(src, "s1").singleOrNull())
        assertEquals("kept", n, asked.size)
        assertNull(files.otherCopies(src, "gone").firstOrNull())
    }

    @Test fun theItemsOwnFileIsntAlwaysListedFirst() = runTest {
        val s = Fixtures.jellyfinSession(base)
        val u = "/Users/${s.userId}/Items"
        answers["$u/a"] = jf("a", src("k", "2160p", 8_100_000) + "," + src("a", "1080p", 7_200_000), chapter("Own"))
        answers["$u/k"] = jf("k", src("k", "2160p", 8_100_000), chapter("4K cut"))
        val p = repo.load(s, "a").getOrThrow()
        assertEquals("4K cut", repo.forSource(s, p, p.sources.first { it.id == "k" }).chapters.first().title)
        assertEquals("Own", repo.forSource(s, p, p.sources.first { it.id == "a" }).chapters.first().title)
        answers.remove("$u/k")
        assertTrue("another cut, nothing of its own", repo.forSource(s, p, p.sources.first { it.id == "k" }).chapters.isEmpty())
    }

    @Test fun twoFilmsOfOneNameOnOneServerArentVersions() = runTest {
        val s = Fixtures.jellyfinSession(base)
        fun m(id: String, min: Long, ids: String = "") = """{"Id":"$id","Type":"Movie","Name":"Harbour Tale","ProductionYear":2021,"RunTimeTicks":${min * 600_000_000},"ProviderIds":{$ids}}"""
        answers["/Users/${s.userId}/Items"] = list(m("a", 120), m("b", 90), m("c", 120, "\"Tmdb\":\"5\""), m("d", 121))
        val src = JellyfinLibrarySource(s, ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))
        val mine = MediaItem(Fixtures.JELLYFIN, "a", MediaType.MOVIE, "Harbour Tale", year = 2021, durationMs = 7_200_000)
        assertEquals(listOf("d"), src.findSame(mine).getOrThrow().map { it.id }.filter { it != "a" })
    }
}
