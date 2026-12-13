package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.plex.PlexParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Genre rows (Settings → Home screen → Add row → genre): keys, config, parsing, building. */
class GenreRowsTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    @Test fun genreKeysAreSanitisedAndRecognised() {
        val k = HomeRowKeys.genre(" Sci|Fi=X ")
        assertEquals("genre:SciFiX", k)
        assertTrue(HomeRowKeys.isGenre(k))
        assertEquals("SciFiX", HomeRowKeys.genreName(k))
        assertEquals(HomeRowKind.GENRE, HomeRowKeys.kindOf(k))
        assertNull(HomeRowKeys.genreName(HomeRowKeys.MOVIES))
        assertFalse(HomeRowsConfig.defaultEnabled(k))
    }

    @Test fun storedGenreRowsSurviveResolveAndEncoding() {
        val lib = Library(plex, "1", "Films", LibraryKind.MOVIES)
        val cfg = HomeRowsConfig(HomeRowsConfig.DEFAULT + RowSetting(HomeRowKeys.genre("Comedy"), true))
        val decoded = HomeRowsConfig.decode(cfg.encode())
        val resolved = decoded.resolve(listOf(lib))
        assertTrue(resolved.any { it.key == "genre:Comedy" && it.enabled })
        assertTrue("genre:Comedy" in decoded.enabledKeys(listOf(lib)))
        // a fresh config never invents genre rows
        assertTrue(HomeRowsConfig().resolve(listOf(lib)).none { HomeRowKeys.isGenre(it.key) })
    }

    @Test fun parsesPlexGenreDirectory() {
        val json = """{"MediaContainer":{"size":3,"Directory":[
            {"fastKey":"/library/sections/1/all?genre=12","key":"12","title":"Comedy"},
            {"fastKey":"/library/sections/1/all?genre=34","title":"Thriller"},
            {"key":"56","title":"  "}]}}"""
        assertEquals(mapOf("Comedy" to "12", "Thriller" to "34"), PlexParser.genres(json))
        assertEquals(emptyMap<String, String>(), PlexParser.genres("""{"MediaContainer":{}}"""))
    }

    @Test fun parsesJellyfinGenres() {
        val json = """{"Items":[{"Name":"Action","Id":"a"},{"Name":"Comedy","Id":"c"},{"Name":"Action","Id":"a2"},{"Id":"x"}],"TotalRecordCount":4}"""
        assertEquals(listOf("Action", "Comedy"), JellyfinParser.genres(json))
    }

    @Test fun buildsAGenreRowFromEveryMovieAndShowLibraryOfEveryServer() = runTest {
        val films = Library(plex, "1", "Films", LibraryKind.MOVIES)
        val music = Library(plex, "9", "Music", LibraryKind.MUSIC)
        val jfShows = Library(jf, "js", "Shows", LibraryKind.SHOWS)
        val p = GenreSource(plex, listOf(films, music), mapOf("1" to listOf(item(plex, "p-c1", added = 1), item(plex, "p-c2", added = 5))))
        val j = GenreSource(jf, listOf(jfShows), mapOf("js" to listOf(item(jf, "j-c", MediaType.SERIES, added = 3))))
        val cfg = HomeRowsConfig(listOf(RowSetting(HomeRowKeys.genre("Comedy"), true)) +
            HomeRowKeys.BUILT_IN.map { RowSetting(it, false) })
        val snap = HomeRepository().load(listOf(p, j), cfg)
        val row = snap.rows.single()
        assertEquals(HomeRowKind.GENRE, row.kind)
        assertEquals("Comedy", row.title)
        assertEquals(listOf("p-c2", "j-c", "p-c1"), row.items.map { it.primary.id }) // newest added first
        assertEquals(listOf("1:Comedy"), p.asked) // music library not queried
        assertEquals(listOf("js:Comedy"), j.asked)
    }

    private class GenreSource(
        override val server: Server,
        val libs: List<Library>,
        val byLib: Map<String, List<MediaItem>>,
    ) : LibrarySource {
        val asked = mutableListOf<String>()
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
        override suspend fun genreItems(library: Library, genre: String, limit: Int): Result<List<MediaItem>> {
            synchronized(asked) { asked += "${library.id}:$genre" }
            return Result.success(byLib[library.id].orEmpty())
        }
    }
}
