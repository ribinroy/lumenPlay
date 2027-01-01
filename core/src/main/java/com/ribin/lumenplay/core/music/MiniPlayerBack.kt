package com.ribin.lumenplay.core.music

/**
 * The remote's Back and the mini player: on the menu's own pages it is the quick way there, and from
 * there it does what it does without music. Pure; the same rule as the web app's `music/miniBack.ts`
 * (spec/cases/mini-player.json).
 */
object MiniPlayerBack {
    enum class To {
        /** It gets the focus. */
        PLAYER,
        /** The page gets the focus back. */
        RETURN,
        /** The page's own Back. */
        PAGE,
    }

    /**
     * [tab]: one of the menu's own pages, not one opened from there; [open]: a menu or sheet is open on
     * it; [shown]: the mini player is there; [held]: and has the focus.
     */
    fun to(tab: Boolean, shown: Boolean, held: Boolean, open: Boolean = false): To = when {
        open || !shown -> To.PAGE
        held -> if (tab) To.PAGE else To.RETURN
        else -> if (tab) To.PLAYER else To.PAGE
    }
}
