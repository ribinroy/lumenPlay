package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.core.library.SeasonTabs
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Details' season tabs: Play keeps to the season the page opened on; deletes reach it too. */
class DetailsSeasonsTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex")
    private val show = MediaItem(plex, "s", MediaType.SERIES, "Dark")
    private fun ep(id: String, season: Int, n: Int, played: Boolean = false) =
        MediaItem(plex, id, MediaType.EPISODE, "Ep $id", seriesId = "s", seasonId = "s$season", seasonNumber = season, episodeNumber = n, played = played)
    private val tabs = listOf(SeasonTabs.Tab("s1", 1, "Season 1", false), SeasonTabs.Tab("s2", 2, "Season 2", true))
    private val s2 = listOf(ep("b1", 2, 1, played = true), ep("b2", 2, 2))
    private val s1 = listOf(ep("a1", 1, 1, played = true), ep("a2", 1, 2, played = true))

    @Test fun playStaysOnTheOpeningSeasonWhileAnotherTabIsShown() {
        val opened = DetailsUiState(versions = listOf(show), seasons = tabs, seasonIndex = 1, playSeasonIndex = 1, episodes = s2, playEpisodes = s2)
        assertTrue(opened.seasonTabs)
        assertEquals("b2", opened.playTarget?.id)
        // Season 1 shown (all watched): Play still offers S2·E2, not S1·E1
        val other = opened.copy(seasonIndex = 0, episodes = s1)
        assertEquals("b2", other.playTarget?.id)
        // loading: the row is empty, Play unchanged
        assertEquals("b2", other.copy(episodes = emptyList(), episodesLoading = true).playTarget?.id)
    }

    @Test fun oneSeasonHasNoTabs() {
        assertFalse(DetailsUiState(versions = listOf(show), seasons = tabs.take(1), seasonIndex = 0, playSeasonIndex = 0).seasonTabs)
    }

    @Test fun aDeletedEpisodeLeavesPlaysSeasonToo() {
        val s = DetailsUiState(versions = listOf(show), seasons = tabs, seasonIndex = 0, playSeasonIndex = 1, episodes = s1, playEpisodes = s2)
        val after = DetailsDeletes.apply(s, listOf(s2[1]))
        assertEquals(listOf("b1"), after.playEpisodes.map { it.id })
        assertEquals(s1, after.episodes)
    }
}
