package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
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
}
