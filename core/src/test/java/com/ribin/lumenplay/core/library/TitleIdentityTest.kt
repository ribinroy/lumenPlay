package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The cross-server identity rule as data. Each row is self-contained (plain strings and
 * numbers) so the cases can be exported as JSON and replayed by the web port verbatim.
 */
class TitleIdentityTest {

    /** One side of a case: everything the rule looks at. */
    data class Side(
        val server: String,
        val type: MediaType = MediaType.MOVIE,
        val title: String,
        val year: Int? = null,
        val imdb: String? = null,
        val tmdb: String? = null,
        val tvdb: String? = null,
        val id: String = "$server-$title",
    ) {
        fun toItem() = MediaItem(
            server = SERVERS.getValue(server), id = id, type = type, title = title, year = year,
            ids = ExternalIds.of(imdb, tmdb, tvdb),
        )
    }

    data class Case(val name: String, val a: Side, val b: Side, val same: Boolean)

    private val cases = listOf(
        Case("shared imdb id", Side("plex", title = "Dune", year = 2021, imdb = "tt1160419"), Side("jellyfin", title = "Dune: Part One", year = 2021, imdb = "tt1160419"), true),
        Case("shared tmdb id, other ids differ in kind", Side("plex", title = "Dune", imdb = "tt1160419", tmdb = "438631"), Side("jellyfin", title = "Dune", tmdb = "438631", tvdb = "1"), true),
        Case("same provider, different ids = different titles even with title + year equal", Side("plex", title = "Dune", year = 2021, imdb = "tt1160419"), Side("jellyfin", title = "Dune", year = 2021, imdb = "tt0087182"), false),
        Case("ids of different kinds only: falls back to title + year", Side("plex", title = "Arrival", year = 2016, imdb = "tt2543164"), Side("jellyfin", title = "Arrival", year = 2016, tmdb = "329865"), true),
        Case("ids of different kinds, different year", Side("plex", title = "Arrival", year = 2016, imdb = "tt2543164"), Side("jellyfin", title = "Arrival", year = 2017, tmdb = "329865"), false),
        Case("one side without ids: title + year", Side("plex", title = "Spider-Man: No Way Home", year = 2021, imdb = "tt10872600"), Side("jellyfin", title = "Spider Man No Way Home", year = 2021), true),
        Case("no ids on either side: title + year", Side("plex", title = "Heat", year = 1995), Side("emby", title = "HEAT", year = 1995), true),
        Case("title fallback needs a year", Side("plex", title = "Heat"), Side("jellyfin", title = "Heat"), false),
        Case("title fallback needs two letters", Side("plex", title = "M", year = 1931), Side("jellyfin", title = "M", year = 1931), false),
        Case("title fallback never pairs on one server", Side("plex", title = "Heat", year = 1995, id = "1"), Side("plex", title = "Heat", year = 1995, id = "2"), false),
        Case("shared id pairs on one server (two files of one movie)", Side("plex", title = "Heat", imdb = "tt0113277", id = "1"), Side("plex", title = "Heat (4K)", imdb = "tt0113277", id = "2"), true),
        Case("movie and show never match, even with an id", Side("plex", type = MediaType.MOVIE, title = "Fargo", imdb = "tt0116282"), Side("jellyfin", type = MediaType.SERIES, title = "Fargo", imdb = "tt0116282"), false),
        Case("movie and show never match by title", Side("plex", type = MediaType.MOVIE, title = "Fargo", year = 1996), Side("jellyfin", type = MediaType.SERIES, title = "Fargo", year = 1996), false),
        Case("episodes match by id", Side("plex", type = MediaType.EPISODE, title = "Pilot", tvdb = "349232"), Side("jellyfin", type = MediaType.EPISODE, title = "Pilot", tvdb = "349232"), true),
        Case("episodes never match by title + year", Side("plex", type = MediaType.EPISODE, title = "Pilot", year = 2008), Side("jellyfin", type = MediaType.EPISODE, title = "Pilot", year = 2008), false),
        Case("unicode titles keep their letters", Side("plex", title = "Amélie", year = 2001), Side("jellyfin", title = "amélie", year = 2001), true),
        Case("unicode letters are not dropped to empty", Side("plex", title = "君の名は。", year = 2016), Side("jellyfin", title = "君の名は", year = 2016), true),
        Case("accent difference is a different title", Side("plex", title = "Amélie", year = 2001), Side("jellyfin", title = "Amelie", year = 2001), false),
    )

    @Test fun table() {
        val failures = cases.mapNotNull { c ->
            val ab = TitleIdentity.same(c.a.toItem(), c.b.toItem())
            val ba = TitleIdentity.same(c.b.toItem(), c.a.toItem())
            if (ab != c.same || ba != c.same) "${c.name}: expected ${c.same}, got $ab / $ba (reversed)" else null
        }
        assertEquals(emptyList<String>(), failures)
    }

    @Test fun normalizeTable() {
        listOf(
            "Spider-Man: No Way Home" to "spidermannowayhome",
            "  The Office (US) " to "theofficeus",
            "Amélie" to "amélie",
            "WALL·E" to "walle",
            "" to "",
        ).forEach { (raw, want) -> assertEquals(raw, want, TitleIdentity.normalize(raw)) }
        assertEquals("", TitleIdentity.normalize(null))
    }

    /** Grouping: Home rows, the browse pager and search all agree, whatever the order. */
    @Test fun homePagerAndSearchGroupTheSameWay() = runTest {
        val items = listOf(
            Side("plex", title = "Arrival", year = 2016, imdb = "tt2543164"),
            Side("jellyfin", title = "Arrival", year = 2016, tmdb = "329865"),
            Side("emby", title = "Arrival", year = 2016, imdb = "tt0000001"), // contradicts the Plex id
            Side("plex", title = "Heat", year = 1995),
            Side("jellyfin", title = "Heat", year = 1995, imdb = "tt0113277"),
        ).map { it.toItem() }
        val expected = listOf(listOf("plex-Arrival", "jellyfin-Arrival"), listOf("emby-Arrival"), listOf("plex-Heat", "jellyfin-Heat"))

        val home = HomeRowsBuilder.merge(items).map { t -> t.versions.map { it.id } }
        assertEquals(expected, home)

        val pager = LibraryPager(listOf(LibraryPager.Stream("all") { start, size ->
            Result.success(com.ribin.lumenplay.core.model.Page(items.drop(start).take(size), start, items.size))
        }), compareBy { 0 }).loadMore(10).map { t -> t.versions.map { it.id } }
        assertEquals(expected, pager)

        val search = SearchResultsBuilder.group("", listOf(SearchHits(items = items))).movies.map { t -> t.versions.map { it.id } }
        assertEquals(expected.sortedBy { it.first() }, search.sortedBy { it.first() })
    }

    @Test fun groupingDropsExactDuplicates() {
        val a = Side("plex", title = "Heat", year = 1995).toItem()
        assertEquals(1, HomeRowsBuilder.merge(listOf(a, a)).single().versions.size)
    }

    private companion object {
        val SERVERS = mapOf(
            "plex" to Server(ServerKind.PLEX, "p", "Plex"),
            "jellyfin" to Server(ServerKind.JELLYFIN, "j", "Jellyfin"),
            "emby" to Server(ServerKind.EMBY, "e", "Emby"),
        )
    }
}
