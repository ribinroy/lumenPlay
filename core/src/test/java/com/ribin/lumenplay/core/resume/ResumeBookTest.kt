package com.ribin.lumenplay.core.resume

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Person
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeBookTest {
    private val hour = 3_600_000L

    private fun movie(id: String, resume: Long = 0L, lastPlayed: Long? = null, played: Boolean = false) = MediaItem(
        Fixtures.PLEX, id, MediaType.MOVIE, "Movie $id", durationMs = 2 * hour,
        resumePositionMs = resume, lastPlayedAtMs = lastPlayed, played = played,
        poster = Artwork("/library/metadata/$id/thumb", "1"),
    )

    private fun episode(id: String, show: String, ep: Int, resume: Long = 0L, lastPlayed: Long? = null) = MediaItem(
        Fixtures.PLEX, id, MediaType.EPISODE, "Ep $ep", durationMs = hour, resumePositionMs = resume,
        lastPlayedAtMs = lastPlayed, seriesId = show, seriesTitle = "Show $show", seasonNumber = 1, episodeNumber = ep,
    )

    private fun row(kind: HomeRowKind, key: String, vararg items: MediaItem) =
        HomeRow(key, kind, key, null, CardStyle.LANDSCAPE, items.map { MergedTitle(it) })

    // ── recording ─────────────────────────────────────────────────────────────────────

    @Test fun recordsPositionsAndFinishedState() {
        var b = ResumeBook.EMPTY.record(movie("1"), 30 * 60_000L, 2 * hour, nowMs = 1_000)
        assertEquals(30 * 60_000L, b["PLEX:machine-abc:1"]!!.positionMs)
        assertFalse(b["PLEX:machine-abc:1"]!!.finished)
        // ≥ 90 % → finished at position 0
        b = b.record(movie("1"), (2 * hour * 0.91).toLong(), 2 * hour, nowMs = 2_000)
        assertTrue(b["PLEX:machine-abc:1"]!!.finished)
        assertEquals(0L, b["PLEX:machine-abc:1"]!!.positionMs)
        // reaching the end is finished whatever the position
        b = b.record(movie("2"), 10_000L, null, nowMs = 3_000, ended = true)
        assertTrue(b["PLEX:machine-abc:2"]!!.finished)
        // a few seconds is "not started"
        b = b.record(movie("3"), 9_000L, 2 * hour, nowMs = 4_000)
        assertEquals(0L, b["PLEX:machine-abc:3"]!!.positionMs)
        assertFalse(b["PLEX:machine-abc:3"]!!.finished)
    }

    @Test fun newestFirstOneEntryPerTitleAndLruCapped() {
        var b = ResumeBook.of(emptyList(), capacity = 3)
        for (i in 1..5) b = b.record(movie("$i"), 20 * 60_000L, 2 * hour, nowMs = i * 1_000L)
        assertEquals(listOf("5", "4", "3"), b.entries.map { it.item.id })
        b = b.record(movie("3"), 40 * 60_000L, 2 * hour, nowMs = 9_000)
        assertEquals(listOf("3", "5", "4"), b.entries.map { it.item.id })
        assertEquals(1, b.entries.count { it.item.id == "3" })
    }

    @Test fun snapshotIsLean() {
        val rich = movie("1").copy(people = listOf(Person("A")), versions = listOf(MediaVersion("a"), MediaVersion("b")))
        val e = ResumeBook.EMPTY.record(rich, 20 * 60_000L, 2 * hour, 1L)["PLEX:machine-abc:1"]!!
        assertTrue(e.item.people.isEmpty())
        assertEquals(1, e.item.versions.size)
    }

    // ── newer wins ────────────────────────────────────────────────────────────────────

    @Test fun localWinsOnlyWhenNewerThanTheServer() {
        val b = ResumeBook.EMPTY.record(movie("1"), 50 * 60_000L, 2 * hour, nowMs = 2_000_000)
        // server older → local position
        val older = movie("1", resume = 10 * 60_000L, lastPlayed = 1_000_000)
        assertEquals(50 * 60_000L, b.apply(older).resumePositionMs)
        assertEquals(2_000_000L, b.apply(older).lastPlayedAtMs)
        // server newer (watched elsewhere since) → server position
        val newer = movie("1", resume = 70 * 60_000L, lastPlayed = 3_000_000)
        assertSame(newer, b.apply(newer))
        // finished here → played, no resume
        val fin = ResumeBook.EMPTY.record(movie("1"), 0, 2 * hour, nowMs = 2_000_000, ended = true)
        assertTrue(fin.apply(older).played)
        assertEquals(0L, fin.apply(older).resumePositionMs)
        // no record → untouched
        assertSame(older, ResumeBook.EMPTY.apply(older))
    }

    // ── Home overlay ──────────────────────────────────────────────────────────────────

    @Test fun continueWatchingGainsLocalStartsAndDropsLocalFinishes() {
        val serverCw = movie("1", resume = 5 * 60_000L, lastPlayed = 1_000)
        val other = movie("2", resume = 7 * 60_000L, lastPlayed = 500)
        val snap = HomeSnapshot(listOf(
            row(HomeRowKind.CONTINUE_WATCHING, HomeRowKeys.CONTINUE_WATCHING, serverCw, other),
            row(HomeRowKind.MOVIES, HomeRowKeys.MOVIES, movie("3"), movie("1", resume = 5 * 60_000L, lastPlayed = 1_000)),
        ))
        val b = ResumeBook.EMPTY
            .record(movie("1"), 0, 2 * hour, nowMs = 5_000, ended = true) // finished here
            .record(movie("3"), 30 * 60_000L, 2 * hour, nowMs = 6_000)     // started here
        val out = b.overlay(snap, continueWatchingAt = 0)
        val cw = out.rows.first { it.kind == HomeRowKind.CONTINUE_WATCHING }.items.map { it.primary.id }
        assertEquals(listOf("3", "2"), cw) // newest first; "1" finished → gone
        val movies = out.rows.first { it.kind == HomeRowKind.MOVIES }.items.associate { it.primary.id to it.primary }
        assertEquals(30 * 60_000L, movies["3"]!!.resumePositionMs) // card progress follows
        assertTrue(movies["1"]!!.played)
    }

    @Test fun continueWatchingRowIsCreatedWhenOnlyLocalTitlesExist() {
        val snap = HomeSnapshot(listOf(row(HomeRowKind.MOVIES, HomeRowKeys.MOVIES, movie("3"))))
        val b = ResumeBook.EMPTY.record(movie("9"), 30 * 60_000L, 2 * hour, nowMs = 6_000)
        val out = b.overlay(snap, continueWatchingAt = 0)
        assertEquals(listOf(HomeRowKind.CONTINUE_WATCHING, HomeRowKind.MOVIES), out.rows.map { it.kind })
        assertEquals("9", out.rows[0].items.single().primary.id)
        // disabled in Settings → not created
        assertEquals(listOf(HomeRowKind.MOVIES), b.overlay(snap, continueWatchingAt = null).rows.map { it.kind })
    }

    @Test fun episodesStartedHereLeadUpNextNotContinueWatching() {
        val e1 = episode("e1", "s", 1, resume = 10 * 60_000L, lastPlayed = 1_000)
        val e2 = episode("e2", "s", 2)
        val other = episode("x1", "t", 1)
        val snap = HomeSnapshot(listOf(
            row(HomeRowKind.CONTINUE_WATCHING, HomeRowKeys.CONTINUE_WATCHING, movie("m", resume = 60_000L, lastPlayed = 500)),
            row(HomeRowKind.UP_NEXT, HomeRowKeys.UP_NEXT, e1, other),
        ))
        // finished e1 here, then started e2 here
        val b = ResumeBook.EMPTY
            .record(e1, 0, hour, nowMs = 2_000, ended = true)
            .record(e2, 20 * 60_000L, hour, nowMs = 3_000)
        val out = b.overlay(snap, continueWatchingAt = 0, upNextAt = 1)
        assertEquals(listOf("m"), out.rows.first { it.kind == HomeRowKind.CONTINUE_WATCHING }.items.map { it.primary.id })
        assertEquals(listOf("e2", "x1"), out.rows.first { it.kind == HomeRowKind.UP_NEXT }.items.map { it.primary.id })
    }

    @Test fun anEpisodeInProgressIsItsShowsOneUpNextCard() {
        val e5 = episode("e5", "m", 5, resume = 10 * 60_000L, lastPlayed = 1_000)
        val e6 = episode("e6", "m", 6)
        val snap = HomeSnapshot(listOf(row(HomeRowKind.UP_NEXT, HomeRowKeys.UP_NEXT, e5, e6)))
        // progress on e5 here: e5 is the show's card (resume), e6 waits; no Continue Watching row
        val out = ResumeBook.EMPTY.record(e5, 20 * 60_000L, hour, nowMs = 2_000).overlay(snap, 0, 1)
        assertEquals(listOf(HomeRowKind.UP_NEXT), out.rows.map { it.kind })
        assertEquals(listOf("e5"), out.rows.single().items.map { it.primary.id })
        assertEquals(20 * 60_000L, out.rows.single().items.single().primary.resumePositionMs)
    }

    @Test fun bothRowsAreCreatedInConfiguredOrder() {
        val snap = HomeSnapshot(listOf(row(HomeRowKind.MOVIES, HomeRowKeys.MOVIES, movie("3"))))
        val b = ResumeBook.EMPTY
            .record(movie("9"), 30 * 60_000L, 2 * hour, nowMs = 6_000)
            .record(episode("e1", "s", 1), 10 * 60_000L, hour, nowMs = 7_000)
        // configured: Continue Watching, Up Next, Movies
        val out = b.overlay(snap, continueWatchingAt = 0, upNextAt = 0)
        assertEquals(listOf(HomeRowKind.CONTINUE_WATCHING, HomeRowKind.UP_NEXT, HomeRowKind.MOVIES), out.rows.map { it.kind })
        assertEquals(listOf("9"), out.rows[0].items.map { it.primary.id })
        assertEquals(listOf("e1"), out.rows[1].items.map { it.primary.id })
        // configured: Up Next, Movies, Continue Watching
        val apart = b.overlay(snap, continueWatchingAt = 1, upNextAt = 0)
        assertEquals(listOf(HomeRowKind.UP_NEXT, HomeRowKind.MOVIES, HomeRowKind.CONTINUE_WATCHING), apart.rows.map { it.kind })
        // configured: Up Next, Continue Watching, Movies (both land on index 0: the configured order wins)
        val upFirst = b.overlay(snap, continueWatchingAt = 0, upNextAt = 0, upNextFirst = true)
        assertEquals(listOf(HomeRowKind.UP_NEXT, HomeRowKind.CONTINUE_WATCHING, HomeRowKind.MOVIES), upFirst.rows.map { it.kind })
    }

    @Test fun emptyBookLeavesHomeUntouched() {
        val snap = HomeSnapshot(listOf(row(HomeRowKind.MOVIES, HomeRowKeys.MOVIES, movie("3"))))
        assertSame(snap, ResumeBook.EMPTY.overlay(snap, 0))
    }

    // ── persistence ───────────────────────────────────────────────────────────────────

    @Test fun encodeDecodeRoundTrip() {
        val ep = episode("e1", "s", 3).copy(still = Artwork("/still", null), genres = listOf("Drama"), versions = listOf(MediaVersion(resolution = "4K", hdr = "HDR10")))
        val b = ResumeBook.EMPTY
            .record(movie("1"), 30 * 60_000L, 2 * hour, nowMs = 1_000)
            .record(ep, 0, hour, nowMs = 2_000, ended = true)
        val back = ResumeBook.decode(b.encode())
        assertEquals(b.entries.map { it.copy(item = it.item.copy(people = emptyList())) }, back.entries)
        assertEquals("/still", back["PLEX:machine-abc:e1"]!!.item.still!!.path)
        assertEquals("4K", back["PLEX:machine-abc:e1"]!!.item.versions.single().resolution)
    }

    @Test fun brokenFilesDecodeToEmpty() {
        assertTrue(ResumeBook.decode(null).isEmpty)
        assertTrue(ResumeBook.decode("not json").isEmpty)
        assertTrue(ResumeBook.decode("""{"entries":[{"pos":1}]}""").isEmpty)
        assertNull(ResumeBook.decode("""{"entries":[]}""")["x"])
    }
}
