package com.ribin.lumenplay.core.resume

import com.ribin.lumenplay.core.model.MediaItem
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Cross-server resume for a title on several servers. Progress is reported only to the server
 * that played the copy (and only with Settings → Servers "Sync progress & watched" on), so the
 * other copies don't learn it: every copy takes the watch state of the copy played most
 * recently — local resume memory already applied, then the servers' own last-played times
 * compared. Used the same way on Home cards, Details and the player.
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
        val pos = mapPosition(n.resumePositionMs, from = n.durationMs, to = v.durationMs)
        return v.copy(resumePositionMs = pos, played = n.played, lastPlayedAtMs = n.lastPlayedAtMs)
    }

    /**
     * A position in a copy running [from] ms, carried to a copy running [to] ms. Runtimes more
     * than [RUNTIME_TOLERANCE] apart are usually the same cut at another speed (PAL speed-up
     * is ~4%: 25 vs 23.976 fps), where the same scene sits at the same *fraction* of the
     * runtime — so the position is scaled; closer runtimes (a few seconds of logos) keep the
     * absolute time. Always clamped to the target's runtime when known.
     */
    fun mapPosition(posMs: Long, from: Long?, to: Long?): Long {
        val target = to?.takeIf { it > 0 }
        val source = from?.takeIf { it > 0 }
        val pos = posMs.coerceAtLeast(0L)
        if (target == null) return source?.let { pos.coerceAtMost(it) } ?: pos
        if (source == null) return pos.coerceAtMost(target)
        val ratio = target.toDouble() / source
        val mapped = if (abs(ratio - 1.0) > RUNTIME_TOLERANCE) (pos * ratio).roundToLong() else pos
        return mapped.coerceIn(0L, target)
    }

    /** Relative runtime difference below which two copies count as the same length. */
    const val RUNTIME_TOLERANCE = 0.02
}
