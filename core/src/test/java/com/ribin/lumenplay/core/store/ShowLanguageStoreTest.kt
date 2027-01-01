package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.LanguagePick
import com.ribin.lumenplay.core.playback.ShowLanguageBook
import com.ribin.lumenplay.core.profiles.Profile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShowLanguageStoreTest {
    private val profile = MutableStateFlow(Profile.OWNER)
    private val kv = InMemoryKeyValueStore()
    private var clock = 0L
    private val store = ShowLanguageStore(kv, profile) { ++clock }

    private fun episode(id: String, show: String = "The Show", kind: ServerKind = ServerKind.PLEX) =
        MediaItem(server = Server(kind, "s", "S"), id = id, type = MediaType.EPISODE, title = id, seriesTitle = show)

    private val japanese = LanguagePick(language = "jpn", title = "Stereo")
    private val english = LanguagePick(language = "eng", hearingImpaired = true)

    @Test fun anotherEpisodeOnAnotherServerUsesBothPicks() = runTest {
        store.rememberAudio(episode("1"), japanese)
        store.rememberSubtitle(episode("1"), english)
        val later = ShowLanguageStore(kv, profile).find(episode("x", kind = ServerKind.JELLYFIN))!! // (the app restarted)
        assertEquals(japanese, later.audio)
        assertEquals(english, later.subtitle)
        assertNull(store.find(episode("1", show = "Another")))
    }

    @Test fun theLastPickCountsAndOffIsAPick() = runTest {
        store.rememberSubtitle(episode("1"), english)
        store.rememberSubtitle(episode("2"), LanguagePick(off = true))
        assertEquals(LanguagePick(off = true), store.find(episode("1"))!!.subtitle)
        assertNull(store.find(episode("1"))!!.audio)
    }

    @Test fun everyProfileHasItsOwn() = runTest {
        store.rememberAudio(episode("1"), japanese)
        profile.value = Profile.KIDS
        assertNull(store.find(episode("1")))
        store.rememberAudio(episode("1"), english)
        profile.value = Profile.OWNER
        assertEquals(japanese, store.find(episode("1"))!!.audio)
    }

    @Test fun keepsTheNewestAndReadsAnything() {
        val full = (1..ShowLanguageBook.MAX + 3).fold(ShowLanguageBook.EMPTY) { b, i -> b.withAudio("k$i", japanese, i.toLong()) }
        assertEquals(ShowLanguageBook.MAX, full.size)
        assertNull(full.find("k3"))
        assertEquals(japanese, ShowLanguageBook.decode(full.encode()).find("k4")!!.audio)
        assertEquals(0, ShowLanguageBook.decode("{oops").size)
    }
}
