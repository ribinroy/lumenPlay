package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexDiscover
import com.ribin.lumenplay.core.plex.PlexParser
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionsParsingTest {
    @Test fun plexCollectionsParseAsCollections() {
        val list = PlexParser.items(Fixtures.read("plex_collections.json"), Fixtures.PLEX).items
        assertEquals(listOf("9001", "9002"), list.map { it.id })
        assertTrue(list.all { it.type == MediaType.COLLECTION })
        assertEquals(2, list[0].childCount)
        assertEquals(4, list[1].childCount)
        assertEquals("/library/collections/9001/composite/1700000000", list[0].poster?.path)
    }

    @Test fun jellyfinBoxSetsParseAsCollections() {
        val list = JellyfinParser.items(Fixtures.read("jf_boxsets.json"), Fixtures.JELLYFIN).items
        assertEquals(listOf(MediaType.COLLECTION, MediaType.COLLECTION), list.map { it.type })
        assertEquals(2, list[0].childCount)
        assertEquals("/Items/bs1/Images/Primary", list[0].poster?.path)
    }

    @Test fun watchlistKeepsMoviesAndShowsWithGuidsAndPublicArtOnly() {
        val entries = PlexDiscover.parse(Fixtures.read("plex_watchlist.json"))
        assertEquals(listOf("Dune: Part Two", "I.S.S.", "Severance"), entries.map { it.item.title })
        assertTrue(entries.all { it.item.server == Watchlist.SERVER && !it.item.inLibrary })
        assertEquals("plex://movie/5d776a8b9ab544002150aa01", entries[0].plexGuid)
        assertEquals("tt15239678", entries[0].item.ids.imdb)
        assertEquals(MediaType.SERIES, entries[2].item.type)
        assertEquals("https://metadata-static.plex.tv/a/iss.jpg", entries[1].item.poster?.path)
        assertNull(entries[1].item.backdrop) // a relative path would need a server: dropped
    }
}

class CollectionRowsTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    private fun coll(server: Server, id: String, title: String) =
        MediaItem(server = server, id = id, type = MediaType.COLLECTION, title = title)

    private fun entry(title: String, imdb: String?, guid: String? = "plex://movie/$title", type: MediaType = MediaType.MOVIE) =
        WatchlistEntry(MediaItem(server = Watchlist.SERVER, id = "wl-$title", type = type, title = title, year = 2024, ids = ExternalIds.of(imdb, null, null)), guid)

    @Test fun sameNamedCollectionsOnBothServersMergeIntoOneCard() {
        val rows = CollectionRows.collections(listOf(
            listOf(coll(plex, "p1", "Dune Collection"), coll(plex, "p2", "Alien"), coll(plex, "p3", "alien")),
            listOf(coll(jf, "j1", "Dune"), coll(jf, "j2", "Mad Max")),
        ))
        // A–Z; Plex "Dune Collection" + Jellyfin "Dune" are one card; the two Plex "Alien"s stay apart
        assertEquals(listOf("Alien", "alien", "Dune", "Mad Max"), rows.map { it.primary.title })
        val dune = rows.first { it.primary.title == "Dune" }
        assertEquals(listOf("j1", "p1"), dune.versions.map { it.id })
        assertEquals(1, rows.first { it.primary.id == "p2" }.versions.size)
    }

    @Test fun watchlistMapsToEveryServerAndFlagsMissingTitles() {
        val entries = listOf(entry("Dune Part Two", "tt15239678"), entry("ISS", "tt13655120"), entry("Severance", null, type = MediaType.SERIES))
        val plexHits = listOf(item(plex, "p-dune", imdb = "tt15239678"))
        val jfHits = listOf(
            item(jf, "j-sev", MediaType.SERIES, title = "Severance").copy(year = 2024),
            item(jf, "j-dune", imdb = "tt15239678"),
        )
        val row = CollectionRows.watchlist(entries, listOf(plexHits, jfHits))
        assertEquals(3, row.size)
        // on both servers: one card, both versions, Plex (first source) primary
        assertEquals(listOf("p-dune", "j-dune"), row[0].versions.map { it.id })
        // on no server: the bare Watchlist entry (not playable)
        assertFalse(row[1].primary.inLibrary)
        assertEquals("ISS", row[1].primary.title)
        // no ids: matched by title + year on the one server that has it
        assertEquals("j-sev", row[2].primary.id)
        assertTrue(row[2].primary.inLibrary)
    }

    @Test fun collectionTitlesMergeAcrossServersInReleaseOrder() {
        val titles = CollectionRows.collectionTitles(listOf(
            listOf(item(plex, "p2", imdb = "tt0000002", release = "2024-03-01"), item(plex, "p1", imdb = "tt0000001", release = "2021-10-22")),
            listOf(item(jf, "j1", imdb = "tt0000001", release = "2021-10-22"), item(jf, "jx", title = "Undated")),
        ))
        assertEquals(listOf("p1", "p2", "jx"), titles.map { it.primary.id })
        assertEquals(listOf("p1", "j1"), titles[0].versions.map { it.id })
    }

    @Test fun optionalRowsAreOffByDefaultAndFollowTheServers() {
        val plexOnly = listOf(Library(plex, "1", "Films", LibraryKind.MOVIES))
        val resolved = HomeRowsConfig().resolve(plexOnly)
        val byKey = resolved.associateBy { it.key }
        assertEquals(false, byKey[HomeRowKeys.COLLECTIONS]?.enabled)
        assertEquals(false, byKey[HomeRowKeys.WATCHLIST]?.enabled)
        // favorites come from every server (Plex: its Watchlist titles), off until added
        assertEquals(false, byKey[HomeRowKeys.FAVOURITES]?.enabled)
        assertNull(HomeRowsConfig().resolve(emptyList()).firstOrNull { it.key == HomeRowKeys.FAVOURITES })
        assertFalse(HomeRowKeys.COLLECTIONS in HomeRowsConfig().enabledKeys(plexOnly))
        // once enabled + stored, a row survives a load that hasn't seen libraries yet
        val stored = HomeRowsConfig(listOf(RowSetting(HomeRowKeys.WATCHLIST, true)))
        assertEquals(true, stored.resolve(emptyList()).first { it.key == HomeRowKeys.WATCHLIST }.enabled)
        assertEquals(HomeRowKind.FAVOURITES, HomeRowKeys.kindOf(HomeRowKeys.FAVOURITES))
    }
}

/** Fake source with the three optional rows' data. */
private class ExtrasSource(
    override val server: Server,
    val libs: List<Library>,
    val colls: List<MediaItem> = emptyList(),
    val wl: Result<List<WatchlistEntry>> = Result.success(emptyList()),
    val match: List<MediaItem> = emptyList(),
    val favs: List<MediaItem> = emptyList(),
) : LibrarySource {
    val calls = java.util.Collections.synchronizedList(mutableListOf<String>())
    override val session: ServerSession get() = error("unused")
    override val capabilities = ServerCapabilities.READ_ONLY
    override suspend fun libraries() = Result.success(libs)
    override suspend fun watching() = Result.success(Watching(emptyList(), emptyList()))
    override suspend fun recentlyAdded(limit: Int) = Result.success(emptyList<MediaItem>())
    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int) = Result.success(emptyList<MediaItem>())
    override suspend fun details(id: String): Result<MediaItem> = Result.failure(UnsupportedOperationException())
    override suspend fun children(parentId: String) = Result.success(emptyList<MediaItem>())
    override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(emptyList<MediaItem>())
    override suspend fun trailer(item: MediaItem) = Result.success(null as String?)
    override suspend fun collections(libraries: List<Library>) = Result.success(colls).also { calls += "collections" }
    override suspend fun watchlist() = wl.also { calls += "watchlist" }
    override suspend fun matchWatchlist(entries: List<WatchlistEntry>) = Result.success(match).also { calls += "match:${entries.size}" }
    override suspend fun favourites() = Result.success(favs).also { calls += "favourites" }
    override suspend fun collectionItems(collection: MediaItem) = Result.success(
        if (collection.server == server) listOf(item(server, "${collection.id}-child", imdb = "tt0000007")) else emptyList(),
    )
}

class CollectionRowsRepositoryTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN
    private val films = Library(plex, "1", "Films", LibraryKind.MOVIES)
    private val jfMovies = Library(jf, "jm", "Movies", LibraryKind.MOVIES)
    private val all = HomeRowKeys.OPTIONAL.map { RowSetting(it, true) } + HomeRowKeys.BUILT_IN.map { RowSetting(it, false) }

    @Test fun optionalRowsAreNotFetchedUnlessEnabled() = runTest {
        val p = ExtrasSource(plex, listOf(films))
        HomeRepository().load(listOf(p), HomeRowsConfig())
        assertTrue(p.calls.isEmpty())
    }

    @Test fun buildsCollectionsWatchlistAndFavouritesInConfiguredOrder() = runTest {
        val wl = Result.success(listOf(WatchlistEntry(item(Watchlist.SERVER, "w1", imdb = "tt0000042"), "plex://movie/w1")))
        val p = ExtrasSource(plex, listOf(films),
            colls = listOf(MediaItem(server = plex, id = "c1", type = MediaType.COLLECTION, title = "Dune")),
            wl = wl, match = listOf(item(plex, "p42", imdb = "tt0000042")))
        val j = ExtrasSource(jf, listOf(jfMovies),
            colls = listOf(MediaItem(server = jf, id = "b1", type = MediaType.COLLECTION, title = "Dune Collection")),
            match = listOf(item(jf, "j42", imdb = "tt0000042")),
            favs = listOf(item(jf, "fav", imdb = "tt0000099")))
        val snap = HomeRepository().load(listOf(p, j), HomeRowsConfig(all))
        assertEquals(listOf(HomeRowKeys.COLLECTIONS, HomeRowKeys.WATCHLIST, HomeRowKeys.FAVOURITES), snap.rows.map { it.key })
        assertEquals(listOf("c1", "b1"), snap.rows[0].items.single().versions.map { it.id })
        assertEquals("Watchlist", snap.rows[1].title)
        assertEquals(listOf("p42", "j42"), snap.rows[1].items.single().versions.map { it.id })
        assertEquals("Favorites", snap.rows[2].title)
        assertEquals("Jellyfin", snap.rows[2].subtitle)
        assertEquals("match:1", p.calls.first { it.startsWith("match") })
    }

    @Test fun anUnreachablePlexTvDoesNotMarkTheServerFailed() = runTest {
        val p = ExtrasSource(plex, listOf(films), wl = Result.failure(java.io.IOException("plex.tv down")))
        val snap = HomeRepository().load(listOf(p), HomeRowsConfig(all))
        assertTrue(snap.failedServers.isEmpty())
        assertTrue(snap.rows.none { it.key == HomeRowKeys.WATCHLIST })
    }

    @Test fun collectionTitlesComeFromEveryVersion() = runTest {
        val p = ExtrasSource(plex, listOf(films))
        val j = ExtrasSource(jf, listOf(jfMovies))
        val c = MergedTitle(
            MediaItem(server = plex, id = "c1", type = MediaType.COLLECTION, title = "Dune"),
            listOf(MediaItem(server = plex, id = "c1", type = MediaType.COLLECTION, title = "Dune"),
                MediaItem(server = jf, id = "b1", type = MediaType.COLLECTION, title = "Dune")),
        )
        val titles = HomeRepository().collectionTitles(c, listOf(p, j))!!
        // both servers' children share the imdb id → one title with both versions
        assertEquals(listOf("c1-child", "b1-child"), titles.single().versions.map { it.id })
    }
}

/** Real clients against MockWebServer: paths, query, token only in headers, GET only. */
class CollectionsHttpTest {
    private fun server(routes: Map<String, String>, seen: MutableList<RecordedRequest>): MockWebServer = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                return routes[request.requestUrl!!.encodedPath]?.let { MockResponse().setBody(Fixtures.read(it)) }
                    ?: MockResponse().setResponseCode(404)
            }
        }
        start()
    }

    @Test fun plexCollectionsChildrenAndGuidLookupAreHeaderAuthedGets() = runTest {
        val seen = mutableListOf<RecordedRequest>()
        val srv = server(mapOf(
            "/library/sections/1/collections" to "plex_collections.json",
            "/library/collections/9001/children" to "plex_collection_children.json",
            "/library/all" to "plex_section_all.json",
        ), seen)
        try {
            val src = PlexLibrarySource(Fixtures.plexSession(srv.url("/").toString()), ServerCapabilities.READ_ONLY, PlexClient(Fixtures.IDENTITY))
            val films = Library(Fixtures.PLEX, "1", "Films", LibraryKind.MOVIES)
            val music = Library(Fixtures.PLEX, "3", "Music", LibraryKind.MUSIC)
            val colls = src.collections(listOf(films, music)).getOrThrow()
            assertEquals(2, colls.size)
            assertEquals("1", colls[1].libraryId)
            val kids = src.collectionItems(colls[0]).getOrThrow()
            assertEquals(listOf("501", "500"), kids.map { it.id })
            val entries = PlexDiscover.parse(Fixtures.read("plex_watchlist.json"))
            src.matchWatchlist(entries).getOrThrow()
            val guidReq = seen.first { it.requestUrl!!.encodedPath == "/library/all" }
            assertEquals(entries.mapNotNull { it.plexGuid }.joinToString(","), guidReq.requestUrl!!.queryParameter("guid"))
            assertEquals("1", guidReq.requestUrl!!.queryParameter("includeGuids"))
            // music sections are never asked; no Watchlist without a discover client
            assertTrue(seen.none { it.requestUrl!!.encodedPath.contains("sections/3") })
            assertTrue(src.watchlist().getOrThrow().isEmpty())
            assertTrue(seen.all { it.method == "GET" && it.getHeader("X-Plex-Token") == TOKEN && !it.path!!.contains(TOKEN) })
        } finally { srv.shutdown() }
    }

    @Test fun watchlistUsesTheAccountTokenHeaderOnly() = runTest {
        val seen = mutableListOf<RecordedRequest>()
        val srv = server(mapOf("/library/sections/watchlist/all" to "plex_watchlist.json"), seen)
        try {
            val discover = PlexDiscover(Fixtures.IDENTITY, base = srv.url("/").toString().trimEnd('/'))
            val src = PlexLibrarySource(Fixtures.plexSession("http://192.168.1.20:32400"), ServerCapabilities.READ_ONLY,
                PlexClient(Fixtures.IDENTITY), discover, accountToken = "ACCOUNT-TOKEN")
            assertEquals(3, src.watchlist().getOrThrow().size)
            val req = seen.single()
            assertEquals("GET", req.method)
            assertEquals("ACCOUNT-TOKEN", req.getHeader("X-Plex-Token"))
            assertFalse(req.path!!.contains("ACCOUNT-TOKEN"))
        } finally { srv.shutdown() }
    }

    @Test fun jellyfinBoxSetsFavouritesAndProviderLookup() = runTest {
        val seen = mutableListOf<RecordedRequest>()
        val srv = server(mapOf("/Users/user-1/Items" to "jf_boxsets.json"), seen)
        try {
            val src = JellyfinLibrarySource(Fixtures.jellyfinSession(srv.url("/").toString()), ServerCapabilities.READ_ONLY, JellyfinClient(Fixtures.IDENTITY))
            assertEquals(2, src.collections(emptyList()).getOrThrow().size)
            assertEquals("BoxSet", seen.last().requestUrl!!.queryParameter("IncludeItemTypes"))
            src.collectionItems(MediaItem(server = Fixtures.JELLYFIN, id = "bs1", type = MediaType.COLLECTION, title = "Dune")).getOrThrow()
            assertEquals("bs1", seen.last().requestUrl!!.queryParameter("ParentId"))
            src.favourites().getOrThrow()
            assertEquals("true", seen.last().requestUrl!!.queryParameter("IsFavorite"))
            val entries = PlexDiscover.parse(Fixtures.read("plex_watchlist.json"))
            src.matchWatchlist(entries).getOrThrow()
            val any = seen.last().requestUrl!!.queryParameter("AnyProviderIdEquals")!!
            assertTrue(any.contains("Imdb.tt15239678") && any.contains("Tvdb.371980"))
            // box set children: direct, then (fixture has none) one recursive retry; one request for the whole Watchlist
            assertEquals(5, seen.size)
            assertTrue(seen.all { it.method == "GET" && !it.path!!.contains(TOKEN) })
        } finally { srv.shutdown() }
    }
}
