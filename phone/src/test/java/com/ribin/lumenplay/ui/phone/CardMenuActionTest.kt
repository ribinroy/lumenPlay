package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.MenuId
import org.junit.Assert.assertEquals
import org.junit.Test

/** The phone card menu maps every TV card-menu entry to the same action as the TV screens. */
class CardMenuActionTest {
    private val item = MediaItem(
        Server(ServerKind.JELLYFIN, "j", "Jellyfin box"), "1", MediaType.MOVIE, "T",
        durationMs = 100_000L, resumePositionMs = 40_000L,
    )

    @Test fun playEntries() {
        assertEquals(CardMenuAction.Play(item, 40_000L), CardMenuAction.of(MenuId.RESUME, item))
        assertEquals(CardMenuAction.Play(item, 0L), CardMenuAction.of(MenuId.PLAY, item))
        assertEquals(CardMenuAction.Play(item, 0L), CardMenuAction.of(MenuId.START, item))
    }

    @Test fun detailsAndOpen() {
        assertEquals(CardMenuAction.Open, CardMenuAction.of(MenuId.DETAILS, item))
        assertEquals(CardMenuAction.Open, CardMenuAction.of(MenuId.OPEN, item))
    }

    @Test fun watched() {
        assertEquals(CardMenuAction.SetWatched(item, true), CardMenuAction.of(MenuId.WATCHED, item))
        assertEquals(CardMenuAction.SetWatched(item, false), CardMenuAction.of(MenuId.UNWATCHED, item))
    }

    @Test fun fixMatch() {
        assertEquals(CardMenuAction.Fix(MatchAction.IDENTIFY), CardMenuAction.of(MenuId.IDENTIFY, item))
        assertEquals(CardMenuAction.Fix(MatchAction.REFRESH), CardMenuAction.of(MenuId.REFRESH, item))
        assertEquals(CardMenuAction.Fix(MatchAction.UNMATCH), CardMenuAction.of(MenuId.UNMATCH, item))
    }

    @Test fun favorites() {
        assertEquals(CardMenuAction.SetFavorite(true), CardMenuAction.of(MenuId.FAVORITE, item))
        assertEquals(CardMenuAction.SetFavorite(false), CardMenuAction.of(MenuId.UNFAVORITE, item))
    }

    @Test fun delete() {
        assertEquals(CardMenuAction.Delete, CardMenuAction.of(MenuId.DELETE, item))
        assertEquals(CardMenuAction.Delete, CardMenuAction.of(MenuId.DELETE_SEASON, item))
    }

    @Test fun everyEntryHasAnAction() {
        MenuId.entries.forEach { CardMenuAction.of(it, item) }
    }
}
