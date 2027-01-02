package com.ribin.lumenplay

import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.Prefs
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.data.BuildConfig as Build
import com.ribin.lumenplay.music.Music
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.phone.MusicSettingsRules
import com.ribin.lumenplay.ui.phone.NoMusic
import com.ribin.lumenplay.ui.phone.PhoneSettingsRules
import com.ribin.lumenplay.ui.phone.SETTINGS_SECTION
import com.ribin.lumenplay.ui.phone.musicAppTab
import com.ribin.lumenplay.ui.phone.musicAppTabs
import com.ribin.lumenplay.ui.settings.Licences
import com.ribin.lumenplay.update.ReleaseLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenPlay and LumenMusic: both are described in either build, and each build is one of them. */
class EditionTest {
    @Test fun theBuildSaysWhichAppItIs() {
        val music = BuildConfig.APPLICATION_ID == "com.ribin.lumenmusic"
        if (!music) assertEquals("com.ribin.lumenplay", BuildConfig.APPLICATION_ID)
        // what the modules under :app are told is what the app is
        assertEquals(listOf(BuildConfig.APPLICATION_ID, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), listOf(Build.APPLICATION_ID, Build.VERSION_NAME, Build.VERSION_CODE))
        assertEquals(music, Edition.MUSIC_ONLY)
        for (rest in listOf(Edition.CAST, Edition.KIDS, Edition.REQUESTS)) assertEquals(!music, rest)
        assertSame(if (music) Edition.MUSIC else Edition.LUMENPLAY, edition)
        assertEquals(music, Build.UPDATE_FEED.endsWith("/releases?per_page=20"))
        assertEquals(!music, Build.UPDATE_FEED.endsWith("/releases/latest"))
    }

    @Test fun lumenPlayIsAsItWas() {
        val e = Edition.LUMENPLAY
        assertEquals(listOf("LumenPlay", "Android TV", Routes.HOME), listOf(e.name, e.device, e.home))
        assertSame(PhoneSettingsRules, e.settings)
        assertEquals(ReleaseLine.LUMENPLAY, e.releases)
        assertTrue(ServerKind.entries.all(e.settings::favorites))
        for (s in SettingsSection.entries) assertEquals(s.subtitle, e.settings.subtitle(s))
    }

    @Test fun musicTabs() {
        assertEquals(listOf(NavTab.MUSIC, NavTab.FAVORITES, NavTab.SEARCH, NavTab.SETTINGS), musicAppTabs(favorites = true))
        assertEquals("Plex alone keeps none", listOf(NavTab.MUSIC, NavTab.SEARCH, NavTab.SETTINGS), musicAppTabs(favorites = false))
        assertEquals(Routes.MUSIC, Edition.MUSIC.home)
        for (t in musicAppTabs(true)) assertTrue("$t has its page", listOf(Routes.MUSIC, Routes.FAVORITES, Routes.SEARCH, Routes.SETTINGS).any { musicAppTab(it) == t })
        assertEquals(NavTab.SETTINGS, musicAppTab(SETTINGS_SECTION))
        for (r in listOf(Routes.MUSIC_PLAYING, Routes.ONBOARDING, null)) assertEquals(null, musicAppTab(r))
        // an album's page keeps the bar, on the tab it was opened from
        for (r in listOf(Routes.MUSIC_ITEM, Routes.MUSIC_FOLDER)) {
            assertEquals(NavTab.MUSIC, musicAppTab(r) { it == Routes.MUSIC })
            assertEquals(NavTab.SEARCH, musicAppTab(r) { it == Routes.MUSIC || it == Routes.SEARCH })
            assertEquals(NavTab.FAVORITES, musicAppTab(r) { it == Routes.MUSIC || it == Routes.FAVORITES })
        }
    }

    @Test fun musicSettingsHaveNothingAboutVideo() {
        val r = MusicSettingsRules
        assertEquals(listOf(SettingsSection.SERVERS, SettingsSection.DISPLAY, SettingsSection.ADVANCED, SettingsSection.ABOUT), r.sections())
        val ids = SettingsSection.entries.flatMap { s -> r.items(s, multiProfile = true) }.filter { it !is SettingItem.Header }.map { it.id }.toSet()
        assertEquals(
            setOf(
                Prefs.REPORT_PROGRESS.key, Prefs.PLEX_CONNECTION.key, Prefs.JELLYFIN_CONNECTION.key, Prefs.PREFERRED_SOURCE.key, Prefs.PROFILE_ON_LAUNCH.key,
                Prefs.LIGHTWEIGHT.key, Prefs.AMBIENT.key, Prefs.UPDATE_NOTICE.key,
                SettingsCatalog.ACTION_CLEAR_IMAGE_CACHE, SettingsCatalog.ACTION_RESET_SETTINGS, SettingsCatalog.ACTION_DIAGNOSTICS,
            ), ids,
        )
        assertEquals(listOf(ServerKind.JELLYFIN, ServerKind.EMBY), ServerKind.entries.filter(r::favorites).sortedBy { it.name != "JELLYFIN" })
        assertEquals(listOf("App" to "x", "Plex" to "y"), r.diagnostics(listOf("App" to "x", "HDR" to "HDR10", "Plex" to "y")))
        val video = Regex("(?i)video|movie|show|episode|home|watch|subtitle|poster|title")
        for (s in r.sections()) {
            assertFalse(r.subtitle(s), video.containsMatchIn(r.subtitle(s)))
            for (i in r.items(s, true)) if (i is SettingItem.Setting && i.pref != Prefs.PROFILE_ON_LAUNCH) assertFalse("${i.title}: ${i.summary}", video.containsMatchIn("${i.title} ${i.summary}"))
        }
    }

    /** What the music app says is about the music app. (The finished APK is searched too: scripts/check-music-apk.sh.) */
    @Test fun theMusicAppCallsItselfLumenMusic() {
        val e = Edition.MUSIC
        assertEquals("LumenMusic", e.name)
        val w = e.words
        val said = listOf(w.welcome, w.connect, w.lead, w.about, w.notConnected, w.shownIn, w.profiles) +
            e.settings.sections().flatMap { s ->
                listOf(s.title, e.settings.subtitle(s)) + e.settings.items(s, multiProfile = true).flatMap { i ->
                    when (i) {
                        is SettingItem.Setting -> listOf(i.title, i.summary)
                        is SettingItem.Action -> listOf(i.title, i.summary)
                        else -> emptyList()
                    }
                }
            } +
            Music.Look.entries.flatMap { l -> NoMusic.of(l, listOf("Attic"), listOf("Attic")).let { listOf(it.title, it.text, it.again, it.servers) } } +
            QuickConnectApproval.Outcome.entries.mapNotNull { QuickConnectApproval.message(it, 500, e.name) } +
            Licences.shipped(e.leftOut).map { it.name + Licences.summary(it) }
        for (t in said) assertFalse(t, Regex("(?i)lumen ?play").containsMatchIn(t.orEmpty()))
        assertEquals(listOf(Licences.Text.APACHE_2, Licences.Text.OFL), Licences.texts(Licences.shipped(e.leftOut)))
        assertEquals(Licences.COMPONENTS, Licences.shipped(Edition.LUMENPLAY.leftOut))
    }

    @Test fun peopleAreAskedForOnlyWhenThereAreSeveral() {
        fun has(multi: Boolean) = MusicSettingsRules.items(SettingsSection.SERVERS, multi).any { it.id == Prefs.PROFILE_ON_LAUNCH.key }
        assertTrue(has(true))
        assertFalse(has(false))
    }

    @Test fun noHeadingIsLeftEmpty() {
        for (s in MusicSettingsRules.sections()) for (multi in listOf(true, false)) {
            val l = MusicSettingsRules.items(s, multi)
            l.forEachIndexed { i, it -> if (it is SettingItem.Header) assertTrue("${it.id}", l.getOrNull(i + 1).let { n -> n != null && n !is SettingItem.Header }) }
        }
    }

    @Test fun withoutMusicItSaysWhy() {
        val none = NoMusic.of(Music.Look.NONE, listOf("Attic"), emptyList())
        assertEquals("No music library", none.title)
        assertTrue(none.text, "Attic" in none.text)
        assertEquals("Can't reach Attic and Cellar", NoMusic.of(Music.Look.AWAY, listOf("Attic", "Cellar"), emptyList()).title)
        assertTrue("Attic" in NoMusic.of(Music.Look.AWAY, listOf("Attic"), listOf("Attic")).text)
    }
}
