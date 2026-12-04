package com.ribin.lumenplay.ui.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class AlsoOnFitTest {
    // "also on" 50, mark 12, name 60, gaps 6 → full = 134, server only = 78
    private fun fit(available: Int) = alsoOnFit(available, words = 50, mark = 12, name = 60, wordsGap = 6, nameGap = 6)

    @Test fun everythingFits() {
        assertEquals(AlsoOnFit.FULL, fit(134))
        assertEquals(AlsoOnFit.FULL, fit(Int.MAX_VALUE))
    }
    @Test fun wordsGoFirst() {
        assertEquals(AlsoOnFit.SERVER_ONLY, fit(133))
        assertEquals(AlsoOnFit.SERVER_ONLY, fit(78))
    }
    @Test fun thenTheWholeGroup() {
        assertEquals(AlsoOnFit.NONE, fit(77))
        assertEquals(AlsoOnFit.NONE, fit(0))
    }
}
