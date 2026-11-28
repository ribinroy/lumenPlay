package com.ribin.lumenplay.core.link

import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepLinkTest {
    private val machine = "0123456789abcdef0123456789abcdef01234567"
    private val jfServer = "8f3c0d4be2a54b7c9d1e2f3a4b5c6d7e"
    private val jfItem = "a1b2c3d4e5f60718293a4b5c6d7e8f90"

    @Test fun parsesPlexPlayWithPosition() {
        val r = DeepLink.parse("lumenplay://play?server=plex:$machine&id=12345&pos=60000")!!
        assertEquals(DeepLinkRequest.Action.PLAY, r.action)
        assertEquals(ServerKind.PLEX, r.kind)
        assertEquals("12345", r.itemId)
        assertEquals(60000L, r.positionMs)
        assertEquals("PLEX:$machine", r.serverKey)
        assertTrue(r.matches(ServerKind.PLEX, machine))
    }

    @Test fun parsesJellyfinDetailsAndDropsPosition() {
        val r = DeepLink.parse("lumenplay://details?server=jellyfin:$jfServer&id=$jfItem&pos=5")!!
        assertEquals(DeepLinkRequest.Action.DETAILS, r.action)
        assertEquals(ServerKind.JELLYFIN, r.kind)
        assertNull(r.positionMs)
    }

    @Test fun positionIsOptional() {
        assertNull(DeepLink.parse("lumenplay://play?server=plex:$machine&id=1")!!.positionMs)
    }

    @Test fun roundTripsThroughBuild() {
        val r = DeepLinkRequest(DeepLinkRequest.Action.PLAY, ServerKind.JELLYFIN, jfServer, jfItem, 42L)
        assertEquals(r, DeepLink.parse(DeepLink.build(r)))
    }

    @Test fun rejectsMalformedOrHostileLinks() {
        listOf(
            null,
            "",
            "https://play?server=plex:$machine&id=1",                        // wrong scheme
            "lumenplay://delete?server=plex:$machine&id=1",                  // unknown action
            "lumenplay://play/extra?server=plex:$machine&id=1",              // path
            "lumenplay://play?server=kodi:$machine&id=1",                    // unknown kind
            "lumenplay://play?server=plex&id=1",                             // no server id
            "lumenplay://play?server=plex:../../x&id=1",                     // bad server id
            "lumenplay://play?server=plex:$machine&id=abc",                  // plex id must be numeric
            "lumenplay://play?server=plex:$machine&id=http%3A%2F%2Fevil",    // no URLs
            "lumenplay://play?server=jellyfin:$jfServer&id=12345",           // jellyfin id must be a guid
            "lumenplay://play?server=plex:$machine&id=1&pos=-5",             // negative position
            "lumenplay://play?server=plex:$machine&id=1&pos=1e9",
            "lumenplay://play?server=plex:$machine&id=1&pos=9999999999",     // > 48 h
            "lumenplay://play?server=plex:$machine&id=1&id=2",               // repeated key
            "lumenplay://play?server=plex:$machine&id=1#frag",
            "lumenplay://user@play?server=plex:$machine&id=1",
            "lumenplay://play:99?server=plex:$machine&id=1",
            "lumenplay://play",
            "lumenplay://play?server=plex:$machine&id=1&" + "x=".repeat(300),
        ).forEach { assertNull("should reject: $it", DeepLink.parse(it)) }
    }

    @Test fun ignoresUnknownParameters() {
        assertEquals("1", DeepLink.parse("lumenplay://play?server=plex:$machine&id=1&from=lumentv")!!.itemId)
    }

    @Test fun acceptsEmbyLinksWithNumericIds() {
        val r = DeepLink.parse("lumenplay://play?server=emby:0123456789abcdef0123456789abcdef&id=12345&pos=60000")
        org.junit.Assert.assertEquals(com.ribin.lumenplay.core.model.ServerKind.EMBY, r?.kind)
        org.junit.Assert.assertNull(DeepLink.parse("lumenplay://play?server=emby:0123456789abcdef0123456789abcdef&id=abc"))
    }
}
