package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kv.mutableKvOf
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.kv.booleanKey
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.profiles.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPrefsTest {
    /** Stands in for the Keystore: the stored value is "enc:<token>". */
    private val decrypt: (String) -> String = { it.removePrefix("enc:") }

    /** Exactly what releases up to v0.3.x wrote: these key names must keep decoding. */
    private fun storedByOldRelease() = mutableKvOf(
        stringKey("plex_url") to "https://192-168-0-5.abc.plex.direct:32400",
        stringKey("plex_token") to "enc:P",
        stringKey("plex_machine_id") to "m1",
        stringKey("plex_server_name") to "Den",
        stringKey("plex_user_name") to "Ribin",
        stringKey("plex_user_avatar_url") to "https://plex.tv/a.png",
        booleanKey("plex_can_write") to false,
        stringKey("jellyfin_url") to "http://192.168.0.6:8096",
        stringKey("jellyfin_token") to "enc:J",
        stringKey("jellyfin_user_id") to "u1",
        stringKey("jellyfin_user_name") to "Anna",
        stringKey("jellyfin_server_id") to "s1",
        stringKey("jellyfin_server_name") to "Media",
        stringKey("jellyfin_user_avatar_tag") to "tag1",
        booleanKey("jellyfin_hidden") to true,
        stringKey("emby_url") to "http://192.168.0.7:8096",
        stringKey("emby_token") to "enc:E",
        stringKey("emby_user_id") to "u2",
        stringKey("emby_user_name") to "Ben",
        stringKey("emby_server_id") to "s2",
        stringKey("emby_server_name") to "Attic",
        stringKey("emby_user_avatar_tag") to "",
    )

    @Test fun oldStoredLayoutStillDecodes() {
        val s = ServerPrefs.decode(storedByOldRelease(), decrypt)
        assertEquals(
            PlexConfig("https://192-168-0-5.abc.plex.direct:32400", "P", "m1", "Den", SignedInUser("Ribin", "https://plex.tv/a.png")),
            s.plex,
        )
        // older releases stored plex_can_write = false (Plex was read-only): Plex syncs now
        assertTrue(s.plex!!.capabilities.canWrite)
        assertEquals(JellyfinConfig("http://192.168.0.6:8096", "J", "u1", "Anna", "s1", "Media", "tag1"), s.jellyfin)
        assertEquals(EmbyConfig("http://192.168.0.7:8096", "E", "u2", "Ben", "s2", "Attic", null), s.emby)
        assertEquals(setOf(ServerKind.JELLYFIN), s.hidden)
        assertEquals(ServerKind.EMBY, s.emby!!.toSession().server.kind)
    }

    @Test fun writeThenDecodeRoundTripsEveryKind() {
        val p = mutableKvOf()
        val configs = listOf(
            PlexConfig("http://192.168.0.5:32400/", "P", "m1", "Den", capabilities = ServerCapabilities(canWrite = true)),
            JellyfinConfig("http://192.168.0.6:8096", "J", "u1", "Anna", "s1", "Media", "t"),
            EmbyConfig("http://192.168.0.7:8096", "E", "u2", "Ben", "s2", "Attic"),
        )
        configs.forEach { ServerPrefs.write(p, it, "enc:${it.token}") }
        val back = ServerPrefs.decode(p, decrypt)
        assertEquals(configs.map { it.kind }, back.configs.map { it.kind })
        assertEquals("http://192.168.0.5:32400", back.plex!!.baseUrl) // stored trimmed
        assertEquals(configs[1], back.jellyfin)
        assertEquals(configs[2], back.emby)
        // the Emby codec writes only emby_* keys
        assertEquals("u2", p[stringKey("emby_user_id")])
        assertEquals("u1", p[stringKey("jellyfin_user_id")])
    }

    @Test fun clearRemovesOneKindAndUnhidesAll() {
        val p = storedByOldRelease()
        ServerPrefs.clear(p, ServerKind.EMBY)
        val s = ServerPrefs.decode(p, decrypt)
        assertEquals(listOf(ServerKind.PLEX, ServerKind.JELLYFIN), s.configs.map { it.kind })
        assertTrue(s.hidden.isEmpty())
    }

    @Test fun tokensNeverPrinted() {
        listOf(
            JellyfinConfig("u", "SECRET", "id", "n", "s", "S"),
            EmbyConfig("u", "SECRET", "id", "n", "s", "S"),
        ).forEach { assertFalse(it.toString(), it.toString().contains("SECRET")) }
        assertTrue(EmbyConfig("u", "T", "id", "n", "s", "S").toString().startsWith("EmbyConfig("))
    }

    @Test fun overlayIsKeyedByKindAndCoversEmby() {
        val stored = StoredServers(
            listOf(
                PlexConfig("http://192.168.0.5:32400", "P", "m1", "Den"),
                JellyfinConfig("http://192.168.0.6:8096", "J", "u1", "Anna", "s1", "Media"),
                EmbyConfig("http://192.168.0.7:8096", "E", "u2", "Ben", "s2", "Attic"),
            ),
        )
        val o = ProfileOverlay(
            "p:kid",
            overrides = mapOf(ServerKind.EMBY to JellyfinOverride("KID-E", "kid", "Kid", null)),
            hidden = setOf(ServerKind.JELLYFIN),
        )
        val s = stored.withOverlay(o)
        assertEquals(listOf(ServerKind.PLEX, ServerKind.EMBY), s.configs.map { it.kind })
        assertEquals("KID-E", s.emby!!.token)
        assertEquals("Kid", s.emby!!.userName)
        assertEquals("P", s.plex!!.token) // no word on Plex: the owner's sign-in stays
        // a mismatched override (Plex data for a Jellyfin-API server) changes nothing
        val jf = stored.jellyfin!!
        assertEquals(jf, jf.overridden(PlexOverride("x", "y", SignedInUser("z"))))
        assertEquals(stored, stored.withOverlay(o.copy(profileId = Profile.OWNER)))
    }

    @Test fun useFavoritesIsOnUntilSwitchedOffPerServer() {
        val p = storedByOldRelease()
        assertTrue(ServerPrefs.decode(p, decrypt).favoritesOff.isEmpty())
        p[ServerPrefs.favoritesOffKey(ServerKind.PLEX)] = true
        assertEquals(booleanKey("plex_favorites_off"), ServerPrefs.favoritesOffKey(ServerKind.PLEX))
        assertEquals(booleanKey("emby_favorites_off"), ServerPrefs.favoritesOffKey(ServerKind.EMBY))
        val s = ServerPrefs.decode(p, decrypt)
        assertEquals(setOf(ServerKind.PLEX), s.favoritesOff)
        assertFalse(s.usesFavorites(ServerKind.PLEX))
        assertTrue(s.usesFavorites(ServerKind.JELLYFIN))
        assertFalse(s.capabilitiesOf(s.plex!!).favorites)
        assertTrue(s.capabilitiesOf(s.plex!!).canWrite)
        assertEquals(listOf(ServerKind.JELLYFIN, ServerKind.EMBY), s.favoriteServers.map { it.kind })
        // kept through the visibility filter and a profile overlay; cleared with the sign-in
        assertEquals(setOf(ServerKind.PLEX), s.visibleOnly().favoritesOff)
        assertEquals(setOf(ServerKind.PLEX), s.withOverlay(ProfileOverlay("p:kid", hidePlex = false, hideJellyfin = true)).favoritesOff)
        ServerPrefs.clear(p, ServerKind.PLEX)
        assertTrue(ServerPrefs.decode(p, decrypt).favoritesOff.isEmpty())
    }
}
