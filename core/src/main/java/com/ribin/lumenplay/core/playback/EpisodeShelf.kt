package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * The player's episode shelf (Down from the controls while an episode plays): which episodes it
 * shows and where its season labels go. Pure; the web app's `src/episodeShelf.ts` is its port,
 * and both replay `spec/cases/episode-shelf.json`.
 *
 * The row starts at the playing episode and continues with the ones after it in series order
 * (season, then episode number), across season ends. Specials (season 0) stay out — Up Next
 * never reaches them either — unless a special is what's playing: then the specials after it
 * come first, then season 1 on.
 */
object EpisodeShelf {
    /** At most this many cards (the playing one included): a long-running show stays light. */
    const val MAX_CARDS = 50

    const val SPECIALS = 0

    /**
     * [current] (as given: the player's own item, e.g. with its live position) followed by the
     * episodes after it from [episodes] (any order, any server listing: seasons and duplicates
     * are dropped). Found by id, else by its season + episode number; not found at all, the
     * episodes numbered after it follow.
     */
    fun order(episodes: List<MediaItem>, current: MediaItem, limit: Int = MAX_CARDS): List<MediaItem> {
        val withSpecials = current.seasonNumber == SPECIALS
        val seen = HashSet<String>()
        val eps = episodes
            .filter { it.type == MediaType.EPISODE && (withSpecials || it.seasonNumber != SPECIALS) && seen.add(it.id) }
            .sortedWith(SERIES_ORDER) // stable: ties keep the server's order
        var at = eps.indexOfFirst { it.id == current.id }
        if (at < 0 && current.seasonNumber != null && current.episodeNumber != null) {
            at = eps.indexOfFirst { it.seasonNumber == current.seasonNumber && it.episodeNumber == current.episodeNumber }
        }
        val following = if (at >= 0) eps.drop(at + 1) else eps.filter { after(it, current) }
        return (listOf(current) + following).take(limit.coerceAtLeast(1))
    }

    /** Per card: its season's name where a season starts in the row (the first card too), else null. */
    fun seasonLabels(cards: List<MediaItem>): List<String?> = cards.mapIndexed { i, e ->
        if (i > 0 && e.seasonNumber == cards[i - 1].seasonNumber) null else seasonName(e.seasonNumber)
    }

    fun seasonName(season: Int?): String? = when (season) {
        null -> null
        SPECIALS -> "Specials"
        else -> "Season $season"
    }

    /** Season, then episode number; unnumbered ones last. */
    private val SERIES_ORDER = compareBy<MediaItem>({ it.seasonNumber ?: Int.MAX_VALUE }, { it.episodeNumber ?: Int.MAX_VALUE })

    private fun after(e: MediaItem, current: MediaItem): Boolean {
        val s = current.seasonNumber ?: return false
        val es = e.seasonNumber ?: return false
        if (es != s) return es > s
        val n = current.episodeNumber ?: return false
        return (e.episodeNumber ?: return false) > n
    }
}
