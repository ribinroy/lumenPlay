package com.ribin.lumenplay.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientIdentityTest {
    @Test fun jellyfinHeaderCannotBeBrokenOutOf() {
        val id = ClientIdentity(deviceId = "dev\", Token=\"evil", version = "1.0")
        val h = id.jellyfinAuthorization()
        assertFalse(h.contains("Token=\""))
        assertEquals(8, h.count { it == '"' }) // 4 fields, each exactly one quoted value
        assertTrue(h.startsWith("MediaBrowser Client=\"LumenPlay\""))
    }

    @Test fun jellyfinHeaderIncludesTokenWhenGiven() {
        assertTrue(Fixtures.IDENTITY.jellyfinAuthorization("abc").endsWith("Token=\"abc\""))
    }

    @Test fun plexHeadersCarryClientIdButNoToken() {
        val h = Fixtures.IDENTITY.plexHeaders()
        assertEquals("lumenplay-test-device", h["X-Plex-Client-Identifier"])
        assertFalse(h.containsKey("X-Plex-Token"))
    }
}
