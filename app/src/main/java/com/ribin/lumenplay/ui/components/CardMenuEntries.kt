package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.core.library.Watchlist
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind

/**
 * Where a long-pressed card is:
 * - [HOME]: Home rows — everything plays (a show: the player picks its next episode);
 * - [GRID]: Movies / Shows grids and Search results — only movies and episodes play;
 * - [EPISODES]: Details' episode cards — no "Details" (that is the page you are on).
 */
enum class MenuPlace { HOME, GRID, EPISODES }

/** What a card-menu entry does (the screen maps it to its action). */
enum class MenuId { RESUME, PLAY, START, DETAILS, OPEN, WATCHED, UNWATCHED, READONLY }

/** One entry of the card menu, before the screen attaches its action. */
data class MenuEntry(val id: MenuId, val label: String, val hint: String? = null, val enabled: Boolean = true)

/**
 * The card menu's entries — the same rules as the TV web app (`tv/web/src/ui/cardMenu.ts`):
 * - Resume (in progress, not watched) or Play; Play from start when resumable;
 * - Details (not on Details' own episode cards);
 * - Plex (read-only): "Mark as watched · Plex is read-only", disabled;
 * - Jellyfin / Emby: Mark as watched, or Mark as unwatched when the item is played / a show
 *   with no unwatched episodes left (movies, episodes and shows).
 *
 * On Home, collections and Watchlist titles that aren't on a server have nothing to play or
 * mark: they get "Open" only. [canWrite] = the item's server takes writes (`StoredServers.writable`).
 */
object CardMenuRules {
    fun entries(item: MediaItem, place: MenuPlace, canWrite: Boolean): List<MenuEntry> {
        if (place == MenuPlace.HOME && !onAServer(item)) return listOf(MenuEntry(MenuId.OPEN, "Open"))
        val resumable = item.resumePositionMs > 0L && !item.played
        val playable = place == MenuPlace.HOME || item.type == MediaType.MOVIE || item.type == MediaType.EPISODE
        return buildList {
            if (playable) {
                add(if (resumable) MenuEntry(MenuId.RESUME, "Resume") else MenuEntry(MenuId.PLAY, "Play"))
                if (resumable) add(MenuEntry(MenuId.START, "Play from start"))
            }
            if (place != MenuPlace.EPISODES) add(MenuEntry(MenuId.DETAILS, "Details"))
            if (item.server.kind == ServerKind.PLEX) {
                if (!canWrite) add(MenuEntry(MenuId.READONLY, "Mark as watched", hint = "Plex is read-only", enabled = false))
            } else if (canWrite && item.type in MARKABLE) {
                add(
                    if (WatchedEdit.isWatched(item)) MenuEntry(MenuId.UNWATCHED, "Mark as unwatched")
                    else MenuEntry(MenuId.WATCHED, "Mark as watched"),
                )
            }
        }
    }

    /** A real title on a server (not a collection, not a Watchlist entry missing from the library). */
    private fun onAServer(item: MediaItem): Boolean =
        item.type != MediaType.COLLECTION && item.server.id != Watchlist.SERVER.id

    private val MARKABLE = setOf(MediaType.MOVIE, MediaType.EPISODE, MediaType.SERIES)

    /** The short notice after a write the server refused (same copy as the TV web app). */
    const val WRITE_FAILED = "Couldn't update the server. Try again."
}

/** [entries] as menu options; [onPick] runs for the picked entry's id. */
fun menuOptions(entries: List<MenuEntry>, onPick: (MenuId) -> Unit): List<MenuOption> =
    entries.map { e -> MenuOption(e.label, e.hint, e.enabled) { onPick(e.id) } }
