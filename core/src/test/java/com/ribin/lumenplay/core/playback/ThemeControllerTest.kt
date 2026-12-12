package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.ThemeController.Companion.FADE_IN_MS
import com.ribin.lumenplay.core.playback.ThemeController.Companion.FADE_OUT_MS
import com.ribin.lumenplay.core.playback.ThemeController.Companion.FADE_PLAYBACK_MS
import com.ribin.lumenplay.core.playback.ThemeController.Companion.HOME_DWELL_MS
import com.ribin.lumenplay.core.playback.ThemeController.Companion.LEAVE_GRACE_MS
import com.ribin.lumenplay.core.playback.ThemeController.Companion.SETTLE_MS
import com.ribin.lumenplay.core.playback.ThemeController.Companion.TARGET_VOLUME
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ThemeControllerTest {
    private val plex = Server(ServerKind.PLEX, "m1", "Plex")
    private val show = MediaItem(plex, "10", MediaType.SERIES, "Show")
    private val ep1 = MediaItem(plex, "12", MediaType.EPISODE, "Ep1", seriesId = "10")
    private val ep2 = MediaItem(plex, "13", MediaType.EPISODE, "Ep2", seriesId = "10")
    private val movie = MediaItem(plex, "20", MediaType.MOVIE, "Movie")
    private val other = MediaItem(plex, "30", MediaType.MOVIE, "Other")

    private class FakeOutput : ThemeOutput {
        var started = mutableListOf<String>()
        var releases = 0
        var playing = false
        override var volume = 0f
        override val remainingMs: Long? = null
        override suspend fun start(item: MediaItem, url: String): Boolean { started += url; playing = true; volume = 0f; return true }
        override fun release() { releases++; playing = false }
    }

    private class Rig(scope: TestScope, val themes: Map<String, String?> = emptyMap(), val fail: Boolean = false) {
        val out = FakeOutput()
        val lookups = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null
        val c = ThemeController(scope.backgroundScope, { item ->
            lookups += item.id
            gate?.await()
            if (fail) throw IOException("offline")
            themes[ThemeSongs.key(item)]
        }, out)
    }

    private fun TestScope.wait(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun rig(scope: TestScope, fail: Boolean = false) = Rig(scope, mapOf(
        "PLEX:m1:10" to "u/show", "PLEX:m1:20" to "u/movie", "PLEX:m1:30" to null,
    ), fail)

    @Test fun detailsStartsAfterSettleQuietlyFadedIn() = runTest {
        val r = rig(this)
        r.c.want(movie)
        wait(SETTLE_MS - 10)
        assertTrue(r.out.started.isEmpty())
        wait(20)
        assertEquals(listOf("u/movie"), r.out.started)
        assertTrue(r.out.volume < 0.1f)
        wait(FADE_IN_MS + 100)
        assertEquals(TARGET_VOLUME, r.out.volume, 1e-4f)
    }

    @Test fun homeWaitsForFocusToRestAndDebouncesMoves() = runTest {
        val r = rig(this)
        // focus glides over cards: no lookups at all
        for (it in listOf(movie, other, show, movie)) { r.c.want(it, HOME_DWELL_MS); wait(300) }
        assertTrue(r.lookups.isEmpty())
        wait(HOME_DWELL_MS)
        assertEquals(listOf("20"), r.lookups)
        assertEquals(listOf("u/movie"), r.out.started)
    }

    @Test fun cardsOfOneShowAndItsDetailsKeepPlaying() = runTest {
        val r = rig(this)
        r.c.want(ep1, HOME_DWELL_MS)
        wait(HOME_DWELL_MS + FADE_IN_MS + 100)
        r.c.leave(ep1); r.c.want(ep2, HOME_DWELL_MS) // next card, same show
        r.c.leave(ep2); r.c.want(show) // OK → the show's Details
        wait(LEAVE_GRACE_MS + FADE_OUT_MS + 500)
        assertEquals(listOf("u/show"), r.out.started)
        assertEquals(0, r.out.releases)
        assertTrue(r.c.isPlaying)
        assertEquals(TARGET_VOLUME, r.out.volume, 1e-4f)
    }

    @Test fun anotherTitleFadesTheOldOneOutWhileTheNewWaits() = runTest {
        val r = rig(this)
        r.c.want(movie, HOME_DWELL_MS)
        wait(HOME_DWELL_MS + FADE_IN_MS + 100)
        r.c.leave(movie); r.c.want(show, HOME_DWELL_MS)
        wait(FADE_OUT_MS / 2)
        assertTrue(r.out.playing)
        assertTrue(r.out.volume in 0.01f..(TARGET_VOLUME - 0.01f))
        wait(FADE_OUT_MS / 2 + 30)
        assertFalse(r.out.playing) // faded out and released before the new one starts
        wait(HOME_DWELL_MS - FADE_OUT_MS)
        assertEquals(listOf("u/movie", "u/show"), r.out.started)
    }

    @Test fun lookupsAreCachedIncludingNoTheme() = runTest {
        val r = rig(this)
        repeat(2) {
            r.c.want(other, HOME_DWELL_MS); wait(HOME_DWELL_MS + 10) // no theme
            r.c.want(movie, HOME_DWELL_MS); wait(HOME_DWELL_MS + 10)
        }
        assertEquals(listOf("30", "20"), r.lookups)
    }

    @Test fun networkFailuresAreNotCached() = runTest {
        val r = rig(this, fail = true)
        r.c.want(movie, HOME_DWELL_MS); wait(HOME_DWELL_MS + 10)
        r.c.want(other, HOME_DWELL_MS); wait(HOME_DWELL_MS + 10)
        r.c.want(movie, HOME_DWELL_MS); wait(HOME_DWELL_MS + 10)
        assertEquals(listOf("20", "30", "20"), r.lookups)
        assertTrue(r.out.started.isEmpty())
    }

    @Test fun aStaleLookupIsCancelledOneInFlight() = runTest {
        val r = rig(this)
        r.gate = CompletableDeferred()
        r.c.want(movie, HOME_DWELL_MS); wait(HOME_DWELL_MS + 10) // lookup hangs
        assertEquals(listOf("20"), r.lookups)
        r.c.want(show, HOME_DWELL_MS) // focus moves on: the hanging lookup is cancelled
        r.gate!!.complete(Unit)
        wait(HOME_DWELL_MS + 10)
        assertEquals(listOf("u/show"), r.out.started)
        // the cancelled lookup cached nothing: the movie is asked again
        r.c.want(movie, HOME_DWELL_MS); wait(HOME_DWELL_MS + 10)
        assertEquals(listOf("20", "10", "20"), r.lookups)
    }

    @Test fun leavingFadesOutAfterGrace() = runTest {
        val r = rig(this)
        r.c.want(movie); wait(SETTLE_MS + FADE_IN_MS + 100)
        r.c.leave(movie)
        wait(LEAVE_GRACE_MS - 10)
        assertEquals(TARGET_VOLUME, r.out.volume, 1e-4f)
        wait(FADE_OUT_MS + 100)
        assertFalse(r.out.playing)
        assertNull(r.c.currentKey)
    }

    @Test fun playerSilencesUntilUnblocked() = runTest {
        val r = rig(this)
        r.c.want(movie); wait(SETTLE_MS + FADE_IN_MS + 100)
        r.c.stopForPlayback(block = true)
        wait(FADE_PLAYBACK_MS + 50)
        assertFalse(r.out.playing)
        r.c.want(movie); wait(SETTLE_MS * 2)
        assertEquals(1, r.out.started.size)
        r.c.unblock(); wait(SETTLE_MS + 10)
        assertEquals(2, r.out.started.size)
    }

    @Test fun anEndedThemeIsNotRestartedOnTheSameShow() = runTest {
        val r = rig(this)
        r.c.want(ep1); wait(SETTLE_MS + 10)
        r.c.ended()
        r.c.want(ep2); wait(SETTLE_MS + 10)
        assertEquals(1, r.out.started.size)
    }
}
