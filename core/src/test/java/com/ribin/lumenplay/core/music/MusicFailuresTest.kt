package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.ReportEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** `spec/cases/music-failures.json`, shared with the web app (tv/web/test/musicFailures.test.ts). */
@OptIn(ExperimentalCoroutinesApi::class)
class MusicFailuresTest {
    private class Out : MusicOutput {
        lateinit var l: MusicOutput.Listener
        var now: MusicOutput.Item? = null
        var playing = false
        var down = false
        override var positionMs = 0L
        override val durationMs: Long? = null
        override fun listen(listener: MusicOutput.Listener) { l = listener }
        override fun open(now: MusicOutput.Item, next: MusicOutput.Item?, atMs: Long, play: Boolean) { this.now = now; positionMs = atMs; playing = play; if (play && !down) l.playing() }
        override fun setNext(next: MusicOutput.Item?) = Unit
        override fun play() { playing = true; if (!down) l.playing() }
        override fun pause() { playing = false }
        override fun seek(ms: Long) { positionMs = ms }
        override fun mute(on: Boolean) = Unit
        override fun release() { now = null; playing = false; positionMs = 0 }
    }

    private val log = ArrayList<String>()

    private inner class Source(kind: ServerKind) : MusicSource {
        override val server = Server(kind, "s", kind.name)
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
        override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String) =
            MusicStream("${server.kind.name.lowercase()}:${track.title}${if (converted) ":mp3" else ""}", converted, if (converted) fromMs else 0)
        override suspend fun report(r: MusicReport) { if (r.event != ReportEvent.PROGRESS) log += "${r.event.name.lowercase()} ${r.track.title}@${r.positionMs / 1000}" }
    }

    @Test fun cases() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "spec/cases/music-failures.json") }.first { it.exists() }
        Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray.forEach { case(it.jsonObject) }
    }

    private fun case(k: JsonObject) = runTest {
        val name = k.getValue("name").jsonPrimitive.content
        log.clear()
        val out = Out()
        val all = listOf(Source(ServerKind.PLEX), Source(ServerKind.JELLYFIN))
        val p = MusicPlayer(backgroundScope, out, { t -> t.refs.mapNotNull { r -> all.firstOrNull { it.server.key == r.serverKey } } }, { false }, { true })
        val said = ArrayList<String>()
        backgroundScope.launch { p.skipped.collect { said += "skipped $it" } }
        backgroundScope.launch { p.unreachable.collect { said += "unreachable $it" } }
        runCurrent()
        p.play(k.getValue("songs").jsonArray.map { s ->
            val title = s.jsonArray[0].jsonPrimitive.content
            Track(s.jsonArray[1].jsonPrimitive.content.map { MusicRef(if (it == 'p') ServerKind.PLEX else ServerKind.JELLYFIN, "s", title) }, title, "A", "B", 100_000)
        }, 0)
        k.getValue("steps").jsonArray.map { it.jsonArray }.forEachIndexed { i, s ->
            when (val op = s[0].jsonPrimitive.content) {
                "at" -> out.positionMs = s[1].jsonPrimitive.long
                "broken" -> out.l.failed(out.now!!.id)
                "lost" -> out.l.lost(out.now!!.id)
                "down" -> out.down = true
                "up" -> out.down = false
                "wait" -> advanceTimeBy(s[1].jsonPrimitive.long + 1)
                "pause" -> p.pause()
                "resume" -> p.resume()
                "next" -> p.next()
                else -> error(op)
            }
            runCurrent()
            (s.getOrNull(2) as? JsonArray)?.let { want ->
                assertEquals("$name, step ${i + 1}", want.map { it.jsonPrimitive.contentOrNull },
                    listOf(out.now?.takeIf { out.playing }?.stream?.url, p.state.value.name.lowercase(), p.track!!.title, p.positionMs.toString()))
            }
        }
        assertEquals(name, k.getValue("said").jsonArray.map { it.jsonPrimitive.content }, said)
        assertEquals(name, k.getValue("log").jsonArray.map { it.jsonPrimitive.content }, log)
    }
}
