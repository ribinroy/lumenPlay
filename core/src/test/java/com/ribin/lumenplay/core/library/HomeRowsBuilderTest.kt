package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun item(
    server: Server, id: String, type: MediaType = MediaType.MOVIE, title: String = id,
    imdb: String? = null, tvdb: String? = null, resume: Long = 0L, played: Boolean = false,
    lastPlayed: Long? = null, added: Long? = null, release: String? = null,
    series: String? = null, season: Int? = null, episode: Int? = null,
) = MediaItem(
    server = server, id = id, type = type, title = title,
    ids = ExternalIds.of(imdb, null, tvdb), durationMs = 1_000_000L, resumePositionMs = resume, played = played,
    lastPlayedAtMs = lastPlayed, addedAtMs = added, releaseDate = release,
    seriesTitle = series, seasonNumber = season, episodeNumber = episode,
)

class HomeRowsBuilderTest {
    private val plex = Fixtures.PLEX
    private val jf = Fixtures.JELLYFIN

    @Test fun continueWatchingMergesBothServersNewestFirst() {
        val plexList = listOf(
            item(plex, "p-dune", imdb = "tt15239678", resume = 500, lastPlayed = 100),
            item(plex, "p-old", imdb = "tt0000001", resume = 500, lastPlayed = 10),
            item(plex, "p-unstarted", resume = 0, lastPlayed = 999), // not in progress → dropped
        )
        val jfList = listOf(
            item(jf, "j-dune", imdb = "tt15239678", resume = 900, lastPlayed = 200), // same title, played later
            item(jf, "j-sev", type = MediaType.EPISODE, imdb = "tt9999991", resume = 100, lastPlayed = 150), // an episode → Up Next
            item(jf, "j-done", resume = 950_000, played = true, lastPlayed = 300), // finished → dropped
        )
        val cw = HomeRowsBuilder.continueWatching(listOf(plexList, jfList))
        assertEquals(listOf("j-dune", "p-old"), cw.map { it.primary.id })
        // Dune is shown once but remembers both versions, most recent first
        val dune = cw.first()
        assertEquals(listOf("j-dune", "p-dune"), dune.versions.map { it.id })
        assertEquals(listOf(plex), dune.alsoOn)
    }

    @Test fun aWatchedTitleRewatchedHalfwayIsInProgress() {
        val rewatch = item(plex, "re", resume = 400_000, played = true, lastPlayed = 5) // viewCount > 0, half way again
        val credits = item(plex, "credits", resume = 900_000, played = true, lastPlayed = 6) // at the finished threshold
        val noRuntime = item(plex, "nr", resume = 400_000, played = true, lastPlayed = 7).copy(durationMs = null)
        assertTrue(HomeRowsBuilder.isInProgress(rewatch))
        assertFalse(HomeRowsBuilder.isInProgress(credits))
        assertFalse(HomeRowsBuilder.isInProgress(noRuntime))
        assertEquals(listOf("re"), HomeRowsBuilder.continueWatching(listOf(listOf(rewatch, credits, noRuntime))).map { it.primary.id })
        val ep = item(plex, "ep", type = MediaType.EPISODE, series = "S", resume = 400_000, played = true, lastPlayed = 1)
        assertEquals(listOf("ep"), HomeRowsBuilder.upNext(emptyList(), listOf(listOf(ep))).map { it.primary.id })
    }

    @Test fun mergeFallsBackToTitleAndYearAcrossServersOnly() {
        val p = item(plex, "p-ody", title = "The Odyssey").copy(year = 2026)
        val j = item(jf, "j-ody", title = "the  odyssey", imdb = "tt3333333").copy(year = 2026)
        val other = item(jf, "j-ody-old", title = "The Odyssey").copy(year = 1997)
        val samePlex = item(plex, "p-ody2", title = "The Odyssey").copy(year = 2026)
        val merged = HomeRowsBuilder.merge(listOf(p, j, other, samePlex))
        assertEquals(listOf(listOf("p-ody", "j-ody"), listOf("j-ody-old"), listOf("p-ody2")), merged.map { t -> t.versions.map { it.id } })
        // both sides carry ids that differ → never merged by title
        val a = item(plex, "a", title = "Dune", imdb = "tt1160419").copy(year = 2021)
        val b = item(jf, "b", title = "Dune", imdb = "tt0087182").copy(year = 2021)
        assertEquals(2, HomeRowsBuilder.merge(listOf(a, b)).size)
    }

    @Test fun mergeNeedsSharedIdAndSameType() {
        val a = item(plex, "a", type = MediaType.MOVIE, tvdb = "123")
        val b = item(jf, "b", type = MediaType.SERIES, tvdb = "123") // same number, different kind
        val c = item(jf, "c", type = MediaType.MOVIE) // no ids → never merged
        val d = item(plex, "d", type = MediaType.MOVIE)
        val merged = HomeRowsBuilder.merge(listOf(a, b, c, d, a))
        assertEquals(4, merged.size) // a, b, c, d — the duplicate `a` is dropped
        assertTrue(merged.all { it.versions.size == 1 })
    }

    @Test fun upNextLeadsWithEpisodesInProgressOneCardPerShow() {
        val inProgress = listOf(listOf(
            item(plex, "p-e5", MediaType.EPISODE, imdb = "tt5000005", resume = 10, lastPlayed = 5, series = "Severance", season = 2, episode = 5),
            item(plex, "p-movie", MediaType.MOVIE, resume = 10, lastPlayed = 9), // a movie: Continue Watching, not here
        ))
        val plexNext = listOf(
            item(plex, "p-e5", MediaType.EPISODE, series = "Severance", season = 2, episode = 5), // the one in progress (same key)
            item(plex, "p-andor", MediaType.EPISODE, series = "Andor", season = 2, episode = 1),
        )
        val jfNext = listOf(
            item(jf, "j-e5", MediaType.EPISODE, imdb = "tt5000005", series = "Severance", season = 2, episode = 5), // same ep (ids)
            item(jf, "j-andor", MediaType.EPISODE, series = "ANDOR", season = 2, episode = 2), // same show → once
            item(jf, "j-silo", MediaType.EPISODE, series = "Silo", season = 2, episode = 2),
            item(jf, "j-watched", MediaType.EPISODE, series = "Done", played = true),
        )
        val next = HomeRowsBuilder.upNext(listOf(plexNext, jfNext), inProgress)
        assertEquals(listOf("p-e5", "p-andor", "j-silo"), next.map { it.primary.id })
        assertEquals(setOf("p-e5", "j-e5"), next[0].versions.map { it.id }.toSet())
    }

    @Test fun continueWatchingHoldsMoviesNotEpisodes() {
        val cw = HomeRowsBuilder.continueWatching(listOf(listOf(
            item(plex, "ep", MediaType.EPISODE, resume = 10, lastPlayed = 9, series = "Severance", season = 2, episode = 5),
            item(plex, "movie", MediaType.MOVIE, resume = 10, lastPlayed = 5),
        )))
        assertEquals(listOf("movie"), cw.map { it.primary.id })
    }

    @Test fun interleaveAlternatesServers() {
        assertEquals(listOf(1, 10, 2, 20, 3), HomeRowsBuilder.interleave(listOf(listOf(1, 2, 3), listOf(10, 20))))
    }

    @Test fun recentlyAddedNewestFirstAcrossServers() {
        val rows = HomeRowsBuilder.recentlyAdded(listOf(
            listOf(item(plex, "p1", added = 10), item(plex, "p2", added = 30)),
            listOf(item(jf, "j1", added = 20), item(jf, "j0")),
        ))
        assertEquals(listOf("p2", "j1", "p1", "j0"), rows.map { it.primary.id })
    }

    @Test fun byReleaseOrdersByDateThenYear() {
        val rows = HomeRowsBuilder.byRelease(listOf(listOf(
            item(plex, "old", release = "2001-01-01"),
            item(plex, "new", release = "2024-10-01"),
            item(plex, "yearOnly").copy(year = 2023),
        )))
        assertEquals(listOf("new", "yearOnly", "old"), rows.map { it.primary.id })
    }

    @Test fun limitIsApplied() {
        val many = (1..50).map { item(plex, "m$it", added = it.toLong()) }
        assertEquals(HomeRowsBuilder.ROW_LIMIT, HomeRowsBuilder.recentlyAdded(listOf(many)).size)
    }

    @Test fun foldIntoShowsOneCardPerShowWithoutProviderIds() {
        val list = listOf(
            item(plex, "s1", MediaType.SEASON, title = "Season 1", imdb = "tt7777777").copy(seriesId = "show", seriesTitle = "Monster"),
            item(plex, "e9", MediaType.EPISODE, title = "Ep", series = "Monster").copy(seriesId = "show"),
            item(plex, "m1", MediaType.MOVIE),
            item(plex, "x", MediaType.OTHER),
        )
        val folded = foldIntoShows(list)
        assertEquals(listOf("show", "m1"), folded.map { it.id })
        assertEquals(MediaType.SERIES, folded[0].type)
        assertEquals("Monster", folded[0].title)
        assertTrue(folded[0].ids.isEmpty)
    }

    @Test fun snapshotFindsAnyVersionKey() {
        val t = MergedTitle(item(plex, "a", imdb = "tt1234567"), listOf(item(plex, "a", imdb = "tt1234567"), item(jf, "b", imdb = "tt1234567")))
        val snap = HomeSnapshot(rows = listOf(HomeRow("k", HomeRowKind.MOVIES, "Movies", null, CardStyle.PORTRAIT, listOf(t))))
        assertEquals(t, snap.find(item(jf, "b").key))
        assertEquals(null, snap.find("nope"))
        assertFalse(snap.isEmpty)
    }
}

class HomeRowsConfigTest {
    private val lib = Library(Fixtures.PLEX, "1", "Films", LibraryKind.MOVIES)

    @Test fun defaultsBuiltInsOnLibrariesOff() {
        val resolved = HomeRowsConfig().resolve(listOf(lib))
        // optional rows (collections, watchlist for a Plex server, favorites) are listed but off
        assertEquals(HomeRowKeys.BUILT_IN + HomeRowKeys.COLLECTIONS + HomeRowKeys.WATCHLIST + HomeRowKeys.FAVOURITES + HomeRowKeys.library(lib), resolved.map { it.key })
        assertFalse(resolved.last().enabled)
        assertEquals(HomeRowKeys.BUILT_IN, HomeRowsConfig().enabledKeys(listOf(lib)))
    }

    @Test fun storedOrderAndFlagsWin() {
        val cfg = HomeRowsConfig.decode("recently_added=1|${HomeRowKeys.library(lib)}=1|continue_watching=0")
        val keys = cfg.enabledKeys(listOf(lib))
        assertEquals(listOf("recently_added", HomeRowKeys.library(lib), "up_next", "movies", "shows"), keys)
    }

    @Test fun encodeDecodeRoundTripAndJunkIgnored() {
        val cfg = HomeRowsConfig(listOf(RowSetting("movies", false), RowSetting(HomeRowKeys.library(lib), true)))
        assertEquals(cfg, HomeRowsConfig.decode(cfg.encode()))
        assertEquals(HomeRowsConfig(), HomeRowsConfig.decode("garbage|=1|x=7"))
        assertEquals(HomeRowsConfig(), HomeRowsConfig.decode(null))
    }

    @Test fun libraryRowsSurviveBeforeLibrariesLoad() {
        val cfg = HomeRowsConfig.decode("${HomeRowKeys.library(lib)}=1")
        assertTrue(HomeRowKeys.library(lib) in cfg.enabledKeys(emptyList()))
    }
}
