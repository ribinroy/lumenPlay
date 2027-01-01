package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.core.favorites.FavoritesPlan
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.Prefs
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection

/** What Settings shows in the touch layout of this app ([com.ribin.lumenplay.Edition.settings]). */
interface SettingsRules {
    fun sections(): List<SettingsSection>
    fun items(section: SettingsSection, multiProfile: Boolean): List<SettingItem>
    fun subtitle(section: SettingsSection): String = section.subtitle
    /** The section the profiles are in, when there are several. */
    val profilesIn: SettingsSection get() = SettingsSection.HOME
    /** "Use favorites" means something on a [kind] server. */
    fun favorites(kind: ServerKind): Boolean = true
    fun favoritesSummary(kind: ServerKind, on: Boolean): String = FavoritesPlan.switchSummary(kind, on)
    fun diagnostics(all: List<Pair<String, String>>): List<Pair<String, String>> = all
}

internal fun List<SettingItem>.withoutEmptyHeaders(): List<SettingItem> =
    filterIndexed { i, it -> it !is SettingItem.Header || getOrNull(i + 1).let { n -> n != null && n !is SettingItem.Header } }

/**
 * Which of the shared [SettingsCatalog] the phone layout shows. Everything by default — a new
 * TV setting appears on phones on its own — minus the explicit exclusions below, each a row
 * that has no effect in the touch layout. Pure: JVM-tested.
 */
object PhoneSettingsRules : SettingsRules {
    /**
     * Sections without a page on phones.
     * - SOUND: the navigation chime plays on D-pad focus moves; touch has no focus moves.
     */
    val HIDDEN_SECTIONS: Set<SettingsSection> = setOf(SettingsSection.SOUND)

    /** Rows without an effect on phones (the TV-only parts of the app they drive). */
    val HIDDEN_ITEMS: Set<String> = setOf(
        // the screensaver runs on the TV's idle Home only; a phone sleeps / locks on its own
        Prefs.SCREENSAVER.key,
        // …and so does its weather (Settings → Display → Weather location)
        SettingsCatalog.ACTION_WEATHER_LOCATION,
        // the clock sits in the TV header; the phone top bar has none (the status bar shows the time)
        Prefs.SHOW_CLOCK.key,
        Prefs.CLOCK.key,
        // phone cards are sized from the screen width (Dims), not the TV card-size steps
        Prefs.CARD_SIZE.key,
        // only the TV player switches the HDMI output mode to the video's resolution
        Prefs.RESOLUTION_MATCH.key,
    )

    /** Actions that ask for a second tap before they run (as the TV's "press OK again"). */
    val CONFIRM: Set<String> = setOf(
        SettingsCatalog.ACTION_RESET_SETTINGS,
        SettingsCatalog.ACTION_RESET_HOME_ROWS,
    )

    /** The section list. */
    override fun sections(): List<SettingsSection> = SettingsSection.entries.filter { it !in HIDDEN_SECTIONS }

    /**
     * [section]'s rows on a phone: the catalogue minus [HIDDEN_ITEMS], the profile rows unless
     * there are several profiles ([multiProfile]), and any header left with nothing under it.
     */
    override fun items(section: SettingsSection, multiProfile: Boolean): List<SettingItem> =
        SettingsCatalog.items(section).filter { it.id !in HIDDEN_ITEMS && (multiProfile || it.id !in SettingsCatalog.PROFILE_ITEMS) }
            .withoutEmptyHeaders()
}
