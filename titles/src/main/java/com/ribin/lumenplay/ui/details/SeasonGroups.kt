package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.playback.PlayableFiles

/**
 * The seasons a Details page has loaded, each episode with every library entry of it
 * ([PlayableFiles.pair]). Kept per server and season id: a show on two servers has two "season 1"s,
 * and after a switch the other server's episodes must not come up (they play, are marked watched
 * and deleted there). Deleted entries are taken out on the way out, so an episode stays as long as
 * one of its files does. Thread-safe.
 */
class SeasonGroups {
    private class Season(val raw: List<MediaItem>, val groups: List<List<MediaItem>>)

    private val seasons = HashMap<String, Season>()

    private fun key(server: Server, seasonId: String) = "${server.key}:$seasonId"

    /** A season as its server lists it ([raw]), with [others] = the same season of the show's other copies. [page]: an episode's page, its own entry stands for it. */
    fun put(server: Server, seasonId: String, raw: List<MediaItem>, others: List<List<MediaItem>> = emptyList(), page: MediaItem? = null) {
        val groups = PlayableFiles.pair(listOf(raw) + others).map { g -> g.sortedBy { it.key != page?.key } }
        synchronized(seasons) { seasons[key(server, seasonId)] = Season(raw, groups) }
    }

    /** The season's own episodes as its server lists them (two files may be two episodes there); null = not loaded. */
    fun raw(server: Server, seasonId: String): List<MediaItem>? = synchronized(seasons) { seasons[key(server, seasonId)]?.raw }

    /** Each episode's entries without the [deleted] ones; null = not loaded. */
    fun groups(server: Server, seasonId: String, deleted: List<MediaItem>): List<List<MediaItem>>? =
        synchronized(seasons) { seasons[key(server, seasonId)]?.groups }
            ?.map { g -> g.filterNot { DeleteEdit.gone(deleted, it) } }?.filter { it.isNotEmpty() }

    /** One card per episode: its first entry, as the one played last left it, knowing how many files the episode has. */
    fun cards(server: Server, seasonId: String, deleted: List<MediaItem>): List<MediaItem>? = groups(server, seasonId, deleted)
        ?.map { g -> PlayableFiles.shown(g).copy(fileCount = if (g.size == 1) g[0].fileCount else g.sumOf { PlayableFiles.count(it) }) }

    /** A change to the episodes (marked watched) in every season. */
    fun edit(change: (MediaItem) -> MediaItem) = synchronized(seasons) {
        seasons.replaceAll { _, s -> Season(s.raw.map(change), s.groups.map { it.map(change) }) }
    }

    companion object {
        /** The season an item's page shows when it has no tabs. */
        fun seasonOf(item: MediaItem, tab: String?): String? = tab ?: item.seasonId.takeIf { item.type == MediaType.EPISODE }
    }
}
