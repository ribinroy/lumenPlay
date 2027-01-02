package com.ribin.lumenplay.core.security

import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.kv.mutableKvOf
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.store.ProfileSecrets
import com.ribin.lumenplay.core.store.ProfileStore
import com.ribin.lumenplay.core.store.ServerPrefs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacySecretsTest {
    // a fake box: "enc1:" + the reversed text (SecretBox needs the Android Keystore)
    private val isEnc = { v: String -> v.startsWith("enc1:") }
    private val enc = { v: String -> "enc1:" + v.reversed() }

    private val plex = stringKey("plex_token")
    private val jf = stringKey("jellyfin_token")
    private val emby = stringKey("emby_token")
    private val url = stringKey("plex_url")

    @Test fun sealsOnlyNonEmptyPlaintext() {
        val p = mutableKvOf(plex to "abc", jf to "enc1:sealed", emby to "", url to "http://x")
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
        val p = mutableKvOf()
        assertTrue(LegacySecrets.plaintext(p, listOf(plex), isEnc).isEmpty())
        assertEquals(0, LegacySecrets.seal(p, listOf(plex), isEnc, enc))
    }

    @Test fun serverTokenKeysAreEveryKindsToken() {
        assertEquals(listOf("plex_token", "jellyfin_token", "emby_token"), ServerPrefs.tokenKeys.map { it.name })
    }

    @Test fun clearingProfileSecretsLeavesTheRest() = runTest {
        val kv = InMemoryKeyValueStore()
        val box = object : Secrets {
            override fun isEncrypted(value: String) = isEnc(value)
            override fun encrypt(plain: String) = enc(plain)
            override fun decrypt(stored: String) = stored.removePrefix("enc1:").reversed()
        }
        val profiles = ProfileStore(kv, box)
        profiles.saveSecrets("j:anna", ProfileSecrets(jellyfinToken = "ANNA", jellyfinUserId = "anna"))
        profiles.saveSecrets("p:sam", ProfileSecrets(plexServerToken = "SAM"))
        profiles.setActive("p:sam")
        profiles.clearSecrets()
        assertNull(profiles.secrets("j:anna"))
        assertNull(profiles.secrets("p:sam"))
        assertEquals("p:sam", profiles.activeId())
    }

    @Test fun profileSecretKeysFindEveryProfile() {
        val p = mutableKvOf(
            stringKey("secret") to "a",
            stringKey("secret@kid_1") to "b",
            stringKey("active_profile") to "kid_1",
            stringKey("secretive") to "c",
        )
        assertEquals(setOf("secret", "secret@kid_1"), ProfileStore.secretKeys(p).map { it.name }.toSet())
    }
}
