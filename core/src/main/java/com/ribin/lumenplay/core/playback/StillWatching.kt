package com.ribin.lumenplay.core.playback

/**
 * "Still watching?": after so many episodes in a row that started by themselves, with nobody
 * touching anything, the next one doesn't start; the player pauses and asks. Pure; the same rule
 * as the web app's `stillWatching.ts` (spec/cases/still-watching.json).
 */
object StillWatching {
    const val TITLE = "Still watching?"
    const val CONTINUE = "Continue"
    const val STOP = "Stop"

    /** Nobody answered for this long: the player closes. */
    const val CLOSE_AFTER_MS = 5 * 60_000L

    /** [ask]: pause and ask; else the next episode starts. [run]: episodes that started by themselves in a row, from here on. */
    data class Next(val ask: Boolean, val run: Int)

    /**
     * An episode ran out and the next one is due by itself. [limit]: Settings (0 = off); [run]: how
     * many started by themselves in a row, the one that ran out included; [touched]: input during
     * it; [together]: in a Watch together group (never one member's question); [timer]: a sleep
     * timer is set (it stops playback already).
     */
    fun next(limit: Int, run: Int, touched: Boolean, together: Boolean, timer: Boolean): Next {
        if (together) return Next(ask = false, run = 0)
        val r = if (touched) 0 else run
        return if (limit > 0 && r >= limit && !timer) Next(ask = true, run = 0) else Next(ask = false, run = r + 1)
    }
}
