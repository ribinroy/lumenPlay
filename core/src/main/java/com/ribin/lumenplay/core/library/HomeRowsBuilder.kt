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

    /** The first of [titles] for each show ([Shows]); order is kept. */
    fun onePerShow(titles: List<MergedTitle>): List<MergedTitle> {
        val shows = Shows(titles)
        return titles.filter { t -> !shows.contains(t).also { if (!it) shows.add(t) } }
    }

    /**
     * Show identity across servers for Up Next. Episodes carry no show ids, so a show is its
     * server + series id (a title's copies on several servers link those shows), and across
     * servers the normalised series title — unless two shows on one server share that name in
     * [context] ("The Office" 2001 / 2005), then only server + series id tell them apart.
     */
    class Shows(context: List<MergedTitle>) {
        private val ambiguous: Set<String> = context.asSequence()
            .flatMap { it.versions.asSequence() }
            .filter { it.seriesId != null }
            .groupBy({ "${it.server.kind}:${it.server.id}|" + TitleIdentity.normalize(it.seriesTitle) }, { it.seriesId })
            .filterValues { ids -> ids.distinct().size > 1 }
            .keys.mapTo(HashSet()) { it.substringAfter('|') }
        private val ids = HashSet<String>()
        private val names = HashSet<String>()

        private fun showIds(t: MergedTitle): List<String> =
            t.versions.map { v -> v.seriesId?.let { "${v.server.kind}:${v.server.id}:$it" } ?: v.key }

        private fun name(t: MergedTitle): String? =
            TitleIdentity.normalize(t.primary.seriesTitle).takeIf { it.isNotEmpty() && it !in ambiguous }

        fun contains(t: MergedTitle): Boolean = showIds(t).any { it in ids } || name(t)?.let { it in names } == true

        fun add(t: MergedTitle) {
            ids += showIds(t)
            name(t)?.let { names += it }
        }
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
                is TitleIdentity.Grouper.Placement.Merged -> {
                    // an item bridged later groups into this one: fold them in, then the item
                    for (b in p.absorbed) { groups[p.group] += groups[b]; groups[b].clear() }
                    groups[p.group] += item
                }
            }
        }
        return groups.filter { it.isNotEmpty() }.map { MergedTitle(it.first(), it.toList()) }
    }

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
