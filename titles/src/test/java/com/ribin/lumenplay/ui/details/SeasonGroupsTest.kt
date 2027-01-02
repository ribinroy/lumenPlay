package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeasonGroupsTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Jellyfin")
    private fun ep(server: Server, id: String, n: Int, show: String = "s1") =
        MediaItem(server, id, MediaType.EPISODE, "Part $n", seriesId = show, seriesTitle = "Lantern Row", seasonId = "$show-1", seasonNumber = 1, episodeNumber = n)

    @Test fun afterAServerSwitchThatServersSeasonComesUp() {
        val g = SeasonGroups()
        g.put(plex, "11", listOf(ep(plex, "p1", 1), ep(plex, "p2", 2)))
        assertNull("the same number there isn't this season", g.cards(jf, "s1-1", emptyList()))
        assertNull(g.raw(jf, "s1-1"))
        g.put(jf, "s1-1", listOf(ep(jf, "j1", 1)))
        assertEquals(listOf("j1"), g.cards(jf, "s1-1", emptyList())!!.map { it.id })
        assertEquals(listOf("p1", "p2"), g.groups(plex, "11", emptyList())!!.map { it[0].id })
        // the same id on two servers of one kind is two seasons
        assertNull(g.cards(Server(ServerKind.PLEX, "q", "Other"), "11", emptyList()))
    }

    @Test fun anEpisodeStaysWhileOneOfItsFilesDoes() {
        val g = SeasonGroups()
        val a = ep(jf, "a", 1); val b = ep(jf, "b", 1, "s2"); val c = ep(jf, "c", 2)
        g.put(jf, "s1-1", listOf(a, c), listOf(listOf(b)))
        assertEquals(listOf("a" to 2, "c" to 1), g.cards(jf, "s1-1", emptyList())!!.map { it.id to maxOf(1, it.fileCount) })
        assertEquals("the other entry takes its card over", listOf("b" to 1, "c" to 1), g.cards(jf, "s1-1", listOf(a))!!.map { it.id to maxOf(1, it.fileCount) })
        assertEquals(listOf("c"), g.cards(jf, "s1-1", listOf(a, b))!!.map { it.id })
    }

    @Test fun anEpisodesOwnPageStandsForIt() {
        val g = SeasonGroups()
        val a = ep(jf, "a", 1); val b = ep(jf, "b", 1)
        g.put(jf, "s1-1", listOf(a, b), page = b)
        assertEquals(listOf("b"), g.cards(jf, "s1-1", emptyList())!!.map { it.id })
        g.edit { it.copy(played = true) }
        assertEquals(listOf(true), g.cards(jf, "s1-1", emptyList())!!.map { it.played })
    }
}
