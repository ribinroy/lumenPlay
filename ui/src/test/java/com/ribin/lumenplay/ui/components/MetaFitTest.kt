package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MetaFitTest {
    private val hard = listOf(false, false, true, false, false) // 2025 · 2h 52m · Adventure · PG-13 · ★ 7.4

    @Test fun fitsUntouched() {
        assertEquals(listOf(40, 60, 90, 50, 45), MetaFit.fit(listOf(40, 60, 90, 50, 45), hard, 10, 400, 24))
    }

    @Test fun theSoftPartShrinksFirst() {
        // natural 285 + 4 dots = 325; 300 room: the genre gives 25
        assertEquals(listOf(40, 60, 65, 50, 45), MetaFit.fit(listOf(40, 60, 90, 50, 45), hard, 10, 300, 24))
    }

    @Test fun aSoftPartTooNarrowIsDroppedWithItsDot() {
        // 235 for the hard parts + 3 dots = 225 … only 240 room: the genre would get 5 → dropped
        assertEquals(listOf(40, 60, 0, 50, 45), MetaFit.fit(listOf(40, 60, 90, 50, 45), hard, 10, 240, 24))
    }

    @Test fun thenTheLineIsCutAtItsEnd() {
        // without the genre: 40 + 10 + 60 + 10 + 50 = 170; 200 room leaves 20 (< 24) for the score
        assertEquals(listOf(40, 60, 0, 50, 0), MetaFit.fit(listOf(40, 60, 90, 50, 45), hard, 10, 200, 24))
        // 210 room: 30 for the score (ellipsized)
        assertEquals(listOf(40, 60, 0, 50, 30), MetaFit.fit(listOf(40, 60, 90, 50, 45), hard, 10, 210, 24))
    }

    @Test fun episodeNameIsTheSoftPart() {
        val ep = item(MediaType.EPISODE).copy(title = "A Very Long Episode Name", seasonNumber = 3, episodeNumber = 12, contentRating = "TV-MA", rating = 8.26)
        assertEquals(
            listOf(MetaPart("S3 · E12"), MetaPart("A Very Long Episode Name", soft = true), MetaPart("2h 52m"), MetaPart("TV-MA"), MetaPart("★ 8.3")),
            metaParts(ep),
        )
    }

    @Test fun movieMetaHasTheScoreAfterTheAgeRating() {
        val m = item(MediaType.MOVIE).copy(year = 2024, genres = listOf("Adventure", "Action"), contentRating = "PG-13", rating = 7.4)
        assertEquals(listOf("2024", "2h 52m", "Adventure", "PG-13", "★ 7.4"), metaParts(m).map { it.text })
        assertEquals(listOf(false, false, true, false, false), metaParts(m).map { it.soft })
        assertEquals(listOf("2024", "2h 52m", "Adventure", "PG-13"), metaParts(m.copy(rating = 0.0)).map { it.text })
    }

    @Test fun timeLeftShowsWheneverThereIsProgress() {
        val m = item(MediaType.MOVIE)
        assertEquals("1h 46m left", Format.timeLeft(m.copy(resumePositionMs = 66 * 60_000L)))
        assertEquals("1m left", Format.timeLeft(m.copy(resumePositionMs = 172 * 60_000L - 20_000L)))
        assertNull(Format.timeLeft(m.copy(resumePositionMs = 172 * 60_000L)))
        assertNull(Format.timeLeft(m))
    }

    private fun item(type: MediaType) = MediaItem(
        server = Server(ServerKind.PLEX, "p", "Plex"), id = "1", type = type, title = "The Long Movie", durationMs = 172 * 60_000L,
    )
}
