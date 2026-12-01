package com.ribin.lumenplay.core.net

import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.PlaybackRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanHostTest {
    private val hash = "0123456789abcdef0123456789abcdef"

    @Test fun plexDirectPrivateAddressesAreLan() {
        listOf(
            "192-168-0-64.$hash.plex.direct",
            "10-0-0-5.$hash.plex.direct",
            "172-20-1-1.$hash.PLEX.DIRECT",
            "fd00--1.$hash.plex.direct",
            "192-168-0-64.$hash.plex.direct.", // trailing root dot
        ).forEach { assertTrue(it, isLanHost(it)) }
    }

    @Test fun plexDirectPublicOrMalformedIsRemote() {
        listOf(
            "84-12-1-9.$hash.plex.direct", // public WAN address
            "192-168-0-64.plex.direct", // no hash label
            "x.192-168-0-64.$hash.plex.direct", // extra label
            "192-168-0-999.$hash.plex.direct",
            "plex.direct",
            "192-168-0-64.$hash.plex.direct.evil.com",
        ).forEach { assertFalse(it, isLanHost(it)) }
    }

    @Test fun plainPrivateHostsStayLan() {
        assertTrue(isLanHost("192.168.0.20"))
        assertFalse(isLanHost("example.com"))
    }

    @Test fun cleartextGuardDoesNotWidenForPlexDirect() {
        // http to a plex.direct name must stay blocked: only the playback LAN decision widens
        assertFalse(isPrivateHost("192-168-0-64.$hash.plex.direct"))
    }

    @Test fun decodesAddress() {
        assertEquals("192.168.0.64", plexDirectAddress("192-168-0-64.$hash.plex.direct"))
        assertEquals("2a00:1::5", plexDirectAddress("2a00-1--5.$hash.plex.direct"))
        assertNull(plexDirectAddress("192-168-0-64.example.com"))
    }

    @Test fun plexDirectSessionCountsAsLocalForPlayback() {
        val server = Server(ServerKind.PLEX, "m", "Plex")
        assertTrue(PlaybackRepository.isLocal(PlexSession(server, "https://192-168-0-64.$hash.plex.direct:32400", "t")))
        assertFalse(PlaybackRepository.isLocal(PlexSession(server, "https://84-12-1-9.$hash.plex.direct:32400", "t")))
    }
}
