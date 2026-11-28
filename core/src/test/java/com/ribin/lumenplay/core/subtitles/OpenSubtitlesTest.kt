package com.ribin.lumenplay.core.subtitles

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Collections

class OpenSubtitlesTest {
    private lateinit var server: MockWebServer
    private val requests = Collections.synchronizedList(mutableListOf<RecordedRequest>())

    private fun result(fileId: Long, lang: String, downloads: Int, hi: Boolean = false, ai: Boolean = false, trusted: Boolean = false) = """
        {"id":"$fileId","type":"subtitle","attributes":{"language":"$lang","download_count":$downloads,
         "hearing_impaired":$hi,"ai_translated":$ai,"machine_translated":false,"from_trusted":$trusted,
         "foreign_parts_only":false,"release":"Release.$fileId.1080p","fps":23.976,"uploader":{"name":"u"},
         "files":[{"file_id":$fileId,"file_name":"f$fileId.srt"}]}}
    """.trimIndent()

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/api/v1/subtitles") && "imdb_id" in path -> MockResponse().setBody("""{"total_count":0,"data":[]}""")
                    path.startsWith("/api/v1/subtitles") -> MockResponse().setBody(
                        """{"total_count":3,"data":[${result(1, "en", 10)},${result(2, "de", 500)},${result(3, "en", 900, hi = true)},${result(4, "en", 50, trusted = true)},${result(5, "en", 99999, ai = true)}]}""",
                    )
                    path == "/api/v1/login" -> MockResponse().setBody("""{"token":"tok","base_url":"vip-api.opensubtitles.com","status":200}""")
                    path == "/api/v1/download" ->
                        if (request.getHeader("Authorization") == "Bearer tok") MockResponse().setBody("""{"link":"${server.url("/file/7.srt")}","file_name":"7.srt","remaining":19}""")
                        else MockResponse().setResponseCode(406).setBody("""{"message":"You have downloaded your allowed 5 subtitles for 24h."}""")
                    path == "/file/7.srt" -> MockResponse().setBody(okio.Buffer().write(byteArrayOf(0x31, 0x0A, 0xE9.toByte(), 0x74, 0xE9.toByte())))
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.shutdown()

    private fun client(account: OpenSubtitlesAccount) =
        OpenSubtitlesClient(account, "LumenPlay v0.1.0", baseUrl = server.url("/api/v1").toString())

    @Test fun searchFallsBackToTitleAndRanks() = runTest {
        val q = SubtitleQuery(imdbId = 133093, title = "The Matrix", year = 1999)
        val found = client(OpenSubtitlesAccount("key")).search(q, listOf("eng", "ger"))
        // id search came back empty → title search
        val paths = requests.map { it.path.orEmpty() }
        assertTrue(paths[0].contains("imdb_id=133093"))
        assertEquals("/api/v1/subtitles?languages=de%2Cen&query=the%20matrix&type=movie&year=1999", paths[1])
        assertEquals("key", requests[0].getHeader("Api-Key"))
        assertEquals("LumenPlay v0.1.0", requests[0].getHeader("User-Agent"))
        // English first: trusted, then by downloads, SDH after regular, AI last; then German
        assertEquals(listOf(4L, 1L, 3L, 5L, 2L), found.map { it.fileId })
        assertEquals("eng", found.first().language)
        assertTrue(found[3].machineTranslated)
    }

    @Test fun episodeQueryUsesSeasonAndEpisode() {
        val urls = OpenSubtitlesParser.searchUrls(
            "https://api.opensubtitles.com/api/v1",
            SubtitleQuery(imdbId = 959621, tmdbId = 62085, title = "Breaking Bad", season = 1, episode = 2, isEpisode = true),
            listOf("en"),
        )
        assertEquals(2, urls.size) // imdb, then title (no tmdb for episodes)
        assertEquals("episode_number=2&languages=en&query=breaking%20bad&season_number=1&type=episode", urls[1].encodedQuery)
    }

    @Test fun languageCodes() {
        assertEquals(listOf("en", "de", "pt-pt", "pt-br"), OpenSubtitlesParser.languageCodes(listOf("eng", "deu", "por", "xx")))
    }

    @Test fun downloadSignsInAndConvertsLegacyEncoding() = runTest {
        val d = client(OpenSubtitlesAccount("key", "me", "pw")).download(7)
        assertEquals("1\nété", d.text)
        assertEquals(19, d.remaining)
        val login = requests.first { it.path == "/api/v1/login" }
        assertEquals("""{"username":"me","password":"pw"}""", login.body.readUtf8())
        val dl = requests.first { it.path == "/api/v1/download" }
        assertEquals("""{"file_id":7,"sub_format":"srt"}""", dl.body.readUtf8())
    }

    @Test fun anonymousQuotaIsReported() = runTest {
        try {
            client(OpenSubtitlesAccount("key")).download(7)
            fail()
        } catch (e: OpenSubtitlesException) {
            assertEquals(OpenSubtitlesException.Kind.QUOTA, e.kind)
            assertTrue(e.message!!.contains("allowed 5"))
        }
    }

    @Test fun noKeyNeverCallsOut() = runTest {
        try {
            client(OpenSubtitlesAccount("")).search(SubtitleQuery(title = "x"), listOf("eng"))
            fail()
        } catch (e: OpenSubtitlesException) {
            assertEquals(OpenSubtitlesException.Kind.NO_KEY, e.kind)
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun utf8Kept() {
        assertEquals("ü", OpenSubtitlesParser.toUtf8(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 0xC3.toByte(), 0xBC.toByte())))
        assertFalse(OpenSubtitlesParser.toUtf8("abc".toByteArray()).isEmpty())
    }
}
