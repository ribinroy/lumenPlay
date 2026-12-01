package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * THE rule for "is this the same title?" across servers — used by Home rows, the merged
 * browse pager, search, collections and the Watchlist. Pure and table-tested (the web port
 * mirrors these cases), so keep it free of I/O and platform types.
 *
 * Two items are the same title when they are of the same type family and:
 *  1. they share any provider id (IMDb / TMDb / TVDb) → same;
 *  2. both carry an id of the SAME provider but no value matches → different (a remake, a
 *     different show with the same name) — title + year must not override real ids;
 *  3. otherwise (no ids on one side, or ids only of different providers, e.g. Plex knows the
 *     IMDb id and Jellyfin only the TMDb one) → the normalised title + year decide, and only
 *     across different servers (two entries on one server are two files, not one title).
 */
object TitleIdentity {

    /** How two id sets relate. */
    enum class IdVerdict { MATCH, CONFLICT, UNKNOWN }

    /** Type families: only items of one family can be the same title. */
    fun family(type: MediaType): Int = when (type) {
        MediaType.MOVIE -> 0
        MediaType.SERIES -> 1
        MediaType.SEASON -> 2
        MediaType.EPISODE -> 3
        MediaType.OTHER -> 4
        MediaType.COLLECTION -> 5
    }

    /**
     * Title text for comparisons: lower-case letters and digits only. Unicode-aware on purpose
     * ("Amélie", "君の名は。" keep their letters), so punctuation / spacing differences between
     * servers ("Spider-Man: No Way Home" vs "Spider Man No Way Home") don't matter.
     */
    fun normalize(title: String?): String = title.orEmpty().lowercase().filter { it.isLetterOrDigit() }

    /** Provider-id relation of [a] and [b] (rules 1–2 above). */
    fun idVerdict(a: ExternalIds, b: ExternalIds): IdVerdict = when {
        a.matches(b) -> IdVerdict.MATCH
        (a.imdb != null && b.imdb != null) ||
            (a.tmdb != null && b.tmdb != null) ||
            (a.tvdb != null && b.tvdb != null) -> IdVerdict.CONFLICT
        else -> IdVerdict.UNKNOWN
    }

    /** Same family and a shared provider id (rule 1 only — no title fallback). */
    fun idsMatch(a: MediaItem, b: MediaItem): Boolean =
        family(a.type) == family(b.type) && idVerdict(a.ids, b.ids) == IdVerdict.MATCH

    /** Same family and both carry an id of one provider, none matching (rule 2). */
    fun conflicts(a: MediaItem, b: MediaItem): Boolean =
        family(a.type) == family(b.type) && idVerdict(a.ids, b.ids) == IdVerdict.CONFLICT

    /** The full rule (see the class doc). */
    fun same(a: MediaItem, b: MediaItem): Boolean {
        if (family(a.type) != family(b.type)) return false
        return when (idVerdict(a.ids, b.ids)) {
            IdVerdict.MATCH -> true
            IdVerdict.CONFLICT -> false
            IdVerdict.UNKNOWN -> a.server != b.server && titleYearKey(a)?.let { it == titleYearKey(b) } == true
        }
    }

    /**
     * Fallback key for movies / shows: family + normalised title + year ("0:t:theodyssey:2026").
     * Null without a year or with a title under [MIN_TITLE_CHARS] (too ambiguous to pair on).
     */
    fun titleYearKey(item: MediaItem): String? {
        val fam = when (item.type) {
            MediaType.MOVIE, MediaType.SERIES -> family(item.type)
            else -> return null
        }
        val y = item.year ?: return null
        val n = normalize(item.title).takeIf { it.length >= MIN_TITLE_CHARS } ?: return null
        return "$fam:t:$n:$y"
    }

    /** Family-scoped provider id keys ("1:imdb:tt…"): two items share a key ⇔ rule 1 holds. */
    fun idKeys(item: MediaItem): List<String> {
        val ids = item.ids
        if (ids.isEmpty) return emptyList()
        val fam = family(item.type)
        return listOfNotNull(ids.imdb?.let { "$fam:imdb:$it" }, ids.tmdb?.let { "$fam:tmdb:$it" }, ids.tvdb?.let { "$fam:tvdb:$it" })
    }

    /** Titles shorter than this (normalised) never pair by title + year. */
    const val MIN_TITLE_CHARS = 2

    /**
     * Incremental grouping by [same] with hash indexes, so a long merged listing (the browse
     * pager) and a short Home row share one implementation. Items are offered in preference
     * order; [place] says where each goes.
     */
    class Grouper {
        sealed interface Placement {
            /** The exact item (same server + id) was already placed. */
            data object Duplicate : Placement
            data class Joined(val group: Int) : Placement
            data class Created(val group: Int) : Placement
        }

        private val seenKeys = HashSet<String>()
        private val byId = HashMap<String, Int>()
        private val byTitle = HashMap<String, MutableList<Int>>()
        private val members = ArrayList<MutableList<MediaItem>>()

        val groupCount: Int get() = members.size

        fun place(item: MediaItem): Placement {
            if (!seenKeys.add(item.key)) return Placement.Duplicate
            val ids = idKeys(item)
            val tk = titleYearKey(item)
            val existing = ids.firstNotNullOfOrNull { byId[it] }
                // no shared id: pair by title + year with a group that has no copy on this
                // server yet and no version whose ids contradict this one
                ?: tk?.let { byTitle[it] }?.firstOrNull { g ->
                    members[g].none { it.server == item.server || conflicts(it, item) }
                }
            val g = existing ?: members.size.also { members += ArrayList<MediaItem>(1) }
            members[g] += item
            ids.forEach { byId.putIfAbsent(it, g) }
            if (tk != null) byTitle.getOrPut(tk) { ArrayList(1) }.let { if (g !in it) it += g }
            return if (existing != null) Placement.Joined(g) else Placement.Created(g)
        }
    }
}
