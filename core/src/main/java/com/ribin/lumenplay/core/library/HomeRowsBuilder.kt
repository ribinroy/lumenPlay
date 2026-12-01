package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem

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
            ep.key !in cwKeys && inCw.none { TitleIdentity.same(it, ep) } && !ep.played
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
     * Groups [items] (already in preference order) into titles by [TitleIdentity]; exact
     * duplicates (same key) are dropped. Order of first appearance is kept.
     */
    fun merge(items: List<MediaItem>): List<MergedTitle> {
        val grouper = TitleIdentity.Grouper()
        val groups = ArrayList<MutableList<MediaItem>>()
        for (item in items) {
            when (val p = grouper.place(item)) {
                TitleIdentity.Grouper.Placement.Duplicate -> Unit
                is TitleIdentity.Grouper.Placement.Created -> groups += mutableListOf(item)
                is TitleIdentity.Grouper.Placement.Joined -> groups[p.group] += item
            }
        }
        return groups.map { MergedTitle(it.first(), it.toList()) }
    }

    /** Show identity across servers for Up Next (normalised series title, else the item key). */
    private fun showKey(item: MediaItem): String =
        TitleIdentity.normalize(item.seriesTitle).ifEmpty { item.key }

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
