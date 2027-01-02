package com.ribin.lumenplay.ui.music

import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.navTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Up from an album's first song: the page is at its very top again (web: tv/web/test/musicScroll.test.ts). */
class MusicScrollTest {
    private val box = 968f
    /** As on a TV, in px: the head from 44 to 384 below the page's top, its buttons from 308 on. Where the page then is, scrolled [was] before. */
    private fun after(was: Float, top: Float, bottom: Float) = (was + PageScroll.calculateScrollDistance(top - was, bottom - top, box)).coerceAtLeast(0f)

    @Test fun theHeadAsAWholeGoesToTheTop() {
        for (was in listOf(0f, 110f, 224f, 300f)) assertEquals(0f, after(was, 44f, 384f), 0f)
    }

    @Test fun theButtonAloneWouldStopUnderTheFade() = assertTrue(after(224f, 308f, 384f) > 100f)

    @Test fun everyIconOfTheMenuHasANameToBeRead() =
        assertEquals(listOf("Home", "Movies", "Shows", "Live TV", "Music", "Favorites", "Search", "Settings"), navTabs(active = true, live = true, music = true).map(NavTab::label))
}
