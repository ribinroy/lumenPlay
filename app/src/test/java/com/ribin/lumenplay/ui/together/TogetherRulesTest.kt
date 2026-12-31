package com.ribin.lumenplay.ui.together

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.watch.GroupAccess
import com.ribin.lumenplay.core.watch.GroupInfo
import com.ribin.lumenplay.core.watch.GroupLink
import com.ribin.lumenplay.core.watch.GroupState
import com.ribin.lumenplay.core.watch.OpenGroup
import com.ribin.lumenplay.core.watch.TogetherState
import com.ribin.lumenplay.ui.details.DetailsUiState
import com.ribin.lumenplay.ui.player.speedCanChange
import com.ribin.lumenplay.ui.player.togetherHeading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TogetherRulesTest {
    private val jf = Server(ServerKind.JELLYFIN, "j", "J")
    private val plex = Server(ServerKind.PLEX, "p", "P")
    private fun group(name: String, vararg people: String) = OpenGroup("j", GroupInfo(name, name, GroupState.Playing, people.toList(), 0.0))
    private fun movie(s: Server) = MediaItem(server = s, id = "m-${s.id}", type = MediaType.MOVIE, title = "Paper Lanterns")
    private val may = mapOf("j" to GroupAccess(create = true, join = true))

    @Test fun banner() {
        assertNull(TogetherRules.banner(TogetherState()))
        assertEquals(TogetherRules.Banner("mia · Paper Lanterns", "Watching together: mia, jo", "Join"), TogetherRules.banner(TogetherState(groups = listOf(group("mia · Paper Lanterns", "mia", "jo")))))
        assertEquals("Show", TogetherRules.banner(TogetherState(groups = listOf(group("a"), group("b"))))?.button)
        assertNull(TogetherRules.banner(TogetherState(GroupLink.ON, groups = listOf(group("a")))))
        assertEquals("Leave", TogetherRules.banner(TogetherState(GroupLink.ON, name = "a", idle = true))?.button)
    }

    @Test fun detailsPlaysTheJellyfinCopy() {
        val ui = DetailsUiState(versions = listOf(movie(plex), movie(jf)))
        assertEquals("m-j", TogetherRules.target(ui, TogetherState(access = may))?.id)
        assertNull(TogetherRules.target(ui, TogetherState()))
        assertNull(TogetherRules.target(DetailsUiState(versions = listOf(movie(plex))), TogetherState(access = may)))
    }

    @Test fun chip() {
        assertEquals("Together", TogetherRules.chip(TogetherState()))
        assertEquals("2 watching", TogetherRules.chip(TogetherState(GroupLink.ON, people = listOf("a", "b"))))
        assertEquals("Reconnecting…", TogetherRules.chip(TogetherState(GroupLink.RECONNECTING)))
        assertEquals("WATCHING TOGETHER · 2", togetherHeading(2))
    }

    @Test fun passthroughCannotChangeSpeed() {
        assertTrue(speedCanChange("audio/eac3", emptySet()))
        assertFalse(speedCanChange("audio/eac3-joc", setOf("eac3")))
        assertTrue(speedCanChange("audio/mp4a-latm", setOf("ac3", "eac3", "dts")))
        assertFalse(speedCanChange("audio/true-hd", setOf("truehd")))
    }
}
