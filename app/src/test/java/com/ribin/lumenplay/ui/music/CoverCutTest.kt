package com.ribin.lumenplay.ui.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cover's shape on its way between the Music page's card and Now playing ([coverCut]). */
class CoverCutTest {
    // the card shows 470 x 288 of it, Now playing 530 x 530 (radius 26 in both)
    private fun at(f: Float, ring: Float = 4f) = coverCut(530f, 530f, f, scale = 470f / 530f, high = 288f / 470f, ring = ring, radius = 26f)
    private val k = 470f / 530f

    @Test fun `at the card it is the card's piece, inside its focus ring`() {
        val r = at(1f)
        assertEquals(280f, r.height * k, 0.1f)
        assertEquals(462f, r.width * k, 0.1f)
        assertEquals(22f, r.topLeftCornerRadius.x * k, 0.1f)
        assertEquals(265f, (r.top + r.bottom) / 2, 0.1f)
        assertEquals(288f, at(1f, ring = 0f).height * k, 0.1f)
    }

    @Test fun `on Now playing it is whole`() {
        val r = at(0f)
        assertEquals(listOf(0f, 0f, 530f, 530f, 26f), listOf(r.left, r.top, r.right, r.bottom, r.topLeftCornerRadius.x))
    }

    @Test fun `in between it only opens up, whichever way it goes`() {
        val all = (0..20).map { at(it / 20f).height }
        assertTrue(all.zipWithNext().all { (a, b) -> b < a })
    }
}
