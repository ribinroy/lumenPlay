package com.ribin.lumenplay.core.library

/**
 * Home "loads as you go": which row to load next (pure; HomeRepository.loadProgressively
 * follows it, the web app's homeLoad.ts ports it — spec/cases/home-load-window.json binds both).
 *
 *  1. Continue Watching / Up Next first (their shared call starts with the load anyway);
 *  2. the WINDOW: from the focused row down, until [visible] + [AHEAD] rows WITH titles are
 *     in. Rows that turn out empty are hidden, so they don't count — the window keeps going
 *     until enough real rows exist (or the rows run out), and nothing jumps on screen;
 *  3. the rest, top to bottom, only once input has rested ([IDLE_MS]) — so the screensaver,
 *     the LumenTV Home link and the Home disk cache still get the whole Home eventually.
 *
 * A row shown from the cache / the last load ([Row.STALE]) counts as a row with titles, and is
 * refreshed when the window reaches it.
 */
object HomeLoadWindow {
    /** Rows loaded ahead of what the screen shows. */
    const val AHEAD = 2

    /** No key press / touch for this long: the rows outside the window load too. */
    const val IDLE_MS = 5_000L

    /** TV Home: the focused row, the next one in full, one more peeking under the bottom fade. */
    const val TV_VISIBLE = 3

    /** Where a row stands in the current load. */
    enum class Row(val wire: String) {
        /** Not loaded in this load, nothing of it on screen (a skeleton row, or nothing). */
        UNKNOWN("unknown"),
        /** On screen from the cache / the last load; not refreshed in this load yet. */
        STALE("stale"),
        /** Loaded: no titles (hidden). */
        EMPTY("empty"),
        /** Loaded, with titles. */
        FILLED("filled");

        val due: Boolean get() = this == UNKNOWN || this == STALE

        companion object {
            fun of(wire: String): Row = entries.first { it.wire == wire }
        }
    }

    private val FIRST = setOf(HomeRowKeys.CONTINUE_WATCHING, HomeRowKeys.UP_NEXT)

    private fun due(state: Map<String, Row>, key: String) = (state[key] ?: Row.UNKNOWN).due

    /**
     * The next row of [keys] (enabled rows, in order) to load, or null = nothing is due now
     * (wait for focus to move or input to rest). [focus] = the focused row's key (null / not a
     * row = the top), [visible] = rows on screen at once (the focused one included), [idle] = no
     * input for [IDLE_MS].
     */
    fun next(keys: List<String>, state: Map<String, Row>, focus: String?, visible: Int, idle: Boolean, ahead: Int = AHEAD): String? {
        keys.firstOrNull { it in FIRST && due(state, it) }?.let { return it }
        val need = visible.coerceAtLeast(1) + ahead.coerceAtLeast(0)
        var filled = 0
        for (i in keys.indexOf(focus).coerceAtLeast(0) until keys.size) {
            if (filled >= need) break
            val key = keys[i]
            if (due(state, key)) return key
            if (state[key] == Row.FILLED) filled++
        }
        return if (idle) keys.firstOrNull { due(state, it) } else null
    }

    /** Every row of [keys] is loaded. */
    fun done(keys: List<String>, state: Map<String, Row>): Boolean = keys.none { due(state, it) }
}
