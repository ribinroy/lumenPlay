package com.ribin.lumenplay.ui.music

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.MusicOutput
import com.ribin.lumenplay.core.music.MusicPlayer
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicSource
import com.ribin.lumenplay.core.music.MusicStream
import com.ribin.lumenplay.core.music.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

/** The phone's cover as one of a row (web: tv/web/test/phoneNowPlaying.test.ts). */
class CoverDeckTest {
    private val job = Job()
    private inline fun <reified T> fake(crossinline says: (String) -> Any?): T = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { _, m, _ -> says(m.name) } as T
    private val output = fake<MusicOutput> { if (it.startsWith("get")) 60_000L else null }
    private val source = fake<MusicSource> { when (it) { "getServer" -> Server(ServerKind.PLEX, "s", "Plex"); "stream" -> MusicStream("http://s/song", false); else -> null } }
    private val p = MusicPlayer(CoroutineScope(Dispatchers.Unconfined + job), output, { listOf(source) }, { false }, { false })
    @After fun stop() = job.cancel()

    private fun play(n: Int, at: Int) = p.play(List(n) { Track(listOf(MusicRef(ServerKind.PLEX, "s", "$it")), "T$it", "A", "B", 100_000) }, at, false)
    private val CoverDeck.says get() = listOf(prev?.track?.title, cur?.track?.title, next?.track?.title)

    @Test fun `a swipe turns the row, and the cover stays where the finger left it`() {
        play(4, 1)
        val d = CoverDeck(p)
        assertEquals(listOf("T0", "T1", "T2"), d.says)
        d.moving = true; d.x = -140f
        d.go(1, 350f)
        assertEquals(listOf("T1", "T2", "T3"), d.says)
        assertEquals(listOf(1f, 210f), listOf(d.turn.toFloat(), d.x))
        d.x = 150f
        d.go(-1, 350f)
        assertEquals(listOf("T0", "T1", "T2"), d.says)
        assertEquals(listOf(0f, -200f), listOf(d.turn.toFloat(), d.x))
    }

    @Test fun `a change by itself doesn't turn it, so the new cover rolls in as ever`() {
        play(4, 1)
        val d = CoverDeck(p)
        p.next()
        d.see(p.now.value)
        assertEquals(listOf("T1", "T2", "T3"), d.says)
        assertEquals(0, d.turn)
    }

    @Test fun `no song that way, no change`() {
        play(2, 1)
        val d = CoverDeck(p).apply { moving = true }
        d.go(1, 350f)
        assertEquals(listOf("T0", "T1", null), d.says)
        p.cycleRepeat()
        d.see(p.now.value)
        d.go(1, 350f)
        assertEquals(listOf("T1", "T0", "T1"), d.says)
    }

    @Test fun `less motion, the song changes and nothing moves`() {
        play(3, 0)
        val d = CoverDeck(p)
        d.go(1, 350f)
        assertEquals(listOf("T0", "T1", "T2"), d.says)
        assertEquals(listOf(0f, 0f), listOf(d.turn.toFloat(), d.x))
    }
}
