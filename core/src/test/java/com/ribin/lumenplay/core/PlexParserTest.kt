package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.PLEX
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.plex.PlexParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexParserTest {
    @Test fun sections() {
        val libs = PlexParser.sections(Fixtures.read("plex_sections.json"), PLEX)
        assertEquals(listOf("1", "2", "3"), libs.map { it.id })
        assertEquals(listOf(LibraryKind.MOVIES, LibraryKind.SHOWS, LibraryKind.MUSIC), libs.map { it.kind })
        assertEquals("Movies", libs[0].title)
        assertEquals(PLEX, libs[0].server)
    }

    @Test fun sectionItemsPageAndMovie() {
        val page = PlexParser.items(Fixtures.read("plex_section_all.json"), PLEX, requestedStart = 50)
        assertEquals(50, page.start)
        assertEquals(120, page.total)
        assertTrue(page.hasMore)
        val movie = page.items[0]
        assertEquals("101", movie.id)
        assertEquals(MediaType.MOVIE, movie.type)
        assertEquals("Example Movie", movie.title)
        assertEquals(2010, movie.year)
        assertEquals("A test movie.", movie.overview)
        assertEquals(7_200_000L, movie.durationMs)
        assertEquals(1_800_000L, movie.resumePositionMs)
        assertEquals(0.25f, movie.progress, 0.0001f)
        assertFalse(movie.played)
        assertEquals(ExternalIds("tt0000001", "12345", "67890"), movie.ids)
        assertEquals("/library/metadata/101/thumb/1700000000", movie.poster?.path)
        assertEquals("/library/metadata/101/art/1700000000", movie.backdrop?.path)
        assertEquals("PLEX:machine-abc:101", movie.key)
    }

    @Test fun showUsesLegacyAgentGuidAndLeafCounts() {
        val show = PlexParser.items(Fixtures.read("plex_section_all.json"), PLEX).items[1]
        assertEquals(MediaType.SERIES, show.type)
        assertEquals(ExternalIds(tvdb = "99999"), show.ids)
        assertTrue(show.played)
    }

    @Test fun onDeckEpisode() {
        val ep = PlexParser.items(Fixtures.read("plex_ondeck_episode.json"), PLEX).items.single()
        assertEquals(MediaType.EPISODE, ep.type)
        assertEquals("Pilot", ep.title)
        assertEquals("Example Show", ep.seriesTitle)
        assertEquals("202", ep.seriesId)
        assertEquals(1, ep.seasonNumber)
        assertEquals(2, ep.episodeNumber)
        assertEquals("/library/metadata/202/thumb/1", ep.poster?.path) // series poster
        assertEquals("/library/metadata/303/thumb/1", ep.still?.path)
        assertEquals("/library/metadata/202/art/1", ep.backdrop?.path)
        // legacy series/season/episode guid is skipped; Guid array wins
        assertEquals(ExternalIds(imdb = "tt0000303", tvdb = "3030"), ep.ids)
    }

    @Test fun guidParsing() {
        assertEquals(ExternalIds("tt1234567", "550", null),
            PlexParser.parseGuids(listOf("imdb://tt1234567", "tmdb://550", "plex://movie/abc")))
        assertEquals(ExternalIds(imdb = "tt7654321"),
            PlexParser.parseGuids(listOf("com.plexapp.agents.imdb://tt7654321?lang=en")))
        assertEquals(ExternalIds(tmdb = "603"),
            PlexParser.parseGuids(listOf("com.plexapp.agents.themoviedb://603?lang=en")))
        assertEquals(ExternalIds(), PlexParser.parseGuids(listOf("com.plexapp.agents.thetvdb://1/2/3?lang=en")))
        assertEquals(ExternalIds(), PlexParser.parseGuids(listOf("imdb://garbage", "tmdb://12a", "nonsense")))
        // first value of a kind wins
        assertEquals("tt1111111", PlexParser.parseGuids(listOf("imdb://tt1111111", "imdb://tt2222222")).imdb)
    }

    @Test fun resourcesOwnedServersLanFirst() {
        val res = PlexParser.resources(Fixtures.read("plex_resources.json"))
        assertEquals(1, res.size)
        val r = res.single()
        assertEquals("machine-abc", r.machineId)
        assertEquals("Home Server", r.name)
        assertEquals(
            listOf(
                "http://192.168.1.20:32400",
                "https://public.example.plex.direct:32400",
                "https://relay.example.plex.direct:8443",
            ),
            r.candidates,
        )
    }

    @Test fun accountFromServerAndPlexTv() {
        val fromServer = PlexParser.account(Fixtures.read("plex_myplex_account.json"))!!
        assertEquals("tester", fromServer.name)
        assertNull(fromServer.avatarUrl)
        val fromPlexTv = PlexParser.account(Fixtures.read("plextv_user.json"))!!
        assertEquals("Test User", fromPlexTv.name)
        assertEquals("https://plex.tv/users/u-1/avatar?c=1", fromPlexTv.avatarUrl)
    }

    @Test fun machineId() {
        assertEquals("abc", PlexParser.machineId("""{"MediaContainer":{"machineIdentifier":"abc"}}"""))
        assertNull(PlexParser.machineId("""{"MediaContainer":{}}"""))
    }

    @Test fun itemWithoutRatingKeyIsDropped() {
        val page = PlexParser.items("""{"MediaContainer":{"Metadata":[{"title":"x"},{"ratingKey":"1","title":"y"}]}}""", PLEX)
        assertEquals(listOf("1"), page.items.map { it.id })
        // the dropped row still counts as covered: pagers step past it instead of re-reading it
        assertEquals(2, page.scanned)
        assertEquals(2, page.total)
    }
}
