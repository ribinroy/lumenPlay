package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThemeSongsTest {
    private val plex = Server(ServerKind.PLEX, "m1", "Plex")

    @Test fun plexThemeOwnThenShowThenSeason() {
        assertEquals("/library/metadata/7/theme/123", ThemeSongs.plexThemePath("""{"MediaContainer":{"Metadata":[{"theme":"/library/metadata/7/theme/123"}]}}"""))
        assertEquals("/library/metadata/5/theme/9", ThemeSongs.plexThemePath("""{"MediaContainer":{"Metadata":[{"grandparentTheme":"/library/metadata/5/theme/9","parentTheme":"/library/metadata/6/theme/1"}]}}"""))
        assertEquals("/library/metadata/6/theme/1", ThemeSongs.plexThemePath("""{"MediaContainer":{"Metadata":[{"parentTheme":"/library/metadata/6/theme/1"}]}}"""))
        assertNull(ThemeSongs.plexThemePath("""{"MediaContainer":{"Metadata":[{"title":"x"}]}}"""))
        // never anything outside the metadata tree
        assertNull(ThemeSongs.plexThemePath("""{"MediaContainer":{"Metadata":[{"theme":"http://evil/x.mp3"}]}}"""))
    }

    @Test fun jellyfinFirstSong() {
        assertEquals("abc", ThemeSongs.jellyfinSongId("""{"Items":[{"Id":"abc"},{"Id":"def"}],"TotalRecordCount":2}"""))
        assertNull(ThemeSongs.jellyfinSongId("""{"Items":[],"TotalRecordCount":0}"""))
    }

    @Test fun keyFollowsTheShow() {
        val show = MediaItem(plex, "10", MediaType.SERIES, "Show")
        val ep = MediaItem(plex, "12", MediaType.EPISODE, "Ep", seriesId = "10")
        val season = MediaItem(plex, "11", MediaType.SEASON, "S1", seriesId = "10")
        val movie = MediaItem(plex, "20", MediaType.MOVIE, "Movie")
        assertEquals(ThemeSongs.key(show), ThemeSongs.key(ep))
        assertEquals(ThemeSongs.key(show), ThemeSongs.key(season))
        assertEquals("PLEX:m1:20", ThemeSongs.key(movie))
    }

    @Test fun resolveSuspendsOnTheTransport() = runTest {
        val server = MockWebServer().apply { start() }
        try {
            val base = server.url("/").toString()
            val client = OkHttpClient()
            server.enqueue(MockResponse().setBody("""{"MediaContainer":{"Metadata":[{"grandparentTheme":"/library/metadata/5/theme/9"}]}}"""))
            val ep = MediaItem(plex, "12", MediaType.EPISODE, "Ep", seriesId = "10")
            assertEquals("${base}library/metadata/5/theme/9", ThemeSongs.resolve(client, PlexSession(plex, base, "tok"), ep))
            assertEquals("/library/metadata/12", server.takeRequest().path)

            val jf = Server(ServerKind.JELLYFIN, "j1", "Jellyfin")
            server.enqueue(MockResponse().setBody("""{"Items":[{"Id":"song1"}],"TotalRecordCount":1}"""))
            val jep = MediaItem(jf, "e1", MediaType.EPISODE, "Ep", seriesId = "s1")
            assertEquals("${base}Audio/song1/stream?static=true", ThemeSongs.resolve(client, JellyfinSession(jf, base, "tok", "u1"), jep))
            assertEquals("/Items/s1/ThemeSongs?UserId=u1&InheritFromParent=true", server.takeRequest().path)

            // no theme / server error: null, not an exception
            server.enqueue(MockResponse().setResponseCode(500))
            assertNull(ThemeSongs.resolve(client, JellyfinSession(jf, base, "tok", "u1"), jep))
        } finally {
            server.shutdown()
        }
    }
}
