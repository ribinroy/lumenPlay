package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerFallbackTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Jelly")
    private val onPlex = MediaItem(plex, "1", MediaType.MOVIE, "Dune")
    private val onJf = MediaItem(jf, "abc", MediaType.MOVIE, "Dune")

    @Test fun picksTheOtherServersCopyOnce() {
        assertEquals(onJf, ServerFallback.pick(onPlex, listOf(onPlex, onJf), setOf("PLEX:p")))
        assertNull(ServerFallback.pick(onPlex, listOf(onPlex, onJf), setOf("PLEX:p", "JELLYFIN:j")))
        assertNull(ServerFallback.pick(onPlex, listOf(onPlex), setOf("PLEX:p")))
        // never a different kind of item (e.g. a trailer that shares ids)
        assertNull(ServerFallback.pick(onPlex, listOf(onJf.copy(type = MediaType.OTHER)), emptySet()))
    }

    @Test fun startsWhereTheFailedCopyWas() {
        assertEquals(754_000L, ServerFallback.startAt(754_000L, everPlayed = true, requestedMs = 10_000L))
        assertEquals(-1L, ServerFallback.startAt(0L, everPlayed = false, requestedMs = -1L))
        assertEquals(10_000L, ServerFallback.startAt(3_000L, everPlayed = false, requestedMs = 10_000L))
    }

    @Test fun noticeNamesBothServers() {
        assertEquals("Switched to Jellyfin — the Plex copy couldn't play", ServerFallback.message(ServerKind.PLEX, ServerKind.JELLYFIN))
    }
}
