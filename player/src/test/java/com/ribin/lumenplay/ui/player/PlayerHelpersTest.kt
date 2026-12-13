package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.NetworkRecovery
import com.ribin.lumenplay.core.player.ResumeRecorder
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.NetworkRetry
import com.ribin.lumenplay.core.playback.ServerRefusedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerHelpersTest {
    private val server = Server(ServerKind.JELLYFIN, "s1", "Home")
    private fun movie() = MediaItem(server, "m1", MediaType.MOVIE, "Heat", year = 1995, contentRating = "R")
    private fun episode(title: String = "Pilot") =
        MediaItem(server, "e1", MediaType.EPISODE, title, seriesTitle = "Lost", seasonNumber = 1, episodeNumber = 2)

    // ── PlayerText ──

    @Test fun `episode titles show the show and S·E·title`() {
        assertEquals("Lost", PlayerText.title(episode()))
        assertEquals("S1 · E2 · Pilot", PlayerText.subtitle(episode()))
        assertEquals("S1 · E2", PlayerText.subtitle(episode(title = " ")))
    }

    @Test fun `movie titles show year and rating`() {
        assertEquals("Heat", PlayerText.title(movie()))
        assertEquals("1995 · R", PlayerText.subtitle(movie()))
        assertNull(PlayerText.subtitle(movie().copy(year = null, contentRating = null)))
    }

    @Test fun `friendly errors`() {
        assertEquals("The server can't convert this video: busy", PlayerText.friendly(ServerRefusedException("busy")))
        assertEquals("boom", PlayerText.friendly(IllegalStateException("boom")))
        assertEquals("Playback failed.", PlayerText.friendly(IllegalStateException()))
    }

    // ── NetworkRecovery ──

    @Test fun `reconnect backs off until the give-up window ends`() {
        var now = 1_000L
        val n = NetworkRecovery { now }
        assertEquals(0L, n.failingForMs())
        n.trouble()
        now += 5_000L
        assertEquals(5_000L, n.failingForMs())
        assertNotNull(n.nextDelayMs())
        assertEquals(1, n.retries)
        now += NetworkRetry.GIVE_UP_MS
        assertNull(n.nextDelayMs())
        assertEquals(0L, n.failingForMs()) // the run ended
    }

    @Test fun `healthy resets retries and the failure run`() {
        var now = 0L
        val n = NetworkRecovery { now }
        now = 10L
        n.nextDelayMs()
        n.nextDelayMs()
        assertEquals(2, n.retries)
        n.healthy()
        assertEquals(0, n.retries)
        assertEquals(0L, n.failingForMs())
    }

    @Test fun `trouble keeps the first failure time and cleared ends it`() {
        var now = 100L
        val n = NetworkRecovery { now }
        n.trouble()
        now = 400L
        n.trouble()
        assertEquals(300L, n.failingForMs())
        n.cleared()
        assertEquals(0L, n.failingForMs())
    }

    // ── ResumeRecorder ──

    private class Rec(val item: MediaItem, val pos: Long, val dur: Long?, val ended: Boolean)

    @Test fun `nothing is recorded before the title played or after an error`() {
        val got = mutableListOf<Rec>()
        val r = ResumeRecorder({ 0L }) { m, p, d, e -> got += Rec(m, p, d, e) }
        r.record(movie(), 5_000L, 100_000L)
        assertTrue(got.isEmpty())
        r.played()
        r.record(movie(), 5_000L, 100_000L, failed = true)
        r.record(null, 5_000L, 100_000L)
        assertTrue(got.isEmpty())
        r.record(movie(), 5_000L, 100_000L)
        assertEquals(5_000L, got.single().pos)
        r.reset()
        assertFalse(r.everPlayed)
    }

    @Test fun `an ended title records its full duration`() {
        val got = mutableListOf<Rec>()
        val r = ResumeRecorder({ 0L }) { m, p, d, e -> got += Rec(m, p, d, e) }.apply { played() }
        r.record(movie(), 99_000L, 100_000L, ended = true)
        assertEquals(100_000L, got.last().pos)
        assertTrue(got.last().ended)
        r.record(movie(), 99_000L, 0L, ended = true) // unknown duration: the position
        assertEquals(99_000L, got.last().pos)
        assertNull(got.last().dur)
    }

    @Test fun `the periodic save is due every interval`() {
        var now = 0L
        val r = ResumeRecorder({ now }) { _, _, _, _ -> }.apply { played() }
        now = ResumeRecorder.INTERVAL_MS + 1
        assertTrue(r.due())
        r.record(movie(), 1L, 10L)
        assertFalse(r.due())
        now += ResumeRecorder.INTERVAL_MS + 1
        assertTrue(r.due())
    }
}
