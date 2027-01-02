package com.ribin.lumenplay.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** The backdrop slides like the details block: in from the side focus moved towards, out to the other. */
class TitleBackdropTest {
    @Test fun rightMoveEntersFromTheRightAndLeavesLeft() {
        assertEquals(1 to 0, backdropSlide(Travel(1, 0), entering = true))
        assertEquals(-1 to 0, backdropSlide(Travel(1, 0), entering = false))
    }

    @Test fun leftMoveMirrorsRight() {
        assertEquals(-1 to 0, backdropSlide(Travel(-1, 0), entering = true))
        assertEquals(1 to 0, backdropSlide(Travel(-1, 0), entering = false))
    }

    @Test fun rowMovesAreVertical() {
        assertEquals(0 to 1, backdropSlide(Travel(0, 1), entering = true))
        assertEquals(0 to -1, backdropSlide(Travel.LEAVE_UP, entering = true))
        assertEquals(0 to 1, backdropSlide(Travel.LEAVE_UP, entering = false))
    }

    @Test fun sameAxisAsTheDetailsBlock() {
        for (t in listOf(Travel(1, 1), Travel(-1, 1), Travel(0, -1), Travel.NONE, Travel.ENTER)) {
            assertEquals(slideAxis(t), backdropSlide(t, entering = true))
        }
        assertEquals(0 to 0, backdropSlide(Travel.NONE, entering = false))
    }
}
