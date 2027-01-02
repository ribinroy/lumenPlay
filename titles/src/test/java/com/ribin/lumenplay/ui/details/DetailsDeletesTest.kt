package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.MenuId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsDeletesTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Jellyfin")
    private val show = MediaItem(plex, "s", MediaType.SERIES, "Dark", libraryId = "2")
    private val ep = MediaItem(plex, "e", MediaType.EPISODE, "Lost", seriesId = "s", seasonId = "s2", seasonNumber = 2, episodeNumber = 5)

    @Test fun aShowOffersItsShownSeason() {
        val season = DetailsDeletes.season(show, listOf(ep))!!
        assertEquals("s2", season.id)
        assertEquals(MediaType.SEASON, season.type)
        assertEquals("Dark", season.seriesTitle)
        assertEquals("2", season.libraryId)
        assertNull(DetailsDeletes.season(ep, listOf(ep)))
        val entries = DetailsDeletes.moreEntries(canFix = true, deletable = show, season = season)
        assertEquals(listOf(MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH, MenuId.DELETE, MenuId.DELETE_SEASON), entries.map { it.id })
        assertEquals(listOf("Delete show…", "Delete Season 2…"), entries.takeLast(2).map { it.label })
        assertTrue(DetailsDeletes.moreEntries(false, null, null).isEmpty())
    }

    @Test fun deletedCopiesLeaveThePageAndTheLastOneClosesIt() {
        val jm = MediaItem(jf, "jm", MediaType.MOVIE, "Dune")
        val pm = MediaItem(plex, "pm", MediaType.MOVIE, "Dune")
        val s = DetailsUiState(versions = listOf(pm, jm), selected = 1, loading = false)
        val one = DetailsDeletes.apply(s, listOf(pm))
        assertEquals(listOf(jm), one.versions)
        assertEquals(0, one.selected)
        assertFalse(one.gone)
        val none = DetailsDeletes.apply(one, listOf(jm))
        assertTrue(none.gone)

        val withEps = DetailsUiState(versions = listOf(show), episodes = listOf(ep, ep.copy(id = "e6", episodeNumber = 6)))
        assertEquals(listOf("e6"), DetailsDeletes.apply(withEps, listOf(ep)).episodes.map { it.id })
    }

    @Test fun anEpisodesOtherFileTakesItsCardOver() {
        val other = ep.copy(id = "e-4k")
        val s = DetailsUiState(versions = listOf(show), episodes = listOf(ep), episodeFiles = mapOf(ep.key to listOf(ep, other)), episodePicks = mapOf(ep.key to 0))
        val left = DetailsDeletes.apply(s, listOf(ep))
        assertEquals(listOf("e-4k"), left.episodes.map { it.id })
        assertTrue("one file: nothing to choose", left.episodeFiles.isEmpty())
    }

    @Test fun theShowPagesVersionRowFollowsTheEpisode() {
        val two = ep.copy(id = "e6", episodeNumber = 6)
        val files = listOf(two, two.copy(id = "e6b"))
        val s = DetailsUiState(versions = listOf(show), episodes = listOf(ep, two), playEpisodes = listOf(ep, two), episodeFiles = mapOf(two.key to files), episodePicks = mapOf(two.key to 1))
        assertEquals("VERSION · S2 · E5 · 1 FILE", episodeVersionLabel(s, versionEpisode(s, null)!!))
        assertEquals("VERSION · S2 · E6 · 2 AVAILABLE", episodeVersionLabel(s, versionEpisode(s, two.key)!!))
        assertEquals("e6b", s.toPlay(two).id)
        assertEquals("S2 · E6 · 2 versions", episodeSub(s, two))
        assertNull(versionEpisode(s.copy(episodeFiles = emptyMap()), two.key))
    }
}
