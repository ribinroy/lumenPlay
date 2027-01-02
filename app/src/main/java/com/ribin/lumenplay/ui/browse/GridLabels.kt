package com.ribin.lumenplay.ui.browse

import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.ui.components.Format

/** A grid card's second line (TV and phone), chosen to explain the current sort; [ago]: how long since it was played, in words. */
internal fun gridSubLabel(item: MediaItem, sort: BrowseSort, ago: (Long) -> String): String? = when (sort) {
    BrowseSort.RATING -> Format.score(item) ?: baseSub(item)
    BrowseSort.LAST_PLAYED -> item.lastPlayedAtMs?.let { "Played " + ago(System.currentTimeMillis() - it) } ?: baseSub(item)
    else -> baseSub(item)
}

private fun baseSub(item: MediaItem): String? = when {
    item.type == MediaType.SERIES && (item.unwatchedCount ?: 0) > 0 -> "${item.unwatchedCount} unwatched"
    item.year != null -> item.year.toString()
    item.type == MediaType.SERIES -> "Series"
    else -> "Movie"
}
