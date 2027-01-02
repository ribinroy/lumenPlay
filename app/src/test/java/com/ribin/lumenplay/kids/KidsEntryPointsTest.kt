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
    /** The sources of :app and of every module it was split into (:core and :player are tested there). */
    private val modules: List<File> by lazy {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").exists()) d = d.parentFile
        val all = Regex("""^include\(":([\w-]+)"\)""", RegexOption.MULTILINE).findAll(File(d!!, "settings.gradle.kts").readText()).map { it.groupValues[1] }.toList()
        assertTrue("$all", all.containsAll(listOf("app", "core", "player", "data")))
        (all - setOf("core", "player")).map { File(d, it) }
    }
    private fun roots(set: String) = modules.map { File(it, "src/$set/java/com/ribin/lumenplay") }.filter { it.isDirectory }
    private fun src(path: String, set: String = "main") = roots(set).map { File(it, path) }.single { it.isFile }.readText()
    private fun debugSrc(path: String) = src(path, "debug")
    private fun filesWith(text: String) =
        roots("main").flatMap { root -> root.walkTopDown().filter { it.isFile && text in it.readText() }.map { it.relativeTo(root).path } }.sorted()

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
        assertTrue("the screensaver: filtered sources, Home's rows checked again", "sources(servers))" in src("data/AppGraph.kt").substringAfter("suspend fun screensaverNow") &&
            "gate?.home(it)" in src("ui/screensaver/Screensaver.kt"))
        assertTrue("LumenTV's Home link", "awaitGate()?.home(it)" in src("link/ServerLinkProvider.kt"))
        assertTrue("Details from a stale card / link", "g.title(t)" in src("ui/details/DetailsViewModel.kt"))
        assertTrue("theme music", "gateNow()?.allows(item) == false" in src("data/ThemeMusic.kt"))
        assertTrue("a title left on a Cast receiver", "!shown() -> null" in src("cast/CastHub.kt"))
        assertTrue("demo players", listOf("ui/player/DemoTvPlayer.kt", "ui/phone/DemoPhone.kt").all { "gateNow()?.allows" in debugSrc(it) })
        assertTrue("recent searches", "kids = graph.kids.active" in src("ui/search/SearchViewModel.kt"))
    }

    @Test fun whatKidsMayNotDoIsBehindThePinOrGone() {
        assertTrue("Settings, TV", "KidsSettingsGate(graph" in src("ui/nav/LumenPlayRoot.kt"))
        val phone = src("ui/phone/PhoneRoot.kt")
        assertEquals("Settings, phone: the list and every section", 2, Regex("PhoneKidsGate\\(graph").findAll(phone).count())
        assertTrue("switching profile", "if (kids.active && !leaveKids) return@withLock SelectResult.NeedKidsPin" in src("data/ProfileManager.kt"))
        assertTrue("Forgot PIN signs out the other people too", "store.clearSecrets()" in src("data/ProfileManager.kt").substringAfter("private suspend fun signOutKids"))
        assertTrue("Identify / Refresh", "!graph.kids.active && MatchPlanner" in src("data/MatchFixes.kt"))
        assertTrue("Delete", "!graph.kids.active && DeletePlanner" in src("data/MediaDeletes.kt"))
    }

    /** Someone else picks a group's titles: no Watch together in Kids (the behaviour: :core WatchTogetherTest, TogetherRulesTest). */
    @Test fun watchTogetherAsksInItsHubOnly() {
        assertEquals("one hub, one place that talks to SyncPlay", listOf("together/AppTogether.kt"), filesWith("SyncPlayClient("))
        assertEquals(listOf("together/AppTogether.kt"), filesWith(" WatchTogether("))
        val app = src("together/AppTogether.kt")
        assertTrue("override fun blocked(): Boolean = graph.kids.activeOrUnknown" in app)
        assertTrue("graph.kids.state.map { blocked() }" in app && "hub.blockChanged()" in app)
    }

    /** No music in Kids: one place makes its sources and its player, and asks the switch (the behaviour: MusicKidsTest). */
    @Test fun musicAsksItsSwitchInOnePlaceOnly() {
        for (made in listOf(" PlexMusic(", " JellyfinMusic(", " ExoMusicOutput(", "QueueFiles(graph")) assertEquals(made, listOf("music/MusicWiring.kt"), filesWith(made))
        assertEquals(listOf("music/Music.kt"), filesWith(" MusicPlayer("))
        assertTrue("allowed = musicAllowed(scope, graph.kids.music, " in src("music/MusicWiring.kt"))
        assertTrue("{ !allowed.value || video > 0 }" in src("music/Music.kt"))
    }

    /** Every music page opens through the gate, in both layouts; its tab and Search go by `active`, which Kids switches off. */
    @Test fun musicPagesOpenThroughTheirGate() {
        for (root in listOf("ui/nav/LumenPlayRoot.kt", "ui/phone/PhoneRoot.kt")) {
            val t = src(root)
            for (screen in listOf("MusicTabScreen(", "MusicItemScreen(", "NowPlayingScreen(")) {
                val at = t.indexOf(screen)
                assertTrue("$root $screen", at > 0 && "MusicOnly(graph, nav) {" in t.substring(0, at).substringAfterLast("Routes.MUSIC"))
            }
            assertTrue(root, "liveActive, musicActive)" in t)
        }
    }

    /** A key or the app going away never starts music: nobody may have been picked yet. */
    @Test fun theActivityOnlyUsesMusicThatIsThere() {
        val t = src("MainActivity.kt")
        assertTrue("musicIfMade" in t && "graph.music." !in t && !Regex("graph\\.music\\b(?!IfMade)").containsMatchIn(t))
    }
}
