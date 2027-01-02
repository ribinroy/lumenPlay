package com.ribin.lumenplay.ui.together

import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.watch.GroupLink
import com.ribin.lumenplay.core.watch.OpenGroup
import com.ribin.lumenplay.core.watch.TogetherState
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.together.AppTogether
import com.ribin.lumenplay.ui.details.DetailsUiState

/** A row of the player's sheet: a member ([pick] null, no focus) or something to do. */
data class TogetherRow(val label: String, val tag: String? = null, val pick: (() -> Unit)? = null)

/** What the screens say and offer (web home.ts / details.ts / playerTogether.ts). Pure. */
object TogetherRules {
    const val START = "Start a group"
    const val LEAVE = "Leave the group"
    const val HINT = "Play, pause and seek for everyone in the group. Others join from LumenPlay or a Jellyfin app."

    data class Banner(val title: String, val body: String, val button: String)

    /** Home's banner: a group is open (or: in one that has no title yet); null = nothing to say. */
    fun banner(s: TogetherState): Banner? {
        if (s.active) return if (s.idle) Banner(s.name.ifBlank { WatchTogether.TITLE }, WatchTogether.IDLE, "Leave") else null
        val g = s.groups.firstOrNull()?.info ?: return null
        return if (s.groups.size > 1) Banner(WatchTogether.TITLE, "${s.groups.size} groups are open", "Show")
        else Banner(g.name.ifBlank { WatchTogether.TITLE }, "Watching together: ${g.people.joinToString(", ")}", "Join")
    }

    /**
     * Details: the Jellyfin copy to play (a show: of the episode Play would start), whichever copy
     * is shown; null = no button.
     */
    fun target(ui: DetailsUiState, s: TogetherState): MediaItem? {
        val t = ui.playTarget?.let(ui::toPlay) ?: return null
        val copies = if (ui.item?.type == MediaType.SERIES && t.type == MediaType.EPISODE) {
            ui.episodesElsewhere.filter { PlayableFiles.sameNumber(it, t) }
        } else ui.versions
        return s.offer(listOf(t) + copies)
    }

    fun startAt(item: MediaItem): Long = if (HomeRowsBuilder.isInProgress(item)) item.resumePositionMs else 0L

    /** Details with groups open: start one, or join one of them. */
    fun detailsRows(t: AppTogether, s: TogetherState, copy: MediaItem): List<TogetherRow> =
        listOfNotNull(TogetherRow(START) { t.start(copy, startAt(copy)) }.takeIf { s.mayCreate(copy.server.id) }) + joinRows(t, s, copy.server.id)

    fun joinLabel(g: OpenGroup) = "Join ${g.info.name}"

    /** The player's chip. */
    fun chip(s: TogetherState): String = when (s.link) {
        GroupLink.STARTING -> "Starting…"
        GroupLink.RECONNECTING -> "Reconnecting…"
        GroupLink.ON -> WatchTogether.watching(s.people.size)
        GroupLink.OFF -> "Together"
    }

    /** The player's sheet for [item]: who's here + leave, or start / join. */
    fun rows(s: TogetherState, item: MediaItem?, hub: WatchTogether, startMs: () -> Long): List<TogetherRow> {
        if (s.active) return s.people.map { TogetherRow(it) } + TogetherRow(LEAVE) { hub.leave(WatchTogether.LEFT) }
        val m = item?.takeIf { s.offer(listOf(it)) != null } ?: return emptyList()
        return listOfNotNull(TogetherRow(START) { hub.create(m, startMs) }.takeIf { s.mayCreate(m.server.id) }) +
            s.groupsOn(m.server.id).map { g -> TogetherRow(joinLabel(g), WatchTogether.watching(g.info.people.size)) { hub.join(g) } }
    }
}
