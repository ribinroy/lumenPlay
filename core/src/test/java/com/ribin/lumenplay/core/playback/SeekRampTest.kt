package com.ribin.lumenplay.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeekRampTest {
    private val film = 2 * 3_600_000L

    @Test fun shortPressUsesTheSetting() {
        assertEquals(10_000L, SeekRamp.stepMs(10_000L, 0L, film))
        assertEquals(10_000L, SeekRamp.stepMs(10_000L, 599L, film))
    }

    @Test fun doublesWhileHeld() {
        assertEquals(30_000L, SeekRamp.stepMs(10_000L, 600L, film))
        assertEquals(60_000L, SeekRamp.stepMs(10_000L, 1_850L, film))
        assertEquals(120_000L, SeekRamp.stepMs(10_000L, 3_100L, film))
        assertEquals(240_000L, SeekRamp.stepMs(10_000L, 4_350L, film))
    }

    @Test fun cappedByTitleLength() {
        assertEquals(film / 12, SeekRamp.stepMs(10_000L, 60_000L, film)) // 10 min for 2 h
        assertEquals(5 * 60_000L, SeekRamp.stepMs(10_000L, 60_000L, 22 * 60_000L)) // short episode: 5 min floor
        assertEquals(10 * 60_000L, SeekRamp.stepMs(10_000L, 60_000L, 0L)) // unknown duration
    }

    @Test fun neverBelowTheSettingAndMonotonic() {
        assertEquals(60_000L, SeekRamp.stepMs(60_000L, 700L, film))
        var last = 0L
        for (t in 0L..20_000L step 50) {
            val s = SeekRamp.stepMs(10_000L, t, film)
            assertTrue(s >= last); last = s
        }
    }

    @Test fun crossesAFilmInAboutTenSeconds() {
        // ~7 steps/s (150 ms throttle)
        var pos = 0L; var t = 0L
        while (pos < film) { pos += SeekRamp.stepMs(10_000L, t, film); t += 150 }
        assertTrue("took ${t}ms", t in 6_000L..12_000L)
    }

    @Test fun continuousSpeedMatchesTheStepCurve() {
        // start of a hold: the user's step per 150 ms (30 s → 200× real time)
        assertEquals(200.0, SeekRamp.speed(30_000L, 300L, film), 0.001)
        // doubles every 1.25 s once ramping
        assertEquals(2 * SeekRamp.speed(10_000L, 1_000L, film), SeekRamp.speed(10_000L, 2_250L, film), 0.001)
        // capped: 10 min per 150 ms on a 2 h film
        assertEquals(film / 12 / 150.0, SeekRamp.speed(10_000L, 60_000L, film), 0.001)
        // a 2 h film crosses in about ten seconds of holding (60 fps)
        var pos = 0.0; var t = 0L
        while (pos < film) { pos += SeekRamp.speed(30_000L, t, film) * 16; t += 16 }
        assertTrue("took ${t}ms", t in 5_000L..11_000L)
    }
}
