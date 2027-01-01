package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.kv.mutableKvOf
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.ExtraKind
import com.ribin.lumenplay.core.library.BrowseQuery
import com.ribin.lumenplay.core.library.HomeRepository
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.LibraryPager
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.RowSort
import com.ribin.lumenplay.core.library.SearchHits
import com.ribin.lumenplay.core.library.WatchlistEntry
import com.ribin.lumenplay.core.library.Watching
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.security.Secrets
import com.ribin.lumenplay.core.store.KidsConfig
import com.ribin.lumenplay.core.store.KidsState
import com.ribin.lumenplay.core.store.KidsStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val SERVER = Server(ServerKind.JELLYFIN, "j", "Jellyfin")
private fun item(id: String, rating: String?, type: MediaType = MediaType.MOVIE, series: String? = null) =
    MediaItem(server = SERVER, id = id, type = type, title = id, contentRating = rating, seriesId = series, remoteTrailerYoutubeIds = listOf("yt"))

/** Every listing answers with the same mix: "good" (G), "bad" (R), "none" (no rating). */
private open class Mixed(private val rows: List<MediaItem> = MIX) : LibrarySource {
    override val server = SERVER
    override val session: ServerSession get() = error("unused")
    override val capabilities = ServerCapabilities.READ_ONLY
    var played = 0
    val lib = Library(SERVER, "1", "Movies", LibraryKind.MOVIES)
    override suspend fun libraries() = Result.success(listOf(lib))
    override suspend fun watching() = Result.success(Watching(rows, rows))
    override suspend fun recentlyAdded(limit: Int) = Result.success(rows)
    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int) = Result.success(rows)
    override suspend fun genreItems(library: Library, genre: String, limit: Int) = Result.success(rows)
    override suspend fun details(id: String) = (rows + SHOWS).firstOrNull { it.id == id }?.let { Result.success(it) } ?: Result.failure(IllegalStateException(id))
    override suspend fun children(parentId: String) = Result.success(rows)
    override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(rows)
    override suspend fun trailer(item: MediaItem) = Result.success("trailer-${item.id}" as String?)
    override suspend fun extras(item: MediaItem) = Result.success(listOf(Extra(item("extra-${item.id}", null, MediaType.OTHER), ExtraKind.INTERVIEW)))
    override suspend fun similar(item: MediaItem, limit: Int) = Result.success(rows)
    override suspend fun search(query: String, limit: Int) = Result.success(SearchHits(rows))
    override suspend fun personTitles(person: PersonRef) = Result.success(rows)
    override suspend fun collections(libraries: List<Library>) = Result.success(listOf(item("fun", null, MediaType.COLLECTION), item("grim", null, MediaType.COLLECTION), item("rated", "R", MediaType.COLLECTION)))
    override suspend fun collectionItems(collection: MediaItem) = Result.success(if (collection.id == "grim") rows.filter { it.id == "bad" } else rows)
    override suspend fun watchlist() = Result.success(rows.map { WatchlistEntry(it, null) })
    override suspend fun favourites() = Result.success(rows)
    override suspend fun matchWatchlist(entries: List<WatchlistEntry>) = Result.success(rows)
    override suspend fun setPlayed(item: MediaItem, played: Boolean): Result<Unit> { this.played++; return Result.success(Unit) }

    companion object {
        val SHOWS = listOf(item("kidshow", "TV-Y", MediaType.SERIES), item("adultshow", "TV-MA", MediaType.SERIES))
        val MIX = listOf(
            item("good", "G"), item("bad", "R"), item("none", null),
            item("ep-good", null, MediaType.EPISODE, "kidshow"), item("ep-bad", "", MediaType.EPISODE, "adultshow"),
            item("ep-lost", null, MediaType.EPISODE, "gone"), item("ep-own", "TV-MA", MediaType.EPISODE, "kidshow"),
        )
    }
}

class KidsLibrarySourceTest {
    private val seen = listOf("good", "ep-good")
    private fun kids(inner: LibrarySource = Mixed(), filter: KidsFilter = KidsFilter(6), gate: KidsGate = KidsGate(filter)) = KidsLibrarySource(inner, gate)
    private fun Result<List<MediaItem>>.ids() = getOrThrow().map { it.id }

    @Test fun everyListingIsFiltered() = runTest {
        val s = kids()
        val lib = s.libraries().getOrThrow().single()
        assertEquals(seen, s.watching().map { it.continueWatching }.ids())
        assertEquals(seen, s.watching().map { it.upNext }.ids())
        assertEquals(seen, s.recentlyAdded().ids())
        assertEquals(seen, s.libraryItems(lib, RowSort.NEWEST_ADDED).ids())
        assertEquals(seen, s.genreItems(lib, "Drama").ids())
        assertEquals(seen, s.children("x").ids())
        assertEquals(seen, s.findSame(item("good", "G")).ids())
        assertEquals(seen, s.similar(item("good", "G")).ids())
        assertEquals(seen, s.search("a").map { it.items }.ids())
        assertEquals(seen, s.personTitles(PersonRef(SERVER, "p", "P")).ids())
        assertEquals(seen, s.collectionItems(item("fun", null, MediaType.COLLECTION)).ids())
        assertEquals(seen, s.favourites().ids())
        assertEquals(seen, s.matchWatchlist(emptyList()).ids())
        // a watchlist entry has no show to ask: its own rating only
        assertEquals(listOf("good"), s.watchlist().getOrThrow().map { it.item.id })
        // an inherited rating is written into the item; YouTube trailers are dropped
        val ep = s.recentlyAdded().getOrThrow().last()
        assertEquals("TV-Y", ep.contentRating)
        assertTrue(ep.remoteTrailerYoutubeIds.isEmpty())
    }

    @Test fun unratedOnlyWhenAskedFor() = runTest {
        val s = kids(filter = KidsFilter(6, showUnrated = true))
        assertEquals(listOf("good", "none", "ep-good", "ep-lost"), s.favourites().ids())
    }

    @Test fun detailsOfABlockedTitleFail() = runTest {
        val s = kids()
        assertEquals("good", s.details("good").getOrThrow().id)
        assertTrue(s.details("bad").exceptionOrNull() is KidsBlockedException)
        assertTrue(s.details("none").exceptionOrNull() is KidsBlockedException)
        assertTrue(s.details("ep-bad").exceptionOrNull() is KidsBlockedException)
    }

    @Test fun collectionsNeedAnAllowedTitle() = runTest {
        assertEquals(listOf("fun"), kids().collections(emptyList()).ids())
    }

    @Test fun extrasOfAllowedTitlesOnly() = runTest {
        val gate = KidsGate(KidsFilter(6))
        val s = kids(gate = gate)
        assertEquals(emptyList<Extra>(), s.extras(item("bad", "R")).getOrThrow())
        assertEquals(listOf("extra-good"), s.extras(item("good", "G")).getOrThrow().map { it.item.id })
        assertTrue(gate.allows(item("extra-good", null, MediaType.OTHER)))
        assertFalse(gate.allows(item("extra-bad", null, MediaType.OTHER)))
    }

    @Test fun trailersOfAllowedTitlesOnly() = runTest {
        val gate = KidsGate(KidsFilter(6))
        val s = kids(gate = gate)
        assertNull(s.trailer(item("bad", "R")).getOrThrow())
        assertFalse(gate.allows(item("trailer-good", null, MediaType.OTHER)))
        assertEquals("trailer-good", s.trailer(item("good", "G")).getOrThrow())
        // the trailer itself has no rating: vouched for by its title
        assertTrue(gate.allows(item("trailer-good", null, MediaType.OTHER)))
        assertFalse(gate.allows(item("trailer-bad", null, MediaType.OTHER)))
    }

    @Test fun writesToABlockedTitleAreRefused() = runTest {
        val inner = Mixed()
        val s = kids(inner)
        assertTrue(s.setPlayed(item("bad", "R"), true).isFailure)
        assertTrue(s.setPlayed(item("good", "G"), true).isSuccess)
        assertEquals(1, inner.played)
    }

    @Test fun aShowCardFoldedFromAnEpisodeTakesTheShowsRating() = runTest {
        val folded = object : Mixed() {
            override suspend fun recentlyAdded(limit: Int) = Result.success(listOf(item("adultshow", "TV-G", MediaType.SERIES), item("kidshow", null, MediaType.SERIES)))
        }
        assertEquals(listOf("kidshow"), kids(folded).recentlyAdded().ids())
    }

    /** [total] titles of which only every [nth] is for kids. */
    private class Big(val total: Int, val nth: Int) : Mixed() {
        var calls = 0
        override suspend fun browse(library: Library, query: BrowseQuery, start: Int, size: Int): Result<Page<MediaItem>> {
            calls++
            val rows = (start until minOf(total, start + size)).map { item("$it", if (nth > 0 && it % nth == nth - 1) "G" else "R") }
            return Result.success(Page(rows, start, total))
        }
    }

    @Test fun pagingGoesOnPastPagesThatFilterToNothing() = runTest {
        val inner = Big(total = 1000, nth = 300)
        val pager = LibraryPager(listOf(kids(inner)), listOf(inner.lib), BrowseQuery())
        // one call finds them all: 0..299 and so on filter to (almost) nothing, the pager moves on
        assertEquals(listOf("299", "599", "899"), pager.loadMore(60).map { it.primary.id }.sorted())
        assertTrue(pager.exhausted)
    }

    @Test fun pagingEndsWhenNothingIsAllowed() = runTest {
        val inner = Big(total = 1000, nth = 0)
        val pager = LibraryPager(listOf(kids(inner)), listOf(inner.lib), BrowseQuery())
        assertTrue(pager.loadMore(60).isEmpty())
        assertTrue(pager.exhausted)
        assertTrue("${inner.calls} calls", inner.calls <= 10)
    }

    @Test fun aHomeRowPagesUntilItIsFull() = runTest {
        val inner = Big(total = 2000, nth = 20)
        assertEquals(25, kids(inner).libraryItems(inner.lib, RowSort.NEWEST_ADDED, 25).getOrThrow().size)
        assertTrue("${inner.calls} calls", inner.calls <= 5)
    }

    @Test fun homeShowsOnlyAllowedTitles() = runTest {
        val home = HomeRepository(clock = { 0L }).load(listOf(kids()), HomeRowsConfig())
        val ids = home.rows.flatMap { r -> r.items.flatMap { t -> t.versions.map { it.id } } }.toSet()
        assertTrue("$ids", "good" in ids)
        assertTrue("$ids", ids.none { it in setOf("bad", "none", "ep-bad", "ep-lost", "ep-own", "grim", "rated") })
    }
}

class KidsStoreTest {
    private object Fake : Secrets {
        override fun isEncrypted(value: String) = value.startsWith("x:")
        override fun encrypt(plain: String) = "x:" + plain.reversed()
        override fun decrypt(stored: String) = if (isEncrypted(stored)) stored.drop(2).reversed() else ""
    }

    @Test fun roundTrip() = runTest {
        val kv = InMemoryKeyValueStore()
        val s = KidsStore(kv, Fake)
        assertEquals(KidsState(), s.read())
        val c = KidsConfig(KidsFilter(9, true), "rec", "p:1")
        s.save(c); s.setActive(true); s.saveTries(KidsTries(6, 1, 2))
        assertEquals(KidsState(c, true), KidsStore(kv, Fake).read())
        assertEquals(KidsTries(6, 1, 2), s.tries())
        s.clear()
        assertEquals(KidsState(), s.read())
        assertEquals(KidsTries(), s.tries())
    }

    @Test fun anUnreadableSetupStaysLocked() = runTest {
        val s = KidsStore(InMemoryKeyValueStore(mutableKvOf(stringKey("kids") to "garbage")), Fake)
        assertEquals(KidsConfig.BROKEN, s.read().config)
        assertFalse(s.read().config!!.filter.allows("PG"))
        assertFalse(KidsPin.verify("0000", s.read().config!!.pin))
    }
}

class KidsManagerTest {
    private object Plain : Secrets {
        override fun isEncrypted(value: String) = true
        override fun encrypt(plain: String) = plain
        override fun decrypt(stored: String) = stored
    }
    private var now = 1_000_000L
    private val kv = InMemoryKeyValueStore()
    private fun manager() = KidsManager(KidsStore(kv, Plain)) { now }

    @Test fun nothingShowsUntilTheSetupIsKnown() = runTest {
        val m = manager()
        assertFalse(m.gateNow()!!.allows(item("a", "PG")))
        m.load()
        assertNull(m.gateNow())
        assertNull(m.awaitGate())
    }

    @Test fun activeSurvivesARestart() = runTest {
        val m = manager().apply { load() }
        m.setUp(KidsFilter(12), "1234", "owner")
        assertNull(m.awaitGate())
        m.setActive(true)
        val again = manager().apply { load() }
        assertTrue(again.active)
        assertEquals(KidsFilter(12), again.awaitGate()!!.filter)
        again.remove()
        assertNull(manager().apply { load() }.config)
    }

    @Test fun fiveWrongTriesThenGrowingWaitsThatSurviveARestart() = runTest {
        var m = manager().apply { load() }
        m.setUp(KidsFilter(6), "1234", "owner")
        repeat(4) { assertEquals(PinResult.Wrong(0), m.check("0000")) }
        assertEquals(PinResult.Wrong(30_000), m.check("0000"))
        now += 10_000
        m = manager().apply { load() }
        // even the right one waits
        assertEquals(PinResult.Wait(20_000), m.check("1234"))
        now += 20_000
        assertEquals(PinResult.Wrong(60_000), m.check("0000"))
        now += 60_000
        assertEquals(PinResult.Ok, m.check("1234"))
        assertEquals(0L, m.waitMs())
        assertEquals(PinResult.Wrong(0), m.check("0000"))
    }

    @Test fun aNewFilterReplacesTheScreensWhenSettingsClose() = runTest {
        val m = manager().apply { load() }
        m.setUp(KidsFilter(12), "1234", "owner"); m.setActive(true)
        assertFalse(m.settingsOpen.value)
        m.openSettings(); m.setFilter(KidsFilter(6))
        assertFalse(m.gateNow()!!.allows(item("a", "PG")))
        assertEquals(0, m.epoch.value)
        m.lockSettings()
        assertEquals(1, m.epoch.value)
        assertFalse(m.settingsOpen.value)
        m.lockSettings()
        assertEquals(1, m.epoch.value)
    }

    @Test fun savedRowsAndResumeMemoryAreFiltered() {
        val gate = KidsGate(KidsFilter(6))
        fun t(vararg v: MediaItem) = com.ribin.lumenplay.core.library.MergedTitle(v.first(), v.toList())
        fun row(key: String, vararg t: com.ribin.lumenplay.core.library.MergedTitle) =
            com.ribin.lumenplay.core.library.HomeRow(key, com.ribin.lumenplay.core.library.HomeRowKind.MOVIES, key, null, com.ribin.lumenplay.core.library.CardStyle.PORTRAIT, t.toList())
        val snap = com.ribin.lumenplay.core.library.HomeSnapshot(listOf(row("a", t(item("good", "G")), t(item("bad", "R"))), row("b", t(item("none", null))), row("c")))
        val out = gate.home(snap, pending = setOf("c"))
        assertEquals(listOf("a", "c"), out.rows.map { it.key })
        assertEquals(listOf("good"), out.rows[0].items.map { it.primary.id })
        // a merged title keeps only its allowed copies
        assertEquals(listOf("good"), gate.title(t(item("bad", "R"), item("good", "G")))!!.versions.map { it.id })
    }

    /** Titles and rows of the request server: gone whatever their rating, also from a saved Home and while they load. */
    @Test fun requestsAreNotForKids() {
        val gate = KidsGate(KidsFilter(12, showUnrated = true))
        fun wanted(rating: String?) = MediaItem(com.ribin.lumenplay.core.requests.Requests.SERVER, "movie:603", MediaType.MOVIE, "Night Signal", contentRating = rating)
        assertFalse(gate.allows(wanted("G")))
        assertFalse(gate.allows(wanted(null)))
        assertNull(gate.title(com.ribin.lumenplay.core.library.MergedTitle(wanted("G"))))
        fun row(key: String, vararg i: MediaItem) = com.ribin.lumenplay.core.library.HomeRow(
            key, com.ribin.lumenplay.core.library.HomeRowKind.REQUESTS, key, null, com.ribin.lumenplay.core.library.CardStyle.PORTRAIT, i.map { com.ribin.lumenplay.core.library.MergedTitle(it) },
        )
        val trending = com.ribin.lumenplay.core.library.HomeRowKeys.REQUESTS_TRENDING
        val mine = com.ribin.lumenplay.core.library.HomeRowKeys.REQUESTS_MINE
        val snap = com.ribin.lumenplay.core.library.HomeSnapshot(listOf(row(trending, wanted("G")), row("movies", item("good", "G"), wanted("G")), row(mine)))
        val out = gate.home(snap, pending = setOf(trending, mine))
        assertEquals(listOf("movies"), out.rows.map { it.key })
        assertEquals(listOf("good"), out.rows[0].items.map { it.primary.id })
    }
}
