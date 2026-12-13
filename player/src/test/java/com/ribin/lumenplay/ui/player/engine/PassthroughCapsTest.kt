package com.ribin.lumenplay.ui.player.engine

import androidx.media3.common.C
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassthroughCapsTest {
    private val hdmi = setOf(C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC, C.ENCODING_DTS, C.ENCODING_DTS_HD, C.ENCODING_DOLBY_TRUEHD)
    private val all = setOf("ac3", "eac3", "dts", "dtshd", "truehd")

    @Test fun everythingAllowed_keepsDeviceCapabilities() {
        assertNull(PassthroughCaps.allowedEncodings(false, all, hdmi::contains))
    }

    @Test fun disabledFormatsAreNotOffered_enabledSupportedOnesAre() {
        val caps = PassthroughCaps.allowedEncodings(false, setOf("ac3", "eac3"), hdmi::contains)!!.toSet()
        assertFalse(C.ENCODING_DTS in caps)
        assertFalse(C.ENCODING_DTS_HD in caps)
        assertFalse(C.ENCODING_DOLBY_TRUEHD in caps)
        assertTrue(C.ENCODING_AC3 in caps)
        assertTrue(C.ENCODING_E_AC3 in caps)
        assertTrue(C.ENCODING_E_AC3_JOC in caps)
        assertTrue(C.ENCODING_PCM_16BIT in caps)
    }

    @Test fun enabledButUnsupportedFormatIsNotOffered() {
        val sink = setOf(C.ENCODING_AC3, C.ENCODING_DTS)
        // E-AC3 enabled but the sink lacks it; DTS supported but disabled
        val caps = PassthroughCaps.allowedEncodings(false, setOf("ac3", "eac3"), sink::contains)!!.toSet()
        assertTrue(C.ENCODING_AC3 in caps)
        assertFalse(C.ENCODING_E_AC3 in caps)
        assertFalse(C.ENCODING_DTS in caps)
    }

    @Test fun allSupportedAllowed_evenIfMoreAreEnabled_keepsDevice() {
        val sink = setOf(C.ENCODING_AC3)
        assertNull(PassthroughCaps.allowedEncodings(false, setOf("ac3", "truehd"), sink::contains))
    }

    @Test fun off_isPcmOnly() {
        assertArrayEquals(intArrayOf(C.ENCODING_PCM_16BIT), PassthroughCaps.allowedEncodings(true, all, hdmi::contains))
    }

    @Test fun pcmOnlyDevice_keepsDevice() {
        assertNull(PassthroughCaps.allowedEncodings(true, all) { false })
    }
}
