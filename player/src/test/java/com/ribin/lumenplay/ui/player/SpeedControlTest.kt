package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.player.PlayerUi
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedControlTest {
    private val ui = MutableStateFlow(PlayerUi())
    private var engine = 1f
    private val notices = mutableListOf<String>()
    private var changes = 0
    private fun control(trailer: Boolean = false) = SpeedControl(ui, trailer, { engine = it }, { notices += it }, { changes++ })

    private val server = Server(ServerKind.JELLYFIN, "srv", "Home")
    private fun episode(id: String, show: String) = MediaItem(server, id, MediaType.EPISODE, "E$id", seriesTitle = show, seriesId = show)
    private val film = MediaItem(server, "f", MediaType.MOVIE, "Film")

    @Test fun `applies at once, kept within a show, 1x for another title`() {
        val c = control()
        c.newTitle(episode("1", "A"))
        c.set(1.5f)
        assertEquals(1.5f, engine)
        assertEquals(1.5f, ui.value.speed)
        assertEquals(1, changes)
        c.newTitle(episode("2", "A"))
        assertEquals(1.5f, c.effective)
        c.newTitle(film)
        assertEquals(1f, engine)
        assertEquals(1f, ui.value.speed)
    }

    @Test fun `audio that only passes through blocks it with a reason, and it returns with other audio`() {
        val c = control()
        c.newTitle(film)
        c.set(1.5f)
        c.onTracks("no TrueHD")
        assertEquals(1f, engine)
        assertEquals("no TrueHD", ui.value.speedBlocked)
        assertEquals(listOf("no TrueHD"), notices)
        c.set(2f)
        c.step(1)
        assertEquals(1f, engine)
        assertEquals(3, notices.size)
        assertFalse(c.hold(true))
        c.onTracks(null)
        assertNull(ui.value.speedBlocked)
        assertEquals(1.5f, engine)
        assertEquals(1.5f, ui.value.speed)
    }

    @Test fun `hold plays at 2x and returns to the chosen speed`() {
        val c = control()
        c.newTitle(film)
        c.set(1.25f)
        assertTrue(c.hold(true))
        assertEquals(2f, engine)
        c.onActual(2f)
        assertEquals("the control keeps showing the choice", 1.25f, ui.value.speed)
        c.hold(false)
        assertEquals(1.25f, engine)
    }

    @Test fun `steps say the speed`() {
        val c = control()
        c.newTitle(film)
        c.step(1)
        c.step(-1)
        c.step(-1)
        c.step(-1)
        assertEquals(listOf("Speed 1.25×", "Speed 1×", "Speed 0.75×", "Speed 0.75×"), notices)
    }

    @Test fun `trailers have no speed`() {
        val c = control(trailer = true)
        c.newTitle(film)
        c.set(2f)
        c.step(1)
        assertFalse(ui.value.speedOffered)
        assertEquals(1f, c.effective)
        assertFalse(c.hold(true))
    }

    @Test fun `the player's own fall back shows`() {
        val c = control()
        c.newTitle(film)
        c.set(1.5f)
        c.onActual(1f)
        assertEquals(1f, ui.value.speed)
        assertEquals(2, changes)
    }

    @Test fun `in a group everyone plays at 1x, and only the group's corrections reach the engine`() {
        val c = control()
        c.newTitle(episode("1", "A"))
        c.set(1.5f)
        assertTrue(c.hold(true)) // joining while a finger holds 2x
        c.inGroup(true)
        assertEquals(1f, engine)
        assertEquals(1f, ui.value.speed)
        assertEquals(PlaybackSpeed.GROUP, ui.value.speedBlocked)
        c.set(2f)
        c.step(1)
        assertEquals(listOf(PlaybackSpeed.GROUP, PlaybackSpeed.GROUP), notices)
        assertTrue(c.refused())
        assertFalse(c.hold(true))
        assertEquals(1f, engine)

        c.trim(1.04f)
        assertEquals(1.04f, engine)
        c.onActual(1.04f)
        assertEquals("never on the chip", 1f, ui.value.speed)
        assertEquals("a new engine goes on with it", 1.04f, c.effective)
        c.newTitle(episode("2", "A")) // the group's next episode: neither 1.5x nor the correction is remembered
        c.trim(1f)
        c.onActual(1f)

        c.inGroup(false)
        assertEquals(1f, engine)
        assertEquals(1f, ui.value.speed)
        assertNull(ui.value.speedBlocked)
        c.trim(1.04f) // a late one
        assertEquals(1f, engine)
        c.set(1.25f)
        assertEquals(1.25f, engine)
    }

    @Test fun `audio that only passes through is never corrected by speed`() {
        val c = control()
        c.newTitle(film)
        assertTrue(c.canTrim)
        c.inGroup(true)
        c.onTracks("no TrueHD")
        assertFalse(c.canTrim)
        c.trim(1.04f)
        assertEquals(1f, engine)
        c.inGroup(false)
        assertEquals("no TrueHD", ui.value.speedBlocked)
        assertFalse(control(trailer = true).canTrim)
    }
}
