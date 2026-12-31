package com.ribin.lumenplay.ui.player.engine

import com.ribin.lumenplay.ui.player.engine.CueTimeline.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cues behind [TimedTextRenderer]: what shows when, also going back in time. */
class CueTimelineTest {
    private fun CueTimeline<String>.on(t: Long) = at(t).map { it.value }

    @Test fun showsACueFromItsStartToItsEndAndAgainWhenTimeGoesBack() {
        val t = CueTimeline<String>()
        t.add(Entry(10, 20, "a"))
        t.add(Entry(30, 40, "b"))
        assertEquals(emptyList<String>(), t.on(9))
        assertEquals(listOf("a"), t.on(10))
        assertEquals(emptyList<String>(), t.on(20))
        assertEquals(listOf("b"), t.on(35))
        assertEquals(listOf("a"), t.on(15)) // moved later: the past one is due again
    }

    @Test fun overlapsShowTogetherLongerFirst() {
        val t = CueTimeline<String>()
        t.add(Entry(20, 30, "late"))
        t.add(Entry(10, 25, "short"))
        t.add(Entry(10, 40, "long"))
        assertEquals(listOf("long", "short", "late"), t.on(22))
    }

    @Test fun replacingCuesEndWithTheNext() {
        val t = CueTimeline<String>(replace = true)
        t.add(Entry(10, null, "a"))
        t.add(Entry(20, null, "")) // a picture subtitle's "clear"
        t.add(Entry(30, 35, "b"))
        assertEquals(listOf("a"), t.on(19))
        assertEquals(listOf(""), t.on(29))
        assertEquals(emptyList<String>(), t.on(36))
    }

    @Test fun dropsOnlyWhatIsOver() {
        val t = CueTimeline<String>(replace = true)
        t.add(Entry(10, null, "a"))
        t.add(Entry(20, null, "b"))
        t.dropBefore(15)
        assertEquals(listOf("a"), t.on(12))
        t.dropBefore(25)
        assertEquals(emptyList<String>(), t.on(12))
        assertEquals(listOf("b"), t.on(100))
    }

    @Test fun knowsWhetherMoreIsComing() {
        val t = CueTimeline<String>()
        assertFalse(t.changesAfter(0))
        t.add(Entry(10, 20, "a"))
        assertTrue(t.changesAfter(15))
        assertFalse(t.changesAfter(20))
    }
}
