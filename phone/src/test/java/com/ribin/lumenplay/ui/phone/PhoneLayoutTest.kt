package com.ribin.lumenplay.ui.phone

import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.ui.settings.connect.JellyfinConnect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormFactorTest {
    @Test fun leanbackWithATouchscreenIsTv() =
        assertEquals(FormFactor.TV, FormFactor.decide(television = false, touchscreen = true, leanback = true))
    @Test fun televisionModeIsTv() = assertEquals(FormFactor.TV, FormFactor.decide(television = true, touchscreen = true))
    @Test fun noTouchscreenIsTv() = assertEquals(FormFactor.TV, FormFactor.decide(television = false, touchscreen = false))
    @Test fun onlyAPlainTouchDeviceIsAPhone() {
        assertEquals(FormFactor.PHONE, FormFactor.decide(television = false, touchscreen = true, leanback = false))
        for (tv in listOf(false, true)) for (touch in listOf(false, true)) for (lb in listOf(false, true)) {
            val expected = if (!tv && touch && !lb) FormFactor.PHONE else FormFactor.TV
            assertEquals("tv=$tv touch=$touch leanback=$lb", expected, FormFactor.decide(tv, touch, lb))
        }
    }
    @Test fun debugOverrideWins() {
        assertEquals(FormFactor.PHONE, FormFactor.decide(television = true, touchscreen = false, leanback = true, debugOverride = "phone"))
        assertEquals(FormFactor.TV, FormFactor.decide(television = false, touchscreen = true, debugOverride = "TV"))
        assertEquals(FormFactor.PHONE, FormFactor.decide(television = false, touchscreen = true, debugOverride = "nonsense"))
    }
}

class DimsTest {
    @Test fun phoneCardsAreTheTvCardsScaledForTouch() {
        val d = Dims.of(412, 915)
        assertFalse(d.tablet); assertFalse(d.landscape)
        // TV landscape card 114 dp tall (16:9) ×1.15, TV poster 125 dp tall (2:3) ×1.3
        assertEquals(131.dp, d.landH); assertEquals(233.dp, d.landW)
        // posters at the 2-column grid's width: two plus a peek in a rail
        assertEquals(240.dp, d.posterH); assertEquals(160.dp, d.posterW)
        assertTrue(d.heroOverview)
    }

    @Test fun phoneLandscapeDropsTheOverview() {
        val d = Dims.of(915, 412)
        assertFalse(d.tablet); assertTrue(d.landscape)
        assertFalse(d.heroOverview)
    }

    @Test fun tabletFromTheShortSide() {
        assertTrue(Dims.of(800, 1280).tablet)
        assertTrue(Dims.of(1280, 800).tablet)
        assertFalse(Dims.of(599, 1000).tablet)
        assertTrue(Dims.of(1280, 800).posterH > Dims.of(915, 412).posterH) // tablet posters beat a landscape phone's
    }

    @Test fun cardAspectsMatchTheTv() {
        for ((w, h) in listOf(412 to 915, 915 to 412, 800 to 1280)) {
            val d = Dims.of(w, h)
            assertEquals(d.posterW.value * 1.5f, d.posterH.value, 1f)
            assertEquals(d.landH.value * 16f / 9f, d.landW.value, 1f)
        }
    }
}

class CardScaleTest {
    @Test fun typeGrowsGentlyWithTheCard() {
        assertEquals(1f, cardScale(CardStyle.PORTRAIT, 109.dp), 0.001f)
        assertEquals(1.13f, cardScale(CardStyle.PORTRAIT, 160.dp), 0.01f)
        assertEquals(1.23f, cardScale(CardStyle.PORTRAIT, 182.dp), 0.001f)
        assertEquals(1f, cardScale(CardStyle.LANDSCAPE, 233.dp), 0.001f)
    }
}

class GridColumnsTest {
    @Test fun twoWidePostersOnAPhoneHeldUpright() = assertEquals(2, gridColumns(412f - 36f, 12f))
    @Test fun neverFewerThanTwo() = assertEquals(2, gridColumns(200f, 12f))
    @Test fun landscapePhoneAndTabletFitMoreAtThatWidth() {
        assertEquals(4, gridColumns(882f - 48f, 12f))
        assertEquals(4, gridColumns(800f - 64f, 16f))
    }
}

class TvScaleTest {
    @Test fun buttonsAndCardTextKeepTheTvRatio() {
        // TV: button 38 dp tall with 13.5 sp text; card title 10.5 sp on a 114 dp card
        assertEquals(45.6f, TvScale.dp(38f).value, 0.01f)
        assertEquals(13.65f, TvScale.sp(10.5f).value, 0.01f)
    }
}

class ClockTest {
    @Test fun clock() {
        assertEquals("4:05", clock(245_000))
        assertEquals("1:02:03", clock(3_723_000))
        assertEquals("0:00", clock(-5))
    }
}

/** Typed server addresses (the phone's password and address sheets use JellyfinConnect.normalize). */
class AddressTest {
    @Test fun bareHostGetsTheDefaultPort() = assertEquals("http://192.168.0.20:8096", JellyfinConnect.normalize("192.168.0.20"))
    @Test fun explicitPortKept() = assertEquals("http://192.168.0.20:8920", JellyfinConnect.normalize(" 192.168.0.20:8920/ "))
    @Test fun junkRefused() {
        assertNull(JellyfinConnect.normalize(""))
        assertNull(JellyfinConnect.normalize("not an address"))
        assertNull(JellyfinConnect.normalize("ftp://host"))
    }
}

/** Home's lazy load on a phone follows the list: its top row on screen and how many rows fit. */
class PhoneLazyWindowTest {
    @Test fun topRowAndCount() = assertEquals("movies" to 3, lazyWindow(listOf("movies", "shows", "lib:1")))
    @Test fun theOfflineBannerIsNoRow() = assertEquals("continue_watching" to 2, lazyWindow(listOf("offline", "continue_watching", "up_next")))
    @Test fun nothingOnScreenYetIsTheTop() = assertEquals(null to 1, lazyWindow(emptyList()))
}
