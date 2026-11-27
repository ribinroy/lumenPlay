package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * Pure row building: merge per-server lists, de-duplicate titles that exist on several
 * servers (same IMDb / TMDb / TVDb id → one card that remembers every version), order them.
 * No I/O — JVM-testable.
 */
object HomeRowsBuilder {
    const val ROW_LIMIT = 30

    /**
     * Continue Watching: every in-progress item from every server, most recently played
     * first; the same title in progress on two servers shows once (primary = most recent).
     */
    fun continueWatching(perServer: List<List<MediaItem>>, limit: Int = ROW_LIMIT): List<MergedTitle> {
        val inProgress = perServer.flatten().filter { it.resumePositionMs > 0L && !it.played }
        return merge(inProgress.sortedWith(RECENTLY_PLAYED)).take(limit)
    }

    /**
     * Up Next: next unwatched episode per show. Per-server lists keep their own relevance
     * order and are interleaved; anything already in [continueWatching] is dropped, and a show
     * appears once even if both servers propose an episode for it.
     */
    fun upNext(perServer: List<List<MediaItem>>, continueWatching: List<MergedTitle>, limit: Int = ROW_LIMIT): List<MergedTitle> {
        val inCw = continueWatching.flatMap { it.versions }
        val cwKeys = inCw.mapTo(HashSet()) { it.key }
        val seenShows = HashSet<String>()
        val candidates = interleave(perServer).filter { ep ->
            ep.key !in cwKeys && inCw.none { sameTitle(it, ep) } && !ep.played
        }
        val merged = merge(candidates)
        return merged.filter { t -> seenShows.add(showKey(t.primary)) }.take(limit)
    }

    /** Recently Added: newest first across all servers. */
    fun recentlyAdded(perServer: List<List<MediaItem>>, limit: Int = ROW_LIMIT): List<MergedTitle> =
        merge(perServer.flatten().sortedWith(NEWEST_ADDED)).take(limit)

    /** Movies / Shows rows: newest releases first (then newest added). */
    fun byRelease(perServer: List<List<MediaItem>>, limit: Int = ROW_LIMIT): List<MergedTitle> =
        merge(perServer.flatten().sortedWith(NEWEST_RELEASE)).take(limit)

    /** A single library's row: keeps the server's order (newest added). */
    fun library(items: List<MediaItem>, limit: Int = ROW_LIMIT): List<MergedTitle> = merge(items).take(limit)

    /**
     * Groups [items] (already in preference order) into titles: an item joins the first
     * earlier title of a compatible type that shares a provider id; exact duplicates (same
     * key) are dropped. Order of first appearance is kept.
     */
    fun merge(items: List<MediaItem>): List<MergedTitle> {
        val groups = ArrayList<MutableList<MediaItem>>()
        val byKey = HashSet<String>()
        for (item in items) {
            if (!byKey.add(item.key)) continue
            val group = if (item.ids.isEmpty) null else groups.firstOrNull { g -> g.any { sameTitle(it, item) } }
            if (group != null) group += item else groups += mutableListOf(item)
        }
        return groups.map { MergedTitle(it.first(), it.toList()) }
    }

    /** Same title on (possibly) different servers: compatible type + a shared provider id. */
    fun sameTitle(a: MediaItem, b: MediaItem): Boolean =
        typeFamily(a.type) == typeFamily(b.type) && !a.ids.isEmpty && a.ids.matches(b.ids)

    private fun typeFamily(t: MediaType) = when (t) {
        MediaType.MOVIE -> 0
        MediaType.SERIES -> 1
        MediaType.SEASON -> 2
        MediaType.EPISODE -> 3
        MediaType.OTHER -> 4
    }

    /** Show identity across servers for Up Next (normalised series title, else the item key). */
    private fun showKey(item: MediaItem): String =
        item.seriesTitle?.lowercase()?.filter { it.isLetterOrDigit() }?.takeIf { it.isNotEmpty() } ?: item.key

    /** Round-robin across servers so neither server's list buries the other's. */
    fun <T> interleave(lists: List<List<T>>): List<T> {
        val out = ArrayList<T>(lists.sumOf { it.size })
        val max = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until max) for (l in lists) if (i < l.size) out += l[i]
        return out
    }

    private val RECENTLY_PLAYED = compareByDescending<MediaItem> { it.lastPlayedAtMs ?: Long.MIN_VALUE }
    private val NEWEST_ADDED = compareByDescending<MediaItem> { it.addedAtMs ?: Long.MIN_VALUE }
    private val NEWEST_RELEASE = compareByDescending<MediaItem> { it.releaseDate ?: it.year?.toString()?.padStart(4, '0') ?: "" }
        .thenByDescending { it.addedAtMs ?: Long.MIN_VALUE }
}
