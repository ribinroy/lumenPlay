package com.ribin.lumenplay.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaunchIntroTest {
    private val end = IntroMotion.DURATION

    @Test fun lastFrameIsTheStaticLogo() {
        val f = IntroMotion.front(end)
        // front card: rotate(8) about (50,56) → its bottom-left corner (26,74) lands here
        assertEquals(8f, f.angle, 1e-4f)
        assertEquals(23.73f, f.x, 0.01f)
        assertEquals(70.48f, f.y, 0.01f)
        assertEquals(1f, IntroMotion.zoom(end), 0f)
        for (c in IntroMotion.CARDS) {
            val (pose, alpha) = IntroMotion.card(end, c, f)!!
            assertEquals(c.home, pose)
            assertEquals(1f, alpha, 0f)
        }
    }

    @Test fun firstSwingKeepsTheCornerPinnedAndHidesTheCards() {
        for (t in listOf(0f, .5f, .7f)) {
            val f = IntroMotion.front(t)
            assertEquals(22f, f.x, 0f); assertEquals(69f, f.y, 0f)
            assertNull(IntroMotion.card(t, IntroMotion.CARDS[0], f))
        }
        assertEquals(-20f, IntroMotion.front(.78f).angle, 0.01f)
    }

    @Test fun cardsAreLeftBehindInOrder() {
        // just after the front passes violet (−9°) amber and violet are down, cyan still rides
        val t = generateSequence(.78f) { it + .005f }.first { IntroMotion.front(it).angle > -5f + 0f }
        val f = IntroMotion.front(t)
        val (amber, cyan) = IntroMotion.CARDS[0] to IntroMotion.CARDS[2]
        assertEquals(amber.home, IntroMotion.card(t, amber, f)!!.first)
        assertEquals(f.angle, IntroMotion.card(t, cyan, f)!!.first.angle, 0f)
    }
}
