package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.Fixtures.TOKEN
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.plex.PlexClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/** Season tabs from each server's show children (one GET each; more in spec/cases/season-tabs.json). */
class SeasonTabsTest {
    private lateinit var server: MockWebServer
    private val base get() = server.url("/").toString()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    @Test fun plexShowChildrenBecomeTabs() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"MediaContainer":{"Metadata":[
              {"ratingKey":"40","type":"season","title":"Specials","parentRatingKey":"7","index":0,"leafCount":2,"viewedLeafCount":0},
              {"ratingKey":"41","type":"season","title":"Season 1","parentRatingKey":"7","index":1,"leafCount":8,"viewedLeafCount":8},
              {"ratingKey":"42","type":"season","title":"Season 2","parentRatingKey":"7","index":2,"leafCount":8,"viewedLeafCount":3}
            ]}}""",
        ))
        val children = PlexClient(Fixtures.IDENTITY).children(Fixtures.plexSession(base), "7").getOrThrow()
        val tabs = SeasonTabs.tabs(children)
        assertEquals(listOf("41", "42", "40"), tabs.map { it.id })
        assertEquals(listOf("Season 1", "Season 2", "Specials"), tabs.map { it.label })
        // the show opens on Season 2 (Season 1 is watched; specials don't count)
        assertEquals(1, SeasonTabs.initial(tabs, MediaItem(Fixtures.PLEX, "7", MediaType.SERIES, "Show")))
        val r = server.takeRequest()
        assertEquals("GET", r.method)
        assertEquals("/library/metadata/7/children", r.requestUrl!!.encodedPath)
        assertFalse(r.path!!.contains(TOKEN))
    }

    @Test fun jellyfinShowChildrenBecomeTabs() = runTest {
        server.enqueue(MockResponse().setBody(
            """{"Items":[
              {"Id":"sa","Type":"Season","Name":"Season 1","SeriesId":"s","IndexNumber":1,"UserData":{"UnplayedItemCount":0,"Played":true}},
              {"Id":"sc","Type":"Season","Name":"Season 10","SeriesId":"s","IndexNumber":10,"UserData":{"UnplayedItemCount":5}},
              {"Id":"sb","Type":"Season","Name":"Season 2","SeriesId":"s","IndexNumber":2,"UserData":{"UnplayedItemCount":4}}
            ],"TotalRecordCount":3}""",
        ))
        val children = JellyfinClient(Fixtures.IDENTITY).children(Fixtures.jellyfinSession(base), "s").getOrThrow()
        val tabs = SeasonTabs.tabs(children)
        // sorted by number, not by name ("Season 10" after "Season 2")
        assertEquals(listOf("sa", "sb", "sc"), tabs.map { it.id })
        assertEquals(1, SeasonTabs.initial(tabs, MediaItem(Fixtures.JELLYFIN, "s", MediaType.SERIES, "Show")))
        val r = server.takeRequest()
        assertEquals("GET", r.method)
        assertEquals("/Users/user-1/Items", r.requestUrl!!.encodedPath)
        assertEquals("s", r.requestUrl!!.queryParameter("ParentId"))
        assertFalse(r.path!!.contains(TOKEN))
    }
}
