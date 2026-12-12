package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * The player's episode shelf (Down from the controls while an episode plays): which episodes it
 * shows and where its season labels go. Pure; the web app's `src/episodeShelf.ts` is its port,
 * and both replay `spec/cases/episode-shelf.json`.
 *
 * The row is the show's episodes in series order (season, then episode number), across seasons,
 * with the playing one where it falls ([Cards.playing]: highlighted, focused on open). Specials
 * (season 0) stay out — Up Next never reaches them either — unless a special is what's playing:
 * then they're in too (season 0 sorts first). A long show keeps a window around the playing one:
 * up to [MAX_BEFORE] before it, the rest after, [MAX_CARDS] in all.
 */
object EpisodeShelf {
    /** At most this many cards (the playing one included): a long-running show stays light. */
    const val MAX_CARDS = 50

    /** At most this many cards before the playing one (the rest of the window comes after it). */
    const val MAX_BEFORE = 15

    const val SPECIALS = 0

    /** The row: [cards] in series order, [playing] = the playing episode's index in it. */
    data class Cards(val cards: List<MediaItem>, val playing: Int)

    /**
     * The show's episodes from [episodes] (any order, any server listing: seasons and duplicates
     * are dropped) with [current] (as given: the player's own item, e.g. with its live position)
     * in its place. Found by id, else by its season + episode number; not found, it goes in where
     * its numbers put it (without numbers: alone). At most [limit] cards around it.
     */
    fun order(episodes: List<MediaItem>, current: MediaItem, limit: Int = MAX_CARDS): Cards {
        val withSpecials = current.seasonNumber == SPECIALS
        val seen = HashSet<String>()
        val eps = episodes
            .filter { it.type == MediaType.EPISODE && (withSpecials || it.seasonNumber != SPECIALS) && seen.add(it.id) }
            .sortedWith(SERIES_ORDER) // stable: ties keep the server's order
        var at = eps.indexOfFirst { it.id == current.id }
        if (at < 0 && current.seasonNumber != null && current.episodeNumber != null) {
            at = eps.indexOfFirst { it.seasonNumber == current.seasonNumber && it.episodeNumber == current.episodeNumber }
        }
        val all: List<MediaItem>
        val playing: Int
        when {
            at >= 0 -> { all = eps.toMutableList().also { it[at] = current }; playing = at }
            current.seasonNumber == null || current.episodeNumber == null -> { all = listOf(current); playing = 0 }
            else -> {
                val ins = eps.indexOfFirst { after(it, current) }.let { if (it < 0) eps.size else it }
                all = eps.subList(0, ins) + current + eps.subList(ins, eps.size)
                playing = ins
            }
        }
        // the window: up to MAX_BEFORE before the playing one, the rest after; near the end of
        // the show the window slides back so it stays full
        val n = limit.coerceAtLeast(1)
        var from = (playing - minOf(MAX_BEFORE, n - 1)).coerceAtLeast(0)
        val end = minOf(all.size, from + n)
        from = (end - n).coerceIn(0, from)
        return Cards(all.subList(from, end), playing - from)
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
