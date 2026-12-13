package com.ribin.lumenplay.core

import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.model.Artwork
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ArtworkUrlsTest {
    private val plex = Fixtures.plexSession()
    private val jf = Fixtures.jellyfinSession()

    @Test fun plexPosterTokenInHeaderOnly() {
        val r = ArtworkUrls.request(plex, Artwork("/library/metadata/101/thumb/17"), 320, 480)!!
        assertFalse(r.url.contains(TOKEN))
        assertEquals(mapOf("X-Plex-Token" to TOKEN), r.headers)
        val u = r.url.toHttpUrl()
        assertEquals("192.168.1.20", u.host)
        assertEquals("/photo/:/transcode", u.encodedPath)
        assertEquals("320", u.queryParameter("width"))
        assertEquals("/library/metadata/101/thumb/17", u.queryParameter("url"))
    }

    @Test fun plexStripsTokenSmuggledInPath() {
        val r = ArtworkUrls.plex(plex, Artwork("/library/metadata/1/thumb/2?X-Plex-Token=$TOKEN&a=b"), 10, 10)!!
        assertFalse(r.url.contains(TOKEN))
        assertEquals("/library/metadata/1/thumb/2?a=b", r.url.toHttpUrl().queryParameter("url"))
    }

    @Test fun plexRejectsForeignHost() {
        assertNull(ArtworkUrls.plex(plex, Artwork("https://evil.example.com/x.jpg"), 10, 10))
        assertNull(ArtworkUrls.plex(plex, Artwork("http://192.168.1.20:9999/x.jpg"), 10, 10))
    }

    @Test fun jellyfinTokenInHeaderOnly() {
        val r = ArtworkUrls.request(jf, Artwork("/Items/m1/Images/Primary", "ptag"), 300, 450)!!
        assertFalse(r.url.contains(TOKEN))
        // Jellyfin with legacy authorization off reads only `Authorization`
        assertEquals(mapOf("Authorization" to "MediaBrowser Token=\"$TOKEN\"", "X-Emby-Token" to TOKEN), r.headers)
        val u = r.url.toHttpUrl()
        assertEquals("/Items/m1/Images/Primary", u.encodedPath)
        assertEquals("ptag", u.queryParameter("tag"))
        assertEquals("450", u.queryParameter("maxHeight"))
    }

    @Test fun embyKeepsItsOwnTokenHeaderOnly() {
        val emby = Fixtures.jellyfinSession().copy(server = Fixtures.EMBY)
        val r = ArtworkUrls.request(emby, Artwork("/Items/m1/Images/Primary", "ptag"), 300, 450)!!
        assertEquals(mapOf("X-Emby-Token" to TOKEN), r.headers)
    }

    @Test fun jellyfinKeepsBasePathAndHost() {
        val s = Fixtures.jellyfinSession("https://media.example.com/jellyfin/")
        val r = ArtworkUrls.jellyfin(s, Artwork("/Users/user-1/Images/Primary?api_key=$TOKEN", "t"), 64, 64)!!
        assertFalse(r.url.contains(TOKEN))
        val u = r.url.toHttpUrl()
        assertEquals("media.example.com", u.host)
        assertEquals("/jellyfin/Users/user-1/Images/Primary", u.encodedPath)
    }

    @Test fun jellyfinRejectsTraversal() {
        assertNull(ArtworkUrls.jellyfin(jf, Artwork("/Items/../../etc"), 1, 1))
    }

    @Test fun sessionAndConfigToStringHideTokens() {
        assertFalse(plex.toString().contains(TOKEN))
        assertFalse(jf.toString().contains(TOKEN))
        assertFalse(ArtworkUrls.plex(plex, Artwork("/a"), 1, 1).toString().contains(TOKEN))
    }
}
