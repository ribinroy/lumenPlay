package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.phone.PlayerGestures.Drag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerGesturesTest {
    @Test fun doubleTapSides() {
        assertEquals(-1, PlayerGestures.doubleTapSide(10f, 900f))
        assertEquals(0, PlayerGestures.doubleTapSide(450f, 900f))
        assertEquals(1, PlayerGestures.doubleTapSide(890f, 900f))
        assertEquals(0, PlayerGestures.doubleTapSide(5f, 0f))
    }

    @Test fun doubleTapSeekUsesTheSettingsStepsAndStaysInside() {
        assertEquals(50_000L, PlayerGestures.doubleTapTarget(60_000L, 600_000L, -1, 10, 30))
        assertEquals(90_000L, PlayerGestures.doubleTapTarget(60_000L, 600_000L, 1, 10, 30))
        assertEquals(0L, PlayerGestures.doubleTapTarget(4_000L, 600_000L, -1, 10, 30))
        assertEquals(599_000L, PlayerGestures.doubleTapTarget(590_000L, 600_000L, 1, 10, 30))
        // unknown duration: only the start is a bound
        assertEquals(100_000L, PlayerGestures.doubleTapTarget(70_000L, 0L, 1, 10, 30))
    }

    @Test fun dragKindByAxisAndSide() {
        assertEquals(Drag.SCRUB, PlayerGestures.dragKind(30f, 10f, 100f, 1000f))
        assertEquals(Drag.VOLUME, PlayerGestures.dragKind(2f, -30f, 800f, 1000f))
        assertEquals(Drag.BRIGHTNESS, PlayerGestures.dragKind(2f, 30f, 200f, 1000f))
    }

    @Test fun scrubSwipeMapsWidthToTwoMinutesOrTheTitle() {
        assertEquals(120_000L + 60_000L, PlayerGestures.scrubTarget(60_000L, 1000f, 1000f, 3_600_000L))
        assertEquals(0L, PlayerGestures.scrubTarget(60_000L, -1000f, 1000f, 3_600_000L))
        // a 60 s clip: a full swipe covers the clip, the last second excluded
        assertEquals(59_000L, PlayerGestures.scrubTarget(0L, 1000f, 1000f, 60_000L))
        assertEquals(30_000L, PlayerGestures.scrubTarget(0L, 500f, 1000f, 60_000L))
    }

    @Test fun verticalSwipeLevels() {
        // up by 70 % of the height = the whole range
        assertEquals(1f, PlayerGestures.level(0f, -700f, 1000f), 0.0001f)
        assertEquals(0.5f, PlayerGestures.level(0.5f, 0f, 1000f), 0.0001f)
        assertEquals(0.25f, PlayerGestures.level(0.6f, 245f, 1000f), 0.0001f)
        assertEquals(0f, PlayerGestures.level(0.2f, 900f, 1000f), 0.0001f)
    }

    @Test fun volumeSteps() {
        assertEquals(0, PlayerGestures.volumeStep(0f, 15))
        assertEquals(8, PlayerGestures.volumeStep(0.5f, 15))
        assertEquals(15, PlayerGestures.volumeStep(1.2f, 15))
    }

    @Test fun pinchHasHysteresis() {
        assertEquals(true, PlayerGestures.pinch(1.2f, filled = false))
        assertNull(PlayerGestures.pinch(1.2f, filled = true))
        assertEquals(false, PlayerGestures.pinch(0.8f, filled = true))
        assertNull(PlayerGestures.pinch(1.0f, filled = false))
    }

    @Test fun skipLabels() {
        assertEquals("−20 s", PlayerGestures.skipLabel(-1, 20))
        assertEquals("+30 s", PlayerGestures.skipLabel(1, 30))
    }
}
