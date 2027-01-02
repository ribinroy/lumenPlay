package com.ribin.lumenplay.ui.components

import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.ServerAuthState
import com.ribin.lumenplay.core.library.ServerHealth
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.resume.HomeView
import com.ribin.lumenplay.core.resume.ResumeBook
import org.junit.Assert.assertEquals
import org.junit.Test

/** Home with a signed-out server: the words (same as the web) and the cached cards that go. */
class SignedOutTest {
    private val plex = Server(ServerKind.PLEX, "p", "Home Server")
    private val jf = Server(ServerKind.JELLYFIN, "j", "Media Room")
    private fun movie(s: Server, id: String, title: String) = MediaItem(server = s, id = id, title = title, type = MediaType.MOVIE)

    @Test fun words() {
        assertEquals("Media Room: sign in again", SignedOutText.title(listOf("Media Room")))
        assertEquals("Home Server and Media Room: sign in again", SignedOutText.title(listOf("Home Server", "Media Room")))
        assertEquals("Its titles are hidden until you do.", SignedOutText.BODY)
        assertEquals("Sign in", SignedOutText.BUTTON)
        assertEquals("Signed out — sign in again", SignedOutText.STATUS)
        assertEquals("Media Room: sign in again in Settings → Servers.", SignedOutText.play("Media Room"))
    }

    @Test fun cachedCardsOfASignedOutServerLeaveHome() {
        val dune = movie(jf, "j1", "Dune")
        val dunePlex = movie(plex, "p1", "Dune")
        val heat = movie(jf, "j2", "Heat")
        val arrival = movie(plex, "p3", "Arrival")
        val cached = HomeSnapshot(listOf(HomeRow("recent", HomeRowKind.RECENTLY_ADDED, "Recently Added", null, CardStyle.LANDSCAPE,
            listOf(MergedTitle(dune, listOf(dune, dunePlex)), MergedTitle(heat, listOf(heat)), MergedTitle(arrival, listOf(arrival))))))
        val health = ServerHealth()
        health.auth.observe(jf.key, ServerAuthState.Signal.DECISIVE)
        // what HomeViewModel composes: the shown servers minus the unavailable ones
        val shown = ServerHealth.online(listOf(plex, jf), health.unavailable.value)
        val out = HomeView.compose(cached, ResumeBook.EMPTY, HomeRowsConfig(), watchedAnywhere = false, elsewhere = emptyMap(), shown = shown)
        assertEquals(listOf(listOf("p1"), listOf("p3")), out.rows.single().items.map { t -> t.versions.map { it.id } })
        // back (a 2xx / signed in again): its cards return with the next compose
        health.auth.signedIn(jf.key)
        assertEquals(listOf(plex, jf), ServerHealth.online(listOf(plex, jf), health.unavailable.value))
    }
}
