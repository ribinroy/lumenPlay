package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.core.library.EpisodeCell
import com.ribin.lumenplay.core.library.MissingEpisodes
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.DisplaySettings
import com.ribin.lumenplay.data.demo.DemoCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Details' missing / upcoming cards: the demo's two, and that Play / Delete never see them. */
class MissingEpisodesUiTest {
    private val show = DemoCatalog.data.getValue(ServerKind.JELLYFIN).shows.first { it.title == "Fable & Fern" }
    private val season = "${show.id}-s1"
    private val real = DemoCatalog.data.getValue(ServerKind.JELLYFIN).episodes.getValue(season)
    private val missing = DemoCatalog.missingEpisodes(ServerKind.JELLYFIN, season)

    @Test fun demoHasOneMissingAndOneUpcomingRelativeToToday() {
        val now = System.currentTimeMillis()
        assertEquals(listOf(11, 12), missing.map { it.episodeNumber })
        assertEquals(listOf(false, true), missing.map { MissingEpisodes.air(it.premiere, now).upcoming })
        assertEquals(LocalDate.now().plusDays(9), MissingEpisodes.air(missing[1].premiere, now).date)
        assertEquals("S1 · E11 · Not on your server", MissingText.cardSub(missing[0]))
        assertTrue(DemoCatalog.missingEpisodes(ServerKind.PLEX, season).isEmpty())
    }

    @Test fun playNeverPicksOne() {
        val watched = real.map { it.copy(played = true, resumePositionMs = 0L) }
        val ui = DetailsUiState(versions = listOf(show), episodes = watched, playEpisodes = watched, missing = missing)
        assertEquals(real.first().id, ui.playTarget?.id)
        val row = MissingEpisodes.row(ui.episodes, ui.missing)
        assertEquals(real.map { it.key } + missing.map { it.key }, row.map { it.key })
        assertTrue(row.takeLast(2).all { it is EpisodeCell.Missing })
        // only missing ones: nothing to play, no season to delete
        val none = ui.copy(episodes = emptyList(), playEpisodes = emptyList())
        assertNull(none.playTarget)
        assertNull(DetailsDeletes.season(show, none.episodes))
    }

    @Test fun thePlayersEpisodesDontHoldThem() {
        val all = DemoCatalog.showEpisodes(real.first())
        assertEquals(10, all.size)
        assertTrue(all.all { it.type == MediaType.EPISODE })
        assertFalse(all.any { e -> missing.any { it.id == e.id } })
    }

    @Test fun summariesHiddenApplyToTheSheet() {
        assertEquals(missing[0].overview, MissingText.body(missing[0], DisplaySettings()))
        assertNull(MissingText.body(missing[0], DisplaySettings(hideUnwatchedSummaries = true)))
    }
}
