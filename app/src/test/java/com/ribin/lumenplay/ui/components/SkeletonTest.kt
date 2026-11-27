package com.ribin.lumenplay.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkeletonTest {
    private val screen = 1920f
    private val band = 440f

    @Test fun visibleOnlyWhileLoadingWithoutContent() {
        assertTrue(skeletonVisible(loading = true, hasContent = false))
        // a cached Home / grid shows at once: never a skeleton over real cards
        assertFalse(skeletonVisible(loading = true, hasContent = true))
        // loaded but empty: the empty / offline message, not a skeleton
        assertFalse(skeletonVisible(loading = false, hasContent = false))
        assertFalse(skeletonVisible(loading = false, hasContent = true))
    }

    @Test fun sweepStartsJustOffTheLeftEdge() {
        assertEquals(-band, sweepPosition(0L, screen, band), 0.01f)
    }

    @Test fun sweepCrossesTheScreenThenRests() {
        val mid = sweepPosition(SWEEP_MS / 2, screen, band)
        assertEquals(-band + (screen + band) / 2f, mid, 0.5f)
        // just before the end of the sweep the band has nearly left the right edge
        assertTrue(sweepPosition(SWEEP_MS - 1, screen, band) > screen - 5f)
        // resting between sweeps: parked off-screen
        assertEquals(SkeletonClock.OFF, sweepPosition(SWEEP_MS, screen, band), 0f)
        assertEquals(SkeletonClock.OFF, sweepPosition(PERIOD_MS - 1, screen, band), 0f)
    }

    @Test fun sweepIsPeriodicAndMonotonicWithinASweep() {
        for (t in listOf(0L, 100L, 700L, 1400L)) {
            assertEquals(sweepPosition(t, screen, band), sweepPosition(t + PERIOD_MS * 7, screen, band), 0.01f)
        }
        var last = Float.NEGATIVE_INFINITY
        for (t in 0L until SWEEP_MS step 16L) {
            val x = sweepPosition(t, screen, band)
            assertTrue(x > last)
            last = x
        }
    }

    @Test fun negativeFrameTimesStillLandInRange() {
        // frame clocks are monotonic but never assume the sign
        val x = sweepPosition(-5L, screen, band)
        assertTrue(x == SkeletonClock.OFF || x in -band..screen)
    }
}
