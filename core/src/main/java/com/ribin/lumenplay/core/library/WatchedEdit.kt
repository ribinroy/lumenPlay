package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server

/**
 * A watched state the user just wrote to a server (card menu "Mark as watched / unwatched"):
 * [id] of [type] on [server] is now [played]. Screens patch the cards they show with
 * [WatchedEdit] instead of reloading everything.
 */
data class WatchedChange(val server: Server, val id: String, val type: MediaType, val played: Boolean) {
    val key: String get() = "${server.kind}:${server.id}:$id"

    companion object {
        fun of(item: MediaItem, played: Boolean) = WatchedChange(item.server, item.id, item.type, played)
    }
}

/** Pure helpers for showing a [WatchedChange] (unit-tested). */
object WatchedEdit {
    /** Watched, for the card menu: played, or a show with no unwatched episodes left. */
    fun isWatched(item: MediaItem): Boolean = item.played || (item.type == MediaType.SERIES && item.unwatchedCount == 0)

    /** [item] marked [played]: no resume point; a show's unwatched count is 0 (watched) or unknown. */
    fun asWatched(item: MediaItem, played: Boolean): MediaItem = item.copy(
        played = played,
        resumePositionMs = 0L,
        unwatchedCount = if (item.type == MediaType.SERIES || item.type == MediaType.SEASON) (if (played) 0 else null) else item.unwatchedCount,
    )

    /** Does [change] cover [item]: the item itself, or an episode / season of the changed show. */
    fun covers(change: WatchedChange, item: MediaItem): Boolean {
        if (item.server.kind != change.server.kind || item.server.id != change.server.id) return false
        if (item.id == change.id) return true
        return change.type == MediaType.SERIES && item.seriesId == change.id &&
            (item.type == MediaType.EPISODE || item.type == MediaType.SEASON)
    }

    /** [item] with [change] applied (the same instance when it isn't covered). */
    fun apply(change: WatchedChange, item: MediaItem): MediaItem =
        if (covers(change, item)) asWatched(item, change.played) else item

    /** [t] with [change] applied to its copies (the same instance when none is covered). */
    fun apply(change: WatchedChange, t: MergedTitle): MergedTitle {
        if (t.versions.none { covers(change, it) } && !covers(change, t.primary)) return t
        val versions = t.versions.map { apply(change, it) }
        val primary = versions.firstOrNull { it.key == t.primary.key } ?: apply(change, t.primary)
        val kind = change.server.kind
        val watched = t.watched?.let { w -> if (change.played) (w + kind).distinct() else w - kind }
        return MergedTitle(primary, versions, watched)
    }

    /** [list] with [change] applied (the same instance when nothing changed). */
    fun applyAll(change: WatchedChange, list: List<MergedTitle>): List<MergedTitle> {
        var changed = false
        val out = list.map { t -> apply(change, t).also { if (it !== t) changed = true } }
        return if (changed) out else list
    }

    /** Every row of [snap] with [change] applied (the same instance when nothing changed). */
    fun apply(change: WatchedChange, snap: HomeSnapshot): HomeSnapshot {
        var changed = false
        val rows = snap.rows.map { r ->
            val items = applyAll(change, r.items)
            if (items !== r.items) { changed = true; r.copy(items = items) } else r
        }
        return if (changed) snap.copy(rows = rows) else snap
    }

    /** [groups] with [change] applied (the same instance when nothing changed). */
    fun apply(change: WatchedChange, groups: SearchGroups): SearchGroups {
        val m = applyAll(change, groups.movies)
        val s = applyAll(change, groups.shows)
        val e = applyAll(change, groups.episodes)
        return if (m === groups.movies && s === groups.shows && e === groups.episodes) groups
        else groups.copy(movies = m, shows = s, episodes = e)
    }
}
