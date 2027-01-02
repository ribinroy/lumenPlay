package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which screens reload after a fix: the fixed copies, and episodes / seasons of a fixed show. */
class MatchChangeTest {
    private val plex = Server(ServerKind.PLEX, "p", "Plex")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Jellyfin")
    private val change = MatchChange(listOf(MediaItem(plex, "show", MediaType.SERIES, "Dark")), emptyList())

    @Test fun touchesTheShowAndItsEpisodesOnThatServerOnly() {
        assertTrue(change.touches(MediaItem(plex, "show", MediaType.SERIES, "Dark")))
        assertTrue(change.touches(MediaItem(plex, "e1", MediaType.EPISODE, "Pilot", seriesId = "show")))
        assertFalse(change.touches(MediaItem(jf, "show", MediaType.SERIES, "Dark")))
        assertFalse(change.touches(MediaItem(plex, "other", MediaType.MOVIE, "Other")))
    }
}
