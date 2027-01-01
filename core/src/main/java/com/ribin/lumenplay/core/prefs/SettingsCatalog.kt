package com.ribin.lumenplay.core.prefs

import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.time.TimeZones
import com.ribin.lumenplay.core.weather.WeatherLocationCopy

/**
 * What the Settings screen shows, section by section — data only (titles, help text, which
 * [Pref] each row edits and which Plex / Jellyfin setting it mirrors). The UI renders these
 * generically, so adding a setting = one [Prefs] entry + one line here.
 */
enum class SettingsSection(val id: String, val title: String, val subtitle: String) {
    SERVERS("servers", "Servers", "Sign in once — both libraries merge into one Home."),
    HOME("home", "Home screen", "Choose which rows appear on Home, and in what order."),
    /** Its rows aren't [Pref]s: they are kept encrypted and PIN-guarded (core KidsManager). */
    KIDS("kids", "Kids", KidsCopy.SECTION),
    PLAYBACK("playback", "Playback", "Quality, direct play and what happens between episodes."),
    AUDIO("audio", "Audio", "Surround passthrough, languages and loudness."),
    SUBTITLES("subtitles", "Subtitles", "When subtitles appear and how they look."),
    DISPLAY("display", "Display", "Artwork, backgrounds and the clock."),
    SOUND("sound", "Sound", "The navigation chime."),
    ADVANCED("advanced", "Advanced", "Caches, resets and diagnostics."),
    ABOUT("about", "About", "Version and licences."),
}

sealed interface SettingItem {
    /** Stable id — LazyColumn key. */
    val id: String

    /** Group heading inside a section. */
    data class Header(override val id: String, val title: String) : SettingItem

    /** A preference row. [enabledWhen] greys the row out (still focusable) when false. */
    data class Setting(
        val pref: Pref<*>,
        val title: String,
        val summary: String? = null,
        /** The official client setting(s) this mirrors, for docs / the About page. */
        val mirrors: String = "",
        val enabledWhen: ((AppSettings) -> Boolean)? = null,
    ) : SettingItem {
        override val id: String get() = pref.key
    }

    /** A button (handled by the UI): clear cache, reset, diagnostics… */
    data class Action(override val id: String, val title: String, val summary: String? = null, val destructive: Boolean = false) : SettingItem

    /** A read-only value with a lock. */
    data class Locked(override val id: String, val title: String, val value: String, val summary: String? = null) : SettingItem
}

object SettingsCatalog {
    const val ACTION_CLEAR_IMAGE_CACHE = "action.clear_image_cache"
    const val ACTION_CLEAR_HOME_CACHE = "action.clear_home_cache"
    const val ACTION_RESET_SETTINGS = "action.reset_settings"
    const val ACTION_RESET_HOME_ROWS = "action.reset_home_rows"
    const val ACTION_DIAGNOSTICS = "action.diagnostics"
    /** Settings → Display: where the screensaver's weather is for (stored by the app's WeatherSource, not a [Pref]). */
    const val ACTION_WEATHER_LOCATION = "action.weather_location"
    private const val PROFILES_HEADER = "profiles"

    private fun h(id: String, title: String) = SettingItem.Header("h.$id", title)
    private fun s(
        pref: Pref<*>, title: String, summary: String? = null, mirrors: String = "",
        enabledWhen: ((AppSettings) -> Boolean)? = null,
    ) = SettingItem.Setting(pref, title, summary, mirrors, enabledWhen)

    private val passthroughOn: (AppSettings) -> Boolean = { it.audio.passthrough == PassthroughMode.AUTO }

    val PLAYBACK: List<SettingItem> = listOf(
        h("quality", "Quality"),
        s(Prefs.QUALITY_LOCAL, "Home network quality", "Streams on your own network.",
            "Plex “Home streaming quality” · Jellyfin “Max streaming bitrate (LAN)”"),
        s(Prefs.QUALITY_REMOTE, "Remote quality", "Streams from outside your home.",
            "Plex “Remote streaming quality” · Jellyfin “Max streaming bitrate (internet)”"),
        s(Prefs.MAX_RESOLUTION, "Maximum resolution", null,
            "Plex “Allow 4K” · Jellyfin “Maximum allowed resolution”"),
        s(Prefs.HDR, "HDR", "Auto plays HDR when your TV supports it and tone-maps otherwise.",
            "Plex “Allow HDR” · Jellyfin tone mapping"),
        h("conversion", "Conversion"),
        s(Prefs.DIRECT_PLAY, "Direct play", "Play files exactly as stored when the device can.",
            "Plex “Allow Direct Play” · Jellyfin direct play"),
        s(Prefs.DIRECT_STREAM, "Direct stream", "Let the server repackage without re-encoding.",
            "Plex “Allow Direct Stream” · Jellyfin “Allow remuxing”"),
        s(Prefs.TRANSCODE, "Allow conversion", "Let the server re-encode when nothing else plays.",
            "Jellyfin “Allow video playback that requires transcoding”"),
        s(Prefs.PREFER_HEVC, "Prefer HEVC when converting", "Smaller streams, needs a capable server.",
            "Plex “Use HEVC encoding” · Jellyfin “Prefer fMP4-HLS (HEVC)”",
            enabledWhen = { it.playback.allowTranscode }),
        h("display", "Display matching"),
        s(Prefs.FRAME_RATE_MATCH, "Match frame rate", "Switch the TV to the video's frame rate.",
            "Plex / Jellyfin Android TV “Refresh rate switching”"),
        s(Prefs.RESOLUTION_MATCH, "Match resolution", null,
            "Plex / Jellyfin Android TV “Resolution switching”"),
        s(Prefs.BUFFER, "Buffer", "Larger buffers ride out slow Wi-Fi but use more memory.",
            "Jellyfin Android TV “Video buffer”"),
        h("episodes", "Episodes"),
        s(Prefs.AUTO_PLAY_NEXT, "Play next episode automatically", null,
            "Plex “Auto Play” · Jellyfin “Play next episode automatically”"),
        s(Prefs.AUTO_PLAY_COUNTDOWN, "Next episode countdown", null,
            "Plex “Autoplay countdown” · Jellyfin “Next up timeout”",
            enabledWhen = { it.playback.autoPlayNext }),
        s(Prefs.STILL_WATCHING, "Ask “Still watching?”", "Pauses when episodes keep playing and nobody presses anything.",
            "Jellyfin “Still watching”",
            enabledWhen = { it.playback.autoPlayNext }),
        s(Prefs.SKIP_INTRO, "Skip intro", null, "Plex “Skip Intro” · Jellyfin intro segment action"),
        s(Prefs.SKIP_CREDITS, "Skip credits", null, "Plex “Skip Credits” · Jellyfin outro segment action"),
        s(Prefs.SKIP_RECAP, "Skip recap & preview", "Uses Jellyfin media segments when available.",
            "Jellyfin recap / preview segment action"),
        h("controls", "Controls"),
        s(Prefs.RESUME, "Resume", "What Play does on a partly watched title.",
            "Plex resume prompt · Jellyfin “Resume”"),
        s(Prefs.SEEK_BACK, "Skip back", null, "Plex “Skip back” · Jellyfin “Skip back length”"),
        s(Prefs.SEEK_FORWARD, "Skip forward", null, "Plex “Skip forward” · Jellyfin “Skip forward length”"),
        s(Prefs.PLAYBACK_STATS, "Playback info overlay", "Codec, bitrate and dropped frames while playing.",
            "Plex “Show playback info” · Jellyfin “Playback data”"),
    )

    val AUDIO: List<SettingItem> = listOf(
        h("output", "Output"),
        s(Prefs.PASSTHROUGH, "Passthrough", "Send surround audio untouched to your receiver or soundbar.",
            "Plex “Passthrough” · Jellyfin “Audio output: Direct”"),
        s(Prefs.PT_AC3, "Dolby Digital (AC3)", null, "Plex / Jellyfin AC3 passthrough", passthroughOn),
        s(Prefs.PT_EAC3, "Dolby Digital Plus (E-AC3, Atmos)", null, "Plex / Jellyfin E-AC3 passthrough", passthroughOn),
        s(Prefs.PT_DTS, "DTS", null, "Plex / Jellyfin DTS passthrough", passthroughOn),
        s(Prefs.PT_DTS_HD, "DTS-HD MA / DTS:X", null, "Plex “DTS-HD passthrough” · Jellyfin “Enable DTS”", passthroughOn),
        s(Prefs.PT_TRUEHD, "Dolby TrueHD (Atmos)", null, "Plex “TrueHD passthrough” · Jellyfin “Enable TrueHD”", passthroughOn),
        s(Prefs.CHANNELS, "Speakers", "Stereo downmixes surround tracks.",
            "Plex “Stereo downmix” · Jellyfin “Maximum allowed audio channels”"),
        h("language", "Language"),
        s(Prefs.AUDIO_LANGUAGES, "Preferred audio language", "In order of preference. Empty = this TV's language.",
            "Plex “Preferred audio language” · Jellyfin “Preferred audio language”"),
        s(Prefs.PLAY_DEFAULT_TRACK, "Play default track", "Use the file's default track regardless of language.",
            "Jellyfin “Play default audio track regardless of language”"),
        h("loudness", "Loudness"),
        s(Prefs.NIGHT_MODE, "Night mode", "Compress loud scenes and lift quiet dialogue.",
            "Plex “Volume leveling” / dynamic range compression"),
        s(Prefs.BOOST, "Audio boost", null, "Plex “Audio boost”"),
    )

    val SUBTITLES: List<SettingItem> = listOf(
        h("when", "When to show"),
        s(Prefs.SUB_MODE, "Show subtitles automatically", "Preferred language: whenever there are subtitles in your language. A subtitle you pick for a title is remembered.",
            "Plex “Subtitle mode” · Jellyfin “Subtitle mode”"),
        s(Prefs.SUB_LANGUAGES, "Preferred subtitle language", "In order of preference. Empty = this TV's language.",
            "Plex “Preferred subtitle language” · Jellyfin “Preferred subtitle language”",
            enabledWhen = { it.subtitles.mode != SubtitleMode.OFF }),
        h("look", "Appearance"),
        s(Prefs.SUB_SIZE, "Size", null, "Plex “Subtitle size” · Jellyfin “Text size”"),
        s(Prefs.SUB_COLOR, "Colour", null, "Plex “Subtitle color” · Jellyfin “Text color”"),
        s(Prefs.SUB_BACKGROUND, "Background", null, "Plex “Subtitle background” · Jellyfin “Background”"),
        s(Prefs.SUB_EDGE, "Edge", null, "Jellyfin “Drop shadow” · Plex subtitle styling"),
        s(Prefs.SUB_BOLD, "Bold text", null, "Jellyfin “Font weight”"),
        s(Prefs.SUB_POSITION, "Position", null, "Plex “Subtitle position” · Jellyfin “Vertical position”"),
        h("burn", "Compatibility"),
        s(Prefs.SUB_BURN_IN, "Burn in subtitles", "Have the server draw subtitles into the video (PGS, VobSub, styled ASS).",
            "Plex “Burn subtitles” · Jellyfin “Burn subtitles”"),
    )

    val DISPLAY: List<SettingItem> = listOf(
        h("perf", "Performance"),
        s(Prefs.LIGHTWEIGHT, "Lightweight mode",
            "Reduces animations and effects for smoother navigation on low-cost devices."),
        h("art", "Artwork"),
        s(Prefs.AMBIENT, "Ambient background", "Tint the background with the focused title's colours.",
            "LumenTV ambient glow"),
        s(Prefs.BACKDROPS, "Backdrops", "Show background art on Home and Details.", "Jellyfin “Backdrops”"),
        s(Prefs.CARD_ART, "Card artwork", null, "Plex / Jellyfin poster vs. thumb image type"),
        s(Prefs.CARD_SIZE, "Card size", "Rows and grids. Bigger cards show fewer per row.",
            "Plex / Jellyfin client card size"),
        s(Prefs.WATCHED_BADGES, "Watched badges", "Checkmarks and unwatched counts on cards.",
            "Plex “Show unwatched badges” · Jellyfin “Played indicator”"),
        h("spoilers", "Spoilers"),
        s(Prefs.BLUR_UNWATCHED, "Blur unwatched episode images", null,
            "Plex “Hide spoilers: thumbnails” · Jellyfin “Blur unplayed episode images”"),
        s(Prefs.HIDE_SUMMARIES, "Hide unwatched episode summaries", null, "Plex “Hide spoilers: summaries”"),
        h("extras", "Extras"),
        s(Prefs.MISSING_EPISODES, "Show missing episodes", "On a show's page: episodes your server knows about but doesn't have, and upcoming ones. Jellyfin and Emby only.",
            "Jellyfin “Display missing episodes within seasons”"),
        s(Prefs.THEME_MUSIC, "Theme music", "Play a title's theme on Home (focused card) and its Details page.",
            "Plex “Play theme music” · Jellyfin “Theme songs”"),
        s(Prefs.SHOW_CLOCK, "Clock", null, "LumenTV clock"),
        s(Prefs.CLOCK, "Clock format", null, "Android system 12/24-hour", enabledWhen = { it.display.showClock }),
        s(Prefs.TIME_ZONE, "Time zone", "LumenPlay uses this device's clock. If it is hours off, pick your time zone.", "Android system time zone"),
        s(Prefs.SCREENSAVER, "Screensaver", "Backdrops from your libraries with the clock when Home sits idle. Never during playback.",
            "Android TV ambient mode"),
        SettingItem.Action(ACTION_WEATHER_LOCATION, WeatherLocationCopy.TITLE, WeatherLocationCopy.SUMMARY),
        s(Prefs.UPDATE_NOTICE, "Tell me about updates", "A small card under the menu when a new version is out. Off: look in About.", "LumenPlay update card"),
    )

    /** Shown under the Home-row editor. */
    val HOME: List<SettingItem> = listOf(
        h("nextup", "Up Next"),
        s(Prefs.NEXT_IN_CONTINUE, "Next episodes in Continue Watching",
            "One row: what you're in the middle of, then the next episode of your shows. Off: Up Next is a row of its own.",
            "Plex “Continue Watching”"),
        s(Prefs.NEXT_UP_DAYS, "Up Next look-back", "Ignore shows you haven't watched for longer than this.",
            "Jellyfin “Max days in Next Up” · Plex “Weeks to consider for Continue Watching”"),
        s(Prefs.NEXT_UP_REWATCH, "Include rewatches", null, "Jellyfin “Enable rewatching in Next Up”"),
        s(Prefs.HIDE_WATCHED, "Hide watched titles in library rows", null, "Plex / Jellyfin “Unwatched” filter"),
        h("watched", "Watched"),
        s(Prefs.WATCHED_ANYWHERE, "Watched on any server counts as watched",
            "Watched on Plex, Jellyfin or here: it leaves Continue Watching and Up Next. Your servers aren't changed.",
            "LumenPlay cross-server watched state"),
        h(PROFILES_HEADER, "Profiles"),
        s(Prefs.PROFILE_ON_LAUNCH, "On launch", "With several people on your servers.",
            "Plex Home “Who's watching?” · Jellyfin user switching"),
    )

    /** Shown only when there is more than one profile (the feature is invisible otherwise). */
    val PROFILE_ITEMS: Set<String> get() = setOf("h.$PROFILES_HEADER", Prefs.PROFILE_ON_LAUNCH.key)

    val SOUND: List<SettingItem> = listOf(
        s(Prefs.NAV_SOUND, "Navigation sound", "A soft chime as you move around. Silent while music plays.", "LumenTV navigation sound"),
        s(Prefs.NAV_VOLUME, "Volume", null, "LumenTV sound volume", enabledWhen = { it.sound.navSound }),
    )

    /** Shown under the server cards. */
    val SERVERS: List<SettingItem> = listOf(
        h("sync", "Sync"),
        s(Prefs.REPORT_PROGRESS, "Sync progress & watched",
            "Report playback position and watched state back to Plex, Jellyfin and Emby.",
            "Plex timeline / scrobble · Jellyfin playback reporting (Sessions/Playing)"),
        h("conn", "Connections"),
        s(Prefs.PLEX_CONNECTION, "Plex connection", null,
            "Plex “Allow insecure connections” / relay · server address selection"),
        s(Prefs.JELLYFIN_CONNECTION, "Jellyfin connection", null, "Jellyfin server address selection"),
        s(Prefs.PREFERRED_SOURCE, "Same title on both servers", "Which server plays a title that exists on both.",
            "LumenPlay merged library"),
    )

    val ADVANCED: List<SettingItem> = listOf(
        h("storage", "Storage"),
        SettingItem.Action(ACTION_CLEAR_IMAGE_CACHE, "Clear image cache", "Posters re-download as you browse."),
        SettingItem.Action(ACTION_CLEAR_HOME_CACHE, "Clear Home cache", "Cached rows are dropped; Home reloads them from your servers."),
        h("reset", "Reset"),
        SettingItem.Action(ACTION_RESET_HOME_ROWS, "Reset Home rows", "Back to the default rows and order."),
        SettingItem.Action(ACTION_RESET_SETTINGS, "Reset all settings", "Servers stay signed in.", destructive = true),
        h("diag", "Diagnostics"),
        SettingItem.Action(ACTION_DIAGNOSTICS, "Diagnostics", "Device, decoders, display and server status."),
    )

    fun items(section: SettingsSection): List<SettingItem> = when (section) {
        SettingsSection.SERVERS -> SERVERS
        SettingsSection.HOME -> HOME
        SettingsSection.PLAYBACK -> PLAYBACK
        SettingsSection.AUDIO -> AUDIO
        SettingsSection.SUBTITLES -> SUBTITLES
        SettingsSection.DISPLAY -> DISPLAY
        SettingsSection.SOUND -> SOUND
        SettingsSection.ADVANCED -> ADVANCED
        SettingsSection.KIDS, SettingsSection.ABOUT -> emptyList()
    }

    /** Every pref shown in [section] (for "reset this section"). */
    fun prefs(section: SettingsSection): List<Pref<*>> =
        items(section).filterIsInstance<SettingItem.Setting>().map { it.pref }
}

/** Display label for any pref value (choice label, "10 s", language names…). */
fun Pref<*>.labelOf(settings: AppSettings): String = when (this) {
    is BoolPref -> if (get(settings)) "On" else "Off"
    is IntPref -> format(get(settings))
    is ChoicePref<*> -> (get(settings) as Choice).label
    is ZonePref -> get(settings).let { if (it == TimeZones.AUTOMATIC) TimeZones.AUTOMATIC_LABEL else TimeZones.placeName(it) ?: it }
    is LanguagesPref -> get(settings).let { l -> if (l.isEmpty()) "TV language" else l.joinToString(", ", transform = Languages::name) }
}
