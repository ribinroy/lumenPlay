package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * Details' season tabs (a show / an episode with more than one season): the show's seasons in
 * order — numbered ones first, then Specials (season 0), then unnumbered ones — one per id, and
 * the tab the page opens on. One season (or none) = no tabs: the row keeps its plain label.
 * The web app ports this (tv/web/src/seasonTabs.ts); spec/cases/season-tabs.json binds both.
 */
object SeasonTabs {
    const val SPECIALS = 0

    data class Tab(
        /** The season's id on its server (its episodes are its children). */
        val id: String,
        val number: Int?,
        val label: String,
        /** Something in it is still to watch. */
        val unwatched: Boolean,
    )

    /** A show's children (seasons among them) → its tabs, in series order. */
    fun tabs(children: List<MediaItem>): List<Tab> {
        val seen = HashSet<String>()
        return children.filter { it.type == MediaType.SEASON && seen.add(it.id) }
            .map { Tab(it.id, it.seasonNumber, label(it.seasonNumber, it.title), !it.played && (it.unwatchedCount ?: 0) > 0) }
            .let(::ordered)
    }

    /** [tabs] in series order (stable within a group). */
    fun ordered(tabs: List<Tab>): List<Tab> = tabs.sortedWith(compareBy({ group(it.number) }, { it.number ?: 0 }))

    fun label(number: Int?, title: String?): String = when (number) {
        null -> title?.trim()?.takeIf { it.isNotEmpty() } ?: "Season"
        SPECIALS -> "Specials"
        else -> "Season $number"
    }

    /**
     * The tab the page opens on: an episode's own season (by id, else by number); a show's first
     * regular season with something left to watch; else the first tab. -1 = no tabs.
     */
    fun initial(tabs: List<Tab>, item: MediaItem): Int {
        if (tabs.isEmpty()) return -1
        if (item.type == MediaType.EPISODE) {
            val byId = item.seasonId?.let { id -> tabs.indexOfFirst { it.id == id } } ?: -1
            if (byId >= 0) return byId
            val byNumber = item.seasonNumber?.let { n -> tabs.indexOfFirst { it.number == n } } ?: -1
            return byNumber.coerceAtLeast(0)
        }
        return tabs.indexOfFirst { it.unwatched && it.number != SPECIALS && it.number != null }.takeIf { it >= 0 } ?: 0
    }

    /**
     * [initial], checked against the seasons' real [episodes] (null = the server failed): a server
     * set to display missing episodes counts them as unwatched, and lists seasons it has nothing
     * of. A show never opens on a season without episodes, nor on a watched one while another has
     * something left.
     */
    suspend fun opened(tabs: List<Tab>, item: MediaItem, episodes: suspend (Tab) -> List<MediaItem>?): Int {
        val left = tabs.toMutableList()
        var at = initial(left, item)
        if (item.type == MediaType.EPISODE) return at
        while (at >= 0) {
            val eps = episodes(tabs[at]) ?: return at
            if (eps.any { !it.played }) return at
            if (!left[at].unwatched) break
            left[at] = left[at].copy(unwatched = false)
            at = initial(left, item)
        }
        return tabs.indexOfFirst { t -> episodes(t)?.isNotEmpty() ?: true }.coerceAtLeast(minOf(0, tabs.lastIndex))
    }

    /**
     * What a show's Play plays, out of [episodes] — the season the page opened on ([initial]: the
     * first regular season with something left, so Specials are skipped): the episode in progress,
     * else the first unwatched one, else the first. Null = no episodes.
     */
    fun playTarget(episodes: List<MediaItem>): MediaItem? =
        episodes.firstOrNull { HomeRowsBuilder.isInProgress(it) }
            ?: episodes.firstOrNull { !it.played } ?: episodes.firstOrNull()

    /** Tabs are shown only for more than one season. */
    fun show(tabs: List<Tab>): Boolean = tabs.size > 1

    private fun group(n: Int?) = when (n) { null -> 2; SPECIALS -> 1; else -> 0 }
}
