package com.ribin.lumenplay.core.resume

import com.ribin.lumenplay.core.model.MediaItem

/**
 * Cross-server resume for a title on both servers. Plex is read-only (it never learns what
 * was watched on Jellyfin or in LumenPlay), so every copy takes the watch state of the copy
 * played most recently — local resume memory already applied, then Jellyfin's and Plex's
 * own last-played times compared. Used the same way on Home cards, Details and the player.
 */
object CrossResume {
    /** The copy with the newest last-played time (null when none was ever played). */
    fun newest(versions: List<MediaItem>): MediaItem? =
        versions.filter { it.lastPlayedAtMs != null }.maxByOrNull { it.lastPlayedAtMs!! }

    /** Every copy aligned to the newest one's position / watched state. */
    fun align(versions: List<MediaItem>): List<MediaItem> {
        if (versions.size < 2) return versions
        val n = newest(versions) ?: return versions
        return versions.map { v -> adopt(v, n) }
    }

    /** [item] with [others]' newer watch state, if any is newer. */
    fun apply(item: MediaItem, others: List<MediaItem>): MediaItem {
        val n = newest(listOf(item) + others.filter { it.key != item.key }) ?: return item
        return adopt(item, n)
    }

    private fun adopt(v: MediaItem, n: MediaItem): MediaItem {
        if (v.key == n.key || (v.lastPlayedAtMs ?: Long.MIN_VALUE) >= n.lastPlayedAtMs!!) return v
        val d = v.durationMs ?: n.durationMs
        val pos = if (d != null && d > 0) n.resumePositionMs.coerceAtMost(d) else n.resumePositionMs
        return v.copy(resumePositionMs = pos, played = n.played, lastPlayedAtMs = n.lastPlayedAtMs)
    }
}
