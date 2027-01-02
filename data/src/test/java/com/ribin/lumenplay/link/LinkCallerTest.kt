package com.ribin.lumenplay.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkCallerTest {
    @Test fun theCallingPackageWins() =
        assertEquals("com.ribin.lumentv", LinkCaller.callerPackage("com.ribin.lumentv", "android-app", "com.other", referrerExtra = true))

    @Test fun theSystemReferrerNamesTheSender() =
        assertEquals("com.ribin.lumentv", LinkCaller.callerPackage(null, "android-app", "com.ribin.lumentv", referrerExtra = false))

    @Test fun aReferrerExtraCouldBeForged() =
        assertNull(LinkCaller.callerPackage(null, "android-app", "com.ribin.lumentv", referrerExtra = true))

    @Test fun noOrOddReferrerIsUnknown() {
        assertNull(LinkCaller.callerPackage(null, null, null, referrerExtra = false))
        assertNull(LinkCaller.callerPackage(null, "https", "com.ribin.lumentv", referrerExtra = false))
        assertNull(LinkCaller.callerPackage("", "android-app", "", referrerExtra = false))
    }
}
