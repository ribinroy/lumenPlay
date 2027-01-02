package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.kids.KidsFilter
import com.ribin.lumenplay.core.kids.KidsRating
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.Serializable

enum class WatchFilter(val id: String, val label: String) { UNWATCHED("unwatched", "Unwatched"), IN_PROGRESS("in_progress", "In progress") }

/**
 * The Movies / Shows filters besides library and genre (spec/cases/library-filters.json, shared
 * with the web app's libraryFilters.ts). They combine, and ONE copy of a title has to meet all of
 * them; the watched state alone is the title's: watched on any server = watched, so neither
 * Unwatched nor In progress shows it ([LibraryPager]'s `watched`). A show is watched when no
 * episode is left, in progress once one is watched; it is 4K / HDR when an episode is.
 */
data class LibraryFilters(
    val watch: WatchFilter? = null,
    val uhd: Boolean = false,
    val hdr: Boolean = false,
    /** First year of a decade; [OLDER] = everything before [FIRST_DECADE]. */
    val decade: Int? = null,
    /** One year of [decade]. */
    val year: Int? = null,
    /** Rated for this age or younger, whatever the country ([KidsRating]); unrated titles never are. */
    val maxAge: Int? = null,
) : Serializable {
    val isEmpty: Boolean get() = this == NONE

    fun years(): IntRange? = when {
        year != null -> year..year
        decade == null -> null
        decade == OLDER -> FIRST_YEAR until FIRST_DECADE
        else -> decade..decade + 9
    }

    /** What is on, in the sheet's order: "Unwatched", "4K", "2010s", "Up to 12". */
    fun words(): List<String> = listOfNotNull(
        watch?.label, "4K".takeIf { uhd }, "HDR".takeIf { hdr },
        year?.toString() ?: decade?.let(::decadeLabel), maxAge?.let(KidsFilter::ageLabel),
    )

    /** [item] (one copy) meets the filters it can be judged by itself; picture: only with [picture]. */
    fun matches(item: MediaItem, picture: Boolean = true): Boolean {
        when (watch) {
            WatchFilter.UNWATCHED -> if (isWatched(item)) return false
            WatchFilter.IN_PROGRESS -> if (!inProgress(item)) return false
            null -> Unit
        }
        years()?.let { range -> if (item.year == null || item.year !in range) return false }
        if (maxAge != null && (KidsRating.minAge(item.contentRating) ?: return false) > maxAge) return false
        // one file has to be both (4K beside an HDR 1080p file isn't "4K HDR")
        return !picture || (!uhd && !hdr) || item.versions.any { (!uhd || it.resolution == "4K") && (!hdr || it.hdr != null) }
    }

    /** The server's rating labels (any country's) that [maxAge] lets through. */
    fun ratings(labels: List<String>): List<String> = labels.filter { l -> maxAge != null && (KidsRating.minAge(l) ?: Int.MAX_VALUE) <= maxAge }

    /** Plex's own filters (`/library/sections/{id}/all`), fields of a show's episodes scoped `episode.`; the rating comes from [ratings]. */
    fun plexParams(shows: Boolean): Map<String, String> = buildMap {
        val of = if (shows) "episode." else ""
        when (watch) {
            WatchFilter.UNWATCHED -> put("${of}unwatched", "1")
            // (a show in progress: episodes left; that some are watched is checked on the answer)
            WatchFilter.IN_PROGRESS -> if (shows) put("episode.unwatched", "1") else put("inProgress", "1")
            null -> Unit
        }
        if (uhd) put("${of}resolution", "4k")
        if (hdr) put("${of}hdr", "1")
        when {
            year != null -> put("year", "$year")
            decade == OLDER -> put("year<<", "$FIRST_DECADE")
            decade != null -> put("decade", "$decade")
        }
    }

    /**
     * Jellyfin's / Emby's own filters (`/Items`). Left to [matches] because the server can't or
     * isn't reliable: a show's watched state (Jellyfin 10.11 takes one watched episode for all),
     * HDR, and on Emby 4K.
     */
    fun jellyfinParams(shows: Boolean, emby: Boolean): Map<String, String> = buildMap {
        if (!shows) when (watch) {
            WatchFilter.UNWATCHED -> put("IsPlayed", "false")
            WatchFilter.IN_PROGRESS -> put("Filters", "IsResumable")
            null -> Unit
        }
        if (uhd && !shows && !emby) put("Is4K", "true")
        years()?.let { put("Years", it.joinToString(",")) }
    }

    companion object {
        val NONE = LibraryFilters()
        const val FIRST_DECADE = 1950
        const val OLDER = 0
        private const val FIRST_YEAR = 1888

        fun decadeLabel(decade: Int) = if (decade == OLDER) "Before $FIRST_DECADE" else "${decade}s"

        fun isWatched(item: MediaItem): Boolean =
            if (item.type == MediaType.SERIES) item.unwatchedCount?.let { it == 0 } ?: item.played
            else item.played && item.resumePositionMs <= 0L // (being watched again = in progress)

        fun inProgress(item: MediaItem): Boolean =
            if (item.type == MediaType.SERIES) !isWatched(item) && item.started else item.resumePositionMs > 0L

        /** Shows whose picture this server can't tell: with that filter on, its shows are left out. */
        fun pictureUnknown(f: LibraryFilters, server: ServerKind): Boolean =
            (f.hdr && server != ServerKind.PLEX) || (f.uhd && server == ServerKind.EMBY)

        /** The sheet's line about it, null = nothing to say. */
        fun note(f: LibraryFilters, shows: Boolean, servers: List<ServerKind>): String? {
            if (!shows) return null
            val out = servers.distinct().sorted().filter { pictureUnknown(f, it) }
            if (out.isEmpty()) return null
            val names = out.joinToString(" and ") { it.label() }
            return "$names can't tell which shows are in ${if (f.hdr) "HDR" else "4K"}, so their shows are left out."
        }

        // ---- the sheet -------------------------------------------------------------------

        data class Option(val id: String, val label: String, val on: Boolean)
        data class Section(val title: String, val options: List<Option>)

        /** The Filter sheet's groups. A chosen decade opens its years. */
        fun sections(f: LibraryFilters, thisYear: Int): List<Section> = buildList {
            add(Section("Watched", listOf(Option("watch:", "All", f.watch == null)) + WatchFilter.entries.map { Option("watch:${it.id}", it.label, f.watch == it) }))
            add(Section("Picture", listOf(Option("picture:", "All", !f.uhd && !f.hdr), Option("picture:4k", "4K", f.uhd), Option("picture:hdr", "HDR", f.hdr))))
            val decades = (thisYear / 10 * 10 downTo FIRST_DECADE step 10) + OLDER
            add(Section("Year", listOf(Option("decade:", "All", f.decade == null)) + decades.map { Option("decade:$it", decadeLabel(it), f.decade == it) }))
            if (f.decade != null && f.decade != OLDER) {
                val years = f.decade..minOf(f.decade + 9, thisYear)
                add(Section(decadeLabel(f.decade), listOf(Option("year:", "All", f.year == null)) + years.map { Option("year:$it", "$it", f.year == it) }))
            }
            add(Section("Age rating", listOf(Option("age:", "All", f.maxAge == null)) + KidsFilter.AGES.map { Option("age:$it", KidsFilter.ageLabel(it), f.maxAge == it) }))
        }

        /** [f] after the option [id] was pressed; an option that is on goes off. */
        fun pick(f: LibraryFilters, id: String): LibraryFilters {
            val v = id.substringAfter(':')
            val n = v.toIntOrNull()
            return when (id.substringBefore(':')) {
                "watch" -> f.copy(watch = WatchFilter.entries.firstOrNull { it.id == v }.takeIf { it != f.watch })
                "picture" -> when (v) { "4k" -> f.copy(uhd = !f.uhd); "hdr" -> f.copy(hdr = !f.hdr); else -> f.copy(uhd = false, hdr = false) }
                "decade" -> f.copy(decade = n.takeIf { it != f.decade }, year = null)
                "year" -> f.copy(year = n.takeIf { it != f.year })
                "age" -> f.copy(maxAge = n.takeIf { it != f.maxAge })
                else -> f
            }
        }

        /** The Filter chip: "All" / the one that is on / how many are. */
        fun chipValue(f: LibraryFilters): String = f.words().let { w -> when (w.size) { 0 -> "All"; 1 -> w[0]; else -> "${w.size} on" } }

        /** The grid's count line: "12 Action films · Unwatched · 4K · from M". */
        fun countLabel(count: Int, exhausted: Boolean, noun: String, genre: String?, f: LibraryFilters, letter: String?): String? {
            if (count <= 0) return null
            val word = if (count == 1 && exhausted) noun.removeSuffix("s") else noun
            val head = listOfNotNull(if (exhausted) "$count" else "$count+", genre, word).joinToString(" ")
            return (listOf(head) + f.words() + listOfNotNull(letter?.let { "from $it" })).joinToString(" · ")
        }

        /** Nothing to show: what was asked for, null = no filter is on. */
        fun emptyText(noun: String, genre: String?, f: LibraryFilters, letter: String?): String? {
            val what = listOfNotNull(genre) + f.words()
            val from = letter?.let { " from $it on" }.orEmpty()
            return when {
                what.isNotEmpty() -> "No $noun$from match ${what.joinToString(" · ")}"
                letter != null -> "No $noun$from"
                else -> null
            }
        }
    }
}

/** Jump to a letter in an A–Z listing. */
object LetterJump {
    val LETTERS: List<String> = ('A'..'Z').map { it.toString() }
    private const val WINDOW = 60

    /** [item] sorts before [letter]: articles and accents don't count, digits come first. */
    fun before(item: MediaItem, letter: String): Boolean {
        val key = BrowseSort.sortKey(item)
        val first = SearchText.normalize(key.take(1)).ifEmpty { key.take(1) }
        return first < letter.lowercase()
    }

    /**
     * Where [letter] starts in a server's A–Z listing: a search over its own order with one-row
     * pages (the servers' "name starts with" filters disagree about articles and, on Jellyfin
     * 10.11, skip the letter itself). A handful of requests, three at a time.
     */
    suspend fun start(letter: String, page: suspend (start: Int, size: Int) -> Page<MediaItem>): Int =
        startOf({ s, n -> page(s, n).let { it.items to it.total } }) { before(it, letter) }

    /** The first row of a sorted listing that isn't [before]. [page]: its rows, and how many there are in all. */
    suspend fun <T : Any> startOf(page: suspend (start: Int, size: Int) -> Pair<List<T>, Int>, before: (T) -> Boolean): Int {
        val (head, total) = page(0, 1)
        var lo = 0
        var hi = total
        if (hi <= 0 || head.firstOrNull()?.let { !before(it) } == true) return 0
        while (hi - lo > WINDOW) {
            val at = (1..3).map { lo + (hi - lo) * it / 4 }
            val isBefore = coroutineScope {
                at.map { p -> async { page(p, 1).first.firstOrNull()?.let(before) ?: false } }.awaitAll()
            }
            val n = isBefore.indexOf(false).let { if (it < 0) at.size else it }
            if (n > 0) lo = at[n - 1]
            if (n < at.size) hi = at[n]
        }
        return lo + page(lo, (hi - lo).coerceAtLeast(1)).first.count(before)
    }
}

/** This library lists shows (else films, or both). */
internal val LibraryKind.isShows: Boolean get() = this == LibraryKind.SHOWS
