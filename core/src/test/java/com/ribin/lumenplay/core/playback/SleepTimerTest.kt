package com.ribin.lumenplay.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepTimerTest {
    @Test fun timedOptionsCountDownFromTheirDeadline() {
        val d = SleepTimer.deadline(SleepOption.M30, 1_000L)!!
        assertEquals(1_000L + 30 * 60_000L, d)
        assertEquals(60_000L, SleepTimer.remainingMs(SleepOption.M30, d, d - 60_000L, 0, 0))
        assertEquals(0L, SleepTimer.remainingMs(SleepOption.M30, d, d + 5, 0, 0))
        assertNull(SleepTimer.deadline(SleepOption.OFF, 0))
        assertNull(SleepTimer.remainingMs(SleepOption.OFF, null, 0, 0, 0))
    }

    @Test fun endOfItemFollowsTheMedia() {
        assertEquals(5_000L, SleepTimer.remainingMs(SleepOption.END_OF_ITEM, null, 0, 95_000, 100_000))
        assertNull(SleepTimer.remainingMs(SleepOption.END_OF_ITEM, null, 0, 95_000, 0))
        assertTrue(SleepTimer.expired(SleepOption.END_OF_ITEM, 200))
        assertFalse(SleepTimer.expired(SleepOption.END_OF_ITEM, 5_000))
    }

    @Test fun volumeFadesOverTheLastTenSeconds() {
        assertEquals(1f, SleepTimer.volume(null), 0f)
        assertEquals(1f, SleepTimer.volume(60_000), 0f)
        assertEquals(0.25f, SleepTimer.volume(5_000), 0.001f)
        assertEquals(0f, SleepTimer.volume(0), 0f)
        assertTrue(SleepTimer.expired(SleepOption.M60, 0))
        assertFalse(SleepTimer.expired(SleepOption.M60, 1))
    }

    @Test fun chipLabelRoundsUp() {
        assertEquals("30 min", SleepTimer.chipLabel(SleepOption.M30, 30 * 60_000L))
        assertEquals("1 min", SleepTimer.chipLabel(SleepOption.M30, 1_000L))
        assertEquals("Off", SleepTimer.chipLabel(SleepOption.OFF, null))
        assertEquals("End of this episode", SleepOption.END_OF_ITEM.label(episode = true))
    }
}
