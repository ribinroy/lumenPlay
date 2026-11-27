package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchAndSortTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    // ---- sorts ----------------------------------------------------------------------

    @Test fun titleSortIgnoresArticlesAndCaseAndPrefersServerSortTitle() {
        val list = listOf(
            item(plex, "1", title = "The Matrix"),
            item(plex, "2", title = "alien"),
            item(plex, "3", title = "A Quiet Place"),
            item(plex, "4", title = "Léon").copy(sortTitle = "Leon"),
            item(plex, "5", title = "Brazil"),
        )
        assertEquals(listOf("alien", "Brazil", "Léon", "The Matrix", "A Quiet Place"),
            list.sortedWith(BrowseSort.TITLE.comparator).map { it.title })
    }

    @Test fun descendingSortsPutUnknownValuesLast() {
        val rated = item(plex, "r", title = "B").copy(rating = 7.1)
        val top = item(plex, "t", title = "C").copy(rating = 9.0)
        val none = item(plex, "n", title = "A")
        assertEquals(listOf("t", "r", "n"), listOf(none, rated, top).sortedWith(BrowseSort.RATING.comparator).map { it.id })

        val old = item(plex, "o", release = "1999-03-31")
        val yearOnly = item(plex, "y").copy(year = 2010)
        val undated = item(plex, "u")
        assertEquals(listOf("y", "o", "u"), listOf(undated, old, yearOnly).sortedWith(BrowseSort.YEAR.comparator).map { it.id })

        val played = item(plex, "p", lastPlayed = 50)
        val recent = item(plex, "q", lastPlayed = 90)
        val never = item(plex, "x")
        assertEquals(listOf("q", "p", "x"), listOf(never, played, recent).sortedWith(BrowseSort.LAST_PLAYED.comparator).map { it.id })

        val added = listOf(item(plex, "a", added = 1), item(plex, "b", added = 3), item(plex, "c"))
        assertEquals(listOf("b", "a", "c"), added.sortedWith(BrowseSort.ADDED.comparator).map { it.id })
    }

    // ---- ranking ----------------------------------------------------------------------

    @Test fun rankOrdersExactPrefixWordContains() {
        assertEquals(0, SearchText.rank("Dune", "dune"))
        assertEquals(1, SearchText.rank("Dune: Part Two", "dune"))
        assertEquals(2, SearchText.rank("The Dune Saga", "dune"))
        assertEquals(3, SearchText.rank("Mydunes", "dune"))
        assertEquals(4, SearchText.rank("Arrakis", "dune"))
        assertEquals(0, SearchText.rank("Amélie", "amelie"))
    }

    // ---- grouping ---------------------------------------------------------------------

    @Test fun groupsByTypeRanksAndMergesAcrossServers() {
        val plexHits = SearchHits(items = listOf(
            item(plex, "p-saga", title = "The Dune Saga"),
            item(plex, "p-dune", title = "Dune", imdb = "tt1160419"),
            item(plex, "p-ep", type = MediaType.EPISODE, title = "Desert Power", series = "Dune: Prophecy"),
            item(plex, "p-show", type = MediaType.SERIES, title = "Dune: Prophecy", tvdb = "123"),
        ))
        val jfHits = SearchHits(items = listOf(
            item(jf, "j-dune", title = "Dune", imdb = "tt1160419"),
            item(jf, "j-two", title = "Dune: Part Two", imdb = "tt15239678"),
            item(jf, "j-show", type = MediaType.SERIES, title = "Dune: Prophecy", tvdb = "123"),
        ))
        val g = SearchResultsBuilder.group("dune", listOf(plexHits, jfHits))

        assertEquals(listOf("p-dune", "j-two", "p-saga"), g.movies.map { it.primary.id })
        assertEquals(listOf("p-dune", "j-dune"), g.movies[0].versions.map { it.id })
        assertEquals(listOf("p-show"), g.shows.map { it.primary.id })
        assertEquals(2, g.shows[0].versions.size)
        // an episode matches through its show's title
        assertEquals(listOf("p-ep"), g.episodes.map { it.primary.id })
        assertTrue(g.people.isEmpty())
    }

    @Test fun interleavesServersWithinTheSameRank() {
        val p = SearchHits(items = listOf(item(plex, "p1", title = "Star A"), item(plex, "p2", title = "Star B")))
        val j = SearchHits(items = listOf(item(jf, "j1", title = "Star C"), item(jf, "j2", title = "Star D")))
        assertEquals(listOf("p1", "j1", "p2", "j2"), SearchResultsBuilder.group("star", listOf(p, j)).movies.map { it.primary.id })
    }

    @Test fun samePersonOnTwoServersAndSectionsShowsOnceWithAPhotoFirst() {
        val p1 = PersonRef(plex, "11", "Zendaya", sectionId = "1", role = "actor")
        val p2 = PersonRef(plex, "11", "Zendaya", sectionId = "1", role = "actor") // repeated hub entry
        val p3 = PersonRef(plex, "57", "Zendaya", sectionId = "2", role = "actor")
        val j1 = PersonRef(jf, "abc", "zendaya", photo = Artwork("/Items/abc/Images/Primary", "t"))
        val other = PersonRef(jf, "x", "Coleman Domingo")
        val people = SearchResultsBuilder.people("zen", listOf(listOf(p1, p2, p3), listOf(j1, other)))
        assertEquals(listOf("Zendaya", "Coleman Domingo"), people.map { it.name })
        val z = people[0]
        assertEquals(3, z.refs.size)
        assertEquals(jf, z.primary.server) // the one with a face
    }

    @Test fun filmographyMergesServersNewestFirstAndSplitsMoviesFromShows() {
        val person = PersonResult("Zendaya", listOf(PersonRef(plex, "11", "Zendaya"), PersonRef(jf, "abc", "Zendaya")))
        val g = SearchResultsBuilder.filmography(person, listOf(
            listOf(item(plex, "p-dune", imdb = "tt1160419", release = "2021-10-22"), item(plex, "p-euph", type = MediaType.SERIES, release = "2019-06-16")),
            listOf(item(jf, "j-dune", imdb = "tt1160419", release = "2021-10-22"), item(jf, "j-chall", release = "2024-04-26")),
        ))
        assertEquals(listOf("j-chall", "p-dune"), g.movies.map { it.primary.id })
        assertEquals(2, g.movies[1].versions.size)
        assertEquals(listOf("p-euph"), g.shows.map { it.primary.id })
    }

    // ---- repository -------------------------------------------------------------------

    @Test fun repositorySearchesAllServersAndReportsTheSlowOne() = runTest {
        val fast = object : LibrarySource by NoopSource(plex) {
            override suspend fun search(query: String, limit: Int) =
                Result.success(SearchHits(items = listOf(item(plex, "p", title = "Heat"))))
        }
        val slow = object : LibrarySource by NoopSource(jf) {
            override suspend fun search(query: String, limit: Int): Result<SearchHits> { delay(60_000); return Result.success(SearchHits()) }
        }
        val g = SearchRepository(perCallTimeoutMs = 1_000).search(listOf(fast, slow), "  heat ")
        assertEquals("heat", g.query)
        assertEquals(listOf("p"), g.movies.map { it.primary.id })
        assertEquals(listOf(jf), g.failedServers)
    }

    @Test fun blankQueryAsksNobody() = runTest {
        var asked = false
        val src = object : LibrarySource by NoopSource(plex) {
            override suspend fun search(query: String, limit: Int): Result<SearchHits> { asked = true; return Result.success(SearchHits()) }
        }
        assertTrue(SearchRepository().search(listOf(src), "   ").isEmpty)
        assertTrue(!asked)
    }
}
