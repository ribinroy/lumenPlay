package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaVersion

/**
 * Which copy of a title Details offers first: the remembered choice for this title, else the
 * best-quality copy (resolution, then HDR, then audio, then file size — a bigger file of the
 * same format usually means a higher bitrate). Pure.
 */
object VersionRanking {
    fun score(v: MediaVersion?): Long {
        v ?: return 0L
        val res = when (v.resolution?.lowercase()) {
            "4k", "2160p" -> 4L
            "1080p", "1080" -> 3L
            "720p", "720" -> 2L
            null -> 0L
            else -> 1L
        }
        val hdr = when (v.hdr) {
            null -> 0L
            "DV" -> 3L
            "HDR10+", "HDR10" -> 2L
            else -> 1L
        }
        val audio = when (v.audio) {
            "Atmos" -> 4L
            "7.1" -> 3L
            "5.1" -> 2L
            null -> 0L
            else -> 1L
        }
        val gb = ((v.sizeBytes ?: 0L) / 100_000_000L).coerceAtMost(9_999L) // 0.1 GB steps
        return ((res * 10 + hdr) * 10 + audio) * 10_000 + gb
    }

    /** Index of the copy to select: [rememberedServer] ("KIND:id") if present, else the best one (ties → the first). */
    fun pick(versions: List<MediaItem>, rememberedServer: String?): Int {
        if (versions.isEmpty()) return 0
        if (rememberedServer != null) {
            val i = versions.indexOfFirst { "${it.server.kind}:${it.server.id}" == rememberedServer }
            if (i >= 0) return i
        }
        var best = 0
        var bestScore = score(versions[0].versions.firstOrNull())
        for (i in 1 until versions.size) {
            val sc = score(versions[i].versions.firstOrNull())
            if (sc > bestScore) { best = i; bestScore = sc }
        }
        return best
    }

    /** A title's identity across servers (provider ids), for remembering the choice. */
    fun titleKey(versions: List<MediaItem>): String? {
        val ids = versions.firstOrNull { !it.ids.isEmpty }?.ids ?: return versions.firstOrNull()?.key
        return ids.imdb?.let { "imdb:$it" } ?: ids.tmdb?.let { "tmdb:$it" } ?: ids.tvdb?.let { "tvdb:$it" }
    }
}
