package com.ribin.lumenplay.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TravelTest {
    private val cols = 9

    @Test fun gridDownRightUpLeftMirror() {
        assertEquals(Travel(0, 1), Travel.grid(prev = 11, next = 20, cols = cols, fromOutside = false))
        assertEquals(Travel(0, -1), Travel.grid(prev = 20, next = 11, cols = cols, fromOutside = false))
        assertEquals(Travel(1, 0), Travel.grid(prev = 10, next = 11, cols = cols, fromOutside = false))
        assertEquals(Travel(-1, 0), Travel.grid(prev = 11, next = 10, cols = cols, fromOutside = false))
    }

    @Test fun gridRowChangeWinsOverColumn() {
        // Down onto a partial last row lands further left: still a Down move
        assertEquals(Travel(0, 1), Travel.grid(prev = 17, next = 20, cols = cols, fromOutside = false))
        // Left from the first column never wraps, but a jump to the previous row's end is Up
        assertEquals(Travel(0, -1), Travel.grid(prev = 9, next = 8, cols = cols, fromOutside = false))
    }

    @Test fun gridEnterFromOutsideIsDown() {
        // the regression: every in-grid move was treated as "from outside"; only real entries are
        assertEquals(Travel.ENTER, Travel.grid(prev = 29, next = 20, cols = cols, fromOutside = true))
        assertEquals(Travel.ENTER, Travel.grid(prev = -1, next = 0, cols = cols, fromOutside = false))
    }

    @Test fun gridSameCellIsNone() {
        assertEquals(Travel.NONE, Travel.grid(prev = 5, next = 5, cols = cols, fromOutside = false))
    }

    @Test fun rowsVerticalAndHorizontal() {
        assertEquals(Travel(0, 1), Travel.rows(prevRow = 0, nextRow = 1, prevIdx = 3, nextIdx = 0))
        assertEquals(Travel(0, -1), Travel.rows(prevRow = 2, nextRow = 1, prevIdx = 0, nextIdx = 4))
        assertEquals(Travel(1, 0), Travel.rows(prevRow = 1, nextRow = 1, prevIdx = 2, nextIdx = 3))
        assertEquals(Travel(-1, 0), Travel.rows(prevRow = 1, nextRow = 1, prevIdx = 3, nextIdx = 2))
    }

    @Test fun rowsEnterAndUnknownIndex() {
        assertEquals(Travel.ENTER, Travel.rows(prevRow = -1, nextRow = 2, prevIdx = -1, nextIdx = 0))
        // back onto the same row from the nav with no remembered card: no sideways slide
        assertEquals(Travel.NONE, Travel.rows(prevRow = 0, nextRow = 0, prevIdx = -1, nextIdx = 4))
        assertEquals(Travel.NONE, Travel.rows(prevRow = 0, nextRow = 0, prevIdx = 4, nextIdx = 4))
    }

    @Test fun slideAxisPicksOneAxisAndClamps() {
        assertEquals(1 to 0, slideAxis(Travel(3, 1)))
        assertEquals(-1 to 0, slideAxis(Travel(-1, 0)))
        assertEquals(0 to -1, slideAxis(Travel(0, -5)))
        assertEquals(0 to 0, slideAxis(Travel.NONE))
    }
}
