package com.ribin.lumenplay.core.prefs

import com.ribin.lumenplay.core.time.TimeZones

/**
 * Typed user preferences (Settings). Pure Kotlin — no Android, no UI — so a later web /
 * Multiplatform client can reuse it. Every option enum carries a stable storage [Choice.id]
 * (never the ordinal or the Kotlin name, so renames/reorders never corrupt saved values) and
 * an English [Choice.label] for the Settings UI.
 *
 * Defaults follow the official Plex / Jellyfin clients' defaults (see [SettingsCatalog] for
 * which setting each one mirrors).
 */
interface Choice {
    val id: String
    val label: String
}

// ── Playback ────────────────────────────────────────────────────────────────────────────

/**
 * Streaming quality cap. [maxBitrateKbps] / [maxHeight] null = no cap. Mirrors Plex
 * "Home/Remote streaming quality" and Jellyfin "Maximum streaming bitrate".
 */
enum class VideoQuality(
    override val id: String,
    override val label: String,
    val maxBitrateKbps: Int?,
    val maxHeight: Int?,
) : Choice {
    /** Adapt to the measured connection (Jellyfin "Auto" / Plex "Automatic"). */
    AUTO("auto", "Auto", null, null),
    /** Play the file as-is whenever the device can (Plex "Original" / "Maximum"). */
    ORIGINAL("original", "Original", null, null),
    UHD_80("2160p-80", "4K · 80 Mbps", 80_000, 2160),
    UHD_40("2160p-40", "4K · 40 Mbps", 40_000, 2160),
    FHD_20("1080p-20", "1080p · 20 Mbps", 20_000, 1080),
    FHD_12("1080p-12", "1080p · 12 Mbps", 12_000, 1080),
    FHD_8("1080p-8", "1080p · 8 Mbps", 8_000, 1080),
    HD_4("720p-4", "720p · 4 Mbps", 4_000, 720),
    HD_2("720p-2", "720p · 2 Mbps", 2_000, 720),
    SD_1_5("480p-1.5", "480p · 1.5 Mbps", 1_500, 480),
    SD_0_7("480p-0.7", "480p · 0.7 Mbps", 720, 480),
}

/** Highest video resolution to request. Mirrors Plex "Allow 4K" / Jellyfin "Maximum allowed resolution". */
enum class MaxResolution(override val id: String, override val label: String, val maxHeight: Int?) : Choice {
    AUTO("auto", "Match display", null),
    UHD("2160", "4K", 2160),
    FHD("1080", "1080p", 1080),
    HD("720", "720p", 720),
    SD("480", "480p", 480),
}

/** HDR handling. Mirrors Plex "Allow HDR" / Jellyfin server tone mapping. */
enum class HdrMode(override val id: String, override val label: String) : Choice {
    /** HDR passthrough when the display supports it, server tone-mapping otherwise. */
    AUTO("auto", "Auto"),
    /** Always ask the server for an SDR (tone-mapped) stream. */
    ALWAYS_SDR("sdr", "Always SDR"),
}

/** Display refresh-rate switching. Mirrors Plex / Jellyfin Android TV "Refresh rate switching". */
enum class FrameRateMatch(override val id: String, override val label: String) : Choice {
    OFF("off", "Off"),
    SEAMLESS("seamless", "Seamless only"),
    ALWAYS("always", "Always"),
}

/** Player forward buffer. Mirrors Jellyfin Android TV "Video buffer" / Plex "Max buffer". */
enum class BufferSize(override val id: String, override val label: String, val maxBufferMs: Int, val targetMb: Int) : Choice {
    SMALL("small", "Small · 15 s", 15_000, 32),
    NORMAL("normal", "Normal · 50 s", 50_000, 64),
    LARGE("large", "Large · 2 min", 120_000, 100);

    companion object {
        /**
         * The media buffer lives on the Java heap (no largeHeap): at most a third of the app's
         * heap limit ([memoryClassMb], ActivityManager.memoryClass), so Large can't run a
         * low-memory device out of heap. Whole MB.
         */
        fun effectiveMb(choice: BufferSize, memoryClassMb: Int): Int =
            if (memoryClassMb <= 0) choice.targetMb else minOf(choice.targetMb, (memoryClassMb / 3).coerceAtLeast(1))

        /** Settings → Buffer: what the choice uses on this device ("Up to 64 MB of memory here", capped or not). */
        fun memoryNote(choice: BufferSize, memoryClassMb: Int): String {
            val mb = effectiveMb(choice, memoryClassMb)
            return if (mb < choice.targetMb) "Up to $mb MB of memory on this device (${choice.targetMb} MB is more than it allows)."
            else "Up to $mb MB of memory."
        }
    }
}

/** Intro / credits / recap handling. Mirrors Plex "Skip intro / credits" and Jellyfin media-segment actions. */
enum class SkipMode(override val id: String, override val label: String) : Choice {
    AUTO("auto", "Skip automatically"),
    BUTTON("button", "Show skip button"),
    OFF("off", "Off"),
}

/** Pressing Play on a partly watched title. */
enum class ResumeMode(override val id: String, override val label: String) : Choice {
    ASK("ask", "Ask"),
    RESUME("resume", "Always resume"),
    START_OVER("start", "Always start over"),
}

data class PlaybackSettings(
    val qualityLocal: VideoQuality = VideoQuality.ORIGINAL,
    val qualityRemote: VideoQuality = VideoQuality.AUTO,
    val maxResolution: MaxResolution = MaxResolution.AUTO,
    val allowDirectPlay: Boolean = true,
    val allowDirectStream: Boolean = true,
    val allowTranscode: Boolean = true,
    val preferHevc: Boolean = false,
    val hdr: HdrMode = HdrMode.AUTO,
    val frameRateMatch: FrameRateMatch = FrameRateMatch.OFF,
    val resolutionMatch: Boolean = false,
    val buffer: BufferSize = BufferSize.NORMAL,
    val autoPlayNext: Boolean = true,
    val autoPlayCountdownSec: Int = 10,
    /** "Still watching?" after this many episodes that started by themselves, untouched (0 = never). */
    val stillWatchingAfter: Int = 3,
    val skipIntro: SkipMode = SkipMode.BUTTON,
    val skipCredits: SkipMode = SkipMode.BUTTON,
    val skipRecap: SkipMode = SkipMode.BUTTON,
    val resume: ResumeMode = ResumeMode.ASK,
    val seekBackSec: Int = 10,
    val seekForwardSec: Int = 10,
    val showPlaybackStats: Boolean = false,
)

// ── Audio ───────────────────────────────────────────────────────────────────────────────

/** Bitstream (passthrough) vs decode. Mirrors Plex "Passthrough" / Jellyfin "Audio output". */
enum class PassthroughMode(override val id: String, override val label: String) : Choice {
    /** Passthrough the enabled codecs the HDMI sink reports; decode the rest. */
    AUTO("auto", "Auto (HDMI)"),
    /** Decode everything on the device (PCM). */
    OFF("off", "Off · decode to PCM"),
}

/** Max output channels. Mirrors Jellyfin "Maximum allowed audio channels"; Stereo = Plex stereo downmix. */
enum class AudioChannels(override val id: String, override val label: String, val max: Int?) : Choice {
    AUTO("auto", "Auto", null),
    STEREO("2", "Stereo (downmix)", 2),
    SURROUND_5_1("6", "5.1", 6),
    SURROUND_7_1("8", "7.1", 8),
}

/** Plex "Audio boost". */
enum class AudioBoost(override val id: String, override val label: String, val gainDb: Float) : Choice {
    NONE("none", "None", 0f),
    SMALL("small", "Small", 3f),
    LARGE("large", "Large", 6f),
    HUGE("huge", "Huge", 9f),
}

data class AudioSettings(
    val passthrough: PassthroughMode = PassthroughMode.AUTO,
    val passthroughAc3: Boolean = true,
    val passthroughEac3: Boolean = true,
    val passthroughDts: Boolean = true,
    val passthroughDtsHd: Boolean = false,
    val passthroughTrueHd: Boolean = false,
    val channels: AudioChannels = AudioChannels.AUTO,
    /** ISO 639-2/B codes in priority order; empty = the device language. */
    val languages: List<String> = emptyList(),
    /** Jellyfin "Play default audio track regardless of language". */
    val playDefaultTrack: Boolean = true,
    val nightMode: Boolean = false,
    val boost: AudioBoost = AudioBoost.NONE,
) {
    /**
     * Night mode / audio boost process the decoded PCM on the device; a bitstreamed
     * (passthrough) track would bypass them, so either one means "decode, don't bitstream".
     */
    val needsPcm: Boolean get() = nightMode || boost != AudioBoost.NONE
}

// ── Subtitles ───────────────────────────────────────────────────────────────────────────

/**
 * Settings → Subtitles → "Show subtitles automatically" (a title's own saved pick comes first —
 * TrackPicker.initialSubtitle). Mirrors Jellyfin "Subtitle mode" and Plex "Subtitle mode".
 */
enum class SubtitleMode(override val id: String, override val label: String) : Choice {
    /** A subtitle in a preferred language whenever the file or server has one (full before forced). */
    PREFERRED("preferred", "Preferred language"),
    /** Always a subtitle: a preferred language, else the file's default track, else the first. */
    ALWAYS("always", "Always"),
    /** On when the audio isn't in one of your languages (Plex "Shown with foreign audio" / Jellyfin "Smart"). */
    SMART("smart", "Smart"),
    /** Follow the file's default / forced flags (Jellyfin "Default"). */
    DEFAULT("default", "As the file says"),
    FORCED_ONLY("forced", "Forced only"),
    OFF("off", "Off"),
}

enum class SubtitleSize(override val id: String, override val label: String, val scale: Float) : Choice {
    TINY("tiny", "Tiny", 0.7f),
    SMALL("small", "Small", 0.85f),
    NORMAL("normal", "Normal", 1f),
    LARGE("large", "Large", 1.2f),
    HUGE("huge", "Huge", 1.45f),
}

enum class SubtitleColor(override val id: String, override val label: String, val argb: Long) : Choice {
    WHITE("white", "White", 0xFFFFFFFF),
    YELLOW("yellow", "Yellow", 0xFFFFE14D),
    CYAN("cyan", "Cyan", 0xFF7FE8FF),
    GREEN("green", "Green", 0xFF8CF29B),
    GREY("grey", "Grey", 0xFFBDBDBD),
}

enum class SubtitleBackground(override val id: String, override val label: String, val alpha: Float) : Choice {
    NONE("0", "None", 0f),
    LIGHT("25", "25 %", 0.25f),
    MEDIUM("50", "50 %", 0.5f),
    DARK("75", "75 %", 0.75f),
    SOLID("100", "Solid", 1f),
}

/** Mirrors Jellyfin "Drop shadow" (edge style) / Plex subtitle styling. */
enum class SubtitleEdge(override val id: String, override val label: String) : Choice {
    NONE("none", "None"),
    OUTLINE("outline", "Outline"),
    DROP_SHADOW("shadow", "Drop shadow"),
    RAISED("raised", "Raised"),
    DEPRESSED("depressed", "Depressed"),
}

enum class SubtitlePosition(override val id: String, override val label: String) : Choice {
    BOTTOM("bottom", "Bottom"),
    RAISED("raised", "Raised"),
    TOP("top", "Top"),
}

/** When to have the server burn subtitles into the video. Mirrors Jellyfin / Plex "Burn subtitles". */
enum class BurnInPolicy(override val id: String, override val label: String) : Choice {
    /** Only when the device can't render them itself. */
    AUTO("auto", "Auto"),
    /** Image formats (PGS / VobSub / DVB). */
    IMAGE("image", "Image formats only"),
    /** Image formats + styled ASS/SSA. */
    COMPLEX("complex", "All complex formats"),
    ALWAYS("always", "Always"),
}

data class SubtitleSettings(
    val mode: SubtitleMode = SubtitleMode.PREFERRED,
    /** ISO 639-2/B codes in priority order; empty = the device language. */
    val languages: List<String> = emptyList(),
    val size: SubtitleSize = SubtitleSize.NORMAL,
    val color: SubtitleColor = SubtitleColor.WHITE,
    val background: SubtitleBackground = SubtitleBackground.NONE,
    val edge: SubtitleEdge = SubtitleEdge.DROP_SHADOW,
    val bold: Boolean = false,
    val position: SubtitlePosition = SubtitlePosition.BOTTOM,
    val burnIn: BurnInPolicy = BurnInPolicy.AUTO,
)

// ── Display / Home ──────────────────────────────────────────────────────────────────────

enum class CardArt(override val id: String, override val label: String) : Choice {
    POSTER("poster", "Posters"),
    LANDSCAPE("landscape", "Landscape"),
}

/**
 * Size of every card (Home / Search rows, Movies / Shows grids, collections, episodes),
 * relative to L — the default and the reference size. Grids derive their column count from
 * the scaled card width, so bigger cards mean fewer columns, never squeezed ones.
 */
enum class CardSize(override val id: String, override val label: String, val scale: Float) : Choice {
    S("s", "S", 0.82f),
    M("m", "M", 0.91f),
    L("l", "L", 1.0f),
    XL("xl", "XL", 1.1f),
    XXL("xxl", "XXL", 1.2f),
}

enum class ClockFormat(override val id: String, override val label: String) : Choice {
    SYSTEM("system", "Follow system"),
    H12("12", "12-hour"),
    H24("24", "24-hour"),
}

/** Idle time on Home / Movies / Shows before the ambient screensaver fades in. */
enum class ScreensaverDelay(override val id: String, override val label: String, val minutes: Int) : Choice {
    OFF("off", "Off", 0),
    MIN_2("2", "After 2 minutes", 2),
    MIN_5("5", "After 5 minutes", 5),
    MIN_10("10", "After 10 minutes", 10),
}

data class DisplaySettings(
    val ambientBackground: Boolean = true,
    val backdrops: Boolean = true,
    val cardArt: CardArt = CardArt.POSTER,
    val cardSize: CardSize = CardSize.L,
    val watchedBadges: Boolean = true,
    val blurUnwatchedThumbs: Boolean = false,
    val hideUnwatchedSummaries: Boolean = false,
    /** Details: episodes the server knows but doesn't have, and upcoming ones, in the episode row. */
    val missingEpisodes: Boolean = true,
    val themeMusic: Boolean = true,
    val showClock: Boolean = true,
    val clock: ClockFormat = ClockFormat.SYSTEM,
    /** Whose time of day the app shows: [TimeZones.AUTOMATIC] = the device's, else a zone id. */
    val timeZone: String = TimeZones.AUTOMATIC,
    /**
     * Lightweight mode for low-cost devices: OFF (default) = the full LumenTV look and motion.
     * ON = drop the expensive visuals (drifting ambient glow, background animation, glow /
     * shadow layers, poster reveal zoom, long cross-fades) while layout, focus rim and
     * navigation stay identical.
     */
    val lightweightMode: Boolean = false,
    /** Ambient screensaver (backdrops from your libraries + clock); never during playback. */
    val screensaver: ScreensaverDelay = ScreensaverDelay.MIN_5,
    /** A card under the header when a new version is out (core.update.UpdateNotice). */
    val updateNotice: Boolean = true,
)

data class HomeSettings(
    /** Jellyfin "Max days in Next Up"; 0 = unlimited. */
    val nextUpMaxDays: Int = 365,
    /** Jellyfin "Enable rewatching in Next Up". */
    val nextUpRewatching: Boolean = false,
    /** One Home row for what comes next: Up Next's episodes inside Continue Watching (ContinueRow). */
    val nextInContinue: Boolean = true,
    /** Hide fully watched titles from the library rows. */
    val hideWatched: Boolean = false,
    /**
     * A title watched on any server (or finished in LumenPlay) counts as watched everywhere:
     * it leaves Continue Watching / Up Next and offers no resume. Display only — nothing is
     * written to a server.
     */
    val watchedAnywhere: Boolean = true,
    /** With several profiles: ask "Who's watching?" on every launch, or reopen the last one. */
    val profileOnLaunch: ProfileLaunch = ProfileLaunch.ASK,
)

enum class ProfileLaunch(override val id: String, override val label: String) : Choice {
    ASK("ask", "Ask who's watching"),
    REMEMBER("remember", "Remember last profile"),
}

// ── Sound (UI) ──────────────────────────────────────────────────────────────────────────

enum class SoundVolume(override val id: String, override val label: String, val gain: Float) : Choice {
    LOW("low", "Low", 0.3f),
    MEDIUM("medium", "Medium", 0.55f),
    HIGH("high", "High", 0.85f),
}

data class SoundSettings(
    val navSound: Boolean = true,
    val volume: SoundVolume = SoundVolume.MEDIUM,
)

// ── Servers ─────────────────────────────────────────────────────────────────────────────

/** How LumenPlay may reach a server. [RELAY] only applies to Plex (plex.tv relay). */
enum class ConnectionPolicy(override val id: String, override val label: String) : Choice {
    LOCAL_ONLY("local", "Local network only"),
    ALLOW_REMOTE("remote", "Allow remote"),
    ALLOW_RELAY("relay", "Allow remote + relay"),
}

/** Which server plays a title that exists on both (merged library). */
enum class PreferredSource(override val id: String, override val label: String) : Choice {
    BEST("best", "Best version"),
    PLEX("plex", "Plex"),
    JELLYFIN("jellyfin", "Jellyfin"),
}

data class ServerSettings(
    val plexConnection: ConnectionPolicy = ConnectionPolicy.ALLOW_REMOTE,
    val jellyfinConnection: ConnectionPolicy = ConnectionPolicy.ALLOW_REMOTE,
    /** Progress / watched sync to every server that takes writes (Plex, Jellyfin, Emby). */
    val reportProgress: Boolean = true,
    val preferredSource: PreferredSource = PreferredSource.BEST,
)

/** Every preference, decoded from one DataStore snapshot. Equal snapshots → equal objects. */
data class AppSettings(
    val playback: PlaybackSettings = PlaybackSettings(),
    val audio: AudioSettings = AudioSettings(),
    val subtitles: SubtitleSettings = SubtitleSettings(),
    val display: DisplaySettings = DisplaySettings(),
    val home: HomeSettings = HomeSettings(),
    val sound: SoundSettings = SoundSettings(),
    val servers: ServerSettings = ServerSettings(),
) {
    companion object {
        val DEFAULT = AppSettings()
    }
}
