package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.library.TitleMeta
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.prefs.DisplaySettings
import java.util.Locale

/** Display formatting shared by cards, the details block and Details. */
object Format {
    /** "2h 46m", "52m". */
    fun runtime(ms: Long?): String? {
        val m = ((ms ?: return null) / 60_000L).toInt()
        if (m <= 0) return null
        return when {
            m < 60 -> "${m}m"
            m % 60 == 0 -> "${m / 60}h"
            else -> "${m / 60}h ${m % 60}m"
        }
    }

    /**
     * "1h 01m left" / "34m left" (core TitleMeta.timeLeft; spec/cases/title-meta.json). Null =
     * the Home hero shows no progress bar either: the bar never stands without its time left.
     */
    fun timeLeft(item: MediaItem): String? = TitleMeta.timeLeft(item.durationMs, item.resumePositionMs)

    /** "★ 7.4": the community / audience rating (core TitleMeta.score), null when there is none. */
    fun score(item: MediaItem): String? = TitleMeta.score(item.rating)

    /** "1h 45m of 2h 46m". */
    fun positionOf(item: MediaItem): String? {
        if (item.resumePositionMs <= 0L) return null
        val pos = runtime(item.resumePositionMs) ?: "0m"
        val total = runtime(item.durationMs) ?: return null
        return "$pos of $total"
    }

    /** "S2 · E4". */
    fun episodeCode(item: MediaItem): String? {
        val s = item.seasonNumber
        val e = item.episodeNumber
        return when {
            s != null && e != null -> "S$s · E$e"
            e != null -> "E$e"
            else -> null
        }
    }

    /** Card title: the show for episodes, else the title. */
    fun cardTitle(item: MediaItem): String = when (item.type) {
        MediaType.EPISODE -> item.seriesTitle ?: item.title
        else -> item.title
    }

    /** Card second line ("Movie · 2h 46m", "S2 · E4 · Woe's Hollow", "Series"). */
    fun cardSub(item: MediaItem, long: Boolean): String? = if (item.fromRequests) RequestRules.cardLine(item.type, item.year, item.request) else if (!item.inLibrary) NOT_IN_LIBRARY else when (item.type) {
        MediaType.EPISODE -> listOfNotNull(episodeCode(item), item.title.takeIf { long && it.isNotBlank() }).joinToString(" · ").ifBlank { null }
        MediaType.MOVIE -> listOfNotNull("Movie", runtime(item.durationMs).takeIf { long }).joinToString(" · ")
        MediaType.SERIES -> item.unwatchedCount?.takeIf { it > 0 }?.let { "$it unwatched" } ?: "Series"
        MediaType.COLLECTION -> collectionSize(item)
        MediaType.CHANNEL -> item.seriesTitle
        else -> null
    }

    /** Watchlist titles none of the user's servers has. */
    const val NOT_IN_LIBRARY = "Not in your libraries"

    /** "Collection · 4 titles". */
    fun collectionSize(item: MediaItem): String =
        listOfNotNull("Collection", item.childCount?.takeIf { it > 0 }?.let { if (it == 1) "1 title" else "$it titles" }).joinToString(" · ")

    /** "4K", "HDR10", "ATMOS" chips for a version. */
    fun chips(v: MediaVersion?): List<String> {
        v ?: return emptyList()
        return listOfNotNull(
            v.resolution?.takeIf { it == "4K" },
            v.hdr,
            v.audio?.takeIf { it == "Atmos" }?.uppercase(Locale.ROOT),
        )
    }

    /** Version chip line 1: "4K HDR10 · Atmos", "1080p · 5.1". */
    fun versionTitle(v: MediaVersion?): String {
        v ?: return "Original"
        val video = listOfNotNull(v.resolution, v.hdr).joinToString(" ")
        return listOfNotNull(video.ifBlank { null }, v.audio).joinToString(" · ").ifBlank { v.container?.uppercase(Locale.ROOT) ?: "Original" }
    }

    /** "58.2 GB". */
    fun size(bytes: Long?): String? {
        val b = bytes ?: return null
        val gb = b / 1_000_000_000.0
        return if (gb >= 1) String.format(Locale.US, "%.1f GB", gb) else String.format(Locale.US, "%d MB", b / 1_000_000)
    }

    /** Settings → Display → "Hide unwatched episode summaries" (spoilers). */
    fun summaryHidden(item: MediaItem, display: DisplaySettings): Boolean =
        display.hideUnwatchedSummaries && item.type == MediaType.EPISODE &&
            !item.played && item.resumePositionMs <= 0L

    fun isNew(item: MediaItem, now: Long = System.currentTimeMillis()): Boolean {
        val added = item.addedAtMs ?: return false
        return !item.played && item.resumePositionMs == 0L && now - added in 0..NEW_WINDOW_MS
    }

    private const val NEW_WINDOW_MS = 10L * 24 * 60 * 60 * 1000
}
