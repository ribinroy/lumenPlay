package com.ribin.lumenplay.ui.collection

import com.ribin.lumenplay.core.library.label

/** "4 titles · Plex + Jellyfin" ([named] false — one server connected: just "4 titles"). */
fun collectionSubtitle(ui: CollectionUiState, named: Boolean = true): String? {
    val c = ui.collection ?: return null
    val n = ui.titles.size.takeIf { it > 0 } ?: c.primary.childCount
    val count = n?.let { if (it == 1) "1 title" else "$it titles" }
    val servers = c.versions.map { it.server.kind.label() }.distinct().joinToString(" + ").ifEmpty { null }?.takeIf { named }
    return listOfNotNull(count, servers).joinToString(" · ").ifEmpty { null }
}
