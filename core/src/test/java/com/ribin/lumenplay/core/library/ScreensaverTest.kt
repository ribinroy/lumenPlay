package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.ScreensaverDelay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScreensaverTest {
    private val plex = Server(ServerKind.PLEX, "m1", "Home")

    private fun movie(id: String, backdrop: Boolean = true) = MediaItem(
        plex, id, MediaType.MOVIE, "Movie $id", year = 2020, genres = listOf("Drama"),
        backdrop = if (backdrop) Artwork("/art/$id") else null, poster = Artwork("/poster/$id"),
    )

    private fun episode(id: String, series: String, s: Int = 1, e: Int = 1) = MediaItem(
        plex, id, MediaType.EPISODE, "Ep $id", seriesTitle = series, seriesId = "series-$series",
        seasonNumber = s, episodeNumber = e, backdrop = Artwork("/art/$series"),
    )

    private fun row(kind: HomeRowKind, vararg items: MediaItem) =
        HomeRow(kind.name, kind, kind.name, null, CardStyle.LANDSCAPE, items.map { MergedTitle(it) })

    @Test fun interleavesContinueWatchingAndRecentlyAdded() {
        val snap = HomeSnapshot(listOf(
            row(HomeRowKind.RECENTLY_ADDED, movie("r1"), movie("r2")),
            row(HomeRowKind.CONTINUE_WATCHING, movie("c1"), movie("c2"), movie("c3")),
        ))
        assertEquals(listOf("c1", "r1", "c2", "r2", "c3"), ScreensaverPlaylist.build(snap).map { it.item.id })
    }

    @Test fun skipsTitlesWithoutBackdropAndCollapsesEpisodesOfOneShow() {
        val snap = HomeSnapshot(listOf(
            row(HomeRowKind.CONTINUE_WATCHING, episode("e1", "Vikings"), movie("noart", backdrop = false), episode("e2", "Vikings", e = 2)),
        ))
        val slides = ScreensaverPlaylist.build(snap)
        assertEquals(1, slides.size)
        assertEquals("Vikings", slides[0].title)
    }

    @Test fun movieCaptionIsTheTitleAlone() {
        val s = ScreensaverPlaylist.slideOf(MergedTitle(movie("m")))!!
        assertEquals("Movie m", s.title)
        assertEquals("/art/m", s.art.path)
    }

    @Test fun slideCarriesTheTitleLogoOfAnyVersion() {
        assertNull(ScreensaverPlaylist.slideOf(MergedTitle(movie("m")))!!.logo)
        val withLogo = movie("j").copy(server = Server(ServerKind.JELLYFIN, "j1", "J"), backdrop = null, logo = Artwork("/Items/j/Images/Logo", "t"))
        val s = ScreensaverPlaylist.slideOf(MergedTitle(movie("m"), listOf(movie("m"), withLogo)))!!
        assertEquals(ServerKind.PLEX, s.item.server.kind) // backdrop from the primary
        assertEquals("j", s.logo!!.id) // logo from the other copy
    }

    @Test fun usesAnotherVersionsBackdropWhenThePrimaryHasNone() {
        val other = movie("jf").copy(server = Server(ServerKind.JELLYFIN, "j", "Den"))
        val t = MergedTitle(movie("p", backdrop = false), listOf(movie("p", backdrop = false), other))
        assertEquals(ServerKind.JELLYFIN, ScreensaverPlaylist.slideOf(t)!!.item.server.kind)
    }

    @Test fun topsUpFromOtherRowsOnlyWhenShort() {
        val short = HomeSnapshot(listOf(row(HomeRowKind.CONTINUE_WATCHING, movie("c1")), row(HomeRowKind.MOVIES, movie("m1"), movie("m2"))))
        assertEquals(listOf("c1", "m1", "m2"), ScreensaverPlaylist.build(short).map { it.item.id })
        val many = (1..10).map { movie("c$it") }.toTypedArray()
        val full = HomeSnapshot(listOf(row(HomeRowKind.CONTINUE_WATCHING, *many), row(HomeRowKind.MOVIES, movie("m1"))))
        assertFalse(ScreensaverPlaylist.build(full).any { it.item.id == "m1" })
    }

    @Test fun capsAndHandlesEmpty() {
        assertTrue(ScreensaverPlaylist.build(null).isEmpty())
        val many = (1..50).map { movie("c$it") }.toTypedArray()
        assertEquals(ScreensaverPlaylist.MAX, ScreensaverPlaylist.build(HomeSnapshot(listOf(row(HomeRowKind.RECENTLY_ADDED, *many)))).size)
    }

    @Test fun kenBurnsNeverShowsAnEdge() {
        for (i in -4..12) {
            val m = KenBurns.move(i)
            for (p in listOf(0f, 0.25f, 0.5f, 1f)) {
                val overscan = (m.scaleAt(p) - 1f) / 2f
                assertTrue("x $i@$p", abs(m.xAt(p)) <= overscan + 1e-6f)
                assertTrue("y $i@$p", abs(m.yAt(p)) <= overscan + 1e-6f)
            }
            assertTrue(m.fromScale >= 1f && m.toScale >= 1f)
        }
    }

    @Test fun consecutiveKenBurnsMovesDiffer() {
        for (i in 0..7) assertNotEquals(KenBurns.move(i), KenBurns.move(i + 1))
    }

    @Test fun idleTiming() {
        assertNull(ScreensaverTiming.idleMs(ScreensaverDelay.OFF))
        assertNull(ScreensaverTiming.idleMs(ScreensaverDelay.OFF, debugSeconds = 20))
        assertEquals(300_000L, ScreensaverTiming.idleMs(ScreensaverDelay.MIN_5))
        assertEquals(20_000L, ScreensaverTiming.idleMs(ScreensaverDelay.MIN_10, debugSeconds = 20))
        assertTrue(ScreensaverTiming.shouldStart(120_000L, ScreensaverDelay.MIN_2))
        assertFalse(ScreensaverTiming.shouldStart(119_999L, ScreensaverDelay.MIN_2))
        assertFalse(ScreensaverTiming.shouldStart(Long.MAX_VALUE, ScreensaverDelay.OFF))
    }

    @Test fun defaultIsFiveMinutes() {
        assertEquals(ScreensaverDelay.MIN_5, AppSettings.DEFAULT.display.screensaver)
    }

    @Test fun gentleMoveOnlyZoomsAlternatingInAndOut() {
        val a = KenBurns.gentle(0)
        val b = KenBurns.gentle(1)
        assertEquals(1f to KenBurns.GENTLE_MAX, a.fromScale to a.toScale)
        assertEquals(KenBurns.GENTLE_MAX to 1f, b.fromScale to b.toScale)
        for (m in listOf(a, b)) assertEquals(listOf(0f, 0f, 0f, 0f), listOf(m.fromX, m.fromY, m.toX, m.toY))
        assertEquals(a, KenBurns.gentle(2))
    }

    @Test fun captionRisesOnlyAfterTheBackdropHasFadedIn() {
        assertEquals(2_000L, ScreensaverTiming.CAPTION_IN_MS)
        assertTrue(ScreensaverTiming.CAPTION_IN_MS > ScreensaverTiming.CROSSFADE_MS)
    }
}
