package com.ribin.lumenplay.ui.components

import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.Composable
import com.ribin.lumenplay.data.VersionChoices
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import com.ribin.lumenplay.core.delete.DeletePlanner
import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.identify.MatchPlanner
import com.ribin.lumenplay.core.library.Watchlist
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.requests.fromRequests

/**
 * Where a long-pressed card is:
 * - [HOME]: Home rows — everything plays (a show: the player picks its next episode);
 * - [GRID]: Movies / Shows grids and Search results — only movies and episodes play;
 * - [EPISODES]: Details' episode cards — no "Details" (that is the page you are on).
 */
enum class MenuPlace { HOME, GRID, EPISODES }

/** What a card-menu entry does (the screen maps it to its action). */
enum class MenuId { RESUME, PLAY, START, VERSION, DETAILS, OPEN, WATCHED, UNWATCHED, FAVORITE, UNFAVORITE, IDENTIFY, REFRESH, UNMATCH, DELETE, DELETE_SEASON;
    /** The Fix Match action behind this entry, if it is one. */
    val matchAction: MatchAction?
        get() = when (this) {
            IDENTIFY -> MatchAction.IDENTIFY
            REFRESH -> MatchAction.REFRESH
            UNMATCH -> MatchAction.UNMATCH
            else -> null
        }
}

/** One entry of the card menu, before the screen attaches its action. */
data class MenuEntry(val id: MenuId, val label: String, val hint: String? = null, val enabled: Boolean = true)

/**
 * The card menu's entries — the same rules as the TV web app (`tv/web/src/ui/cardMenu.ts`):
 * - Resume (in progress, not watched) or Play; Play from start when resumable;
 * - Choose version… on Details' episode cards, when the episode has several files;
 * - Details (not on Details' own episode cards);
 * - Mark as watched, or Mark as unwatched when the item is played / a show with no unwatched
 *   episodes left (movies, episodes and shows; Plex, Jellyfin and Emby) — written to every
 *   server that has the title ([com.ribin.lumenplay.data.WatchedWrites]).
 * - Add to / Remove from favorites for movies and shows on a server, when favorites are on
 *   ([favorite] = the title's ♡ state, null = no entry; see `FavoritesUi.state`) — written to
 *   every participating server that has the title ([com.ribin.lumenplay.data.Favorites]).
 * - Identify… · Refresh metadata · Unmatch for movies and shows, when [canFix] (a server that
 *   has the title lets the user change matches) — not on Details' own episode cards (Details
 *   has them under "More").
 *
 * - Delete… last, when [canDelete] (admins only: a server that has this copy lets the user
 *   delete there, see MediaDeletes) — movies, shows, seasons and episodes, Details' own
 *   episode cards included (that episode).
 *
 * On Home, collections and Watchlist titles that aren't on a server have nothing to play or
 * mark: they get "Open" only (titles from the request server everywhere). [canWrite] = the item's server takes writes (`StoredServers.writable`).
 */
object CardMenuRules {
    fun entries(
        item: MediaItem, place: MenuPlace, canWrite: Boolean, canFix: Boolean = false, canDelete: Boolean = false,
        favorite: Boolean? = null,
        /** Details' episode cards: how many files the episode has. */
        versions: Int = 1,
    ): List<MenuEntry> {
        if (item.fromRequests || place == MenuPlace.HOME && !onAServer(item)) return listOf(MenuEntry(MenuId.OPEN, "Open"))
        val resumable = HomeRowsBuilder.isInProgress(item)
        val playable = place == MenuPlace.HOME || item.type == MediaType.MOVIE || item.type == MediaType.EPISODE
        return buildList {
            if (playable) {
                add(if (resumable) MenuEntry(MenuId.RESUME, "Resume") else MenuEntry(MenuId.PLAY, "Play"))
                if (resumable) add(MenuEntry(MenuId.START, "Play from start"))
            }
            if (place == MenuPlace.EPISODES && versions > 1) add(MenuEntry(MenuId.VERSION, "Choose version…"))
            if (place != MenuPlace.EPISODES) add(MenuEntry(MenuId.DETAILS, "Details"))
            if (canWrite && item.type in MARKABLE) {
                add(
                    if (WatchedEdit.isWatched(item)) MenuEntry(MenuId.UNWATCHED, "Mark as unwatched")
                    else MenuEntry(MenuId.WATCHED, "Mark as watched"),
                )
            }
            if (favorite != null && FavoritesPlan.favoritable(item.type)) {
                add(if (favorite) MenuEntry(MenuId.UNFAVORITE, FavoritesPlan.REMOVE) else MenuEntry(MenuId.FAVORITE, FavoritesPlan.ADD))
            }
            if (canFix && place != MenuPlace.EPISODES && MatchPlanner.identifiable(item.type)) addAll(FIX_MATCH)
            if (canDelete && DeletePlanner.deletable(item.type)) add(DELETE)
        }
    }

    /** Fix Match entries — the same three as Details' "More" menu. */
    val FIX_MATCH = listOf(
        MenuEntry(MenuId.IDENTIFY, "Identify…"),
        MenuEntry(MenuId.REFRESH, "Refresh metadata"),
        MenuEntry(MenuId.UNMATCH, "Unmatch"),
    )

    /** Delete… (opens the pick-servers sheet; nothing is deleted without the held confirm). */
    val DELETE = MenuEntry(MenuId.DELETE, "Delete…")

    /** A real title on a server (not a collection, not a Watchlist entry missing from the library). */
    /** A title that can play straight away: not a collection, not a Watchlist title in no library. */
    fun onAServer(item: MediaItem): Boolean =
        item.type != MediaType.COLLECTION && item.server.id != Watchlist.SERVER.id && !item.fromRequests

    private val MARKABLE = setOf(MediaType.MOVIE, MediaType.EPISODE, MediaType.SERIES)

    /** The short notice after a write the server refused (same copy as the TV web app). */
    const val WRITE_FAILED = "Couldn't update the server. Try again."
}

/** [entries] as menu options; [onPick] runs for the picked entry's id. */
fun menuOptions(entries: List<MenuEntry>, onPick: (MenuId) -> Unit): List<MenuOption> =
    entries.map { e -> MenuOption(e.label, e.hint, e.enabled) { onPick(e.id) } }

/** The remembered / default file choice, for a card's Play ([VersionChoices.cardCopy]). */
@Composable
internal fun versionChoices(): VersionChoices {
    val app = LocalContext.current.applicationContext as LumenPlayApp
    return app.graph.versionChoices
}
