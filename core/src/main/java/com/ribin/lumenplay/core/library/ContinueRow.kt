package com.ribin.lumenplay.core.library

/**
 * Settings → Home → "Next episodes in Continue Watching": Home shows one row for what comes next —
 * everything in progress (movies and episodes, last played first), then the next episodes of the
 * shows being followed — instead of Continue Watching + Up Next.
 *
 * Display only, applied last ([com.ribin.lumenplay.core.resume.HomeView] and the Kids filter have
 * run): loading, the disk cache, watched lookups and the LumenTV Home link keep the two rows.
 * Pure; spec/cases/home-rows.json `continueRow` binds the web port (homeRows.ts mergeNextEpisodes).
 */
object ContinueRow {
    /** Up Next's second line in Settings → Home screen while it has no row of its own. */
    const val SHOWN_IN = "Shown in Continue Watching"
    private const val CW = HomeRowKeys.CONTINUE_WATCHING
    private const val UP = HomeRowKeys.UP_NEXT

    /** The two rows are one: the setting is [on] and both are [enabled] (row keys). */
    fun applies(on: Boolean, enabled: Collection<String>): Boolean = on && CW in enabled && UP in enabled

    /**
     * [rows] (rows still loading are empty placeholders, their keys in [pending]) with Up Next
     * inside Continue Watching, at Continue Watching's place — or Up Next's, when nothing is in
     * the other. While either still loads there is one placeholder at most, Continue Watching's.
     */
    fun merge(rows: List<HomeRow>, pending: Set<String> = emptySet()): Pair<List<HomeRow>, Set<String>> {
        val up = rows.firstOrNull { it.key == UP } ?: return rows to pending
        val cw = rows.firstOrNull { it.key == CW }
        if (cw == null) {
            val named = HomeRow(CW, HomeRowKind.CONTINUE_WATCHING, "Continue Watching", null, CardStyle.LANDSCAPE, ordered(up.items))
            return rows.map { if (it === up) named else it } to pending.mapTo(LinkedHashSet()) { if (it == UP) CW else it }
        }
        // (one of them still loading: the other waits, or shows, alone)
        val merged = if (CW in pending || UP in pending) cw else cw.copy(items = ordered(cw.items + up.items))
        return rows.filter { it !== up }.map { if (it === cw) merged else it } to pending - UP
    }

    private fun ordered(items: List<MergedTitle>): List<MergedTitle> {
        val (started, next) = items.partition { HomeRowsBuilder.isInProgress(it.primary) }
        return started.sortedByDescending { it.primary.lastPlayedAtMs ?: Long.MIN_VALUE } + next
    }
}
