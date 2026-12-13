package com.ribin.lumenplay.core.security

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.ribin.lumenplay.core.store.ProfileStore
import com.ribin.lumenplay.core.store.ServerPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacySecretsTest {
    // a fake box: "enc1:" + the reversed text (SecretBox needs the Android Keystore)
    private val isEnc = { v: String -> v.startsWith("enc1:") }
    private val enc = { v: String -> "enc1:" + v.reversed() }

    private val plex = stringPreferencesKey("plex_token")
    private val jf = stringPreferencesKey("jellyfin_token")
    private val emby = stringPreferencesKey("emby_token")
    private val url = stringPreferencesKey("plex_url")

    @Test fun sealsOnlyNonEmptyPlaintext() {
        val p = mutablePreferencesOf(plex to "abc", jf to "enc1:sealed", emby to "", url to "http://x")
        assertEquals(listOf(plex), LegacySecrets.plaintext(p, listOf(plex, jf, emby), isEnc))
        assertEquals(1, LegacySecrets.seal(p, listOf(plex, jf, emby), isEnc, enc))
        assertEquals("enc1:cba", p[plex])
        assertEquals("enc1:sealed", p[jf]) // already encrypted: untouched
        assertEquals("", p[emby]) // empty: nothing to protect
        assertEquals("http://x", p[url]) // not a secret key: untouched
        // a second pass has nothing left to do
        assertEquals(0, LegacySecrets.seal(p, listOf(plex, jf, emby), isEnc, enc))
    }

    @Test fun missingKeysAreFine() {
        val p = mutablePreferencesOf()
        assertTrue(LegacySecrets.plaintext(p, listOf(plex), isEnc).isEmpty())
        assertEquals(0, LegacySecrets.seal(p, listOf(plex), isEnc, enc))
    }

    @Test fun serverTokenKeysAreEveryKindsToken() {
        assertEquals(listOf("plex_token", "jellyfin_token", "emby_token"), ServerPrefs.tokenKeys.map { it.name })
    }

    @Test fun profileSecretKeysFindEveryProfile() {
        val p = mutablePreferencesOf(
            stringPreferencesKey("secret") to "a",
            stringPreferencesKey("secret@kid_1") to "b",
            stringPreferencesKey("active_profile") to "kid_1",
            stringPreferencesKey("secretive") to "c",
        )
        assertEquals(setOf("secret", "secret@kid_1"), ProfileStore.secretKeys(p).map { it.name }.toSet())
    }
}
