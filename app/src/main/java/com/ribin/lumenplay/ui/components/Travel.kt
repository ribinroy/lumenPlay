package com.ribin.lumenplay.ui.components

import kotlin.math.sign

/**
 * Direction of the focus move that changed the details (drives the slide): +1 = right / down,
 * -1 = left / up. The details block slides its new content in FROM that side, so Left / Up
 * mirror Right / Down.
 */
data class Travel(val dx: Int, val dy: Int) {
    companion object {
        val NONE = Travel(0, 0)
        /** Focus arriving from above the content (header, chips, nowhere): slide like a Down move. */
        val ENTER = Travel(0, 1)
        /** Focus leaving the content upwards (details fall back to the placeholder). */
        val LEAVE_UP = Travel(0, -1)

        /**
         * A move inside a [cols]-column grid from cell [prev] to cell [next]. A row change wins
         * over the column change (Down onto a partial last row also moves left). [fromOutside]
         * = focus came into the grid from elsewhere; it must be tracked explicitly — the
         * container's own `onFocusChanged` fires AFTER the cell's, so "does the grid have
         * focus" is still false while the cell's callback runs.
         */
        fun grid(prev: Int, next: Int, cols: Int, fromOutside: Boolean): Travel = when {
            fromOutside || prev < 0 || cols <= 0 -> ENTER
            next / cols != prev / cols -> Travel(0, (next / cols - prev / cols).sign)
            next != prev -> Travel((next - prev).sign, 0)
            else -> NONE
        }

        /**
         * A move between stacked carousels: from card [prevIdx] of row [prevRow] to card
         * [nextIdx] of row [nextRow]. [prevRow] < 0 = no row had focus before (enter).
         * [prevIdx] < 0 = this row has no remembered card yet.
         */
        fun rows(prevRow: Int, nextRow: Int, prevIdx: Int, nextIdx: Int): Travel = when {
            prevRow < 0 -> ENTER
            nextRow != prevRow -> Travel(0, (nextRow - prevRow).sign)
            prevIdx >= 0 && nextIdx != prevIdx -> Travel((nextIdx - prevIdx).sign, 0)
            else -> NONE
        }
    }
}
