package com.ribin.lumenplay.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a card's server marks go beside the ♡ in its top right corner (web: `.pc-top`, floats). */
class CardCornerTest {
    private val new = IntSize(48, 26)
    private fun marks(n: Int) = IntSize(26 + 19 * (n - 1), 26)
    private fun place(width: Int, lead: IntSize, heart: Boolean, n: Int) = marksPlace(width, lead, if (heart) 26 else 0, marks(n), 6)

    @Test fun `no heart - the marks sit in the corner`() = assertEquals(IntOffset(143 - 45, 0), place(143, new, false, 2))

    @Test fun `the heart takes the corner, the marks are left of it`() = assertEquals(IntOffset(143 - 32 - 45, 0), place(143, new, true, 2))

    @Test fun `too narrow for NEW + marks + heart - the marks go under the heart`() {
        assertEquals(IntOffset(113 - 45, 32), place(113, new, true, 2))
        assertEquals(IntOffset(143 - 64, 32), place(143, new, true, 3))
    }

    @Test fun `a tall watched badge in the way - the marks go below it too`() = assertEquals(IntOffset(113 - 64, 53), place(113, IntSize(56, 47), true, 3))

    @Test fun `a tall watched badge not in the way - right under the heart`() = assertEquals(IntOffset(113 - 45, 32), place(113, IntSize(52, 47), true, 2))

    @Test fun `no heart and no room beside the lead - below the lead`() = assertEquals(IntOffset(113 - 64, 32), place(113, new, false, 3))
}
