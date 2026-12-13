package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.PersonKind
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CacheCodecTest {
    private val plex = Server(ServerKind.PLEX, "m1", "Den")
    private val jf = Server(ServerKind.JELLYFIN, "j1", "")

    /** Every field set (non-default), so a field the codec forgets fails the round trip. */
    private val full = MediaItem(
        server = plex, id = "42", type = MediaType.EPISODE, title = "Pilot \"1\" — ünïcode", year = 2008,
        overview = "Line 1\nLine 2", ids = ExternalIds("tt0903747", "1396", "81189"), durationMs = 3_480_000L,
        resumePositionMs = 61_000L, played = true, poster = Artwork("/p", "t1"), backdrop = Artwork("/b"),
        still = Artwork("/s", "t2"), logo = Artwork("/l"), seriesTitle = "Breaking Bad", seriesId = "7",
        seasonNumber = 1, episodeNumber = 1, seasonId = "8", genres = listOf("Drama", "Crime"), contentRating = "TV-MA",
        releaseDate = "2008-01-20", addedAtMs = 1_700_000_000_000L, lastPlayedAtMs = 1_700_000_100_000L, libraryId = "2",
        versions = listOf(MediaVersion("v1", "4K", "HDR10", "Atmos", "hevc", "mkv", 40_000_000_000L), MediaVersion(resolution = "1080p")),
        people = listOf(Person("Bryan", "Walter", PersonKind.ACTOR, "https://x/y.jpg", Artwork("/pp"), "99", plex), Person("Vince", kind = PersonKind.WRITER)),
        trailerId = "tr", hasLocalTrailer = true, remoteTrailerYoutubeIds = listOf("abc", "def"), unwatchedCount = 3,
        sortTitle = "Pilot", rating = 9.5, childCount = 4, plexGuid = "plex://episode/1", favorite = true,
    )
    private val bare = MediaItem(jf, "0123456789abcdef0123456789abcdef", MediaType.MOVIE, "")

    private val snap = HomeSnapshot(
        rows = listOf(
            HomeRow("cw", HomeRowKind.CONTINUE_WATCHING, "Continue Watching", null, CardStyle.LANDSCAPE, listOf(
                MergedTitle(full, listOf(full, bare)),
                MergedTitle(bare, watched = listOf(ServerKind.JELLYFIN, ServerKind.PLEX)),
            )),
            HomeRow("lib:2", HomeRowKind.LIBRARY, "Movies", "Den", CardStyle.PORTRAIT, emptyList()),
        ),
        libraries = listOf(Library(plex, "2", "Movies", LibraryKind.MOVIES), Library(jf, "x", "Shows", LibraryKind.SHOWS)),
        failedServers = listOf(jf),
        loadedAtMs = 123L,
    )

    @Test fun homeRoundTrips() {
        val text = CacheCodec.encodeHome("PLEX:m1|owner", snap)
        assertEquals(snap, CacheCodec.decodeHome(text, "PLEX:m1|owner"))
    }

    @Test fun aPrimaryThatIsNotFirstIsKept() {
        val odd = snap.copy(rows = listOf(snap.rows[0].copy(items = listOf(MergedTitle(bare, listOf(full, bare))))))
        assertEquals(odd, CacheCodec.decodeHome(CacheCodec.encodeHome("t", odd), "t"))
    }

    @Test fun anotherTagVersionOrDamageIsNoCache() {
        val text = CacheCodec.encodeHome("a", snap)
        assertNull(CacheCodec.decodeHome(text, "b"))
        assertNull(CacheCodec.decodeHome(text.replace("\"v\":${CacheCodec.HOME_VERSION}", "\"v\":999"), "a"))
        assertNull(CacheCodec.decodeHome(text.take(text.length / 2), "a"))
        assertNull(CacheCodec.decodeHome("", "a"))
        assertNull(CacheCodec.decodeHome("¬í\u0000\u0005", "a")) // an old Java-serialized file
        // an enum value this build doesn't know (a newer build's row kind): discarded, not a crash
        assertNull(CacheCodec.decodeHome(text.replace("\"CONTINUE_WATCHING\"", "\"SOMETHING_NEW\""), "a"))
    }

    @Test fun watchedRoundTripsInOrder() {
        val entries = linkedMapOf(
            "s|PLEX:m1:42|JELLYFIN:j1" to CacheCodec.WatchedEntry(5L, listOf(bare)),
            "s|PLEX:m1:43|JELLYFIN:j1" to CacheCodec.WatchedEntry(6L, emptyList()),
            "s|PLEX:m1:44|JELLYFIN:j1" to CacheCodec.WatchedEntry(7L, listOf(full)),
        )
        val back = CacheCodec.decodeWatched(CacheCodec.encodeWatched(entries))
        assertEquals(entries, back)
        assertEquals(entries.keys.toList(), back!!.keys.toList())
        assertNull(CacheCodec.decodeWatched("{\"v\":999,\"e\":[]}"))
        assertNull(CacheCodec.decodeWatched("not json"))
    }
}
