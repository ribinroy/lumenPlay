package com.ribin.lumenplay.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Same cases as the web updater's (tv/web/test/update.test.ts), so both apps agree. */
class VersionOrderTest {
    @Test fun comparesNumericallyNotAsText() = assertTrue(isNewerVersion("0.10.1", "0.9.3"))

    @Test fun ignoresLeadingV() {
        assertTrue(isNewerVersion("v0.2.0", "0.1.0"))
        assertTrue(isNewerVersion("v1.0.0", "0.9.0"))
    }

    @Test fun sameVersionIsNotNewer() = assertFalse(isNewerVersion("0.1.0", "0.1.0"))

    @Test fun ignoresSuffix() = assertFalse(isNewerVersion("0.1.0", "0.1.0-dev"))

    @Test fun missingPartsCountAsZero() = assertFalse(isNewerVersion("0.1", "0.1.0"))

    @Test fun suffixedCandidateStillCompares() = assertTrue(isNewerVersion("1.0.0-beta", "0.9"))

    @Test fun olderIsNotNewer() = assertFalse(isNewerVersion("0.9.3", "0.10.1"))

    @Test fun releaseVersionCodeFollowsTheReleaseWorkflow() {
        assertEquals(319L, releaseVersionCode("0.3.19"))
        assertEquals(400L, releaseVersionCode("v0.4.0"))
        assertEquals(10203L, releaseVersionCode("1.2.3"))
        assertEquals(null, releaseVersionCode("0.4"))
        assertEquals(null, releaseVersionCode("0.4.0-beta"))
    }
}
