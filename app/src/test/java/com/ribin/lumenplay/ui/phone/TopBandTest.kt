package com.ribin.lumenplay.ui.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The dark band at the top of the phone pages (the web: tv/web/test/topBand.test.ts). */
class TopBandTest {
    private fun run(vararg ys: Float) = ys.fold(false to emptyList<Boolean>()) { (was, all), y -> bandShown(was, y).let { it to all + it } }.second

    @Test fun noneAtTheTopOfAPage() {
        assertFalse(bandShown(false, 0f))
        assertFalse(bandShown(true, 0f))
    }

    @Test fun thereAtOnceOnAPageOpenedFurtherDown() = assertTrue(bandShown(false, 400f))

    @Test fun aPageRestingAtTheThresholdDoesNotMakeItFlicker() {
        assertEquals(listOf(false, true, true, true, true), run(6f, 9f, 7f, 5f, 8f))
        assertEquals(listOf(true, false, false, false, true), run(20f, 3f, 5f, 8f, 9f))
    }
}
