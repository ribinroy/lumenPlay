package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** No navigation sound over music: `spec/cases/nav-sound.json` and a player's life (web: tv/web/test/navSound.test.ts). */
@OptIn(ExperimentalCoroutinesApi::class)
class NavSoundRuleTest {
    @Test fun sharedCases() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val cases = Json.parseToJsonElement(File(root, "spec/cases/nav-sound.json").readText()).jsonObject.getValue("cases").jsonArray
        for (c in cases.map { it.jsonObject }) {
            val state = PlayState.valueOf(c.getValue("state").jsonPrimitive.content.uppercase())
            assertEquals(c.getValue("name").jsonPrimitive.content, c.getValue("expect").jsonPrimitive.boolean, NavSoundRule.silent(state, c.getValue("muted").jsonPrimitive.boolean))
        }
    }

    private class Out : MusicOutput {
        lateinit var l: MusicOutput.Listener
        @JvmField var next: MusicOutput.Item? = null
        override var positionMs = 0L
        override val durationMs: Long? = null
        override fun listen(listener: MusicOutput.Listener) { l = listener }
        override fun open(now: MusicOutput.Item, next: MusicOutput.Item?, atMs: Long, play: Boolean) { this.next = next }
        override fun setNext(next: MusicOutput.Item?) { this.next = next }
        override fun play() = Unit
        override fun pause() = Unit
        override fun seek(ms: Long) = Unit
        override fun mute(on: Boolean) = Unit
        override fun release() = Unit
    }

    private object Songs : MusicSource {
        override val server = Server(ServerKind.PLEX, "s", "S")
        override suspend fun available() = true
        override suspend fun albums(order: AlbumOrder, start: Int, size: Int) = MusicPage(emptyList<Album>(), null)
        override suspend fun artists(start: Int, size: Int) = MusicPage(emptyList<Artist>(), null)
        override suspend fun playlists(start: Int, size: Int) = MusicPage(emptyList<Playlist>(), null)
        override suspend fun find(type: MusicType, ref: MusicRef): MusicItem? = null
        override suspend fun albumTracks(ref: MusicRef) = emptyList<Track>()
        override suspend fun playlistTracks(ref: MusicRef) = emptyList<Track>()
        override suspend fun artistAlbums(ref: MusicRef) = emptyList<Album>()
        override suspend fun artistTracks(ref: MusicRef, limit: Int) = emptyList<Track>()
        override suspend fun search(text: String, limit: Int) = MusicHits()
        override suspend fun lyrics(track: Track): Lyrics? = null
        override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String) = MusicStream(track.title, converted)
        override suspend fun report(r: MusicReport) = Unit
    }

    private val abc = "abc".map { Track(listOf(MusicRef(ServerKind.PLEX, "s", "$it")), "$it", "A", "B", 100_000) }

    @Test fun silentFromPlayToPauseWhateverHappensBetween() = runTest {
        val out = Out()
        val p = MusicPlayer(backgroundScope, out, { listOf(Songs) }, { false }, { false })
        val told = ArrayList<Boolean>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { NavSoundRule.silence(p).collect { told += it } }
        // every state on the way, not only the ones between two calls
        val slips = ArrayList<PlayState>()
        var music = false
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { p.state.collect { if (music && !NavSoundRule.silent(p)) slips += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { p.queue.collect { if (music && !NavSoundRule.silent(p)) slips += p.state.value } }

        assertFalse(NavSoundRule.silent(p))
        p.play(abc, 0)
        music = true
        assertTrue(NavSoundRule.silent(p)) // starting
        out.l.playing()
        out.l.waiting()
        out.l.playing()
        p.next(); out.l.playing()
        p.prev(); out.l.playing()
        out.l.movedOn(out.next!!.id)
        p.jump(0)
        out.l.ended(); out.l.playing()
        runCurrent()
        assertEquals(emptyList<PlayState>(), slips)
        assertEquals(listOf(false, true), told)

        music = false
        p.pause()
        assertFalse(NavSoundRule.silent(p))
        p.resume()
        p.mute(true)
        assertFalse(NavSoundRule.silent(p))
        p.mute(false)
        assertTrue(NavSoundRule.silent(p))
        p.stop()
        runCurrent()
        assertEquals(listOf(false, true, false, true, false, true, false), told)
    }
}
