package com.ribin.lumenplay.ui.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTouchTest {
    @Test fun pullFollowsAtHalfSpeedWithinBounds() {
        assertEquals(50f, PullMath.pull(0f, 100f, 400f), 0.001f)
        assertEquals(400f, PullMath.pull(380f, 100f, 400f), 0.001f)
        assertEquals(0f, PullMath.pull(20f, -100f, 400f), 0.001f)
    }

    @Test fun releaseRefreshesOnlyPastTheTrigger() {
        assertTrue(PullMath.triggers(200f, 189f))
        assertFalse(PullMath.triggers(120f, 189f))
    }

    @Test fun sheetNeverRisesAboveItsPlace() {
        assertEquals(0f, SheetDragMath.offset(10f, -40f), 0.001f)
        assertEquals(70f, SheetDragMath.offset(30f, 40f), 0.001f)
    }

    @Test fun sheetDismissByDistanceOrFling() {
        // a quarter of 800 px
        assertTrue(SheetDragMath.dismisses(200f, 800f, 0f, 3000f))
        assertFalse(SheetDragMath.dismisses(150f, 800f, 0f, 3000f))
        assertTrue(SheetDragMath.dismisses(40f, 800f, 3500f, 3000f))
        // not dragged at all: a fling inside the content doesn't close it
        assertFalse(SheetDragMath.dismisses(0f, 800f, 5000f, 3000f))
    }
}
