package com.ribin.lumenplay.mobile

import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.mobile.ui.Dims
import com.ribin.lumenplay.mobile.ui.components.Texts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DimsTest {
    @Test fun phonePortrait() {
        val d = Dims.of(411, 891)
        assertFalse(d.tablet); assertFalse(d.landscape)
        assertEquals(112.dp, d.posterW); assertEquals(168.dp, d.posterH)
        assertEquals(232.dp, d.landW)
        assertFalse(d.sideBySide)
    }

    @Test fun phoneLandscapeIsCompact() {
        val d = Dims.of(891, 411)
        assertFalse(d.tablet); assertTrue(d.landscape)
        assertEquals(104.dp, d.posterW)
        assertTrue(d.heroH < 100.dp) // one-line hero, no overview
    }

    @Test fun tabletFromShortSide() {
        assertTrue(Dims.of(800, 1280).tablet)
        assertTrue(Dims.of(1280, 800).tablet)
        assertFalse(Dims.of(599, 1000).tablet)
        assertEquals(144.dp, Dims.of(800, 1280).posterW)
    }

    @Test fun posterCardsAreTwoByThree() {
        for ((w, h) in listOf(411 to 891, 891 to 411, 800 to 1280)) {
            val d = Dims.of(w, h)
            assertEquals(d.posterW.value * 1.5f, d.posterH.value, 0.5f)
        }
    }
}

class TextsTest {
    private val server = Server(ServerKind.JELLYFIN, "s1", "Home")

    @Test fun episodeTitleAndSubtitle() {
        val ep = MediaItem(server, "e1", MediaType.EPISODE, "Pilot", seriesTitle = "The Show", seasonNumber = 1, episodeNumber = 2)
        assertEquals("The Show", Texts.title(ep))
        assertEquals("S1 E2 · Pilot", Texts.subtitle(ep))
    }

    @Test fun timeLeftOnlyWhileInProgress() {
        val m = MediaItem(server, "m1", MediaType.MOVIE, "Film", durationMs = 100 * 60_000L, resumePositionMs = 28 * 60_000L)
        assertEquals("1 h 12 min left", Texts.left(m))
        assertNull(Texts.left(m.copy(resumePositionMs = 0)))
        assertNull(Texts.left(m.copy(played = true)))
    }

    @Test fun clock() {
        assertEquals("4:05", Texts.clock(245_000))
        assertEquals("1:02:03", Texts.clock(3_723_000))
    }
}
