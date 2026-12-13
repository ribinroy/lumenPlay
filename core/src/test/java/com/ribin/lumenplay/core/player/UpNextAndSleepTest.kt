package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.playback.SleepOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpNextAndSleepTest {
    private fun upNext() = UpNextController<String>().apply { reset(triggerAtMs = 100_000L); next = "S1E2" }

    private fun UpNextController<String>.at(pos: Long, shown: Boolean, dt: Long = 250L, playing: Boolean = true, auto: Boolean = true, sleepAtEnd: Boolean = false) =
        tick(pos, dt, playing, shown, sleepAtEnd, auto, countdownMs = 1_000L)

    @Test fun `card shows at its point, counts down while playing, then plays next`() {
        val u = upNext()
        assertEquals(UpNextController.Step.Off, u.at(99_999L, shown = false))
        assertEquals(UpNextController.Step.Show("S1E2", 1_000L), u.at(100_000L, shown = false))
        assertEquals(UpNextController.Step.Count(750L), u.at(100_250L, shown = true))
        assertEquals(UpNextController.Step.Hold, u.at(100_500L, shown = true, playing = false))
        assertEquals(UpNextController.Step.Count(500L), u.at(100_500L, shown = true))
        assertEquals(UpNextController.Step.PlayNext, u.at(101_000L, shown = true, dt = 600L))
    }

    @Test fun `no auto-play keeps the card without a countdown`() {
        val u = upNext()
        u.at(100_000L, shown = false, auto = false)
        assertEquals(UpNextController.Step.Hold, u.at(100_250L, shown = true, auto = false))
    }

    @Test fun `dismissed until a seek back before the card's point`() {
        val u = upNext()
        u.dismiss()
        assertEquals(UpNextController.Step.Off, u.at(100_000L, shown = false))
        assertEquals(false, u.seekedTo(100_500L))
        assertEquals(UpNextController.Step.Off, u.at(100_500L, shown = false))
        assertTrue(u.seekedTo(50_000L))
        assertEquals(UpNextController.Step.Show("S1E2", 1_000L), u.at(100_000L, shown = false))
    }

    @Test fun `sleeping at the end of the item, or a new title, turns it off`() {
        val u = upNext()
        assertEquals(UpNextController.Step.Off, u.at(100_000L, shown = false, sleepAtEnd = true))
        u.reset(triggerAtMs = 50_000L)
        assertNull(u.next)
        assertEquals(UpNextController.Step.Off, u.at(60_000L, shown = false))
    }

    @Test fun `sleep timer publishes whole minutes, fades, then expires`() {
        var now = 0L
        val s = SleepController { now }
        val m30 = SleepOption.M30
        assertEquals(30 * 60_000L, s.set(m30, 0L, 0L))
        // the chip went from "30 min" to "29 min" territory: published
        now = 1_000L
        val t0 = s.tick(m30, false, 0L, 0L, shownLeftMs = 30 * 60_000L) as SleepController.Tick.Running
        assertTrue(t0.publish)
        // a second later the same whole minute: not published again
        now = 2_000L
        val t1 = s.tick(m30, false, 0L, 0L, shownLeftMs = t0.leftMs) as SleepController.Tick.Running
        assertEquals(false, t1.publish)
        assertEquals(1f, t1.volume)
        // inside the last 10 s: published every tick, volume fading
        now = 30 * 60_000L - 5_000L
        val t2 = s.tick(m30, false, 0L, 0L, shownLeftMs = t1.leftMs) as SleepController.Tick.Running
        assertTrue(t2.publish)
        assertTrue(t2.volume < 1f)
        now = 30 * 60_000L
        assertTrue(s.tick(m30, false, 0L, 0L, t2.leftMs) is SleepController.Tick.Expired)
        assertNull(s.tick(SleepOption.OFF, false, 0L, 0L, null))
        assertNull(s.tick(SleepOption.END_OF_ITEM, true, 0L, 0L, null))
    }
}
