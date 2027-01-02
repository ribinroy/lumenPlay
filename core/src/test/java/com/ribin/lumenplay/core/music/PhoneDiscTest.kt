package com.ribin.lumenplay.core.music

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Web: coverRoll.test.ts. */
class PhoneDiscTest {
    private fun at(p: Float) = PhoneSwipes.disc(p).let { floatArrayOf(it.x, it.y, it.turn, it.scale, it.alpha) }

    @Test fun aSwipeTurnsTheCoverAway() {
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 1f, 1f), at(0f), 0.01f)
        assertArrayEquals(floatArrayOf(1f, 0.38f, 42f, 0.6f, 0f), at(1f), 0.01f)
        assertArrayEquals(floatArrayOf(-1f, 0.38f, -42f, 0.6f, 0f), at(-1f), 0.01f)
        assertEquals(0.5f, PhoneSwipes.disc(0.5f).alpha, 0.01f)
    }
}
