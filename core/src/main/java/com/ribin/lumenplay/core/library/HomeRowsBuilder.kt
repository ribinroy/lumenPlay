package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.ProgressSync

/**
 * Pure row building: merge per-server lists, de-duplicate titles that exist on several
 * servers (same IMDb / TMDb / TVDb id → one card that remembers every version), order them.
 * No I/O — JVM-testable.
 */
object HomeRowsBuilder {
    const val ROW_LIMIT = 30

    /**
     * Continue Watching: every item in progress ([isInProgress]) from every server except
     * episodes (shows live in [upNext]), most recently played first; the same title in progress
     * on two servers shows once (primary = most recent).
     */
    fun continueWatching(perServer: List<List<MediaItem>>, limit: Int = ROW_LIMIT): List<MergedTitle> {
        val inProgress = perServer.flatten().filter { it.type != MediaType.EPISODE && isInProgress(it) }
        return merge(inProgress.sortedWith(RECENTLY_PLAYED)).take(limit)
    }

    /**
     * Up Next: one card per show. Episodes in progress (from [inProgress], the servers' Continue
     * Watching lists) come first, most recently played first, then the servers' next unwatched
     * episodes ([perServer]: each list keeps its own order, the lists are interleaved). A show's
     * episode in progress wins over its next one; played episodes are dropped; the same episode
     * on two servers is one card.
     */
    fun upNext(perServer: List<List<MediaItem>>, inProgress: List<List<MediaItem>>, limit: Int = ROW_LIMIT): List<MergedTitle> {
        val episodesInProgress = inProgress.flatten().filter { it.type == MediaType.EPISODE && isInProgress(it) }
        val candidates = (episodesInProgress.sortedWith(RECENTLY_PLAYED) + interleave(perServer)).filter { !it.played || isInProgress(it) }
        return onePerShow(merge(candidates)).take(limit)
    }

    /**
     * Started (a resume position) and not finished: what Continue Watching holds, Up Next leads
     * with and Details / the card menu offer to resume. A title watched before (`played`, Plex
     * viewCount > 0) with a position again is being rewatched: in progress while the position
     * is below [ProgressSync.finished]'s threshold of a known runtime (servers clear the
     * position when a title is marked watched, so without a runtime it stays "watched").
     */
    fun isInProgress(item: MediaItem): Boolean {
        val pos = item.resumePositionMs
        if (pos <= 0L) return false
        if (!item.played) return true
        val d = item.durationMs?.takeIf { it > 0L } ?: return false
        return !ProgressSync.finished(pos, d)
    }

    /** The first of [titles] for each show ([showKey]); order is kept. */
    fun onePerShow(titles: List<MergedTitle>): List<MergedTitle> {
        val seen = HashSet<String>()
        return titles.filter { seen.add(showKey(it.primary)) }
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
    fun showKey(item: MediaItem): String =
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
