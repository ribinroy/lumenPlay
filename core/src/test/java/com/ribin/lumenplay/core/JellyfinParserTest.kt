package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.JELLYFIN
import com.ribin.lumenplay.core.jellyfin.JellyfinAuth
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinParserTest {
    @Test fun views() {
        val libs = JellyfinParser.views(Fixtures.read("jf_views.json"), JELLYFIN)
        assertEquals(listOf("v1", "v2", "v3"), libs.map { it.id })
        assertEquals(listOf(LibraryKind.MOVIES, LibraryKind.SHOWS, LibraryKind.MIXED), libs.map { it.kind })
    }

    @Test fun itemsPageAndMovie() {
        val page = JellyfinParser.items(Fixtures.read("jf_items.json"), JELLYFIN)
        assertEquals(50, page.start)
        assertEquals(120, page.total)
        val m = page.items[0]
        assertEquals(MediaType.MOVIE, m.type)
        assertEquals(2010, m.year)
        assertEquals("A test movie.", m.overview)
        assertEquals(7_200_000L, m.durationMs) // 72e9 ticks / 10_000
        assertEquals(1_800_000L, m.resumePositionMs)
        assertEquals(ExternalIds("tt0000001", "12345", null), m.ids)
        assertEquals(Artwork("/Items/m1/Images/Primary", "ptag"), m.poster)
        assertEquals(Artwork("/Items/m1/Images/Backdrop", "btag"), m.backdrop)
        assertFalse(m.played)
    }

    @Test fun pageCountsRowsTheParserDropped() {
        // a row without an Id is dropped, but the server did send it: pagers must step past it
        val json = """{"Items":[{"Id":"a","Name":"A","Type":"Movie"},{"Name":"no id","Type":"Movie"},{"Id":"c","Name":"C","Type":"Movie"}],"StartIndex":0}"""
        val page = JellyfinParser.items(json, JELLYFIN)
        assertEquals(listOf("a", "c"), page.items.map { it.id })
        assertEquals(3, page.scanned)
        assertEquals(3, page.total)
        assertFalse(page.hasMore)
    }

    @Test fun providerIdsCaseInsensitiveAndValidated() {
        val s = JellyfinParser.items(Fixtures.read("jf_items.json"), JELLYFIN).items[1]
        assertEquals(MediaType.SERIES, s.type)
        assertEquals(ExternalIds(tvdb = "99999"), s.ids) // bogus imdb dropped
        assertTrue(s.played)
        assertNull(s.durationMs)
    }

    @Test fun resumeEpisodeUsesSeriesArt() {
        val e = JellyfinParser.items(Fixtures.read("jf_resume_episode.json"), JELLYFIN).items.single()
        assertEquals(MediaType.EPISODE, e.type)
        assertEquals("Example Show", e.seriesTitle)
        assertEquals("s1", e.seriesId)
        assertEquals(1, e.seasonNumber)
        assertEquals(2, e.episodeNumber)
        assertEquals(Artwork("/Items/s1/Images/Primary", "stag"), e.poster)
        assertEquals(Artwork("/Items/e1/Images/Primary", "etag"), e.still)
        assertEquals(Artwork("/Items/s1/Images/Backdrop", "sbtag"), e.backdrop)
        assertEquals(600_000L, e.resumePositionMs)
        assertEquals(0.25f, e.progress, 0.0001f)
        assertTrue(e.ids.isEmpty)
    }

    @Test fun usersMe() {
        val u = JellyfinParser.user(Fixtures.read("jf_users_me.json"))!!
        assertEquals("tester", u.name)
        assertEquals(Artwork("/Users/user-1/Images/Primary", "avtag"), u.avatar)
        assertNull(JellyfinParser.user("""{"Name":"x","Id":"y"}""")!!.avatar)
    }

    @Test fun publicInfo() {
        val s = JellyfinParser.publicInfo(Fixtures.read("jf_public_info.json"))!!
        assertEquals("server-xyz", s.id)
        assertEquals("Den", s.name)
    }

    @Test fun discoveryReplyMustMatchSender() {
        val reply = """{"Address":"http://192.168.1.30:8096/","Id":"server-xyz","Name":"Den"}"""
        val ok = JellyfinAuth.parseDiscoveryReply(reply, "192.168.1.30") { h, s -> h == s }
        assertNotNull(ok)
        assertEquals("http://192.168.1.30:8096", ok!!.url)
        assertEquals("Den", ok.name)
        assertNull(JellyfinAuth.parseDiscoveryReply(reply, "192.168.1.99") { h, s -> h == s })
        assertNull(JellyfinAuth.parseDiscoveryReply("not json", "192.168.1.30") { _, _ -> true })
        assertNull(JellyfinAuth.parseDiscoveryReply("""{"Address":"ftp://x"}""", "x") { _, _ -> true })
    }
}
