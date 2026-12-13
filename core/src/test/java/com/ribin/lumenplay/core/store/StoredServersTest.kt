package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredServersTest {
    private val plex = PlexConfig("http://192.168.1.2:32400", "P", "machine", "Den")
    private val jf = JellyfinConfig("http://192.168.1.3:8096", "J", "u1", "Anna", "srv", "Media", capabilities = ServerCapabilities(canWrite = true))

    @Test fun listKeepsKindOrderAndOnePerKind() {
        val s = StoredServers().with(jf).with(plex)
        assertEquals(listOf(ServerKind.PLEX, ServerKind.JELLYFIN), s.configs.map { it.kind })
        val replaced = s.with(plex.copy(serverName = "Attic"))
        assertEquals(2, replaced.configs.size)
        assertEquals("Attic", replaced.plex?.serverName)
        assertEquals(listOf(ServerKind.JELLYFIN), s.without(ServerKind.PLEX).configs.map { it.kind })
    }

    @Test fun homeCacheTagNamesServersAndProfile() {
        assertEquals("PLEX:machine,JELLYFIN:srv|owner", StoredServers(plex, jf).homeCacheTag)
        assertEquals("JELLYFIN:srv|kid", StoredServers(jellyfin = jf, plex = null, profileId = "kid").homeCacheTag)
        assertEquals("|owner", StoredServers().homeCacheTag)
        // another profile or another server is another cache
        assertFalse(StoredServers(plex, jf).homeCacheTag == StoredServers(plex, jf, profileId = "kid").homeCacheTag)
    }

    @Test fun pairConstructorMatchesList() {
        assertEquals(StoredServers(listOf(plex, jf)), StoredServers(plex, jf))
        assertSame(plex, StoredServers(plex = plex).plex)
        assertNull(StoredServers(plex = plex).jellyfin)
        assertTrue(StoredServers().isEmpty)
    }

    @Test fun hidingNeedsAnotherVisibleServer() {
        val both = StoredServers(plex, jf)
        assertTrue(both.canHide(ServerKind.PLEX))
        assertFalse(StoredServers(plex = plex).canHide(ServerKind.PLEX))
        val plexHidden = both.copy(hidden = setOf(ServerKind.PLEX))
        assertFalse(plexHidden.canHide(ServerKind.JELLYFIN)) // the only visible one
        assertEquals(listOf(ServerKind.JELLYFIN), plexHidden.visibleOnly().configs.map { it.kind })
        // never hides everything
        val all = both.copy(hidden = setOf(ServerKind.PLEX, ServerKind.JELLYFIN))
        assertEquals(2, all.visibleOnly().configs.size)
    }

    @Test fun usersAndWritable() {
        val s = StoredServers(plex, jf)
        assertEquals(listOf("Den", "Anna"), s.users.map { it.second.name }) // Plex without a cached user → server name
        assertEquals(listOf(ServerKind.PLEX, ServerKind.JELLYFIN), s.writable.map { it.kind }) // Plex syncs too (since Plex sync)
        assertEquals(listOf(ServerKind.PLEX, ServerKind.JELLYFIN), s.sessions.map { it.server.kind })
    }
}
