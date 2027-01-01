package com.ribin.lumenplay.ui.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The update card's focus: taken once, never under a menu or a thumb, and given back where it was. */
class UpdateCardStateTest {
    private var given = 0
    private val card = UpdateCardState().apply { shown = true; version = "0.6.1" }
    private fun offer(version: String? = "0.6.1", clear: Boolean = true, sinceKeyMs: Long = 5000, now: Long = 100_000, focused: Boolean = true) =
        card.offer(version, clear, sinceKeyMs, now) { if (focused) ({ given++ }) else null }

    @Test fun `it takes the focus when it appears and gives it back once`() {
        assertTrue(offer())
        assertTrue(card.held)
        card.leave()
        card.leave()
        assertEquals(listOf(false, 1), listOf(card.held, given))
    }

    @Test fun `once per appearance`() {
        offer(); card.leave()
        card.shown = false; card.shown = true
        assertFalse(offer())
        card.version = "0.6.2"
        assertTrue(offer("0.6.2"))
    }

    @Test fun `not while keys are pressed, under a menu, without a card, or with no focus to give back`() {
        assertFalse(offer(sinceKeyMs = 400))
        assertFalse(offer(clear = false))
        assertFalse(offer(focused = false))
        card.shown = false
        assertFalse(offer())
        card.shown = true
        assertTrue(offer())
    }

    @Test fun `an early or held OK doesn't count, one after the remote led here does at once`() {
        offer(now = 100_000)
        assertEquals(listOf(false, true, false), listOf(card.okCounts(100_500, false), card.okCounts(100_700, false), card.okCounts(109_000, true)))
        card.leave()
        card.take { given++ }
        assertTrue(card.okCounts(100_100, false))
    }

    @Test fun `a page knows that the focus is only coming back`() {
        var seen = false
        card.take { seen = card.giving }
        card.leave()
        assertEquals(listOf(true, false), listOf(seen, card.giving))
    }

    @Test fun `another page with the focus gets nothing taken away`() {
        offer(); card.drop(); card.leave()
        assertEquals(listOf(false, 0), listOf(card.held, given))
    }
}
