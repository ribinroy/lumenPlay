package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.core.prefs.Prefs
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSettingsRulesTest {
    private fun ids(s: SettingsSection, multi: Boolean = false) = PhoneSettingsRules.items(s, multi).map { it.id }

    @Test fun everyCatalogRowShowsExceptTheListedExclusions() {
        for (s in PhoneSettingsRules.sections()) {
            val expected = SettingsCatalog.items(s).filterNot { it is SettingItem.Header }.map { it.id }
                .filter { it !in PhoneSettingsRules.HIDDEN_ITEMS }
            assertEquals(s.name, expected, PhoneSettingsRules.items(s, multiProfile = true).filterNot { it is SettingItem.Header }.map { it.id })
        }
    }

    @Test fun soundHasNoPageAndAboutIsKept() {
        val sections = PhoneSettingsRules.sections()
        assertFalse(SettingsSection.SOUND in sections)
        assertTrue(SettingsSection.ABOUT in sections)
        assertEquals(SettingsSection.entries.size - 1, sections.size)
    }

    @Test fun tvOnlyRowsAreHidden() {
        assertFalse(Prefs.SCREENSAVER.key in ids(SettingsSection.DISPLAY))
        assertFalse(Prefs.SHOW_CLOCK.key in ids(SettingsSection.DISPLAY))
        assertFalse(Prefs.CARD_SIZE.key in ids(SettingsSection.DISPLAY))
        assertTrue(SettingsCatalog.ACTION_WEATHER_LOCATION in SettingsCatalog.items(SettingsSection.DISPLAY).map { it.id }) // on the TV…
        assertFalse(SettingsCatalog.ACTION_WEATHER_LOCATION in ids(SettingsSection.DISPLAY)) // the screensaver's weather
        assertFalse(Prefs.RESOLUTION_MATCH.key in ids(SettingsSection.PLAYBACK))
        // the rest of their groups stays
        assertTrue(Prefs.THEME_MUSIC.key in ids(SettingsSection.DISPLAY))
        assertTrue(Prefs.FRAME_RATE_MATCH.key in ids(SettingsSection.PLAYBACK))
    }

    @Test fun onlineSubtitleAndDiagnosticsActionsAreOnPhones() {
        assertTrue(SettingsCatalog.ACTION_OPENSUBTITLES_KEY in ids(SettingsSection.SUBTITLES))
        assertTrue(SettingsCatalog.ACTION_OPENSUBTITLES_LOGIN in ids(SettingsSection.SUBTITLES))
        assertTrue(SettingsCatalog.ACTION_DIAGNOSTICS in ids(SettingsSection.ADVANCED))
    }

    @Test fun profileRowsOnlyWithSeveralProfiles() {
        assertFalse(Prefs.PROFILE_ON_LAUNCH.key in ids(SettingsSection.HOME, multi = false))
        assertTrue(Prefs.PROFILE_ON_LAUNCH.key in ids(SettingsSection.HOME, multi = true))
    }

    @Test fun noHeaderIsLeftEmpty() {
        for (s in PhoneSettingsRules.sections()) for (multi in listOf(false, true)) {
            val list = PhoneSettingsRules.items(s, multi)
            list.forEachIndexed { i, it ->
                if (it is SettingItem.Header) {
                    val next = list.getOrNull(i + 1)
                    assertTrue("${s.name} ${it.id}", next != null && next !is SettingItem.Header)
                }
            }
        }
    }

    @Test fun destructiveResetsAskTwice() {
        assertTrue(SettingsCatalog.ACTION_RESET_SETTINGS in PhoneSettingsRules.CONFIRM)
        assertFalse(SettingsCatalog.ACTION_CLEAR_IMAGE_CACHE in PhoneSettingsRules.CONFIRM)
    }
}
