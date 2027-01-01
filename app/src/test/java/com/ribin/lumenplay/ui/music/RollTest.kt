package com.ribin.lumenplay.ui.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RollTest {
    private val steps = (0..100).map { it / 100f }

    @Test fun comesFromBelowAndRestsInPlace() {
        assertEquals(1f, Roll.name(0f), 0.001f)
        assertEquals(0f, Roll.name(1f), 0.001f)
        assertEquals(0f, Roll.cover(1f), 0.001f)
        assertEquals(1f, Roll.larger(1f), 0.001f)
        assertEquals(0f, Roll.nameAlpha(0f), 0.001f)
        assertEquals(1f, Roll.nameAlpha(0.3f), 0.001f)
    }

    @Test fun runsALittlePastItsPlaceAndBack() {
        assertEquals(-0.14f, steps.minOf(Roll::name), 0.005f)
        // each swing is smaller than the one before
        assertTrue(steps.filter { it > 0.5f }.maxOf(Roll::name) in 0.03f..0.06f)
    }

    /** The cover is larger on its way by as much as it runs over: no edge of its box ever shows. */
    @Test fun theCoverNeverShowsAnEdge() {
        for (t in steps.filter { it >= 0.44f }) assertTrue("$t", (Roll.larger(t) - 1f) / 2f >= abs(Roll.cover(t)) - 0.006f)
    }
}
