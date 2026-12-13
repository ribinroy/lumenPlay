package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class LibraryPagerTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    /** A server-side paged list: returns slices of [all] and records each (start, size). */
    private class FakeStream(val id: String, val all: List<MediaItem>, var failTimes: Int = 0) {
        val calls: MutableList<Pair<Int, Int>> = Collections.synchronizedList(mutableListOf())
        val stream = LibraryPager.Stream(id) { start, size ->
            calls += start to size
            if (failTimes > 0) { failTimes--; Result.failure(RuntimeException("down")) }
            else Result.success(Page(all.drop(start).take(size), start, all.size))
        }
    }

    private fun titles(vararg names: String, server: com.ribin.lumenplay.core.model.Server = plex) =
        names.map { item(server, "${server.kind}-$it", title = it) }

    @Test fun kWayMergesStreamsInSortOrderAcrossPages() = runTest {
        val a = FakeStream("a", titles("Alien", "Dune", "Heat", "Up"))
        val b = FakeStream("b", titles("Brazil", "Cars", "Jaws", server = jf))
        val pager = LibraryPager(listOf(a.stream, b.stream), BrowseSort.TITLE.comparator, fetchSize = 2)

        val first = pager.loadMore(3)
        assertEquals(listOf("Alien", "Brazil", "Cars"), first.map { it.primary.title })
        assertFalse(pager.exhausted)

        val all = pager.loadMore(100)
        assertEquals(listOf("Alien", "Brazil", "Cars", "Dune", "Heat", "Jaws", "Up"), all.map { it.primary.title })
        assertTrue(pager.exhausted)
        // pages were requested in order, never beyond the end
        assertEquals(listOf(0 to 2, 2 to 2), a.calls)
        assertEquals(listOf(0 to 2, 2 to 2), b.calls)
        assertEquals(7, pager.totalHint)
    }

    @Test fun anItemBridgingTwoLoadedTitlesFoldsTheLaterOneIntoTheEarlier() = runTest {
        fun ids(server: com.ribin.lumenplay.core.model.Server, id: String, added: Long, imdb: String?, tmdb: String?) =
            item(server, id, added = added).copy(ids = com.ribin.lumenplay.core.model.ExternalIds.of(imdb, tmdb, null))
        val plex2 = com.ribin.lumenplay.core.model.Server(com.ribin.lumenplay.core.model.ServerKind.PLEX, "machine-2", "Office")
        val p = FakeStream("p", listOf(ids(plex, "p-dune", 900, null, "438631")))
        val j = FakeStream("j", listOf(ids(jf, "j-dune", 800, "tt1160419", null), item(jf, "j-heat", added = 100)))
        val q = FakeStream("q", listOf(ids(plex2, "q-dune", 500, "tt1160419", "438631")))
        val pager = LibraryPager(listOf(p.stream, j.stream, q.stream), BrowseSort.ADDED.comparator, fetchSize = 1)

        // IMDb-only and TMDb-only copies: two cards until something links them
        assertEquals(listOf("p-dune", "j-dune"), pager.loadMore(2).map { it.primary.id })
        val all = pager.loadMore(100)
        assertEquals(listOf("p-dune", "j-heat"), all.map { it.primary.id })
        assertEquals(listOf("p-dune", "j-dune", "q-dune"), all.first().versions.map { it.id })
    }

    @Test fun advancesByTheRowsTheServerSentNotTheItemsParsed() = runTest {
        // the server's rows 1 and 3 can't be parsed: each page yields fewer items than it covered
        val rows = (0 until 5).map { "Row$it" }
        val calls = Collections.synchronizedList(mutableListOf<Int>())
        val stream = LibraryPager.Stream("p") { start, size ->
            calls += start
            val raw = rows.drop(start).take(size)
            val items = raw.filterIndexed { i, _ -> (start + i) % 2 == 0 }.map { item(plex, it) }
            Result.success(Page(items, start, rows.size, scanned = raw.size))
        }
        val pager = LibraryPager(listOf(stream), BrowseSort.TITLE.comparator, fetchSize = 2)
        assertEquals(listOf("Row0", "Row2", "Row4"), pager.loadMore(10).map { it.primary.id })
        assertEquals(listOf(0, 2, 4), calls)
        assertTrue(pager.exhausted)
    }

    @Test fun onlyFetchesAStreamWhenItsBufferRunsDry() = runTest {
        val a = FakeStream("a", titles("A1", "A2", "A3", "A4", "A5", "A6"))
        val b = FakeStream("b", titles("Z1", "Z2", "Z3", "Z4", server = jf))
        val pager = LibraryPager(listOf(a.stream, b.stream), BrowseSort.TITLE.comparator, fetchSize = 3)
        pager.loadMore(4)
        // first page of both is needed to order item 1; then only "a" runs dry
        assertEquals(listOf(0 to 3, 3 to 3), a.calls)
        assertEquals(listOf(0 to 3), b.calls)
    }

    @Test fun sameTitleOnTwoServersShowsOnceWithBothVersionsEvenPagesApart() = runTest {
        // newest-added: the Jellyfin copy of Dune was added long after the Plex one
        val p = FakeStream("p", listOf(
            item(plex, "p-new", added = 900), item(plex, "p-mid", added = 500),
            item(plex, "p-dune", imdb = "tt15239678", added = 100),
        ))
        val j = FakeStream("j", listOf(
            item(jf, "j-dune", imdb = "tt15239678", added = 950), item(jf, "j-other", added = 50),
        ))
        val pager = LibraryPager(listOf(p.stream, j.stream), BrowseSort.ADDED.comparator, fetchSize = 1)

        val firstTwo = pager.loadMore(2)
        assertEquals(listOf("JELLYFIN:server-xyz:j-dune", "PLEX:machine-abc:p-new"), firstTwo.map { it.key })

        val all = pager.loadMore(100)
        val dune = all.single { it.key == "JELLYFIN:server-xyz:j-dune" }
        assertEquals(listOf("j-dune", "p-dune"), dune.versions.map { it.id })
        assertEquals(listOf("j-dune", "p-new", "p-mid", "j-other"), all.map { it.primary.id })
        // the earlier title kept its position and key → stable UI keys
        assertEquals(0, all.indexOfFirst { it.key == dune.key })
    }

    @Test fun twoLibrariesOnOneServerMergeAsVersions() = runTest {
        val films = FakeStream("films", listOf(item(plex, "1080-matrix", title = "The Matrix", imdb = "tt0133093")))
        val uhd = FakeStream("4k", listOf(item(plex, "4k-matrix", title = "The Matrix", imdb = "tt0133093")))
        val all = LibraryPager(listOf(films.stream, uhd.stream), BrowseSort.TITLE.comparator).loadMore()
        assertEquals(1, all.size)
        assertEquals(listOf("1080-matrix", "4k-matrix"), all[0].versions.map { it.id })
    }

    @Test fun moviesAndShowsWithTheSameIdNeverMerge() = runTest {
        val a = FakeStream("a", listOf(item(plex, "m", type = MediaType.MOVIE, imdb = "tt1234567")))
        val b = FakeStream("b", listOf(item(jf, "s", type = MediaType.SERIES, imdb = "tt1234567")))
        assertEquals(2, LibraryPager(listOf(a.stream, b.stream), BrowseSort.TITLE.comparator).loadMore().size)
    }

    @Test fun exactDuplicatesAcrossPagesAreDropped() = runTest {
        // a server whose listing shifted between page requests repeats an item
        val stream = LibraryPager.Stream("x") { start, _ ->
            val page = if (start == 0) titles("A", "B") else titles("B", "C")
            Result.success(Page(page, start, 4))
        }
        val all = LibraryPager(listOf(stream), BrowseSort.TITLE.comparator, fetchSize = 2).loadMore(10)
        assertEquals(listOf("A", "B", "C"), all.map { it.primary.title })
    }

    @Test fun failingStreamPausesInsteadOfEmittingOutOfOrderThenRecovers() = runTest {
        val a = FakeStream("a", titles("A", "C", "E"))
        val b = FakeStream("b", titles("B", "D", server = jf), failTimes = 1)
        val pager = LibraryPager(listOf(a.stream, b.stream), BrowseSort.TITLE.comparator, fetchSize = 10)
        assertTrue(pager.loadMore(5).isEmpty())
        assertFalse(pager.exhausted)
        assertEquals(listOf("A", "B", "C", "D", "E"), pager.loadMore(5).map { it.primary.title })
        assertTrue(pager.exhausted)
        assertTrue(pager.failedStreams.isEmpty())
    }

    @Test fun streamThatKeepsFailingIsDroppedAndTheRestStillLoads() = runTest {
        val a = FakeStream("a", titles("A", "C"))
        val b = FakeStream("b", titles("B", server = jf), failTimes = 99)
        val pager = LibraryPager(listOf(a.stream, b.stream), BrowseSort.TITLE.comparator)
        repeat(3) { pager.loadMore() }
        assertEquals(listOf("A", "C"), pager.titles.map { it.primary.title })
        assertEquals(setOf("b"), pager.failedStreams)
        assertTrue(pager.exhausted)
    }

    @Test fun fetchReportingCancellationIsRetriedNotCountedAsAnError() = runTest {
        var cancelledTimes = 5 // more than MAX_ERRORS: counting them would drop the stream
        val all = titles("B", "D", server = jf)
        val b = LibraryPager.Stream("b") { start, size ->
            if (cancelledTimes-- > 0) Result.failure(kotlinx.coroutines.CancellationException("inner timeout"))
            else Result.success(Page(all.drop(start).take(size), start, all.size))
        }
        val a = FakeStream("a", titles("A", "C"))
        val pager = LibraryPager(listOf(a.stream, b), BrowseSort.TITLE.comparator)
        repeat(5) { assertTrue(pager.loadMore().isEmpty()) }
        assertTrue(pager.failedStreams.isEmpty())
        assertEquals(listOf("A", "B", "C", "D"), pager.loadMore().map { it.primary.title })
        assertTrue(pager.exhausted)
    }

    @Test fun cancelledLoadMoreLeavesStreamsUntouched() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val all = titles("A", "B")
        val stream = LibraryPager.Stream("x") { start, size ->
            if (calls++ == 0) gate.await() // first fetch hangs until the caller gives up
            Result.success(Page(all.drop(start).take(size), start, all.size))
        }
        val pager = LibraryPager(listOf(stream), BrowseSort.TITLE.comparator)
        val job = async { pager.loadMore() }
        testScheduler.runCurrent()
        job.cancel()
        testScheduler.runCurrent()
        assertTrue(job.isCancelled)
        assertTrue(pager.failedStreams.isEmpty())
        assertEquals(listOf("A", "B"), pager.loadMore().map { it.primary.title })
    }

    @Test fun concurrentLoadMoreCallsAreSerialised() = runTest {
        val gate = CompletableDeferred<Unit>()
        val stream = LibraryPager.Stream("x") { start, size ->
            gate.await()
            val all = titles("A", "B", "C", "D")
            Result.success(Page(all.drop(start).take(size), start, all.size))
        }
        val pager = LibraryPager(listOf(stream), BrowseSort.TITLE.comparator, fetchSize = 2)
        val one = async { pager.loadMore(2) }
        val two = async { pager.loadMore(2) }
        gate.complete(Unit)
        one.await(); val final = two.await()
        assertEquals(listOf("A", "B", "C", "D"), final.map { it.primary.title })
    }

    @Test fun emptyPagerIsExhausted() = runTest {
        val pager = LibraryPager(emptyList(), BrowseSort.ADDED.comparator)
        assertTrue(pager.exhausted)
        assertTrue(pager.loadMore().isEmpty())
        assertEquals(0, pager.totalHint)
    }

    @Test fun buildsStreamsFromSourcesAndLibraries() = runTest {
        val films = Library(plex, "1", "Films", LibraryKind.MOVIES)
        val jfMovies = Library(jf, "jm", "Movies", LibraryKind.MOVIES)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        fun src(server: com.ribin.lumenplay.core.model.Server, items: List<MediaItem>) = object : LibrarySource by NoopSource(server) {
            override suspend fun browse(library: Library, query: BrowseQuery, start: Int, size: Int): Result<Page<MediaItem>> {
                asked += "${library.id}:${query.sort}:${query.genre}:$start"
                return Result.success(Page(items.drop(start).take(size), start, items.size))
            }
        }
        val sources = listOf(src(plex, titles("Heat")), src(jf, titles("Alien", server = jf)))
        val pager = LibraryPager(sources, listOf(films, jfMovies), BrowseQuery(BrowseSort.TITLE, "Drama"))
        assertEquals(listOf("Alien", "Heat"), pager.loadMore().map { it.primary.title })
        assertEquals(setOf("1:TITLE:Drama:0", "jm:TITLE:Drama:0"), asked.toSet())
    }

    @Test fun genresMergeCaseInsensitivelyAndSort() {
        assertEquals(
            listOf("Action", "Comedy", "Science Fiction"),
            mergeGenres(listOf(listOf("Comedy", "Action"), listOf("action", " Science Fiction ", ""))),
        )
    }
}

/** A source that answers nothing (for delegation in tests). */
internal class NoopSource(override val server: com.ribin.lumenplay.core.model.Server) : LibrarySource {
    override val session: com.ribin.lumenplay.core.model.ServerSession get() = error("unused")
    override val capabilities = com.ribin.lumenplay.core.model.ServerCapabilities.READ_ONLY
    override suspend fun libraries() = Result.success(emptyList<Library>())
    override suspend fun watching() = Result.success(Watching(emptyList(), emptyList()))
    override suspend fun recentlyAdded(limit: Int) = Result.success(emptyList<MediaItem>())
    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int) = Result.success(emptyList<MediaItem>())
    override suspend fun details(id: String): Result<MediaItem> = Result.failure(UnsupportedOperationException())
    override suspend fun children(parentId: String) = Result.success(emptyList<MediaItem>())
    override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(emptyList<MediaItem>())
    override suspend fun trailer(item: MediaItem) = Result.success(null as String?)
}
