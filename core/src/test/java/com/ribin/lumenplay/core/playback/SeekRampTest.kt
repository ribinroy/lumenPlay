package com.ribin.lumenplay.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekRampTest {
    private val film = 2 * 3_600_000L
    private val ramp = SeekRamp.RAMP_AFTER_MS

    @Test fun rampWaitsForAThreeSecondHold() {
        assertEquals(3_000L, SeekRamp.RAMP_AFTER_MS)
        assertEquals(10_000L, SeekRamp.stepMs(10_000L, 0L, film))
        assertEquals(10_000L, SeekRamp.stepMs(10_000L, 600L, film))
        assertEquals(10_000L, SeekRamp.stepMs(10_000L, ramp - 1, film))
    }

    @Test fun doublesWhileHeld() {
        assertEquals(30_000L, SeekRamp.stepMs(10_000L, ramp, film))
        assertEquals(60_000L, SeekRamp.stepMs(10_000L, ramp + 1_250L, film))
        assertEquals(120_000L, SeekRamp.stepMs(10_000L, ramp + 2_500L, film))
        assertEquals(240_000L, SeekRamp.stepMs(10_000L, ramp + 3_750L, film))
    }

    @Test fun cappedByTitleLength() {
        assertEquals(film / 12, SeekRamp.stepMs(10_000L, 60_000L, film)) // 10 min for 2 h
        assertEquals(5 * 60_000L, SeekRamp.stepMs(10_000L, 60_000L, 22 * 60_000L)) // short episode: 5 min floor
        assertEquals(10 * 60_000L, SeekRamp.stepMs(10_000L, 60_000L, 0L)) // unknown duration
    }

    @Test fun neverBelowTheSettingAndMonotonic() {
        assertEquals(60_000L, SeekRamp.stepMs(60_000L, ramp + 100L, film))
        var last = 0L
        for (t in 0L..20_000L step 50) {
            val s = SeekRamp.stepMs(10_000L, t, film)
            assertTrue(s >= last); last = s
        }
    }

    @Test fun continuousSpeedIsSteadyForThreeSecondsThenRamps() {
        // before the ramp: the user's step per HOLD_STEP_MS, constant (no acceleration)
        val steady = 10_000.0 / SeekRamp.HOLD_STEP_MS
        for (t in 0L until ramp step 100) assertEquals(steady, SeekRamp.speed(10_000L, t, film), 0.001)
        assertTrue(SeekRamp.speed(10_000L, ramp, film) > steady)
        // doubles every 1.25 s once ramping
        assertEquals(2 * SeekRamp.speed(10_000L, ramp + 400L, film), SeekRamp.speed(10_000L, ramp + 1_650L, film), 0.001)
        // capped: 10 min per 150 ms on a 2 h film
        assertEquals(film / 12 / 150.0, SeekRamp.speed(10_000L, 60_000L, film), 0.001)
        // a 2 h film still crosses in a reasonable hold (60 fps)
        var pos = 0.0; var t = 0L
        while (pos < film) { pos += SeekRamp.speed(30_000L, t, film) * 16; t += 16 }
        assertTrue("took ${t}ms", t in 7_000L..14_000L)
    }
}

/** Press vs hold, from key-repeat information only (Android repeats: first after 500 ms, then every 50 ms). */
class SeekHoldTest {
    private val film = 2 * 3_600_000L
    private val base = 10_000L

    /** A real hold of [dir] from [from] for [forMs]: the fresh down, then auto-repeats. Returns the distance moved. */
    private fun SeekHold.hold(dir: Int, from: Long, forMs: Long, steps: MutableList<Long>? = null): Long {
        var moved = press(dir, false, from, base, film).also { steps?.add(it) }
        var t = from + 500
        while (t <= from + forMs) {
            val s = press(dir, true, t, base, film)
            if (s > 0) steps?.add(s)
            moved += s
            t += 50
        }
        keyUp()
        return moved
    }

    @Test fun singlePressIsOneStep() {
        val h = SeekHold()
        assertEquals(base, h.press(+1, false, 1_000L, base, film))
        h.keyUp()
        assertEquals(0L, h.heldMs(1_100L))
    }

    @Test fun doublePressIsTwoSteps() {
        val h = SeekHold()
        var moved = h.press(+1, false, 0L, base, film); h.keyUp()
        moved += h.press(+1, false, 120L, base, film); h.keyUp() // 120 ms later: still a separate press
        assertEquals(2 * base, moved)
    }

    @Test fun triplePressIsThreeSteps() {
        val h = SeekHold()
        var moved = 0L
        for (t in listOf(0L, 90L, 180L)) { moved += h.press(+1, false, t, base, film); h.keyUp() }
        assertEquals(3 * base, moved)
        assertFalse(h.keyDown(+1, false, 270L)) // a fourth press is still fresh
    }

    @Test fun holdUnderThreeSecondsStepsSteadily() {
        val h = SeekHold()
        val steps = mutableListOf<Long>()
        val moved = h.hold(+1, 0L, 2_950L, steps)
        assertTrue(steps.all { it == base }) // no acceleration
        // the press, then one step per 250 ms of repeats (500 … 2750 ms)
        assertEquals(1 + 10, steps.size)
        assertEquals(11 * base, moved)
    }

    @Test fun holdOverThreeSecondsAccelerates() {
        val h = SeekHold()
        assertFalse(h.keyDown(+1, false, 0L))
        var t = 500L
        while (t < SeekRamp.RAMP_AFTER_MS) {
            assertTrue(h.keyDown(+1, true, t))
            assertEquals(base / SeekRamp.HOLD_STEP_MS.toDouble(), SeekRamp.speed(base, h.heldMs(t), film), 0.001)
            t += 50
        }
        assertTrue(h.keyDown(+1, true, 4_000L))
        assertEquals(4_000L, h.heldMs(4_000L))
        assertTrue(SeekRamp.speed(base, h.heldMs(4_000L), film) > base / SeekRamp.HOLD_STEP_MS.toDouble())

        val steps = mutableListOf<Long>()
        SeekHold().hold(+1, 0L, 6_000L, steps)
        assertTrue(steps.any { it > base })
        assertEquals(base, steps.first())
    }

    @Test fun releaseResetsTheAcceleration() {
        val h = SeekHold()
        h.hold(+1, 0L, 6_000L)
        assertEquals(0L, h.heldMs(6_010L))
        // pressed again right away: one plain step, and the hold clock starts over
        assertEquals(base, h.press(+1, false, 6_050L, base, film))
        assertEquals(base, h.press(+1, true, 6_550L, base, film))
        assertEquals(500L, h.heldMs(6_550L))
    }

    @Test fun directionChangeResetsTheAcceleration() {
        val h = SeekHold()
        h.press(+1, false, 0L, base, film)
        var t = 500L
        while (t <= 5_000L) { h.press(+1, true, t, base, film); t += 50 }
        assertTrue(h.heldMs(5_000L) >= SeekRamp.RAMP_AFTER_MS)
        // the other key goes down (its up for → may come later or be lost): a fresh step back
        assertEquals(base, h.press(-1, false, 5_020L, base, film))
        assertEquals(0L, h.heldMs(5_020L))
        // a stray repeat of the other direction starts over too
        assertFalse(h.keyDown(+1, true, 5_100L))
        assertEquals(0L, h.heldMs(5_100L))
    }

    @Test fun repeatsAreThrottledToTheHoldCadence() {
        val h = SeekHold()
        h.press(+1, false, 0L, base, film)
        // a fast keyboard auto-repeat (every 33 ms) still moves only every 250 ms before the ramp
        var moved = 0L
        var t = 300L
        while (t <= 1_300L) { moved += h.press(+1, true, t, base, film); t += 33 }
        assertTrue("moved $moved", moved in 3 * base..5 * base)
    }
}
