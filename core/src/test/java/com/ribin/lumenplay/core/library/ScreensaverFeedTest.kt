package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.kids.KidsFilter
import com.ribin.lumenplay.core.kids.KidsGate
import com.ribin.lumenplay.core.kids.KidsLibrarySource
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The screensaver's titles from the servers (web: screensaverFeed.test.ts). Fakes / MockWebServer only. */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreensaverFeedTest {
    private val plex = Server(ServerKind.PLEX, "p", "P")
    private val jelly = Server(ServerKind.JELLYFIN, "j", "J")

    private fun title(server: Server, id: String) = MediaItem(server, id, MediaType.MOVIE, id, year = 2000, backdrop = Artwork("/b/$id"))

    private inner class Fake(override val server: Server, val sizes: Map<String, Int>) : LibrarySource {
        override val session: ServerSession get() = error("unused")
        override val capabilities = ServerCapabilities.READ_ONLY
        val calls = mutableListOf<String>()
        var down = false
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun libraries(): Result<List<Library>> {
            calls += "libraries"
            if (down) return Result.failure(IllegalStateException("down"))
            return Result.success(sizes.keys.map { Library(server, it, it, LibraryKind.MOVIES) } + Library(server, "music", "Music", LibraryKind.MUSIC))
        }
        override suspend fun randomItems(library: Library, size: Int, start: Int): Result<Page<MediaItem>> {
            calls += "${library.id}:$size:$start"
            hold?.await()
            if (down) return Result.failure(IllegalStateException("down"))
            val all = (0 until sizes.getValue(library.id)).map { title(server, "${library.id}$it") }.shuffled()
            return Result.success(Page(all.take(size), 0, all.size))
        }
        override suspend fun watching() = Result.success(Watching(emptyList(), emptyList()))
        override suspend fun recentlyAdded(limit: Int) = Result.success(emptyList<MediaItem>())
        override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int) = Result.success(emptyList<MediaItem>())
        override suspend fun details(id: String) = Result.failure<MediaItem>(IllegalStateException())
        override suspend fun children(parentId: String) = Result.success(emptyList<MediaItem>())
        override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(emptyList<MediaItem>())
        override suspend fun trailer(item: MediaItem) = Result.success(null as String?)
    }

    private val home = listOf("home1", "home2").map { ScreensaverPlaylist.slideOf(MergedTitle(title(plex, it)))!! }
    private suspend fun ScreensaverSlides.ids(n: Int) = List(n) { next()?.item?.id }

    @Test fun startsWithAHomeTitleThenOnlyTheLibrary() = runTest {
        val a = Fake(plex, mapOf("m" to 300))
        val got = ScreensaverSlides(ScreensaverFeed(), this, { ScreensaverSlides.Now("x", listOf(a)) }, { home }).ids(60)
        assertTrue(got[0]!!.startsWith("home"))
        assertTrue(got.drop(1).all { it!!.startsWith("m") })
        assertEquals(60, got.toSet().size)
        assertEquals(listOf("libraries", "m:${ScreensaverDeck.BATCH}:0"), a.calls.take(2))
        assertEquals(1, a.calls.count { it == "libraries" })
        assertTrue("small batches, not the library: ${a.calls}", a.calls.size < 8 && a.calls.none { it.startsWith("music") })
    }

    @Test fun theNextRunGoesOn() = runTest {
        val a = Fake(plex, mapOf("m" to 300))
        val feed = ScreensaverFeed()
        fun run() = ScreensaverSlides(feed, this, { ScreensaverSlides.Now("x", listOf(a)) }, { home })
        val first = run().ids(30)
        assertTrue(run().ids(30).none { it in first || it!!.startsWith("home") })
    }

    @Test fun homesRowsWhileNoServerAnswersThenTheLibrary() = runTest {
        var t = 1_000_000_000L
        val a = Fake(plex, mapOf("m" to 50)).apply { down = true }
        val s = ScreensaverSlides(ScreensaverFeed(clock = { t }), this, { ScreensaverSlides.Now("x", listOf(a)) }, { home })
        assertTrue(s.ids(5).all { it!!.startsWith("home") })
        assertEquals("asked again after a minute only", listOf("libraries"), a.calls)
        a.down = false
        t += 61_000
        assertTrue(s.ids(5).drop(1).all { it!!.startsWith("m") })
    }

    @Test fun nothingAnywhereIsNoSlide() = runTest {
        assertEquals(listOf(null, null), ScreensaverSlides(ScreensaverFeed(), this, { ScreensaverSlides.Now("x", emptyList()) }, { emptyList() }).ids(2))
    }

    /** Also an answer that comes late and the slide drawn ahead. */
    @Test fun anotherProfileOrFilterDropsEverythingOfTheOldOne() = runTest {
        val old = Fake(plex, mapOf("old" to 200))
        val fresh = Fake(plex, mapOf("new" to 200))
        var now = ScreensaverSlides.Now("a", listOf(old))
        val s = ScreensaverSlides(ScreensaverFeed(), this, { now }, { emptyList() })
        assertTrue(s.ids(3).all { it!!.startsWith("old") })
        assertNotNull(s.peek())
        val held = CompletableDeferred<Unit>()
        old.hold = held
        s.ids(14)
        runCurrent()
        now = ScreensaverSlides.Now("b", listOf(fresh))
        val first = s.next()!!.item.id
        held.complete(Unit)
        runCurrent()
        assertTrue((s.ids(20) + first).all { it!!.startsWith("new") })
    }

    @Test fun aHiddenOrOfflineServersTitlesGoAtOnce() = runTest {
        val p = Fake(plex, mapOf("p" to 100))
        val j = Fake(jelly, mapOf("j" to 100))
        var sources = listOf<LibrarySource>(p, j)
        val s = ScreensaverSlides(ScreensaverFeed(), this, { ScreensaverSlides.Now("x", sources) }, { emptyList() })
        assertEquals(setOf('p', 'j'), s.ids(30).map { it!![0] }.toSet())
        s.peek()
        sources = listOf(j)
        assertTrue(s.ids(30).all { it!!.startsWith("j") })
    }

    // ---- what the servers are asked ----

    private val identity = ClientIdentity(deviceId = "d", version = "1")
    private fun item(id: String, rating: String?) =
        """{"Id":"$id","Name":"$id","Type":"Movie","ProductionYear":2000,${rating?.let { "\"OfficialRating\":\"$it\"," }.orEmpty()}"BackdropImageTags":["x"],"ImageTags":{"Logo":"l"},"ProviderIds":{"Imdb":"tt1234567"}}"""

    @Test fun jellyfinShufflesBackdropsOnlyFewFields() = runTest {
        MockWebServer().use { web ->
            web.enqueue(MockResponse().setBody("""{"Items":[${item("good", "G")},${item("bad", "R")}],"TotalRecordCount":812}"""))
            web.enqueue(MockResponse().setBody("""{"Items":[${item("good", "G")},${item("bad", "R")},${item("none", null)}],"TotalRecordCount":900}"""))
            val source = JellyfinLibrarySource(JellyfinSession(jelly, web.url("/").toString(), "t", "u"), ServerCapabilities.READ_ONLY, JellyfinClient(identity))
            val lib = Library(jelly, "L", "Movies", LibraryKind.MOVIES)
            val page = source.randomItems(lib, 24, 100).getOrThrow()
            assertEquals(listOf(812, 2), listOf(page.total, page.scanned))
            assertNotNull(page.items[0].logo)
            assertEquals("tt1234567", page.items[0].ids.imdb)
            val q = web.takeRequest().requestUrl!!
            assertEquals(listOf("Random", "24", "L", "Movie", "Backdrop", null), listOf("SortBy", "Limit", "ParentId", "IncludeItemTypes", "ImageTypes", "StartIndex").map(q::queryParameter))
            assertFalse("Overview" in q.queryParameter("Fields")!!)

            val kids = KidsLibrarySource(source, KidsGate(KidsFilter(6))).randomItems(lib, 24, 0).getOrThrow()
            assertEquals(listOf("good"), kids.items.map { it.id })
            assertEquals(listOf(900, 3), listOf(kids.total, kids.scanned))
            assertEquals("200", web.takeRequest().requestUrl!!.queryParameter("Limit"))
        }
    }

    @Test fun plexSortsAtRandomFromARandomStart() = runTest {
        MockWebServer().use { web ->
            web.enqueue(MockResponse().setBody("""{"MediaContainer":{"totalSize":500,"size":1,"Metadata":[{"ratingKey":"7","type":"show","title":"T","art":"/a","year":2001}]}}"""))
            val source = PlexLibrarySource(PlexSession(plex, web.url("/").toString(), "t"), ServerCapabilities.READ_ONLY, PlexClient(identity))
            val page = source.randomItems(Library(plex, "2", "Shows", LibraryKind.SHOWS), 24, 317).getOrThrow()
            assertEquals(listOf(500, 1), listOf(page.total, page.scanned))
            assertNull(page.items[0].logo)
            val r = web.takeRequest()
            assertEquals(listOf("/library/sections/2/all", "random", "2"), listOf(r.requestUrl!!.encodedPath, r.requestUrl!!.queryParameter("sort"), r.requestUrl!!.queryParameter("type")))
            assertEquals(listOf("317", "24"), listOf(r.getHeader("X-Plex-Container-Start"), r.getHeader("X-Plex-Container-Size")))
        }
    }
}
