package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.library.HomeRepository
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.RowSort
import com.ribin.lumenplay.core.library.Watching
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [DeleteCopies]: every server's copy at the item's level, read in full for sizes. */
class DeleteCopiesTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Jellyfin")
    private val ids = ExternalIds(imdb = "tt5753856")

    /** A tiny in-memory server: [byId] for details, [kids] for children, [same] for findSame. */
    private class Src(
        override val server: Server,
        val byId: Map<String, MediaItem> = emptyMap(),
        val kids: Map<String, List<MediaItem>> = emptyMap(),
        val same: List<MediaItem> = emptyList(),
    ) : LibrarySource {
        override val session: ServerSession get() = error("unused")
        override val capabilities = ServerCapabilities.READ_ONLY
        override suspend fun libraries() = Result.success(emptyList<Library>())
        override suspend fun watching() = Result.success(Watching(emptyList(), emptyList()))
        override suspend fun recentlyAdded(limit: Int) = Result.success(emptyList<MediaItem>())
        override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int) = Result.success(emptyList<MediaItem>())
        override suspend fun details(id: String) = byId[id]?.let { Result.success(it) } ?: Result.failure(NoSuchElementException(id))
        override suspend fun children(parentId: String) = Result.success(kids[parentId].orEmpty())
        override suspend fun findSame(item: MediaItem, series: MediaItem?) = Result.success(same.filter { it.ids.matches(item.ids) })
        override suspend fun trailer(item: MediaItem) = Result.success<String?>(null)
    }

    @Test fun aMovieCardWithOneCopyFindsTheOtherServerAndItsSize() = runTest {
        val p = MediaItem(plex, "pm", MediaType.MOVIE, "Dune", ids = ids)
        val pFull = p.copy(versions = listOf(MediaVersion(resolution = "4K", sizeBytes = 38_400_000_000)))
        val j = MediaItem(jf, "jm", MediaType.MOVIE, "Dune", ids = ids, versions = listOf(MediaVersion(resolution = "1080p", sizeBytes = 7_600_000_000)))
        val got = DeleteCopies(HomeRepository()).resolve(p, emptyList(), listOf(Src(plex, byId = mapOf("pm" to pFull)), Src(jf, byId = mapOf("jm" to j), same = listOf(j))))
        assertEquals(listOf("pm", "jm"), got.map { it.item.id })
        assertEquals("46.0 GB", DeletePlanner.total(got.map { it.item }))
    }

    @Test fun anEpisodeIsFoundInsideTheOtherServersShow() = runTest {
        val ep = MediaItem(plex, "pe", MediaType.EPISODE, "Lost", seriesId = "ps", seriesTitle = "Dark", seasonNumber = 2, episodeNumber = 5)
        val showP = MediaItem(plex, "ps", MediaType.SERIES, "Dark", ids = ids)
        val showJ = MediaItem(jf, "js", MediaType.SERIES, "Dark", ids = ids)
        val seasonJ = MediaItem(jf, "js2", MediaType.SEASON, "Season 2", seriesId = "js", seasonNumber = 2)
        val epJ = MediaItem(jf, "je", MediaType.EPISODE, "Lost", seriesId = "js", seasonId = "js2", seasonNumber = 2, episodeNumber = 5)
        val sources = listOf(
            Src(plex, byId = mapOf("ps" to showP)),
            Src(jf, byId = mapOf("je" to epJ), kids = mapOf("js" to listOf(MediaItem(jf, "js1", MediaType.SEASON, "S1", seasonNumber = 1), seasonJ),
                "js2" to listOf(epJ.copy(id = "je4", episodeNumber = 4), epJ)), same = listOf(showJ)),
        )
        val got = DeleteCopies(HomeRepository()).resolve(ep, emptyList(), sources)
        assertEquals(listOf("pe", "je"), got.map { it.item.id })
        assertEquals(listOf(MediaType.EPISODE, MediaType.EPISODE), got.map { it.item.type })

        val season = MediaItem(plex, "ps2", MediaType.SEASON, "Season 2", seriesId = "ps", seriesTitle = "Dark", seasonNumber = 2)
        assertEquals(listOf("ps2", "js2"), DeleteCopies(HomeRepository()).resolve(season, emptyList(), sources).map { it.item.id })
    }

    @Test fun anEpisodeWithTheSameNumberButOtherIdsIsNoCopy() = runTest {
        val ep = MediaItem(plex, "pe", MediaType.EPISODE, "Lost", ids = ExternalIds(tvdb = "100"), seriesId = "ps", seriesTitle = "Dark", seasonNumber = 2, episodeNumber = 5)
        val showP = MediaItem(plex, "ps", MediaType.SERIES, "Dark", ids = ids)
        val showJ = MediaItem(jf, "js", MediaType.SERIES, "Dark", ids = ids)
        val seasonJ = MediaItem(jf, "js2", MediaType.SEASON, "Season 2", seriesId = "js", seasonNumber = 2)
        // another order on Jellyfin: its S2E5 is a different episode (tvdb 200)
        val epJ = MediaItem(jf, "je", MediaType.EPISODE, "Other", ids = ExternalIds(tvdb = "200"), seriesId = "js", seasonId = "js2", seasonNumber = 2, episodeNumber = 5)
        val sources = listOf(
            Src(plex, byId = mapOf("ps" to showP)),
            Src(jf, kids = mapOf("js" to listOf(seasonJ), "js2" to listOf(epJ)), same = listOf(showJ)),
        )
        assertEquals(listOf("pe"), DeleteCopies(HomeRepository()).resolve(ep, emptyList(), sources).map { it.item.id })
    }

    @Test fun collectionsAreNotDeletable() = runTest {
        assertTrue(DeleteCopies(HomeRepository()).resolve(MediaItem(plex, "c", MediaType.COLLECTION, "Set"), emptyList(), emptyList()).isEmpty())
    }

    @Test fun aStaleCardIsReadAfreshSoEveryFileIsNamed() = runTest {
        val card = MediaItem(plex, "pm", MediaType.MOVIE, "Dune", ids = ids, versions = listOf(MediaVersion(id = "1", resolution = "4K", sizeBytes = 38_000_000_000)))
        val now = card.copy(versions = card.versions + MediaVersion(id = "2", resolution = "1080p", sizeBytes = 9_000_000_000))
        val got = DeleteCopies(HomeRepository()).resolve(card, emptyList(), listOf(Src(plex, byId = mapOf("pm" to now)))).single()
        assertEquals(null, got.reason)
        assertEquals("All 2 of its files go: 4K, 1080p.", DeletePlanner.filesNote(listOf(got.item)))
    }

    @Test fun whatCantBeReadIsntOffered() = runTest {
        val card = MediaItem(plex, "pm", MediaType.MOVIE, "Dune", ids = ids, versions = listOf(MediaVersion(id = "1", resolution = "4K", sizeBytes = 38_000_000_000)))
        val asked = ArrayList<MediaItem>()
        val service = object : DeleteService {
            override val server = plex
            override suspend fun access() = DeleteAccess.Everywhere
            override suspend fun libraryIds(item: MediaItem) = Result.success(emptyList<String>())
            override suspend fun delete(item: MediaItem) = Result.success(Unit).also { asked += item }
        }
        for (src in listOf(listOf(Src(plex)), emptyList())) {
            val cross = CrossServerDelete { service }
            val copies = cross.check(DeleteCopies(HomeRepository()).resolve(card, emptyList(), src))
            assertEquals(DeleteReason.UNREAD, copies.single().reason)
            assertEquals(false, cross.run(copies, setOf(card.key)).anyOk)
        }
        assertTrue(asked.isEmpty())
        val show = MediaItem(plex, "ps", MediaType.SERIES, "Dark", ids = ids)
        assertEquals(DeleteReason.UNREAD, DeleteCopies(HomeRepository()).resolve(show, emptyList(), listOf(Src(plex))).single().reason)
    }
}
