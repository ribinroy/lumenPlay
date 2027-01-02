package com.ribin.lumenplay.core.util

import org.junit.Assert.assertEquals
import org.junit.Test

class SortingTest {
    @Test fun ordersAsSortedByWithTheKeyAskedOnce() {
        val names = List(200) { "${(it * 37) % 23}-$it" } // many ties: the order within them must be kept
        var asked = 0
        val once = names.sortedByOnce { asked++; it.substringBefore('-') }
        assertEquals(names.sortedBy { it.substringBefore('-') }, once)
        assertEquals(names.size, asked)
    }
}
