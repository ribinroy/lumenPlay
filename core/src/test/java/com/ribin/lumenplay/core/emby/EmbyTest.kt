package com.ribin.lumenplay.core.emby

import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.store.EmbyConfig
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.StoredServers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyTest {
    @Test fun publicInfoAcceptsEmbyOnly() {
        val emby = EmbyParser.publicInfo("""{"ServerName":"Attic","Id":"abc123","Version":"4.8.0.0","ProductName":"Emby Server"}""")
        assertEquals(ServerKind.EMBY, emby?.kind)
        assertEquals("Attic", emby?.name)
        // Jellyfin answers the same endpoint: refused, so a Jellyfin box isn't added as Emby
        assertNull(EmbyParser.publicInfo("""{"ServerName":"Den","Id":"x","ProductName":"Jellyfin Server"}"""))
        assertNull(EmbyParser.publicInfo("not json"))
    }

    @Test fun signInAnswer() {
        val s = EmbyParser.session("""{"AccessToken":"tok","ServerId":"srv","User":{"Id":"u9","Name":"Anna","PrimaryImageTag":"t1"}}""")
        assertEquals("tok", s?.token)
        assertEquals("u9", s?.userId)
        assertEquals("Anna", s?.userName)
        assertEquals("t1", s?.avatarTag)
        assertEquals("srv", s?.serverId)
        assertTrue(!s.toString().contains("=tok")) // token masked in logs
        assertNull(EmbyParser.session("""{"User":{"Id":"u9"}}"""))
    }

    @Test fun embyIsAThirdServerUsingTheJellyfinApi() {
        val emby = EmbyConfig("http://192.168.1.4:8096", "E", "u1", "Anna", "srv", "Attic")
        val session = emby.toSession()
        assertTrue(session is JellyfinSession)
        assertEquals(ServerKind.EMBY, session.server.kind)
        assertTrue(ServerKind.EMBY.jellyfinApi && ServerKind.JELLYFIN.jellyfinApi && !ServerKind.PLEX.jellyfinApi)
        val all = StoredServers(PlexConfig("http://p:32400", "P", "m", "Den"), JellyfinConfig("http://j:8096", "J", "u", "T", "s", "Thia")).with(emby)
        assertEquals(listOf(ServerKind.PLEX, ServerKind.JELLYFIN, ServerKind.EMBY), all.configs.map { it.kind })
        assertEquals(emby, all.emby)
        assertEquals(listOf(ServerKind.PLEX, ServerKind.JELLYFIN, ServerKind.EMBY), all.writable.map { it.kind })
        assertTrue(all.canHide(ServerKind.EMBY))
    }
}
