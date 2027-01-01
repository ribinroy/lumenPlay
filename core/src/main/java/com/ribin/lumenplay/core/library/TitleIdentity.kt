package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind

/**
 * THE rule for "is this the same title / show / episode?" across servers. Pure and table-tested
 * (spec/cases/title-identity.json; the web port titleIdentity.ts replays the same cases), so keep
 * it free of I/O and platform types. Nothing else compares titles or their ids itself (people are
 * matched by name in People.kt — not titles).
 *
 * Two items are the same title when they are of the same type family and:
 *  1. they share any provider id (IMDb / TMDb / TVDb) → same;
 *  2. both carry an id of the SAME provider but no value matches → different (a remake, a
 *     different show with the same name) — title + year must not override real ids;
 *  3. otherwise (no ids on one side, or ids only of different providers, e.g. Plex knows the
 *     IMDb id and Jellyfin only the TMDb one) → the normalised title + year decide, and only
 *     across different servers (two entries on one server are two files, not one title).
 *
 * Used by:
 * - [same] / [Grouper]: HomeRowsBuilder.merge (every Home row, search, person pages, the
 *   Favorites screen, collection titles), the merged browse pager (LibraryPager), Similar
 *   titles, the Watchlist row (CollectionRows.watchlist), Details' re-read after Identify, and
 *   LibrarySource.findSame (the other servers' copies: Details versions, the player's other
 *   copies, Mark as watched, Identify / Delete targets, "watched on any server");
 * - [sameOnServer] / [copies]: LibrarySource.findSame (a title's other entry on its own server:
 *   Details' versions, a show's copy in another library);
 * - [sameWithinServer] / [idKeys] / [titleYearKey]: FavoritesBook (hearts, removals);
 * - [sameName] / [sameShows] / [sameEpisodes]: LibrarySource.findSame for episodes (Plex and
 *   Jellyfin / Emby), DeleteCopies (a season's / episode's copy inside each server's show);
 * - [nameKey]: HomeRowsBuilder.Shows (one show per Up Next), the screensaver's one slide per show;
 * - [collectionNameKey]: CollectionRows.collections (a Plex collection = a Jellyfin box set);
 * - [idVerdict] / [idsMatch]: MatchPlanner.pick (Identify's id lookups), the demo source.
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
        MediaType.CHANNEL -> 6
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

    /**
     * Two episodes cover the same numbers: a file with two episodes (S1E1-E2) is no copy of either
     * one. Plex never says where an episode ends, so nothing can be told against one of its.
     */
    fun sameSpan(a: MediaItem, b: MediaItem): Boolean {
        if (a.type != MediaType.EPISODE || b.type != MediaType.EPISODE) return true
        if (a.server.kind == ServerKind.PLEX || b.server.kind == ServerKind.PLEX) return true
        return length(a) == length(b)
    }

    /** The last episode number [e] covers (its own, unless one file holds several). */
    fun lastNumber(e: MediaItem): Int? = e.episodeNumber?.let { maxOf(it, e.episodeNumberEnd ?: it) }

    private fun length(e: MediaItem): Int = (lastNumber(e) ?: 0) - (e.episodeNumber ?: 0)

    /** Same family and both carry an id of one provider, none matching (rule 2). */
    fun conflicts(a: MediaItem, b: MediaItem): Boolean =
        family(a.type) == family(b.type) && idVerdict(a.ids, b.ids) == IdVerdict.CONFLICT

    /** Same family and a shared provider id (rule 1 only — no title fallback). */
    fun idsMatch(a: MediaItem, b: MediaItem): Boolean =
        family(a.type) == family(b.type) && idVerdict(a.ids, b.ids) == IdVerdict.MATCH

    /** The full rule (see the class doc). */
    fun same(a: MediaItem, b: MediaItem): Boolean {
        if (family(a.type) != family(b.type) || !sameSpan(a, b)) return false
        return when (idVerdict(a.ids, b.ids)) {
            IdVerdict.MATCH -> true
            IdVerdict.CONFLICT -> false
            IdVerdict.UNKNOWN -> a.server != b.server && titleYearKey(a)?.let { it == titleYearKey(b) } == true
        }
    }

    /**
     * Two entries of ONE server's list (its favorites / Watchlist) that are one title: the same
     * entry, or [same] without its "different servers" condition — rules 1–3 with title + year
     * also deciding within a server (a list names each title once, so two entries alike are one).
     */
    fun sameWithinServer(a: MediaItem, b: MediaItem): Boolean {
        if (a.key == b.key) return true
        if (family(a.type) != family(b.type)) return false
        return when (idVerdict(a.ids, b.ids)) {
            IdVerdict.MATCH -> true
            IdVerdict.CONFLICT -> false
            IdVerdict.UNKNOWN -> titleYearKey(a)?.let { it == titleYearKey(b) } == true
        }
    }

    /**
     * Two library entries of ONE server are one title, so the files of both are its versions (two
     * libraries have it): a shared id. Name and year alone are two films as likely as one: they
     * count only when neither entry has any id and both run about as long.
     */
    fun sameOnServer(a: MediaItem, b: MediaItem): Boolean {
        if (a.server != b.server || family(a.type) != family(b.type) || !sameSpan(a, b)) return false
        return when (idVerdict(a.ids, b.ids)) {
            IdVerdict.MATCH -> true
            IdVerdict.CONFLICT -> false
            IdVerdict.UNKNOWN -> a.ids.isEmpty && b.ids.isEmpty && titleYearKey(a)?.let { it == titleYearKey(b) } == true &&
                a.durationMs != null && b.durationMs != null && closeLength(a.durationMs, b.durationMs)
        }
    }

    /** [a] is [b]'s title: another copy on its server ([sameOnServer]), or one on another server ([same]). */
    fun copies(a: MediaItem, b: MediaItem): Boolean = if (a.server == b.server) sameOnServer(a, b) else same(a, b)

    /** Two lengths are the same cut's: 3 s / 1 % apart at most. */
    fun closeLength(aMs: Long, bMs: Long): Boolean = kotlin.math.abs(aMs - bMs) <= maxOf(3_000L, maxOf(aMs, bMs) / 100)

    /**
     * Key for a show's (or any) name on its own — no year, no ids: [normalize]d, null when
     * nothing is left. For places that only have a name (an episode's `seriesTitle`).
     */
    fun nameKey(name: String?): String? = normalize(name).takeIf { it.isNotEmpty() }

    /** [a] and [b] are the same name ([nameKey]); two blank names are not. */
    fun sameName(a: String?, b: String?): Boolean = nameKey(a)?.let { it == nameKey(b) } == true

    /**
     * Key for a collection's name: a Plex collection and a Jellyfin / Emby box set carry no
     * provider ids, so "The Matrix Collection" and "The Matrix" are one by name ("collection"
     * dropped, then [normalize]d). Empty = never pairs.
     */
    fun collectionNameKey(name: String): String = normalize(name.lowercase().replace("collection", ""))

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

    /**
     * One episode listed twice on ONE server (the same show in two libraries, or a second file the
     * server didn't merge): the same show name, numbers and episode name. Null when any is missing:
     * two shows of one name are told apart by their episodes' names.
     */
    fun twinKey(item: MediaItem): String? {
        if (item.type != MediaType.EPISODE || item.seasonNumber == null || item.episodeNumber == null) return null
        val show = nameKey(item.seriesTitle) ?: return null
        val name = nameKey(item.title) ?: return null
        return "${item.server.key}|$show|${item.seasonNumber}|${item.episodeNumber}-${lastNumber(item)}|$name"
    }

    /** Titles shorter than this (normalised) never pair by title + year. */
    const val MIN_TITLE_CHARS = 2

    /**
     * Which of [candidates] (shows on one server whose name matches) is [series] (the show on
     * the other server, read in full) — for finding an episode's copy by show + S/E numbers when
     * two shows share a name ("The Office" 2001 / 2005). A shared provider id decides; then
     * candidates whose ids contradict [series]' are out, as are ones whose year is more than a
     * year off; one left is the show, more are ambiguous (nothing). Without [series] only a
     * single candidate is taken.
     */
    fun sameShows(candidates: List<MediaItem>, series: MediaItem?): List<MediaItem> {
        val shows = candidates.filter { it.type == MediaType.SERIES }.distinctBy { it.key }
        if (series == null) return if (shows.size == 1) shows else emptyList()
        val byId = shows.filter { idVerdict(it.ids, series.ids) == IdVerdict.MATCH }
        if (byId.isNotEmpty()) return byId
        val left = shows.filter { c ->
            idVerdict(c.ids, series.ids) != IdVerdict.CONFLICT &&
                (c.year == null || series.year == null || kotlin.math.abs(c.year - series.year) <= 1)
        }
        if (left.size <= 1) return left
        // several unknown: an exact year can still single one out
        val sameYear = left.filter { series.year != null && it.year == series.year }
        return if (sameYear.size == 1) sameYear else emptyList()
    }

    /**
     * [found] (episodes with the right show + S/E numbers) that can be [episode]: ones whose own
     * ids contradict it or that hold more / fewer episodes ([sameSpan]) are dropped, and a shared id wins over the rest.
     */
    fun sameEpisodes(found: List<MediaItem>, episode: MediaItem): List<MediaItem> {
        val ok = found.filter { it.type == MediaType.EPISODE && !conflicts(it, episode) && sameSpan(it, episode) }
        val byId = ok.filter { idVerdict(it.ids, episode.ids) == IdVerdict.MATCH }
        return byId.ifEmpty { ok }
    }

    /**
     * Incremental grouping by [same] with hash indexes, so a long merged listing (the browse
     * pager) and a short Home row share one implementation. Items are offered in preference
     * order; [place] says where each goes.
     *
     * Grouping by shared ids is transitive: an item sharing its IMDb id with group A and its
     * TMDb id with group B bridges them, so B folds into A ([Placement.Merged]) — the earlier
     * group (lower number) always survives and keeps its number, a folded group stays empty
     * for good. Groups are only folded when no version of one contradicts a version of the
     * other ([conflicts]); a contradicting group is left alone.
     */
    class Grouper {
        sealed interface Placement {
            /** The exact item (same server + id) was already placed. */
            data object Duplicate : Placement
            data class Joined(val group: Int) : Placement
            data class Created(val group: Int) : Placement
            /**
             * The item bridged [group] and the later groups [absorbed] (ascending): their
             * members were appended to [group] in that order, then the item; [absorbed] are
             * empty from now on.
             */
            data class Merged(val group: Int, val absorbed: List<Int>) : Placement
        }

        private val seenKeys = HashSet<String>()
        /** Per id, its group — more than one only when it is on episodes of a different span ([sameSpan]). */
        private val byId = HashMap<String, MutableList<Int>>()
        private val byTitle = HashMap<String, MutableList<Int>>()
        private val byTwin = HashMap<String, Int>()
        private val members = ArrayList<MutableList<MediaItem>>()
        /** Union-find parent of each group (a folded group points at the one it joined). */
        private val parent = ArrayList<Int>()

        private fun find(g: Int): Int {
            var r = g
            while (parent[r] != r) r = parent[r]
            var c = g
            while (parent[c] != r) { val n = parent[c]; parent[c] = r; c = n }
            return r
        }

        private fun spans(g: Int, item: MediaItem) = members[g].all { sameSpan(it, item) }

        fun place(item: MediaItem): Placement {
            if (!seenKeys.add(item.key)) return Placement.Duplicate
            val ids = idKeys(item)
            val tk = titleYearKey(item)
            val twin = twinKey(item)
            val hits = ids.flatMap { byId[it].orEmpty() }.map(::find).distinct().filter { spans(it, item) }.sorted()
            val existing = hits.firstOrNull()
                // the same episode listed twice on this server
                ?: twin?.let { byTwin[it] }?.let(::find)?.takeIf { g -> members[g].none { conflicts(it, item) } }
                // no shared id: pair by title + year with a group that has no copy on this
                // server yet and no version whose ids contradict this one
                ?: tk?.let { byTitle[it] }?.asSequence()?.map(::find)?.distinct()?.firstOrNull { g ->
                    members[g].none { it.server == item.server || conflicts(it, item) }
                }
            val g = existing ?: members.size.also { members += ArrayList<MediaItem>(1); parent += it }
            // later groups this item also shares an id with fold into the earliest one,
            // unless one of their versions contradicts a version already in it
            val absorbed = ArrayList<Int>(0)
            for (other in hits.drop(1)) {
                val target = members[g]
                if (members[other].any { o -> conflicts(o, item) || target.any { conflicts(it, o) || !sameSpan(it, o) } }) continue
                target += members[other]
                members[other] = ArrayList(0)
                parent[other] = g
                absorbed += other
            }
            members[g] += item
            ids.forEach { id -> byId.getOrPut(id) { ArrayList(1) }.let { l -> if (l.none { spans(find(it), item) }) l += g } }
            if (twin != null) byTwin.putIfAbsent(twin, g)
            if (tk != null) byTitle.getOrPut(tk) { ArrayList(1) }.let { if (g !in it) it += g }
            // (byId / byTitle may still name a folded group: lookups resolve it with find)
            if (absorbed.isNotEmpty()) return Placement.Merged(g, absorbed)
            return if (existing != null) Placement.Joined(g) else Placement.Created(g)
        }
    }
}
