package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "The Office" (2001, UK) and "The Office" (2005, US): one name, two shows. */
class SameNamedShowsTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    private fun show(server: com.ribin.lumenplay.core.model.Server, id: String, year: Int?, tvdb: String?) =
        MediaItem(server, id, MediaType.SERIES, "The Office", year = year, ids = ExternalIds.of(null, null, tvdb))

    private val uk = show(plex, "uk", 2001, "78107")
    private val us = show(plex, "us", 2005, "73244")

    @Test fun sameShowsPicksByIdThenYearAndRefusesToGuess() {
        val usJf = show(jf, "jus", 2005, "73244")
        assertEquals(listOf("us"), TitleIdentity.sameShows(listOf(uk, us), usJf).map { it.id })
        // no ids on the other side: the year decides
        assertEquals(listOf("uk"), TitleIdentity.sameShows(listOf(uk, us), show(jf, "x", 2001, null)).map { it.id })
        // nothing to tell them apart: nothing (not the wrong show)
        assertEquals(emptyList<String>(), TitleIdentity.sameShows(listOf(uk, us), show(jf, "x", null, null)).map { it.id })
        assertEquals(emptyList<String>(), TitleIdentity.sameShows(listOf(uk, us), null).map { it.id })
        // one candidate whose ids contradict the show's: not it
        assertEquals(emptyList<String>(), TitleIdentity.sameShows(listOf(uk), usJf).map { it.id })
        // a single candidate without a show to compare with is still taken
        assertEquals(listOf("uk"), TitleIdentity.sameShows(listOf(uk), null).map { it.id })
    }

    @Test fun sameEpisodesDropsConflictsAndPrefersAnIdMatch() {
        val mine = MediaItem(jf, "e", MediaType.EPISODE, "Pilot", ids = ExternalIds.of(null, null, "111"))
        val right = MediaItem(plex, "r", MediaType.EPISODE, "Pilot", ids = ExternalIds.of(null, null, "111"))
        val wrong = MediaItem(plex, "w", MediaType.EPISODE, "Pilot", ids = ExternalIds.of(null, null, "999"))
        val bare = MediaItem(plex, "b", MediaType.EPISODE, "Pilot")
        assertEquals(listOf("r"), TitleIdentity.sameEpisodes(listOf(wrong, bare, right), mine).map { it.id })
        assertEquals(listOf("b"), TitleIdentity.sameEpisodes(listOf(wrong, bare), mine).map { it.id })
    }

    private fun plexServer(): MockWebServer = MockWebServer().apply {
        fun meta(vararg items: String) = """{"MediaContainer":{"size":${items.size},"Metadata":[${items.joinToString(",")}]}}"""
        val routes = mapOf(
            "/library/sections" to """{"MediaContainer":{"size":1,"Directory":[{"key":"2","title":"TV Shows","type":"show"}]}}""",
            "/library/sections/2/all" to meta(
                """{"ratingKey":"10","type":"show","title":"The Office","year":2001,"Guid":[{"id":"tvdb://78107"}]}""",
                """{"ratingKey":"20","type":"show","title":"The Office","year":2005,"Guid":[{"id":"tvdb://73244"}]}""",
            ),
            "/library/metadata/10/children" to meta("""{"ratingKey":"11","type":"season","title":"Season 1","index":1,"parentRatingKey":"10"}"""),
            "/library/metadata/20/children" to meta("""{"ratingKey":"21","type":"season","title":"Season 1","index":1,"parentRatingKey":"20"}"""),
            "/library/metadata/11/children" to meta(
                """{"ratingKey":"12","type":"episode","title":"Downsizing","grandparentTitle":"The Office","grandparentRatingKey":"10","parentRatingKey":"11","parentIndex":1,"index":1}""",
            ),
            "/library/metadata/21/children" to meta(
                """{"ratingKey":"22","type":"episode","title":"Pilot","grandparentTitle":"The Office","grandparentRatingKey":"20","parentRatingKey":"21","parentIndex":1,"index":1}""",
            ),
        )
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                routes[request.requestUrl!!.encodedPath]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
        }
        start()
    }

    @Test fun plexFindSameTakesTheRightShowsEpisode() = runTest {
        val srv = plexServer()
        try {
            val src = PlexLibrarySource(Fixtures.plexSession(srv.url("/").toString()), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
            // the US pilot on Jellyfin
            val ep = MediaItem(jf, "je", MediaType.EPISODE, "Pilot", seriesTitle = "The Office", seriesId = "jus", seasonNumber = 1, episodeNumber = 1)
            val usJf = show(jf, "jus", 2005, "73244")
            assertEquals(listOf("22"), src.findSame(ep, usJf).getOrThrow().map { it.id })
            val ukJf = show(jf, "juk", 2001, "78107")
            assertEquals(listOf("12"), src.findSame(ep, ukJf).getOrThrow().map { it.id })
            // the show unknown: two "The Office" here → nothing rather than the wrong one
            assertTrue(src.findSame(ep).getOrThrow().isEmpty())
            repeat(srv.requestCount) { assertEquals("GET", srv.takeRequest().method) }
        } finally { srv.shutdown() }
    }

    @Test fun versionsOfAnEpisodeReadsItsShowAndPassesIt() = runTest {
        val usJf = show(jf, "jus", 2005, "73244")
        val ep = MediaItem(jf, "je", MediaType.EPISODE, "Pilot", ids = ExternalIds.of(null, null, "111"),
            seriesTitle = "The Office", seriesId = "jus", seasonNumber = 1, episodeNumber = 1)
        var asked: MediaItem? = null
        val j = object : LibrarySource by NoSource(jf) {
            override suspend fun details(id: String) = if (id == "jus") Result.success(usJf) else Result.failure(NoSuchElementException(id))
        }
        val p = object : LibrarySource by NoSource(plex) {
            override suspend fun findSame(item: MediaItem, series: MediaItem?): Result<List<MediaItem>> {
                asked = series
                return Result.success(listOf(item.copy(server = plex, id = "p22")))
            }
        }
        val versions = HomeRepository().versionsOf(ep, null, listOf(j, p))
        assertEquals(listOf("je", "p22"), versions.map { it.id })
        assertEquals("jus", asked?.id)
    }
}

/** A source that has nothing (every call fails); override what a test needs. */
private class NoSource(override val server: com.ribin.lumenplay.core.model.Server) : LibrarySource {
    override val session: com.ribin.lumenplay.core.model.ServerSession get() = error("unused")
    override val capabilities = ServerCapabilities.READ_ONLY
    private fun <T> none(): Result<T> = Result.failure(UnsupportedOperationException())
    override suspend fun libraries() = none<List<com.ribin.lumenplay.core.model.Library>>()
    override suspend fun watching() = none<Watching>()
    override suspend fun recentlyAdded(limit: Int) = none<List<MediaItem>>()
    override suspend fun libraryItems(library: com.ribin.lumenplay.core.model.Library, sort: RowSort, limit: Int) = none<List<MediaItem>>()
    override suspend fun details(id: String) = none<MediaItem>()
    override suspend fun children(parentId: String) = none<List<MediaItem>>()
    override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(emptyList<MediaItem>())
    override suspend fun trailer(item: MediaItem) = Result.success(null as String?)
}
