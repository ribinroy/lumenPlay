package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.ArtworkUrls
import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.plex.PlexParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Logos through the real listing parsers + the URL they load from (the rules: spec/cases/title-logo.json). */
class TitleLogoTest {

    @Test fun jellyfinListingCarriesOwnAndSeriesLogos() {
        val json = """{"Items":[
            {"Id":"m1","Type":"Movie","Name":"Film","ImageTags":{"Primary":"p","Logo":"lm"}},
            {"Id":"e1","Type":"Episode","Name":"Ep","SeriesId":"s1","SeriesName":"Show","ParentLogoItemId":"s1","ParentLogoImageTag":"ls","ImageTags":{"Primary":"ep"}},
            {"Id":"m2","Type":"Movie","Name":"Plain","ImageTags":{"Primary":"p2"}}
        ],"TotalRecordCount":3}"""
        val items = JellyfinParser.items(json, Fixtures.JELLYFIN).items
        assertEquals(Artwork("/Items/m1/Images/Logo", "lm"), items[0].logo)
        assertEquals(Artwork("/Items/s1/Images/Logo", "ls"), items[1].logo)
        assertNull(items[2].logo)
    }

    @Test fun plexListingCarriesClearLogo() {
        val json = """{"MediaContainer":{"size":2,"Metadata":[
            {"ratingKey":"10","type":"movie","title":"Film","Image":[{"type":"coverPoster","url":"/library/metadata/10/thumb/1"},{"type":"clearLogo","url":"/library/metadata/10/clearLogo/17"}]},
            {"ratingKey":"11","type":"movie","title":"Plain","thumb":"/library/metadata/11/thumb/1"}
        ]}}"""
        val items = PlexParser.items(json, Fixtures.PLEX).items
        assertEquals(Artwork("/library/metadata/10/clearLogo/17"), items[0].logo)
        assertNull(items[1].logo)
    }

    @Test fun plexLogoIsTranscodedToPngWithTheTokenInAHeader() {
        val r = ArtworkUrls.logo(Fixtures.plexSession(), Artwork("/library/metadata/10/clearLogo/17"), 600, 112)!!
        val u = r.url.toHttpUrl()
        assertEquals("/photo/:/transcode", u.encodedPath)
        assertEquals("png", u.queryParameter("format"))
        assertEquals("/library/metadata/10/clearLogo/17", u.queryParameter("url"))
        assertEquals(setOf("X-Plex-Token"), r.headers.keys)
        assertFalse(r.url.contains(Fixtures.TOKEN))
        // posters stay JPEG
        assertNull(ArtworkUrls.request(Fixtures.plexSession(), Artwork("/library/metadata/10/thumb/1"), 10, 10)!!.url.toHttpUrl().queryParameter("format"))
    }

    @Test fun jellyfinLogoKeepsItsTag() {
        val r = ArtworkUrls.logo(Fixtures.jellyfinSession(), Artwork("/Items/s1/Images/Logo", "ls"), 600, 112)!!
        val u = r.url.toHttpUrl()
        assertEquals("/Items/s1/Images/Logo", u.encodedPath)
        assertEquals("ls", u.queryParameter("tag"))
        assertEquals("112", u.queryParameter("maxHeight"))
    }

    @Test
    fun darkLogosAreThoseWithLowMeanLuminance() {
        assertEquals(1.0, TitleLogo.luma(255, 255, 255), 1e-9)
        assertEquals(0.0, TitleLogo.luma(0, 0, 0), 1e-9)
        assertTrue(TitleLogo.isDark(TitleLogo.luma(30, 40, 60).toFloat()))   // navy logo
        assertFalse(TitleLogo.isDark(TitleLogo.luma(230, 200, 120).toFloat())) // gold logo
        assertFalse(TitleLogo.isDark(null)) // nothing visible: keep the default shadow
    }
}
