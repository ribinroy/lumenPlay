package com.ribin.lumenplay.ui.player

import android.view.KeyEvent
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.data.demo.DemoCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeShelfUiTest {
    private val server = Server(ServerKind.JELLYFIN, "s", "Home")
    private fun ep(s: Int, e: Int) = MediaItem(server, "e$s-$e", MediaType.EPISODE, "Ep $e", seriesId = "show", seasonNumber = s, episodeNumber = e)

    @Test fun `keys - left and right stay inside the row, up closes, down does nothing`() {
        assertNull(ShelfKeys.move(KeyEvent.KEYCODE_DPAD_LEFT, 0, 5))
        assertEquals(1, ShelfKeys.move(KeyEvent.KEYCODE_DPAD_RIGHT, 0, 5))
        assertEquals(3, ShelfKeys.move(KeyEvent.KEYCODE_DPAD_LEFT, 4, 5))
        assertNull(ShelfKeys.move(KeyEvent.KEYCODE_DPAD_RIGHT, 4, 5))
        assertEquals(ShelfKeys.CLOSE, ShelfKeys.move(KeyEvent.KEYCODE_DPAD_UP, 2, 5))
        assertNull(ShelfKeys.move(KeyEvent.KEYCODE_DPAD_DOWN, 2, 5))
    }

    @Test fun `OK on the playing card only closes, on another plays it`() {
        val shelf = ShelfUi(listOf(ep(1, 2), ep(1, 3)), listOf("Season 1", null))
        assertNull(ShelfKeys.choose(shelf, 0))
        assertEquals("e1-3", ShelfKeys.choose(shelf, 1)!!.id)
        assertNull(ShelfKeys.choose(null, 1))
        // the playing card mid-row: OK there closes, the earlier ones play
        val mid = ShelfUi(listOf(ep(1, 1), ep(1, 2), ep(1, 3)), listOf("Season 1", null, null), playing = 1)
        assertNull(ShelfKeys.choose(mid, 1))
        assertEquals("e1-1", ShelfKeys.choose(mid, 0)!!.id)
        assertEquals("e1-3", ShelfKeys.choose(mid, 2)!!.id)
    }

    @Test fun `opens on the playing card, loaded while open the focus follows it`() {
        val loaded = ShelfUi(listOf(ep(1, 1), ep(1, 2), ep(1, 3)), listOf("Season 1", null, null), playing = 1)
        assertEquals(1, ShelfKeys.start(loaded))
        assertEquals(0, ShelfKeys.start(ShelfUi(listOf(ep(1, 2)))))
        assertEquals(1, ShelfKeys.follow(0, 0, loaded)) // was on the lone playing card
        assertEquals(2, ShelfKeys.follow(1, 0, loaded)) // kept relative to it, in the row
        assertNull(ShelfKeys.follow(null, 0, loaded))   // closed stays closed
    }

    @Test fun `loader - no shelf for a movie, lazy load lists the whole show around the playing episode, failure retries`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val l = EpisodeShelfLoader(scope)
            l.reset(MediaItem(server, "m", MediaType.MOVIE, "Film"), prefetchMs = 60_000L) { emptyList() }
            assertNull(l.state.value)

            var calls = 0
            var fail = true
            val playing = ep(1, 2)
            l.reset(playing, prefetchMs = 60_000L) { calls++; if (fail) null else listOf(ep(2, 1), ep(1, 1), playing, ep(1, 3)) }
            assertEquals(listOf("e1-2"), l.state.value!!.cards.map { it.id }) // the playing one, before any load
            l.ensure()
            assertTrue(l.state.value!!.failed)
            fail = false
            l.ensure()
            val s = l.state.value!!
            assertFalse(s.failed)
            assertEquals(listOf("e1-1", "e1-2", "e1-3", "e2-1"), s.cards.map { it.id })
            assertEquals(1, s.playing)
            assertEquals(listOf("Season 1", null, null, "Season 2"), s.labels)
            l.ensure() // loaded: no second request
            assertEquals(2, calls)
        } finally { scope.cancel() }
    }

    @Test fun `demo - episodes before the show's Continue Watching one are watched, it is part-way`() {
        val cw = DemoCatalog.data.getValue(ServerKind.PLEX).continueWatching.first { it.type == MediaType.EPISODE }
        val eps = DemoCatalog.showEpisodes(cw)
        val i = eps.indexOfFirst { it.id == cw.id }
        assertTrue(i > 0)
        assertTrue(eps.take(i).all { it.played })
        assertTrue(eps[i].resumePositionMs > 0L && !eps[i].played)
        assertFalse(eps.drop(i + 1).any { it.played })
        assertEquals(cw.id, DemoCatalog.playable("${cw.server.kind}:${cw.server.id}", cw.id)!!.id)
    }
}
