package com.ribin.lumenplay.core.resume

import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server

/**
 * What Home shows from what the servers (or the cache) gave: local resume memory applied,
 * then — with "watched on any server counts as watched" — what any copy has watched, then
 * only the shown servers. One function, so LumenPlay's Home and the LumenTV Home link
 * always agree.
 */
object HomeView {
    fun compose(
        raw: HomeSnapshot,
        book: ResumeBook,
        config: HomeRowsConfig,
        watchedAnywhere: Boolean,
        elsewhere: Map<String, List<MediaItem>>,
        shown: Collection<Server>?,
    ): HomeSnapshot = book.overlay(raw, continueWatchingAt(raw, config))
        .let { if (watchedAnywhere) WatchedAnywhere.overlay(it, elsewhere, book) else it }
        .let { if (shown == null) it else it.onlyFrom(shown) }

    /** Where Continue Watching goes among [snap]'s rows (configured order), or null if it is off. */
    fun continueWatchingAt(snap: HomeSnapshot, config: HomeRowsConfig): Int? {
        val keys = config.enabledKeys(snap.libraries)
        val at = keys.indexOf(HomeRowKeys.CONTINUE_WATCHING).takeIf { it >= 0 } ?: return null
        return snap.rows.count { r -> keys.indexOf(r.key).let { it in 0 until at } }
    }
}
