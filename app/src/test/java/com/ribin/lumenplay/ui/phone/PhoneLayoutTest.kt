package com.ribin.lumenplay.ui.phone

import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.emby.EmbyAuth
import com.ribin.lumenplay.ui.settings.connect.JellyfinConnect
import com.ribin.lumenplay.ui.settings.connect.PasswordErrors
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormFactorTest {
    @Test fun televisionIsTv() = assertEquals(FormFactor.TV, FormFactor.decide(television = true, touchscreen = true))
    @Test fun noTouchscreenIsTv() = assertEquals(FormFactor.TV, FormFactor.decide(television = false, touchscreen = false))
    @Test fun touchDeviceIsPhone() = assertEquals(FormFactor.PHONE, FormFactor.decide(television = false, touchscreen = true))
    @Test fun debugOverrideWins() {
        assertEquals(FormFactor.PHONE, FormFactor.decide(television = true, touchscreen = false, debugOverride = "phone"))
        assertEquals(FormFactor.TV, FormFactor.decide(television = false, touchscreen = true, debugOverride = "TV"))
        assertEquals(FormFactor.PHONE, FormFactor.decide(television = false, touchscreen = true, debugOverride = "nonsense"))
    }
}

class DimsTest {
    @Test fun phonePortraitMatchesWebPhoneMode() {
        val d = Dims.of(412, 915)
        assertFalse(d.tablet); assertFalse(d.landscape)
        assertEquals(112.dp, d.posterW); assertEquals(168.dp, d.posterH)
        assertEquals(232.dp, d.landW); assertEquals(130.dp, d.landH)
        assertEquals(16.dp, d.gutter)
        assertTrue(d.heroOverview)
    }

    @Test fun phoneLandscapeIsCompact() {
        val d = Dims.of(915, 412)
        assertFalse(d.tablet); assertTrue(d.landscape)
        assertEquals(104.dp, d.posterW)
        assertFalse(d.heroOverview)
    }

    @Test fun tabletFromTheShortSide() {
        assertTrue(Dims.of(800, 1280).tablet)
        assertTrue(Dims.of(1280, 800).tablet)
        assertFalse(Dims.of(599, 1000).tablet)
    }

    @Test fun postersAreTwoByThree() {
        for ((w, h) in listOf(412 to 915, 915 to 412, 800 to 1280)) {
            val d = Dims.of(w, h)
            assertEquals(d.posterW.value * 1.5f, d.posterH.value, 0.5f)
        }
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

/** The password form's error text, checked against what :core's AuthenticateByName really fails with. */
class PasswordErrorsTest {
    private fun signInAgainst(response: MockResponse): Throwable = MockWebServer().use { server ->
        server.enqueue(response)
        server.start()
        runBlocking {
            EmbyAuth(ClientIdentity("dev", "1"), OkHttpClient()).signIn(server.url("/").toString(), "user", "pw").exceptionOrNull()!!
        }
    }

    @Test fun unauthorizedIsWrongUserNameOrPassword() {
        val e = signInAgainst(MockResponse().setResponseCode(401))
        assertEquals(PasswordErrors.WRONG, PasswordErrors.message(e, "Jellyfin"))
        assertEquals("Wrong user name or password.", PasswordErrors.WRONG)
    }

    @Test fun otherHttpFailuresNameTheServerAndStatus() {
        val e = signInAgainst(MockResponse().setResponseCode(500))
        assertEquals("Jellyfin sign-in failed (HTTP 500).", PasswordErrors.message(e, "Jellyfin"))
    }

    @Test fun anythingElseIsGeneric() =
        assertEquals("Jellyfin sign-in failed. Try again.", PasswordErrors.message(java.io.IOException("timeout"), "Jellyfin"))
}
