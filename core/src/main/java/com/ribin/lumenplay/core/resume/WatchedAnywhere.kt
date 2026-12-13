package com.ribin.lumenplay.core.resume

import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind

/**
 * Settings → Home → "Watched on any server counts as watched": a title watched on ANY of its
 * copies (Plex, Jellyfin, or finished in LumenPlay's local memory) is watched everywhere — it
 * leaves Continue Watching / Up Next, offers no resume and shows as watched. Nothing is ever
 * written to a server: this only changes what LumenPlay shows.
 *
 * [elsewhere] = copies of a title found on other servers (looked up for Continue Watching /
 * Up Next candidates, which only carry the in-progress copy), by the title's version keys.
 * Pure Kotlin — no I/O.
 */
object WatchedAnywhere {

    /** A copy counts as watched: the server says so, or LumenPlay's player finished it. */
    fun watched(item: MediaItem, book: ResumeBook): Boolean = item.played || book[item.key]?.finished == true

    /**
     * A grid card (Browse / collection / person): [book]'s local resume points, then, with the
     * setting on ([anywhere]), [title] without other-server copies.
     */
    fun withLocal(t: MergedTitle, book: ResumeBook, anywhere: Boolean): MergedTitle {
        val r = if (book.isEmpty) t else book.apply(t)
        return if (anywhere) title(r, emptyList(), book) else r
    }

    /** [t] with every copy watched when any copy (or any [elsewhere] copy) is; shows take the smallest unwatched count. */
    fun title(t: MergedTitle, elsewhere: List<MediaItem>, book: ResumeBook): MergedTitle {
        val all = t.versions + elsewhere.filter { e -> t.versions.none { it.key == e.key } }
        val kinds = (t.watchedOn + all.filter { watched(it, book) }.map { it.server.kind }).distinct().sortedBy { it.name }
        // a show: episodes watched on either server — the copy with the fewest left wins
        val unwatched = if (t.primary.type == MediaType.SERIES || t.primary.type == MediaType.SEASON) {
            all.mapNotNull { it.unwatchedCount }.minOrNull()
        } else null
        val done = kinds.isNotEmpty() || unwatched == 0
        if (!done && (unwatched == null || t.versions.all { it.unwatchedCount == null || it.unwatchedCount == unwatched })) return t
        val versions = t.versions.map { v ->
            when {
                done -> if (v.played && v.resumePositionMs == 0L && (unwatched == null || v.unwatchedCount == unwatched)) v
                    else v.copy(played = true, resumePositionMs = 0L, unwatchedCount = unwatched ?: v.unwatchedCount)
                else -> v.copy(unwatchedCount = unwatched)
            }
        }
        val primary = versions.first { it.key == t.primary.key }
        return MergedTitle(primary, versions, kinds.takeIf { it.isNotEmpty() } ?: t.watched)
    }

    /** Every copy of [versions] (Details / player) watched when one is. */
    fun versions(versions: List<MediaItem>, book: ResumeBook): List<MediaItem> =
        if (versions.none { watched(it, book) }) versions else markWatched(versions)

    /** [versions] all marked watched, from the start (no resume). */
    fun markWatched(versions: List<MediaItem>): List<MediaItem> =
        versions.map { if (it.played && it.resumePositionMs == 0L) it else it.copy(played = true, resumePositionMs = 0L) }

    /** Where [versions] are watched (before any alignment), alphabetical. */
    fun watchedOn(versions: List<MediaItem>, book: ResumeBook): List<ServerKind> =
        versions.filter { watched(it, book) }.map { it.server.kind }.distinct().sortedBy { it.name }

    /**
     * Home: every title marked by [title]; Continue Watching and Up Next lose what is watched
     * anywhere (their cards would otherwise offer to resume / start a watched title).
     * [elsewhere] is keyed by version key. The same snapshot when nothing changes.
     */
    fun overlay(snapshot: HomeSnapshot, elsewhere: Map<String, List<MediaItem>>, book: ResumeBook): HomeSnapshot {
        var changed = false
        val rows = snapshot.rows.map { r ->
            var rowChanged = false
            val items = r.items.mapNotNull { t ->
                val found = t.versions.flatMap { elsewhere[it.key].orEmpty() }
                val m = title(t, found, book)
                if (m !== t) rowChanged = true
                val drop = (r.kind == HomeRowKind.CONTINUE_WATCHING || r.kind == HomeRowKind.UP_NEXT) && m.primary.played
                if (drop) { rowChanged = true; null } else m
            }
            if (rowChanged) { changed = true; r.copy(items = items) } else r
        }
        return if (!changed) snapshot else snapshot.copy(rows = rows.filter { it.items.isNotEmpty() })
    }
}
