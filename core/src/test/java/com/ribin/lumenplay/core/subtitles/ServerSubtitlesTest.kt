package com.ribin.lumenplay.core.subtitles

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.SubtitleTrack
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Server subtitle search (Jellyfin / Emby RemoteSearch, Plex on-demand subtitles) against a MockWebServer. */
class ServerSubtitlesTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()
    private val api get() = ServerSubtitles(Fixtures.IDENTITY)

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private val results = """[
      {"ThreeLetterISOLanguageName":"eng","Id":"open-subtitles-111","ProviderName":"Open Subtitles","Name":"Movie.2019.1080p.WEB","Format":"srt","DownloadCount":120,"IsHashMatch":false},
      {"ThreeLetterISOLanguageName":"eng","Id":"open-subtitles-222","ProviderName":"Open Subtitles","Name":"Movie.2019.1080p.BluRay","Format":"srt","DownloadCount":40,"IsHashMatch":true,"HearingImpaired":true},
      {"ThreeLetterISOLanguageName":"eng","Id":"open-subtitles-333","ProviderName":"Open Subtitles","Name":"Movie AI","Format":"srt","DownloadCount":900,"MachineTranslated":true}
    ]"""

    @Test fun searchListsTheServersResultsBestFirst() = runTest {
        server.enqueue(MockResponse().setBody(results))
        val found = api.search(Fixtures.jellyfinSession(base), "item-9", "src-1", listOf("eng"))
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/Items/item-9/RemoteSearch/Subtitles/eng", req.requestUrl!!.encodedPath)
        assertEquals("src-1", req.requestUrl!!.queryParameter("MediaSourceId"))
        assertTrue(req.getHeader("X-Emby-Authorization")!!.contains("Token=\"$TOKEN\""))
        assertFalse(req.path!!.contains(TOKEN))
        // hash match first, machine translation last
        assertEquals(listOf("open-subtitles-222", "open-subtitles-111", "open-subtitles-333"), found.map { it.id })
        val first = found.first()
        assertEquals("eng", first.language)
        assertEquals("Open Subtitles", first.provider)
        assertEquals("Movie.2019.1080p.BluRay", first.release)
        assertTrue(first.hearingImpaired)
        assertTrue(first.hashMatch)
        assertEquals("srv:open-subtitles-222", first.key)
    }

    @Test fun searchesEveryPreferredLanguageInOrder() = runTest {
        server.enqueue(MockResponse().setBody("""[{"ThreeLetterISOLanguageName":"ger","Id":"g1","ProviderName":"P","Name":"G"}]"""))
        server.enqueue(MockResponse().setBody("""[{"ThreeLetterISOLanguageName":"eng","Id":"e1","ProviderName":"P","Name":"E","DownloadCount":999}]"""))
        val found = api.search(Fixtures.jellyfinSession(base), "item-9", null, listOf("ger", "en"))
        assertEquals("/Items/item-9/RemoteSearch/Subtitles/ger", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals("/Items/item-9/RemoteSearch/Subtitles/eng", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals(listOf("g1", "e1"), found.map { it.id })
    }

    @Test fun emptyAnswerMeansNoProvider() = runTest {
        server.enqueue(MockResponse().setBody("[]"))
        val e = runCatching { api.search(Fixtures.jellyfinSession(base), "item-9", null, listOf("eng")) }.exceptionOrNull()
        assertEquals(ServerSubtitlesUnavailable.Reason.NO_PROVIDER, (e as ServerSubtitlesUnavailable).reason)
    }

    @Test fun forbiddenMeansNoPermission() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        val e = runCatching { api.search(Fixtures.jellyfinSession(base), "item-9", null, listOf("eng", "ger")) }.exceptionOrNull()
        assertEquals(ServerSubtitlesUnavailable.Reason.NO_PERMISSION, (e as ServerSubtitlesUnavailable).reason)
        assertEquals(1, server.requestCount) // no point asking for the next language
    }

    @Test fun unauthorizedMeansNoPermission() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val e = runCatching { api.search(Fixtures.jellyfinSession(base), "item-9", null, listOf("eng")) }.exceptionOrNull()
        assertEquals(ServerSubtitlesUnavailable.Reason.NO_PERMISSION, (e as ServerSubtitlesUnavailable).reason)
    }

    @Test fun serverErrorIsAFailure() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        val e = runCatching { api.search(Fixtures.jellyfinSession(base), "item-9", null, listOf("eng")) }.exceptionOrNull()
        assertEquals(ServerSubtitlesUnavailable.Reason.FAILED, (e as ServerSubtitlesUnavailable).reason)
    }

    @Test fun downloadPostsTheSubtitleId() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        api.download(Fixtures.jellyfinSession(base), "item-9", "src-1", "open-subtitles/111 x")
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/Items/item-9/RemoteSearch/Subtitles/open-subtitles%2F111%20x", req.requestUrl!!.encodedPath)
        assertEquals("src-1", req.requestUrl!!.queryParameter("MediaSourceId"))
    }

    @Test fun downloadRefusedIsNoPermission() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        val e = runCatching { api.download(Fixtures.jellyfinSession(base), "item-9", null, "x") }.exceptionOrNull()
        assertEquals(ServerSubtitlesUnavailable.Reason.NO_PERMISSION, (e as ServerSubtitlesUnavailable).reason)
    }

    // ── the new stream after a download ────────────────────────────────────────────────────

    private fun sub(index: Int, lang: String?, codec: String = "srt", external: Boolean = true, title: String? = null) =
        SubtitleTrack(id = "$index", ordinal = -1, codec = codec, language = lang, title = title, external = external, serverIndex = index)

    @Test fun newTrackSurvivesShiftedIndexes() {
        val before = listOf(sub(2, "eng", external = false), sub(3, "ger"))
        // the new English sidecar sorts before the German one: German moves from 3 to 4
        val after = listOf(sub(2, "eng", external = false), sub(3, "eng"), sub(4, "ger"))
        assertEquals(3, ServerSubtitlesParser.newTrack(before, after, "eng")?.serverIndex)
    }

    @Test fun newTrackPrefersTheDownloadedLanguage() {
        val after = listOf(sub(3, "fre"), sub(4, "eng"))
        assertEquals(4, ServerSubtitlesParser.newTrack(emptyList(), after, "en")?.serverIndex)
        assertNull(ServerSubtitlesParser.newTrack(after, after, "en"))
    }

    @Test fun awaitPollsUntilTheServerListsIt() = runTest {
        var calls = 0
        val t = ServerSubtitles.awaitNewTrack(listOf(sub(3, "ger")), "eng", delaysMs = listOf(1, 1, 1)) {
            calls++
            if (calls < 3) listOf(sub(3, "ger")) else listOf(sub(3, "eng"), sub(4, "ger"))
        }
        assertEquals(3, calls)
        assertEquals("eng", t?.language)
    }

    @Test fun awaitGivesUp() = runTest {
        val t = ServerSubtitles.awaitNewTrack(emptyList(), "eng", delaysMs = listOf(1, 1)) { emptyList() }
        assertNull(t)
    }

    @Test fun emptyAnswerSaysToInstallThePlugin() = runTest {
        server.enqueue(MockResponse().setBody("[]"))
        val e = runCatching { api.search(Fixtures.jellyfinSession(base), "item-9", null, listOf("eng")) }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("in English"))
        assertTrue(e.message!!.contains("OpenSubtitles plugin"))
    }

    // ── Plex: /library/metadata/{id}/subtitles ─────────────────────────────────────────────

    private val plexResults = """{"MediaContainer":{"size":3,"Stream":[
      {"id":901,"key":"/library/streams/901?provider=os","streamType":3,"codec":"srt","languageCode":"eng","language":"English","title":"Movie.2019.WEB","providerTitle":"OpenSubtitles","score":80},
      {"id":902,"key":"/library/streams/902?provider=os","streamType":3,"codec":"srt","languageCode":"eng","language":"English","title":"Movie.2019.BluRay","providerTitle":"OpenSubtitles","score":40,"perfectMatch":true,"hearingImpaired":true},
      {"id":903,"streamType":3,"codec":"srt","languageCode":"eng","title":"no key: skipped"}
    ]}}"""

    @Test fun plexSearchAsksTheTitleInIso639_1AndRanksPerfectMatchFirst() = runTest {
        server.enqueue(MockResponse().setBody(plexResults))
        val found = api.search(Fixtures.plexSession(base), "123", "456", listOf("eng"))
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/library/metadata/123/subtitles", req.requestUrl!!.encodedPath)
        assertEquals("en", req.requestUrl!!.queryParameter("language"))
        assertEquals("0", req.requestUrl!!.queryParameter("hearingImpaired"))
        assertEquals("0", req.requestUrl!!.queryParameter("forced"))
        assertEquals(TOKEN, req.getHeader("X-Plex-Token"))
        assertEquals("application/json", req.getHeader("Accept"))
        assertFalse(req.path!!.contains(TOKEN))
        assertEquals(listOf("/library/streams/902?provider=os", "/library/streams/901?provider=os"), found.map { it.id })
        val first = found.first()
        assertEquals("eng", first.language)
        assertEquals("OpenSubtitles", first.provider)
        assertEquals("Movie.2019.BluRay", first.release)
        assertTrue(first.hashMatch)
        assertTrue(first.hearingImpaired)
        assertEquals(0, first.downloads)
    }

    @Test fun plexDownloadPutsTheResultKey() = runTest {
        server.enqueue(MockResponse().setResponseCode(200))
        api.download(Fixtures.plexSession(base), "123", "456", "/library/streams/902?provider=os")
        val req = server.takeRequest()
        assertEquals("PUT", req.method)
        assertEquals("/library/metadata/123/subtitles", req.requestUrl!!.encodedPath)
        assertEquals("/library/streams/902?provider=os", req.requestUrl!!.queryParameter("key"))
        assertEquals(TOKEN, req.getHeader("X-Plex-Token"))
    }

    @Test fun plexNothingFoundHasNoPluginHint() = runTest {
        server.enqueue(MockResponse().setBody("""{"MediaContainer":{"size":0}}"""))
        val e = runCatching { api.search(Fixtures.plexSession(base), "123", null, listOf("ger")) }.exceptionOrNull() as ServerSubtitlesUnavailable
        assertEquals(ServerSubtitlesUnavailable.Reason.NO_PROVIDER, e.reason)
        assertEquals("de", server.takeRequest().requestUrl!!.queryParameter("language"))
        assertFalse(e.message!!.contains("plugin"))
    }

    @Test fun plexRefusedIsNoPermission() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val e = runCatching { api.download(Fixtures.plexSession(base), "123", null, "k") }.exceptionOrNull() as ServerSubtitlesUnavailable
        assertEquals(ServerSubtitlesUnavailable.Reason.NO_PERMISSION, e.reason)
    }

    @Test fun plexLanguagesAreIso639_1WhereKnown() {
        assertEquals(listOf("en", "de", "pt", "xx"), ServerSubtitlesParser.plexLanguages(listOf("eng", "ger", "en", "por", "xx")))
        assertEquals(listOf("eng", "ger"), ServerSubtitlesParser.jellyfinLanguages(listOf("en", "deu", "eng")))
    }

    // ── always the playing version's own server ────────────────────────────────────────────

    @Test fun searchIsLabelledWithTheServer() = runTest {
        val r = SubtitleSearch(ServerKind.PLEX) { _ -> listOf(OnlineSubtitle("k", "eng", "eng", "R")) }.search(listOf("eng"))
        assertEquals("Plex", r.label)
        assertEquals("k", r.results.single().id)
        assertEquals("Emby", SubtitleSearch.via(ServerKind.EMBY))
    }

    @Test fun searchErrorsReachTheCaller() = runTest {
        val e = runCatching {
            SubtitleSearch(ServerKind.JELLYFIN) { _ -> throw ServerSubtitlesUnavailable("no", ServerSubtitlesUnavailable.Reason.NO_PERMISSION) }.search(listOf("eng"))
        }.exceptionOrNull()
        assertEquals(ServerSubtitlesUnavailable.Reason.NO_PERMISSION, (e as ServerSubtitlesUnavailable).reason)
    }
}
