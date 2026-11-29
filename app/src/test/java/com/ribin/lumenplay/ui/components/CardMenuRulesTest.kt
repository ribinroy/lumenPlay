package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.core.library.Watchlist
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The card menu's entries per place / item type / server (same rules as the TV web app). */
class CardMenuRulesTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex box")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Jellyfin box")
    private val emby = Server(ServerKind.EMBY, "e", "Emby box")

    private fun item(s: Server, type: MediaType, pos: Long = 0L, played: Boolean = false, unwatched: Int? = null) =
        MediaItem(s, "1", type, "T", durationMs = 100_000L, resumePositionMs = pos, played = played, unwatchedCount = unwatched)

    private fun ids(i: MediaItem, place: MenuPlace, canWrite: Boolean = i.server.kind != ServerKind.PLEX) =
        CardMenuRules.entries(i, place, canWrite).map { it.id }

    @Test fun homeMovieOnJellyfin() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), ids(item(jf, MediaType.MOVIE), MenuPlace.HOME))
        assertEquals(
            listOf(MenuId.RESUME, MenuId.START, MenuId.DETAILS, MenuId.WATCHED),
            ids(item(jf, MediaType.MOVIE, pos = 40_000L), MenuPlace.HOME),
        )
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.UNWATCHED), ids(item(jf, MediaType.MOVIE, played = true), MenuPlace.HOME))
    }

    @Test fun plexKeepsTheDisabledReadOnlyEntry() {
        val e = CardMenuRules.entries(item(plex, MediaType.MOVIE), MenuPlace.HOME, canWrite = false)
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.READONLY), e.map { it.id })
        val ro = e.last()
        assertEquals("Mark as watched", ro.label)
        assertEquals("Plex is read-only", ro.hint)
        assertFalse(ro.enabled)
        // a played Plex title still only gets the read-only entry
        assertEquals(MenuId.READONLY, ids(item(plex, MediaType.EPISODE, played = true), MenuPlace.GRID, false).last())
    }

    @Test fun showsOnGridsDontPlayAndFollowTheirUnwatchedCount() {
        assertEquals(listOf(MenuId.DETAILS, MenuId.WATCHED), ids(item(jf, MediaType.SERIES, unwatched = 4), MenuPlace.GRID))
        assertEquals(listOf(MenuId.DETAILS, MenuId.UNWATCHED), ids(item(jf, MediaType.SERIES, unwatched = 0), MenuPlace.GRID))
        // Home: a show plays (its next episode)
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), ids(item(emby, MediaType.SERIES, unwatched = 2), MenuPlace.HOME))
    }

    @Test fun gridAndSearchEpisodesAndMovies() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), ids(item(emby, MediaType.EPISODE), MenuPlace.GRID))
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.READONLY), ids(item(plex, MediaType.MOVIE), MenuPlace.GRID, false))
    }

    @Test fun detailsEpisodeCardsHaveNoDetailsEntry() {
        assertEquals(
            listOf(MenuId.RESUME, MenuId.START, MenuId.WATCHED),
            ids(item(jf, MediaType.EPISODE, pos = 10_000L), MenuPlace.EPISODES),
        )
        assertEquals(listOf(MenuId.PLAY, MenuId.UNWATCHED), ids(item(jf, MediaType.EPISODE, played = true), MenuPlace.EPISODES))
        assertEquals(listOf(MenuId.PLAY, MenuId.READONLY), ids(item(plex, MediaType.EPISODE), MenuPlace.EPISODES, false))
    }

    @Test fun nothingToMarkWithoutWritesOrForOtherTypes() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS), ids(item(jf, MediaType.MOVIE), MenuPlace.HOME, canWrite = false))
        assertEquals(listOf(MenuId.DETAILS), ids(item(jf, MediaType.SEASON), MenuPlace.GRID))
    }

    @Test fun homeCollectionsAndWatchlistOnlyOpen() {
        assertEquals(listOf(MenuId.OPEN), ids(item(jf, MediaType.COLLECTION), MenuPlace.HOME))
        assertEquals(listOf(MenuId.OPEN), ids(item(Watchlist.SERVER, MediaType.MOVIE), MenuPlace.HOME, false))
    }
}
