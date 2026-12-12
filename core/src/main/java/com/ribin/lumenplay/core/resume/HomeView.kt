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
    ): HomeSnapshot = withLocalResume(raw, book, config)
        .let { if (watchedAnywhere) WatchedAnywhere.overlay(it, elsewhere, book) else it }
        .let { if (shown == null) it else it.onlyFrom(shown) }

    /**
     * [raw] with [book]'s local resume memory applied ([ResumeBook.overlay]); a Continue
     * Watching / Up Next row the servers had no cards for is created at its configured place.
     */
    fun withLocalResume(raw: HomeSnapshot, book: ResumeBook, config: HomeRowsConfig): HomeSnapshot =
        book.overlay(raw, rowAt(raw, config, HomeRowKeys.CONTINUE_WATCHING), rowAt(raw, config, HomeRowKeys.UP_NEXT))

    /** Where the row [key] goes among [snap]'s rows (configured order), or null if it is off. */
    private fun rowAt(snap: HomeSnapshot, config: HomeRowsConfig, key: String): Int? {
        val keys = config.enabledKeys(snap.libraries)
        val at = keys.indexOf(key).takeIf { it >= 0 } ?: return null
        return snap.rows.count { r -> keys.indexOf(r.key).let { it in 0 until at } }
    }
}
