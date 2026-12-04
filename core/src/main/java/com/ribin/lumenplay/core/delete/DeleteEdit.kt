package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.SearchGroups
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * Deleted copies taken out of what screens show, at once (the servers' listings, and LumenPlay's
 * caches of them, can lag behind). A title loses only the deleted copies; a title with no copy
 * left goes. Children follow their parent: a deleted show takes its seasons and episodes, a
 * deleted season its episodes. Pure, table-tested (spec/cases/delete.json "edit").
 */
object DeleteEdit {

    /** Is [item] gone with [deleted]: the same copy, or a season / episode of it. */
    fun covers(deleted: MediaItem, item: MediaItem): Boolean {
        if (item.server != deleted.server) return false
        if (item.id == deleted.id) return true
        return when (deleted.type) {
            MediaType.SERIES -> item.seriesId == deleted.id && (item.type == MediaType.SEASON || item.type == MediaType.EPISODE)
            MediaType.SEASON -> item.seasonId == deleted.id && item.type == MediaType.EPISODE
            else -> false
        }
    }

    fun gone(deleted: List<MediaItem>, item: MediaItem): Boolean = deleted.any { covers(it, item) }

    /** [t] without the [deleted] copies; null when none is left (the same instance when untouched). */
    fun apply(deleted: List<MediaItem>, t: MergedTitle): MergedTitle? {
        if (deleted.isEmpty() || (t.versions.none { gone(deleted, it) } && !gone(deleted, t.primary))) return t
        val left = t.versions.filterNot { gone(deleted, it) }
        val primary = t.primary.takeUnless { gone(deleted, it) } ?: left.firstOrNull() ?: return null
        return MergedTitle(primary, left.ifEmpty { listOf(primary) }, t.watched)
    }

    /** [list] without the [deleted] copies (the same instance when nothing changed). */
    fun applyAll(deleted: List<MediaItem>, list: List<MergedTitle>): List<MergedTitle> {
        var changed = false
        val out = list.mapNotNull { t -> apply(deleted, t).also { if (it !== t) changed = true } }
        return if (changed) out else list
    }

    /** Every row of [snap] without the [deleted] copies (the same instance when nothing changed). */
    fun apply(deleted: List<MediaItem>, snap: HomeSnapshot): HomeSnapshot {
        var changed = false
        val rows = snap.rows.map { r ->
            val items = applyAll(deleted, r.items)
            if (items !== r.items) { changed = true; r.copy(items = items) } else r
        }
        return if (changed) snap.copy(rows = rows) else snap
    }

    /** [groups] without the [deleted] copies (the same instance when nothing changed). */
    fun apply(deleted: List<MediaItem>, groups: SearchGroups): SearchGroups {
        val m = applyAll(deleted, groups.movies)
        val s = applyAll(deleted, groups.shows)
        val e = applyAll(deleted, groups.episodes)
        return if (m === groups.movies && s === groups.shows && e === groups.episodes) groups
        else groups.copy(movies = m, shows = s, episodes = e)
    }
}
