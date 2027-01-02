package com.ribin.lumenplay.cast

import com.ribin.lumenplay.ui.phone.FormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where Cast is offered, and that a device without Google Play services gets no button and no crash. */
class CastGateTest {
    @Test fun tvLayoutNeverStartsTheSdk() {
        var called = false
        assertNull(CastGate.start(phoneLayout = FormFactor.decide(television = true, touchscreen = false) == FormFactor.PHONE, playServicesOk = { true }) { called = true; Any() })
        assertFalse(called)
    }

    @Test fun noPlayServicesMeansNoCastAndNoCrash() {
        var called = false
        assertNull(CastGate.start(phoneLayout = true, playServicesOk = { false }) { called = true; Any() })
        assertFalse(called)
        // the availability check itself throwing (no Play services package at all) is "no Cast" too
        assertNull(CastGate.start(phoneLayout = true, playServicesOk = { throw SecurityException("no gms") }) { Any() })
    }

    @Test fun anSdkThatFailsToStartMeansNoCast() {
        assertNull(CastGate.start(phoneLayout = true, playServicesOk = { true }) { throw IllegalStateException("Failed to load module") })
        assertNull(CastGate.start(phoneLayout = true, playServicesOk = { true }) { throw RuntimeException("Unable to load Cast module") })
        assertNull(CastGate.start(phoneLayout = true, playServicesOk = { true }) { throw NoClassDefFoundError("com/google/android/gms/cast/framework/CastContext") })
    }

    @Test fun aPhoneWithPlayServicesStartsIt() {
        assertEquals("ctx", CastGate.start(phoneLayout = true, playServicesOk = { true }) { "ctx" })
    }

    @Test fun theButtonShowsOnlyWithADeviceOrASession() {
        assertFalse(CastUiState().buttonVisible)
        assertFalse(CastUiState(supported = false, devices = listOf(CastTarget("1", "TV"))).buttonVisible)
        assertFalse(CastUiState(supported = true).buttonVisible)
        assertTrue(CastUiState(supported = true, devices = listOf(CastTarget("1", "TV"))).buttonVisible)
        assertTrue(CastUiState(supported = true, connectedTo = "TV").buttonVisible)
        assertTrue(CastUiState(supported = true, connecting = true).buttonVisible)
    }
}
