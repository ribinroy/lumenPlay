package com.ribin.lumenplay.core.resume

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossResumeTest {
    private val min = 60_000L

    private fun copy(server: String, pos: Long = 0, lastPlayed: Long? = null, duration: Long? = 120 * min, played: Boolean = false) =
        MediaItem(
            server = if (server == "plex") Fixtures.PLEX else Fixtures.JELLYFIN, id = server, type = MediaType.MOVIE, title = "Heat",
            durationMs = duration, resumePositionMs = pos, lastPlayedAtMs = lastPlayed, played = played,
        )

    @Test fun newestIsTheMostRecentlyPlayedCopy() {
        val a = copy("plex", lastPlayed = 10)
        val b = copy("jellyfin", lastPlayed = 20)
        assertSame(b, CrossResume.newest(listOf(a, b)))
        assertNull(CrossResume.newest(listOf(copy("plex"), copy("jellyfin"))))
    }

    @Test fun alignCopiesTheNewestStateOntoOlderCopies() {
        val plex = copy("plex", pos = 5 * min, lastPlayed = 10)
        val jf = copy("jellyfin", pos = 40 * min, lastPlayed = 20, played = false)
        val out = CrossResume.align(listOf(plex, jf))
        assertEquals(40 * min, out[0].resumePositionMs)
        assertEquals(20L, out[0].lastPlayedAtMs)
        assertSame(jf, out[1]) // the newest copy itself is untouched
    }

    @Test fun neverPlayedCopiesAreLeftAlone() {
        val list = listOf(copy("plex"), copy("jellyfin"))
        assertSame(list, CrossResume.align(list))
        assertSame(list[0], CrossResume.apply(list[0], list))
    }

    @Test fun applyTakesANewerOthersStateOnly() {
        val mine = copy("plex", pos = 30 * min, lastPlayed = 50)
        val older = copy("jellyfin", pos = 70 * min, lastPlayed = 40)
        assertSame(mine, CrossResume.apply(mine, listOf(older)))
        val newer = copy("jellyfin", pos = 0, lastPlayed = 60, played = true)
        val r = CrossResume.apply(mine, listOf(newer))
        assertTrue(r.played)
        assertEquals(0L, r.resumePositionMs)
    }

    @Test fun sameLengthCopiesKeepTheAbsolutePosition() {
        // 1% apart (a few seconds of logos): same scene at the same time
        val plex = copy("plex", lastPlayed = 1, duration = 120 * min)
        val jf = copy("jellyfin", pos = 60 * min, lastPlayed = 2, duration = (120 * min * 1.01).toLong())
        assertEquals(60 * min, CrossResume.align(listOf(plex, jf))[0].resumePositionMs)
    }

    @Test fun differentRuntimesScaleThePosition() {
        // PAL speed-up: the 25 fps copy runs 4% shorter
        val pal = copy("plex", lastPlayed = 1, duration = 96 * min)
        val film = copy("jellyfin", pos = 50 * min, lastPlayed = 2, duration = 100 * min)
        assertEquals(48 * min, CrossResume.align(listOf(pal, film))[0].resumePositionMs)
    }

    @Test fun mapPositionTable() {
        data class Case(val pos: Long, val from: Long?, val to: Long?, val want: Long)
        listOf(
            Case(50, 100, 100, 50),
            Case(50, 100, 101, 50), // within tolerance: absolute
            Case(50, 100, 96, 48), // scaled
            Case(50, 100, 110, 55),
            Case(150, 100, 100, 100), // clamped to the target
            Case(80, null, 60, 60), // unknown source runtime: clamp only
            Case(80, 60, null, 60), // unknown target runtime: clamp to the source
            Case(80, null, null, 80),
            Case(-5, 100, 100, 0),
        ).forEach { c -> assertEquals(c.toString(), c.want, CrossResume.mapPosition(c.pos, c.from, c.to)) }
    }
}

class ResumeIsNewerTest {
    private fun server(lastPlayed: Long?) = MediaItem(Fixtures.JELLYFIN, "1", MediaType.MOVIE, "Heat", lastPlayedAtMs = lastPlayed)
    private fun entry(at: Long) = ResumeEntry(server(null), positionMs = 1_000, durationMs = 10_000, finished = false, updatedAtMs = at)

    @Test fun table() {
        val skew = ResumeBook.CLOCK_SKEW_MS
        data class Case(val name: String, val localAt: Long, val serverAt: Long?, val localWins: Boolean)
        listOf(
            Case("server never played", 1_000, null, true),
            Case("local later", 10 * skew, 5 * skew, true),
            Case("server a few seconds ahead (own report echoed by a fast server clock)", 10 * skew, 10 * skew + 5_000, true),
            Case("server just inside the tolerance", 10 * skew, 11 * skew - 1, true),
            Case("server clearly later (watched elsewhere)", 10 * skew, 11 * skew, false),
            Case("server much later", 10 * skew, 30 * skew, false),
        ).forEach { c -> assertEquals(c.name, c.localWins, ResumeBook.isNewer(entry(c.localAt), server(c.serverAt))) }
        assertFalse(ResumeBook.isNewer(entry(Long.MIN_VALUE + 1), server(0)))
    }
}
