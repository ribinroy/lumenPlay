package com.ribin.lumenplay.core.link

import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.StoredServers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerLinkTest {
    private val tvPin = LinkContract.LUMENTV_CERT_SHA256.single()
    private val tvPinColons = tvPin.uppercase().chunked(2).joinToString(":")
    private val otherCert = "5aae061ade45a6c3a28c55c8c54785df0e5b4d08d0c3e743bd7a31fe685d180e"

    // --- caller verification ----------------------------------------------------------

    private fun trusted(pkgs: List<String>, certs: List<String>) =
        LinkTrust.isTrusted(pkgs, certs, LinkContract.LUMENTV_PACKAGE, LinkContract.LUMENTV_CERT_SHA256)

    @Test fun lumenTvWithPinnedCertIsTrusted() {
        assertTrue(trusted(listOf("com.ribin.lumentv"), listOf(tvPin)))
        assertTrue(trusted(listOf("com.ribin.lumentv"), listOf(tvPinColons))) // keytool format
    }

    @Test fun rightPackageWrongCertIsRejected() {
        assertFalse(trusted(listOf("com.ribin.lumentv"), listOf(otherCert)))
    }

    @Test fun otherPackageWithPinnedCertIsRejected() {
        assertFalse(trusted(listOf("com.evil.app"), listOf(tvPin)))
    }

    @Test fun sharedUidOrNoPackageIsRejected() {
        assertFalse(trusted(listOf("com.ribin.lumentv", "com.evil.app"), listOf(tvPin)))
        assertFalse(trusted(emptyList(), listOf(tvPin)))
    }

    @Test fun noSignerOrExtraUnpinnedSignerIsRejected() {
        assertFalse(trusted(listOf("com.ribin.lumentv"), emptyList()))
        assertFalse(trusted(listOf("com.ribin.lumentv"), listOf(tvPin, otherCert)))
    }

    @Test fun emptyOrMalformedPinsTrustNobody() {
        assertFalse(LinkTrust.isTrusted(listOf("a"), listOf(tvPin), "a", emptySet()))
        assertFalse(LinkTrust.isTrusted(listOf("a"), listOf(""), "a", setOf("")))
    }

    // --- mapping + wire format -------------------------------------------------------

    private val plex = PlexConfig(
        baseUrl = "http://192.168.0.10:32400",
        token = "plex-secret",
        machineId = "abc123",
        serverName = "Home",
        user = SignedInUser("ribin", avatarUrl = "https://plex.tv/users/x/avatar"),
    )
    private val jellyfin = JellyfinConfig(
        baseUrl = "http://nas:8096/",
        token = "jf-secret",
        userId = "u1",
        userName = "ribin",
        serverId = "srv1",
        serverName = "NAS",
        avatarTag = "tag9",
    )

    @Test fun storedServersMapToLinkedServers() {
        val out = StoredServers(plex, jellyfin).toLinkedServers("lumenplay-dev")
        assertEquals(2, out.size)
        val p = out[0]
        assertEquals(LinkedServer.Kind.PLEX, p.kind)
        assertEquals("abc123", p.serverId)
        assertEquals("plex-secret", p.token)
        assertNull(p.deviceId)
        val j = out[1]
        assertEquals(LinkedServer.Kind.JELLYFIN, j.kind)
        assertEquals("u1", j.userId)
        assertEquals("lumenplay-dev", j.deviceId)
        assertEquals("http://nas:8096/Users/u1/Images/Primary?tag=tag9", j.userAvatarUrl)
    }

    @Test fun emptyStoreExportsNothing() {
        assertTrue(StoredServers().toLinkedServers("d").isEmpty())
    }

    @Test fun roundTrip() {
        val servers = StoredServers(plex, jellyfin).toLinkedServers("dev")
        assertEquals(servers, LinkCodec.decode(LinkCodec.encode(servers)))
    }

    @Test fun decodeDropsBadEntriesAndIgnoresUnknownFields() {
        val text = """
            {"v":2,"extra":1,"servers":[
              {"kind":"plex","baseUrl":"http://a:32400/","token":"t","future":true},
              {"kind":"plex","baseUrl":"ftp://a","token":"t"},
              {"kind":"plex","baseUrl":"http://a"},
              {"kind":"jellyfin","baseUrl":"http://b","token":"t"},
              {"kind":"emby","baseUrl":"http://c","token":"t"},
              {"kind":"kodi","baseUrl":"http://d","token":"t","userId":"u"},
              {"kind":"jellyfin","baseUrl":"http://b","token":"t","userId":"u"},
              "junk"
            ]}
        """.trimIndent()
        val out = LinkCodec.decode(text)
        assertEquals(2, out.size)
        assertEquals("http://a:32400", out[0].baseUrl)
        assertEquals("u", out[1].userId)
    }

    @Test fun decodeGarbageIsEmpty() {
        assertTrue(LinkCodec.decode("not json").isEmpty())
        assertTrue(LinkCodec.decode("[]").isEmpty())
        assertTrue(LinkCodec.decode("{}").isEmpty())
    }

    @Test fun toStringNeverShowsToken() {
        val s = StoredServers(plex, jellyfin).toLinkedServers("d").joinToString()
        assertFalse(s.contains("secret"))
    }

    @Test fun exportsEmbyWithItsUserAndDevice() {
        val emby = com.ribin.lumenplay.core.store.EmbyConfig("http://192.168.1.4:8096/", "E-TOKEN", "ue", "Anna", "srv-e", "Attic", avatarTag = "t1")
        val out = StoredServers(listOf(emby)).toLinkedServers("lumenplay-dev")
        val e = out.single()
        org.junit.Assert.assertEquals(LinkedServer.Kind.EMBY, e.kind)
        org.junit.Assert.assertEquals("http://192.168.1.4:8096", e.baseUrl)
        org.junit.Assert.assertEquals("ue", e.userId)
        org.junit.Assert.assertEquals("lumenplay-dev", e.deviceId)
        org.junit.Assert.assertEquals("srv-e", e.serverId)
        // round-trips through the wire format LumenTV reads
        val back = LinkCodec.decode(LinkCodec.encode(out)).single()
        org.junit.Assert.assertEquals(LinkedServer.Kind.EMBY, back.kind)
        org.junit.Assert.assertEquals("E-TOKEN", back.token)
        org.junit.Assert.assertFalse(e.toString().contains("E-TOKEN"))
    }
}
