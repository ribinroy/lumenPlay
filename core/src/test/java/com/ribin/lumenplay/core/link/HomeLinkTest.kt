package com.ribin.lumenplay.core.link

import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.double
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLinkTest {
    private val plex = Server(ServerKind.PLEX, "machine1", "Plex")
    private val jf = Server(ServerKind.JELLYFIN, "jf1", "Jellyfin")

    private val episode = MediaItem(
        server = plex, id = "101", type = MediaType.EPISODE, title = "Pilot",
        seriesTitle = "The Show", seasonNumber = 1, episodeNumber = 2,
        durationMs = 1_000_000L, resumePositionMs = 250_000L, lastPlayedAtMs = 5L,
        backdrop = Artwork("/art/1"), poster = Artwork("/thumb/1"),
        ids = ExternalIds(imdb = "TT123"),
    )
    private val episodeOnJf = episode.copy(server = jf, id = "abc", resumePositionMs = 100_000L)
    private val movie = MediaItem(server = jf, id = "m1", type = MediaType.MOVIE, title = "Film", year = 2026, addedAtMs = 42L)

    private fun snapshot() = HomeSnapshot(
        rows = listOf(
            HomeRow(HomeRowKeys.MOVIES, HomeRowKind.MOVIES, "Movies", null, CardStyle.PORTRAIT, listOf(MergedTitle(movie))),
            HomeRow(HomeRowKeys.CONTINUE_WATCHING, HomeRowKind.CONTINUE_WATCHING, "Continue Watching", null, CardStyle.LANDSCAPE,
                listOf(MergedTitle(episode, listOf(episode, episodeOnJf)))),
            HomeRow(HomeRowKeys.RECENTLY_ADDED, HomeRowKind.RECENTLY_ADDED, "Recently Added", null, CardStyle.PORTRAIT, listOf(MergedTitle(movie))),
        ),
        loadedAtMs = 1234L,
    )

    private fun encode() = Json.parseToJsonElement(
        HomeLink.encode(snapshot()) { item, art, w, h -> "https://${item.server.id}${art.path}?w=$w&h=$h" },
    ).jsonObject

    @Test fun carriesOnlyContinueWatchingAndRecentlyAdded() {
        val o = encode()
        assertEquals(HomeLink.VERSION, o["v"]!!.jsonPrimitive.content.toInt())
        assertEquals(1234L, o["loadedAt"]!!.jsonPrimitive.long)
        assertEquals(1, o[HomeLink.ROW_CONTINUE]!!.jsonArray.size)
        assertEquals(1, o[HomeLink.ROW_RECENT]!!.jsonArray.size)
        assertNull(o["movies"]) // other rows never cross
    }

    @Test fun episodeShowsTheSeriesWithProgressArtAndOtherCopies() {
        val t = encode()[HomeLink.ROW_CONTINUE]!!.jsonArray[0].jsonObject
        assertEquals("plex", t["kind"]!!.jsonPrimitive.content)
        assertEquals("machine1", t["serverId"]!!.jsonPrimitive.content)
        assertEquals("The Show", t["title"]!!.jsonPrimitive.content)
        assertEquals("Pilot · S1E2", t["subtitle"]!!.jsonPrimitive.content)
        assertEquals(0.25, t["progress"]!!.jsonPrimitive.double, 1e-9)
        assertEquals(250_000L, t["positionMs"]!!.jsonPrimitive.long)
        assertEquals("https://machine1/art/1?w=960&h=540", t["backdrop"]!!.jsonPrimitive.content)
        assertEquals("imdb:tt123", t["ids"]!!.jsonArray[0].jsonPrimitive.content)
        val also = t["alsoOn"]!!.jsonArray
        assertEquals(1, also.size)
        assertEquals("jellyfin", also[0].jsonObject["kind"]!!.jsonPrimitive.content)
        assertEquals("abc", also[0].jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test fun movieKeepsItsTitleYearAndAddedTime() {
        val t = encode()[HomeLink.ROW_RECENT]!!.jsonArray[0].jsonObject
        assertEquals("Film", t["title"]!!.jsonPrimitive.content)
        assertEquals(2026, t["year"]!!.jsonPrimitive.content.toInt())
        assertEquals(42L, t["addedAt"]!!.jsonPrimitive.long)
        assertEquals(0.0, t["progress"]!!.jsonPrimitive.double, 0.0)
        assertFalse(t.containsKey("backdrop")) // no art: no URL
    }

    @Test fun neverCarriesTokens() {
        val json = HomeLink.encode(snapshot()) { _, art, _, _ -> "https://h${art.path}" }
        assertFalse(json.contains("token", ignoreCase = true))
        assertTrue(json.contains("\"continue\""))
    }

    @Test fun noFailedFieldWhenEveryServerAnswered() {
        assertFalse(encode().containsKey(HomeLink.KEY_FAILED))
    }

    @Test fun failedServersGoAlongWithThePartialRows() {
        val o = Json.parseToJsonElement(HomeLink.encode(snapshot(), listOf(plex)) { _, _, _, _ -> null }).jsonObject
        val f = o[HomeLink.KEY_FAILED]!!.jsonArray.single().jsonObject
        assertEquals("plex", f["kind"]!!.jsonPrimitive.content)
        assertEquals("machine1", f["serverId"]!!.jsonPrimitive.content)
        assertEquals(1, o[HomeLink.ROW_CONTINUE]!!.jsonArray.size) // the rows that did load still go
    }

    @Test fun missingServers_failedDuringTheLoad() {
        val loaded = HomeSnapshot(emptyList(), failedServers = listOf(jf))
        assertEquals(listOf(jf), HomeLink.missingServers(listOf(plex, jf), listOf(plex, jf), loaded))
    }

    @Test fun missingServers_skippedAsOffline() {
        // the load asked only Plex (Jellyfin was marked offline): Jellyfin's titles are missing
        assertEquals(listOf(jf), HomeLink.missingServers(listOf(plex, jf), listOf(plex), HomeSnapshot(emptyList())))
    }

    @Test fun missingServers_allOfflineIsEveryServer_notAnEmptyHome() {
        // after a reboot before Wi-Fi: both marked offline, nothing asked, no rows, no failures
        // reported by the load — still every server is missing (the provider answers "couldn't load")
        val none = HomeSnapshot(emptyList())
        assertEquals(listOf(plex, jf), HomeLink.missingServers(listOf(plex, jf), emptyList(), none))
        assertEquals(listOf(plex, jf), HomeLink.missingServers(listOf(plex, jf), listOf(plex, jf), HomeSnapshot(emptyList(), failedServers = listOf(plex, jf))))
    }

    @Test fun missingServers_noneWhenAllAnswered_evenWithNothingToWatch() {
        // a real "nothing to watch" (every server answered, rows empty) stays an empty Home
        assertTrue(HomeLink.missingServers(listOf(plex, jf), listOf(plex, jf), HomeSnapshot(emptyList())).isEmpty())
    }

    @Test fun liveConfigFetchesJustTheTwoRows() {
        val keys = HomeLink.LIVE_CONFIG.enabledKeys(emptyList())
        assertEquals(listOf(HomeRowKeys.CONTINUE_WATCHING, HomeRowKeys.RECENTLY_ADDED), keys)
    }
}
