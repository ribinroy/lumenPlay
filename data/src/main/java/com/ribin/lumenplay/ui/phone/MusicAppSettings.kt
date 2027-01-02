package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.Prefs
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection

/**
 * LumenMusic's Settings: only what is named here, of the same catalogue. A list of what stays, not of
 * what goes: a new setting of LumenPlay's is about video more often than not. Pure: JVM-tested.
 */
object MusicSettingsRules : SettingsRules {
    private class Kept(val title: String? = null, val summary: String? = null)

    private val ROWS: Map<SettingsSection, Map<String, Kept>> = mapOf(
        SettingsSection.SERVERS to mapOf(
            Prefs.REPORT_PROGRESS.key to Kept("Tell the server what you play", "Keeps play counts and “Jump back in” right on Plex, Jellyfin and Emby."),
            Prefs.PLEX_CONNECTION.key to Kept(),
            Prefs.JELLYFIN_CONNECTION.key to Kept(),
            Prefs.PREFERRED_SOURCE.key to Kept("Same song on two servers", "Which server plays a song that is on both."),
        ),
        SettingsSection.DISPLAY to mapOf(
            Prefs.LIGHTWEIGHT.key to Kept(),
            Prefs.AMBIENT.key to Kept(summary = "Tint the background with the cover's colours."),
            Prefs.UPDATE_NOTICE.key to Kept(summary = "A small card at the top when a new version is out. Off: look in About."),
        ),
        SettingsSection.ADVANCED to mapOf(
            SettingsCatalog.ACTION_CLEAR_IMAGE_CACHE to Kept(summary = "Covers are downloaded again as you browse."),
            SettingsCatalog.ACTION_RESET_SETTINGS to Kept(),
            SettingsCatalog.ACTION_DIAGNOSTICS to Kept(summary = "Device and server status."),
        ),
        SettingsSection.ABOUT to emptyMap(),
    )

    private val SUBTITLES = mapOf(
        SettingsSection.SERVERS to "Sign in once. Their music becomes one library.",
        SettingsSection.DISPLAY to "Backgrounds and animations.",
        SettingsSection.ADVANCED to "Cache, reset and diagnostics.",
    )

    /** What Diagnostics says about pictures and surround sound. */
    private val VIDEO_FACTS = setOf("Video decoding", "Video decoders", "Menus drawn at", "Refresh rates", "HDR", "Audio output", "Channels")

    override fun sections(): List<SettingsSection> = SettingsSection.entries.filter { it in ROWS }
    override fun subtitle(section: SettingsSection): String = SUBTITLES[section] ?: section.subtitle

    /** There is no Home to put the people under: who listens depends on the servers. */
    override val profilesIn = SettingsSection.SERVERS

    override fun items(section: SettingsSection, multiProfile: Boolean): List<SettingItem> {
        val rows = ROWS[section] ?: return emptyList()
        val kept = SettingsCatalog.items(section).mapNotNull { i ->
            val k = rows[i.id]
            when {
                i is SettingItem.Header -> i
                k == null -> null
                i is SettingItem.Setting -> i.copy(title = k.title ?: i.title, summary = k.summary ?: i.summary)
                i is SettingItem.Action -> i.copy(title = k.title ?: i.title, summary = k.summary ?: i.summary)
                else -> i
            }
        }
        val people = if (section == profilesIn && multiProfile) SettingsCatalog.HOME.filter { it.id in SettingsCatalog.PROFILE_ITEMS } else emptyList()
        return (kept + people).withoutEmptyHeaders()
    }

    /** Plex keeps no favorites for music. */
    override fun favorites(kind: ServerKind) = kind != ServerKind.PLEX
    override fun favoritesSummary(kind: ServerKind, on: Boolean) =
        if (on) "♡ songs, albums and artists are saved to this server's favorites." else "Off · this server's favorites aren't read or changed."
    override fun diagnostics(all: List<Pair<String, String>>) = all.filter { it.first !in VIDEO_FACTS }
}
