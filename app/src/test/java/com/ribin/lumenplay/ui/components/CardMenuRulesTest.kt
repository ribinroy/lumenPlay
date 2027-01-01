package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.library.Watchlist
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The card menu's entries per place / item type / server (same rules as the TV web app). */
class CardMenuRulesTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex box")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Jellyfin box")
    private val emby = Server(ServerKind.EMBY, "e", "Emby box")

    private fun item(s: Server, type: MediaType, pos: Long = 0L, played: Boolean = false, unwatched: Int? = null) =
        MediaItem(s, "1", type, "T", durationMs = 100_000L, resumePositionMs = pos, played = played, unwatchedCount = unwatched)

    private fun ids(i: MediaItem, place: MenuPlace, canWrite: Boolean = true) =
        CardMenuRules.entries(i, place, canWrite).map { it.id }

    @Test fun homeMovieOnJellyfin() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), ids(item(jf, MediaType.MOVIE), MenuPlace.HOME))
        assertEquals(
            listOf(MenuId.RESUME, MenuId.START, MenuId.DETAILS, MenuId.WATCHED),
            ids(item(jf, MediaType.MOVIE, pos = 40_000L), MenuPlace.HOME),
        )
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.UNWATCHED), ids(item(jf, MediaType.MOVIE, played = true), MenuPlace.HOME))
    }

    @Test fun anEpisodeWithSeveralFilesOffersThem() {
        val e = item(jf, MediaType.EPISODE, pos = 40_000L)
        assertEquals(
            listOf(MenuId.RESUME, MenuId.START, MenuId.VERSION, MenuId.WATCHED),
            CardMenuRules.entries(e, MenuPlace.EPISODES, canWrite = true, versions = 2).map { it.id },
        )
        assertTrue(MenuId.VERSION !in CardMenuRules.entries(e, MenuPlace.EPISODES, canWrite = true, versions = 1).map { it.id })
        assertTrue(MenuId.VERSION !in CardMenuRules.entries(e, MenuPlace.HOME, canWrite = true, versions = 2).map { it.id })
    }

    @Test fun aRequestTitleOnlyOpensEverywhere() {
        val i = item(com.ribin.lumenplay.core.requests.Requests.SERVER, MediaType.MOVIE)
        MenuPlace.entries.forEach { assertEquals(listOf(MenuId.OPEN), ids(i, it)) }
        assertEquals(false, CardMenuRules.onAServer(i))
    }

    @Test fun plexHasTheWatchedEntriesToo() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), ids(item(plex, MediaType.MOVIE), MenuPlace.HOME))
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.UNWATCHED), ids(item(plex, MediaType.EPISODE, played = true), MenuPlace.GRID))
        assertEquals(listOf(MenuId.DETAILS, MenuId.UNWATCHED), ids(item(plex, MediaType.SERIES, unwatched = 0), MenuPlace.GRID))
        // a server without write access: no (disabled) entry either
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS), ids(item(plex, MediaType.MOVIE), MenuPlace.HOME, canWrite = false))
    }

    @Test fun showsOnGridsDontPlayAndFollowTheirUnwatchedCount() {
        assertEquals(listOf(MenuId.DETAILS, MenuId.WATCHED), ids(item(jf, MediaType.SERIES, unwatched = 4), MenuPlace.GRID))
        assertEquals(listOf(MenuId.DETAILS, MenuId.UNWATCHED), ids(item(jf, MediaType.SERIES, unwatched = 0), MenuPlace.GRID))
        // Home: a show plays (its next episode)
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), ids(item(emby, MediaType.SERIES, unwatched = 2), MenuPlace.HOME))
    }

    @Test fun gridAndSearchEpisodesAndMovies() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), ids(item(emby, MediaType.EPISODE), MenuPlace.GRID))
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS), ids(item(plex, MediaType.MOVIE), MenuPlace.GRID, false))
    }

    @Test fun detailsEpisodeCardsHaveNoDetailsEntry() {
        assertEquals(
            listOf(MenuId.RESUME, MenuId.START, MenuId.WATCHED),
            ids(item(jf, MediaType.EPISODE, pos = 10_000L), MenuPlace.EPISODES),
        )
        assertEquals(listOf(MenuId.PLAY, MenuId.UNWATCHED), ids(item(jf, MediaType.EPISODE, played = true), MenuPlace.EPISODES))
        assertEquals(listOf(MenuId.PLAY), ids(item(plex, MediaType.EPISODE), MenuPlace.EPISODES, false))
    }

    @Test fun nothingToMarkWithoutWritesOrForOtherTypes() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS), ids(item(jf, MediaType.MOVIE), MenuPlace.HOME, canWrite = false))
        assertEquals(listOf(MenuId.DETAILS), ids(item(jf, MediaType.SEASON), MenuPlace.GRID))
    }

    @Test fun homeCollectionsAndWatchlistOnlyOpen() {
        assertEquals(listOf(MenuId.OPEN), ids(item(jf, MediaType.COLLECTION), MenuPlace.HOME))
        assertEquals(listOf(MenuId.OPEN), ids(item(Watchlist.SERVER, MediaType.MOVIE), MenuPlace.HOME, false))
    }

    private val fix = listOf(MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH)

    private fun fixIds(i: MediaItem, place: MenuPlace, canFix: Boolean = true) =
        CardMenuRules.entries(i, place, canWrite = true, canFix = canFix).map { it.id }

    @Test fun fixMatchEntriesForMoviesAndShowsWhenAServerAllowsIt() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED) + fix, fixIds(item(plex, MediaType.MOVIE), MenuPlace.HOME))
        assertEquals(listOf(MenuId.DETAILS, MenuId.WATCHED) + fix, fixIds(item(jf, MediaType.SERIES, unwatched = 3), MenuPlace.GRID))
        assertEquals(listOf("Identify…", "Refresh metadata", "Unmatch"), CardMenuRules.FIX_MATCH.map { it.label })
        // no server lets the user change matches: hidden
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), fixIds(item(plex, MediaType.MOVIE), MenuPlace.HOME, canFix = false))
    }

    @Test fun noFixMatchForEpisodesSeasonsCollectionsOrDetailsEpisodeCards() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), fixIds(item(jf, MediaType.EPISODE), MenuPlace.GRID))
        assertEquals(listOf(MenuId.DETAILS), fixIds(item(jf, MediaType.SEASON), MenuPlace.GRID))
        assertEquals(listOf(MenuId.OPEN), fixIds(item(jf, MediaType.COLLECTION), MenuPlace.HOME))
        assertEquals(listOf(MenuId.PLAY, MenuId.WATCHED), fixIds(item(jf, MediaType.MOVIE), MenuPlace.EPISODES))
    }

    @Test fun fixEntriesMapToTheirActions() {
        assertEquals(listOf(MatchAction.IDENTIFY, MatchAction.REFRESH, MatchAction.UNMATCH), fix.map { it.matchAction })
        assertEquals(null, MenuId.PLAY.matchAction)
        assertEquals(null, MenuId.DELETE.matchAction)
    }

    private fun delIds(i: MediaItem, place: MenuPlace, canDelete: Boolean = true) =
        CardMenuRules.entries(i, place, canWrite = false, canFix = true, canDelete = canDelete).map { it.id }

    @Test fun deleteComesLastForEveryLevelWhenAllowed() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS) + fix + MenuId.DELETE, delIds(item(plex, MediaType.MOVIE), MenuPlace.HOME))
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.DELETE), delIds(item(plex, MediaType.EPISODE), MenuPlace.GRID))
        assertEquals(listOf(MenuId.DETAILS, MenuId.DELETE), delIds(item(jf, MediaType.SEASON), MenuPlace.GRID))
        // Details' own episode cards: that episode
        assertEquals(listOf(MenuId.PLAY, MenuId.DELETE), delIds(item(plex, MediaType.EPISODE), MenuPlace.EPISODES))
    }

    @Test fun noDeleteWithoutPermissionOrForCollections() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS) + fix, delIds(item(plex, MediaType.MOVIE), MenuPlace.HOME, canDelete = false))
        assertEquals(listOf(MenuId.OPEN), delIds(item(jf, MediaType.COLLECTION), MenuPlace.HOME))
    }

    private fun favIds(i: MediaItem, place: MenuPlace, favorite: Boolean?) =
        CardMenuRules.entries(i, place, canWrite = true, canFix = true, favorite = favorite).map { it.id }

    @Test fun favoritesComeAfterWatchedAndBeforeFixMatch() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED, MenuId.FAVORITE) + fix, favIds(item(plex, MediaType.MOVIE), MenuPlace.HOME, false))
        assertEquals(listOf(MenuId.DETAILS, MenuId.WATCHED, MenuId.UNFAVORITE) + fix, favIds(item(jf, MediaType.SERIES, unwatched = 3), MenuPlace.GRID, true))
        val labels = CardMenuRules.entries(item(emby, MediaType.MOVIE), MenuPlace.GRID, true, favorite = true).map { it.label }
        assertTrue("Remove from favorites" in labels)
        assertTrue("Add to favorites" in CardMenuRules.entries(item(emby, MediaType.MOVIE), MenuPlace.GRID, true, favorite = false).map { it.label })
    }

    @Test fun noFavoriteEntryWhenOffOrForEpisodesSeasonsAndWatchlistOnlyTitles() {
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED) + fix, favIds(item(plex, MediaType.MOVIE), MenuPlace.HOME, null))
        assertEquals(listOf(MenuId.PLAY, MenuId.DETAILS, MenuId.WATCHED), favIds(item(jf, MediaType.EPISODE), MenuPlace.GRID, false))
        assertEquals(listOf(MenuId.DETAILS), favIds(item(jf, MediaType.SEASON), MenuPlace.GRID, false))
        val wl = MediaItem(Watchlist.SERVER, "w", MediaType.MOVIE, "W")
        assertEquals(listOf(MenuId.OPEN), favIds(wl, MenuPlace.HOME, false))
    }
}
