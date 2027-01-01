package com.ribin.lumenplay.core.prefs

import com.ribin.lumenplay.core.kv.KvSnapshot
import com.ribin.lumenplay.core.kv.MutableKvSnapshot
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.kv.intKey


/**
 * Registry of every preference (one DataStore, one key per setting) and the codec between a
 * DataStore snapshot and [AppSettings]. Keys are the on-disk format: never rename one —
 * add a migration step in [SettingsCodec.migrate] instead.
 */
object Prefs {
    private fun sec(v: Int) = "$v s"

    // Playback
    val QUALITY_LOCAL = ChoicePref("playback.quality_local", VideoQuality.entries) { it.playback.qualityLocal }
    val QUALITY_REMOTE = ChoicePref("playback.quality_remote", VideoQuality.entries) { it.playback.qualityRemote }
    val MAX_RESOLUTION = ChoicePref("playback.max_resolution", MaxResolution.entries) { it.playback.maxResolution }
    val DIRECT_PLAY = BoolPref("playback.direct_play") { it.playback.allowDirectPlay }
    val DIRECT_STREAM = BoolPref("playback.direct_stream") { it.playback.allowDirectStream }
    val TRANSCODE = BoolPref("playback.transcode") { it.playback.allowTranscode }
    val PREFER_HEVC = BoolPref("playback.prefer_hevc") { it.playback.preferHevc }
    val HDR = ChoicePref("playback.hdr", HdrMode.entries) { it.playback.hdr }
    val FRAME_RATE_MATCH = ChoicePref("playback.frame_rate_match", FrameRateMatch.entries) { it.playback.frameRateMatch }
    val RESOLUTION_MATCH = BoolPref("playback.resolution_match") { it.playback.resolutionMatch }
    val BUFFER = ChoicePref("playback.buffer", BufferSize.entries) { it.playback.buffer }
    val AUTO_PLAY_NEXT = BoolPref("playback.autoplay_next") { it.playback.autoPlayNext }
    val AUTO_PLAY_COUNTDOWN = IntPref("playback.autoplay_countdown", listOf(5, 10, 15, 20, 30), ::sec) { it.playback.autoPlayCountdownSec }
    val STILL_WATCHING = IntPref("playback.still_watching", listOf(0, 2, 3, 4), { if (it == 0) "Off" else "After $it episodes" }) { it.playback.stillWatchingAfter }
    val SKIP_INTRO = ChoicePref("playback.skip_intro", SkipMode.entries) { it.playback.skipIntro }
    val SKIP_CREDITS = ChoicePref("playback.skip_credits", SkipMode.entries) { it.playback.skipCredits }
    val SKIP_RECAP = ChoicePref("playback.skip_recap", SkipMode.entries) { it.playback.skipRecap }
    val RESUME = ChoicePref("playback.resume", ResumeMode.entries) { it.playback.resume }
    val SEEK_BACK = IntPref("playback.seek_back", listOf(5, 10, 15, 30, 60), ::sec) { it.playback.seekBackSec }
    val SEEK_FORWARD = IntPref("playback.seek_forward", listOf(10, 15, 30, 60, 90), ::sec) { it.playback.seekForwardSec }
    val PLAYBACK_STATS = BoolPref("playback.stats_overlay") { it.playback.showPlaybackStats }

    // Audio
    val PASSTHROUGH = ChoicePref("audio.passthrough", PassthroughMode.entries) { it.audio.passthrough }
    val PT_AC3 = BoolPref("audio.pt_ac3") { it.audio.passthroughAc3 }
    val PT_EAC3 = BoolPref("audio.pt_eac3") { it.audio.passthroughEac3 }
    val PT_DTS = BoolPref("audio.pt_dts") { it.audio.passthroughDts }
    val PT_DTS_HD = BoolPref("audio.pt_dtshd") { it.audio.passthroughDtsHd }
    val PT_TRUEHD = BoolPref("audio.pt_truehd") { it.audio.passthroughTrueHd }
    val CHANNELS = ChoicePref("audio.channels", AudioChannels.entries) { it.audio.channels }
    val AUDIO_LANGUAGES = LanguagesPref("audio.languages") { it.audio.languages }
    val PLAY_DEFAULT_TRACK = BoolPref("audio.play_default_track") { it.audio.playDefaultTrack }
    val NIGHT_MODE = BoolPref("audio.night_mode") { it.audio.nightMode }
    val BOOST = ChoicePref("audio.boost", AudioBoost.entries) { it.audio.boost }

    // Subtitles
    val SUB_MODE = ChoicePref("subs.mode", SubtitleMode.entries) { it.subtitles.mode }
    val SUB_LANGUAGES = LanguagesPref("subs.languages") { it.subtitles.languages }
    val SUB_SIZE = ChoicePref("subs.size", SubtitleSize.entries) { it.subtitles.size }
    val SUB_COLOR = ChoicePref("subs.color", SubtitleColor.entries) { it.subtitles.color }
    val SUB_BACKGROUND = ChoicePref("subs.background", SubtitleBackground.entries) { it.subtitles.background }
    val SUB_EDGE = ChoicePref("subs.edge", SubtitleEdge.entries) { it.subtitles.edge }
    val SUB_BOLD = BoolPref("subs.bold") { it.subtitles.bold }
    val SUB_POSITION = ChoicePref("subs.position", SubtitlePosition.entries) { it.subtitles.position }
    val SUB_BURN_IN = ChoicePref("subs.burn_in", BurnInPolicy.entries) { it.subtitles.burnIn }

    // Display
    val AMBIENT = BoolPref("display.ambient") { it.display.ambientBackground }
    val BACKDROPS = BoolPref("display.backdrops") { it.display.backdrops }
    val CARD_ART = ChoicePref("display.card_art", CardArt.entries) { it.display.cardArt }
    val CARD_SIZE = ChoicePref("display.card_size", CardSize.entries) { it.display.cardSize }
    val WATCHED_BADGES = BoolPref("display.watched_badges") { it.display.watchedBadges }
    val BLUR_UNWATCHED = BoolPref("display.blur_unwatched") { it.display.blurUnwatchedThumbs }
    val HIDE_SUMMARIES = BoolPref("display.hide_unwatched_summaries") { it.display.hideUnwatchedSummaries }
    val MISSING_EPISODES = BoolPref("display.missing_episodes") { it.display.missingEpisodes }
    val THEME_MUSIC = BoolPref("display.theme_music") { it.display.themeMusic }
    val SHOW_CLOCK = BoolPref("display.show_clock") { it.display.showClock }
    val CLOCK = ChoicePref("display.clock", ClockFormat.entries) { it.display.clock }
    val TIME_ZONE = ZonePref("display.time_zone") { it.display.timeZone }
    val LIGHTWEIGHT = BoolPref("display.lightweight") { it.display.lightweightMode }
    val SCREENSAVER = ChoicePref("display.screensaver", ScreensaverDelay.entries) { it.display.screensaver }
    val UPDATE_NOTICE = BoolPref("display.update_notice") { it.display.updateNotice }

    // Home
    val NEXT_IN_CONTINUE = BoolPref("home.next_in_continue") { it.home.nextInContinue }
    val NEXT_UP_DAYS = IntPref("home.next_up_days", listOf(30, 90, 180, 365, 0), { if (it == 0) "Unlimited" else "$it days" }) { it.home.nextUpMaxDays }
    val NEXT_UP_REWATCH = BoolPref("home.next_up_rewatching") { it.home.nextUpRewatching }
    val HIDE_WATCHED = BoolPref("home.hide_watched") { it.home.hideWatched }
    val WATCHED_ANYWHERE = BoolPref("home.watched_anywhere") { it.home.watchedAnywhere }
    val PROFILE_ON_LAUNCH = ChoicePref("home.profile_on_launch", ProfileLaunch.entries) { it.home.profileOnLaunch }

    // Sound
    val NAV_SOUND = BoolPref("sound.nav") { it.sound.navSound }
    val NAV_VOLUME = ChoicePref("sound.volume", SoundVolume.entries) { it.sound.volume }

    // Servers
    val PLEX_CONNECTION = ChoicePref("servers.plex_connection", ConnectionPolicy.entries) { it.servers.plexConnection }
    val JELLYFIN_CONNECTION = ChoicePref(
        "servers.jellyfin_connection",
        ConnectionPolicy.entries - ConnectionPolicy.ALLOW_RELAY, // no relay service for Jellyfin
    ) { it.servers.jellyfinConnection }
    // (the key predates Plex sync: kept so the saved choice carries over)
    val REPORT_PROGRESS = BoolPref("servers.jellyfin_report_progress") { it.servers.reportProgress }
    val PREFERRED_SOURCE = ChoicePref("servers.preferred_source", PreferredSource.entries) { it.servers.preferredSource }

    val ALL: List<Pref<*>> = listOf(
        QUALITY_LOCAL, QUALITY_REMOTE, MAX_RESOLUTION, DIRECT_PLAY, DIRECT_STREAM, TRANSCODE, PREFER_HEVC,
        HDR, FRAME_RATE_MATCH, RESOLUTION_MATCH, BUFFER, AUTO_PLAY_NEXT, AUTO_PLAY_COUNTDOWN, STILL_WATCHING,
        SKIP_INTRO, SKIP_CREDITS, SKIP_RECAP, RESUME, SEEK_BACK, SEEK_FORWARD, PLAYBACK_STATS,
        PASSTHROUGH, PT_AC3, PT_EAC3, PT_DTS, PT_DTS_HD, PT_TRUEHD, CHANNELS, AUDIO_LANGUAGES,
        PLAY_DEFAULT_TRACK, NIGHT_MODE, BOOST,
        SUB_MODE, SUB_LANGUAGES, SUB_SIZE, SUB_COLOR, SUB_BACKGROUND, SUB_EDGE, SUB_BOLD, SUB_POSITION, SUB_BURN_IN,
        AMBIENT, BACKDROPS, CARD_ART, CARD_SIZE, WATCHED_BADGES, BLUR_UNWATCHED, HIDE_SUMMARIES, MISSING_EPISODES, THEME_MUSIC,
        SHOW_CLOCK, CLOCK, TIME_ZONE, LIGHTWEIGHT, SCREENSAVER, UPDATE_NOTICE,
        NEXT_IN_CONTINUE, NEXT_UP_DAYS, NEXT_UP_REWATCH, HIDE_WATCHED, WATCHED_ANYWHERE, PROFILE_ON_LAUNCH,
        NAV_SOUND, NAV_VOLUME,
        PLEX_CONNECTION, JELLYFIN_CONNECTION, REPORT_PROGRESS, PREFERRED_SOURCE,
    )
}

/** Snapshot ⇄ [AppSettings], plus the schema migration. Pure (JVM-testable). */
object SettingsCodec {
    const val SCHEMA_VERSION = 2
    val SCHEMA_KEY = intKey("schema_version")

    fun decode(p: KvSnapshot): AppSettings = with(Prefs) {
        AppSettings(
            playback = PlaybackSettings(
                qualityLocal = QUALITY_LOCAL.read(p),
                qualityRemote = QUALITY_REMOTE.read(p),
                maxResolution = MAX_RESOLUTION.read(p),
                allowDirectPlay = DIRECT_PLAY.read(p),
                allowDirectStream = DIRECT_STREAM.read(p),
                allowTranscode = TRANSCODE.read(p),
                preferHevc = PREFER_HEVC.read(p),
                hdr = HDR.read(p),
                frameRateMatch = FRAME_RATE_MATCH.read(p),
                resolutionMatch = RESOLUTION_MATCH.read(p),
                buffer = BUFFER.read(p),
                autoPlayNext = AUTO_PLAY_NEXT.read(p),
                autoPlayCountdownSec = AUTO_PLAY_COUNTDOWN.read(p),
                stillWatchingAfter = STILL_WATCHING.read(p),
                skipIntro = SKIP_INTRO.read(p),
                skipCredits = SKIP_CREDITS.read(p),
                skipRecap = SKIP_RECAP.read(p),
                resume = RESUME.read(p),
                seekBackSec = SEEK_BACK.read(p),
                seekForwardSec = SEEK_FORWARD.read(p),
                showPlaybackStats = PLAYBACK_STATS.read(p),
            ),
            audio = AudioSettings(
                passthrough = PASSTHROUGH.read(p),
                passthroughAc3 = PT_AC3.read(p),
                passthroughEac3 = PT_EAC3.read(p),
                passthroughDts = PT_DTS.read(p),
                passthroughDtsHd = PT_DTS_HD.read(p),
                passthroughTrueHd = PT_TRUEHD.read(p),
                channels = CHANNELS.read(p),
                languages = AUDIO_LANGUAGES.read(p),
                playDefaultTrack = PLAY_DEFAULT_TRACK.read(p),
                nightMode = NIGHT_MODE.read(p),
                boost = BOOST.read(p),
            ),
            subtitles = SubtitleSettings(
                mode = SUB_MODE.read(p),
                languages = SUB_LANGUAGES.read(p),
                size = SUB_SIZE.read(p),
                color = SUB_COLOR.read(p),
                background = SUB_BACKGROUND.read(p),
                edge = SUB_EDGE.read(p),
                bold = SUB_BOLD.read(p),
                position = SUB_POSITION.read(p),
                burnIn = SUB_BURN_IN.read(p),
            ),
            display = DisplaySettings(
                ambientBackground = AMBIENT.read(p),
                backdrops = BACKDROPS.read(p),
                cardArt = CARD_ART.read(p),
                cardSize = CARD_SIZE.read(p),
                watchedBadges = WATCHED_BADGES.read(p),
                blurUnwatchedThumbs = BLUR_UNWATCHED.read(p),
                hideUnwatchedSummaries = HIDE_SUMMARIES.read(p),
                missingEpisodes = MISSING_EPISODES.read(p),
                themeMusic = THEME_MUSIC.read(p),
                showClock = SHOW_CLOCK.read(p),
                clock = CLOCK.read(p),
                timeZone = TIME_ZONE.read(p),
                lightweightMode = LIGHTWEIGHT.read(p),
                screensaver = SCREENSAVER.read(p),
                updateNotice = UPDATE_NOTICE.read(p),
            ),
            home = HomeSettings(
                nextInContinue = NEXT_IN_CONTINUE.read(p),
                nextUpMaxDays = NEXT_UP_DAYS.read(p),
                nextUpRewatching = NEXT_UP_REWATCH.read(p),
                hideWatched = HIDE_WATCHED.read(p),
                watchedAnywhere = WATCHED_ANYWHERE.read(p),
                profileOnLaunch = PROFILE_ON_LAUNCH.read(p),
            ),
            sound = SoundSettings(
                navSound = NAV_SOUND.read(p),
                volume = NAV_VOLUME.read(p),
            ),
            servers = ServerSettings(
                plexConnection = PLEX_CONNECTION.read(p),
                jellyfinConnection = JELLYFIN_CONNECTION.read(p),
                reportProgress = REPORT_PROGRESS.read(p),
                preferredSource = PREFERRED_SOURCE.read(p),
            ),
        )
    }

    /** Write every value of [s] (used by tests and by "import"); defaults are stored as absent. */
    fun encode(s: AppSettings, into: MutableKvSnapshot) {
        Prefs.ALL.forEach { pref -> writeOrRemove(pref, s, into) }
        into[SCHEMA_KEY] = SCHEMA_VERSION
    }

    private fun <T> writeOrRemove(pref: Pref<T>, s: AppSettings, p: MutableKvSnapshot) {
        val v = pref.get(s)
        if (v == pref.default) pref.remove(p) else pref.write(p, v)
    }

    fun needsMigration(p: KvSnapshot): Boolean = (p[SCHEMA_KEY] ?: 0) < SCHEMA_VERSION

    /**
     * Bring a snapshot up to [SCHEMA_VERSION]. Steps run in order and are idempotent.
     * v0 → v1: drop stored values that can't be read back (wrong type, unknown option id,
     * out-of-range number) so the file only holds valid data; stamp the version.
     * v1 → v2 (v0.3.16): Subtitles → "Show subtitles automatically". Until v0.3.13 "Always" meant
     * "a full track in a preferred language, else a forced one" — what "Preferred language" does
     * now; v0.3.14 made "Always" stronger (else the file's default track, else the first). A
     * stored "always" becomes "preferred" (the default, so stored as absent), keeping what those
     * users had. Absent (never changed) stays absent: the default moved from Smart to Preferred
     * language on purpose in v0.3.14 and has shipped. Runs once per install (the stamp), so a
     * later pick of "Always" stays; one picked on v0.3.14 / v0.3.15 can't be told apart and goes
     * back to Preferred language once. Web: prefs.ts migrateSubtitleMode (same rule).
     */
    fun migrate(p: MutableKvSnapshot) {
        val from = (p.asMap()[SCHEMA_KEY] as? Int) ?: 0
        if (from < 1) {
            Prefs.ALL.forEach { if (it.isInvalid(p)) it.remove(p) }
        }
        if (from < 2) {
            if (p.asMap()[SUB_MODE_KEY] == SubtitleMode.ALWAYS.id) p.remove(SUB_MODE_KEY)
        }
        p[SCHEMA_KEY] = SCHEMA_VERSION
    }

    private val SUB_MODE_KEY = stringKey(Prefs.SUB_MODE.key)
}
