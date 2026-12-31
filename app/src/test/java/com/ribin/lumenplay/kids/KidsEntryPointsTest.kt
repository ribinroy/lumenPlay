package com.ribin.lumenplay.kids

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every way a title reaches the screen or a player asks the Kids gate. The gate itself is tested
 * in :core (KidsLibrarySourceTest, KidsPlaybackGuardTest, KidsManagerTest); this keeps the app's
 * wiring to it (no Android runtime in these tests, so it reads the sources).
 */
class KidsEntryPointsTest {
    private val root: File by lazy {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        File(d!!, "app/src/main/java/com/ribin/lumenplay")
    }
    private fun src(path: String) = File(root, path).readText()
    private fun filesWith(text: String) = root.walkTopDown().filter { it.isFile && text in it.readText() }.map { it.relativeTo(root).path }.sorted().toList()

    /** Home, grids, search, voice, Details, person, collection, similar, trailers, favorites, links: all get their sources here. */
    @Test fun sourcesAreMadeInOnePlaceOnlyAndWrapped() {
        assertEquals(listOf("data/AppGraph.kt"), filesWith("librarySourceFor("))
        assertEquals(listOf("data/AppGraph.kt"), filesWith("DemoMode.sources("))
        assertEquals(listOf("data/AppGraph.kt"), filesWith("plainSources("))
        assertTrue("all.map { KidsLibrarySource(it, gate) }" in src("data/AppGraph.kt"))
    }

    /** Player, next episode, shelf, cast. */
    @Test fun playbackIsMadeInOnePlaceOnlyAndGuarded() {
        assertEquals(listOf("data/AppGraph.kt"), filesWith("PlaybackRepository(identity"))
        assertTrue("guard = ::titleGuard" in src("data/AppGraph.kt"))
        assertTrue("KidsBlockedException" in src("cast/CastLauncher.kt"))
        assertTrue("KidsBlockedException" in src("ui/player/PlayerViewModel.kt"))
    }

    @Test fun titlesThatDoNotComeFromASourceAreChecked() {
        assertTrue("saved Home, resume memory, screensaver", "gateNow()?.home(it, r.pending)" in src("ui/home/HomeViewModel.kt"))
        assertTrue("LumenTV's Home link", "awaitGate()?.home(it)" in src("link/ServerLinkProvider.kt"))
        assertTrue("Details from a stale card / link", "g.title(t)" in src("ui/details/DetailsViewModel.kt"))
        assertTrue("theme music", "gateNow()?.allows(item) == false" in src("data/ThemeMusic.kt"))
        assertTrue("a title left on a Cast receiver", "!shown() -> null" in src("cast/CastHub.kt"))
        assertTrue("demo players", "gateNow()?.allows" in src("ui/player/DemoTvPlayer.kt") && "gateNow()?.allows" in src("ui/phone/PhoneRoot.kt"))
        assertTrue("recent searches", "kids = graph.kids.active" in src("ui/search/SearchViewModel.kt"))
    }

    @Test fun whatKidsMayNotDoIsBehindThePinOrGone() {
        assertTrue("Settings, TV", "KidsSettingsGate(graph" in src("ui/nav/LumenPlayRoot.kt"))
        val phone = src("ui/phone/PhoneRoot.kt")
        assertEquals("Settings, phone: the list and every section", 2, Regex("PhoneKidsGate\\(graph").findAll(phone).count())
        assertTrue("switching profile", "if (kids.active && !leaveKids) return@withLock SelectResult.NeedKidsPin" in src("data/ProfileManager.kt"))
        assertTrue("Identify / Refresh", "!graph.kids.active && MatchPlanner" in src("data/MatchFixes.kt"))
        assertTrue("Delete", "!graph.kids.active && DeletePlanner" in src("data/MediaDeletes.kt"))
    }
}
