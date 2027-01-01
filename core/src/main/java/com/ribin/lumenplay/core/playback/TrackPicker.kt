package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.prefs.AudioSettings
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.prefs.SubtitleMode
import com.ribin.lumenplay.core.prefs.SubtitleSettings

/**
 * Initial audio / subtitle choice from the user's language preferences (pure, JVM-tested).
 * Semantics follow the official clients:
 *  - Audio: Jellyfin "Play default audio track regardless of language" → the track the server
 *    would play (Plex: the account's remembered selection, else the file default). Otherwise
 *    the first track in a preferred language (more channels wins a tie), else the default.
 *  - Subtitles per [SubtitleMode] (Settings → Subtitles → "Show subtitles automatically"):
 *    PREFERRED = a track in a preferred language whenever there is one (full before forced);
 *    ALWAYS = PREFERRED, else the file's default track, else the first; SMART = on when the
 *    audio isn't in a subtitle language (otherwise only a forced track in the audio language);
 *    DEFAULT = the file / server flags; FORCED_ONLY; OFF. Within a language a regular track wins
 *    over SDH and text over image.
 *  - What the user picked while watching goes before Settings: a title's own saved subtitle
 *    ([initialSubtitle]), then the language picked for its show ([ShowLanguage]).
 */
object TrackPicker {

    /** [picked] = the language picked for this show or movie: before Settings, when a track has it. */
    fun audio(tracks: List<AudioTrack>, prefs: AudioSettings, deviceLanguage: String?, picked: LanguagePick? = null): AudioTrack? {
        if (tracks.isEmpty()) return null
        ShowLanguage.audio(picked, tracks)?.let { return it }
        val serverPick = tracks.firstOrNull { it.isSelected } ?: tracks.firstOrNull { it.isDefault }
        if (prefs.playDefaultTrack && serverPick != null) return serverPick
        val langs = Languages.effective(prefs.languages, deviceLanguage)
        for (lang in langs) {
            val matching = tracks.filter { Languages.matches(it.language, listOf(lang)) }
            if (matching.isNotEmpty()) {
                // prefer the server's pick among them, then the richest track
                return matching.firstOrNull { it.isSelected || it.isDefault }
                    ?: matching.maxBy { it.channels ?: 0 }
            }
        }
        return serverPick ?: tracks.first()
    }

    fun subtitle(
        tracks: List<SubtitleTrack>,
        audio: AudioTrack?,
        prefs: SubtitleSettings,
        deviceLanguage: String?,
    ): SubtitleTrack? {
        if (tracks.isEmpty()) return null
        val langs = Languages.effective(prefs.languages, deviceLanguage)
        val audioLang = Languages.normalize(audio?.language)
        fun forcedIn(lang: String?): SubtitleTrack? =
            if (lang == null) null else tracks.firstOrNull { it.isForced && Languages.normalize(it.language) == lang }

        fun fullIn(languages: List<String>): SubtitleTrack? {
            for (l in languages) {
                val m = tracks.filter { !it.isForced && Languages.matches(it.language, listOf(l)) }
                if (m.isNotEmpty()) {
                    // regular before SDH, text before image, then the file's order
                    return m.sortedWith(
                        compareBy<SubtitleTrack>({ it.isHearingImpaired }, { it.format.isImage }, { !it.isDefault }),
                    ).first()
                }
            }
            return null
        }
        fun forcedInAny(languages: List<String>): SubtitleTrack? =
            languages.firstNotNullOfOrNull { l -> tracks.firstOrNull { it.isForced && Languages.matches(it.language, listOf(l)) } }

        val preferred = { fullIn(langs) ?: forcedInAny(langs) }
        return when (prefs.mode) {
            SubtitleMode.OFF -> null
            SubtitleMode.FORCED_ONLY -> forcedIn(audioLang) ?: tracks.firstOrNull { it.isForced && it.language == null }
            SubtitleMode.PREFERRED -> preferred()
            SubtitleMode.ALWAYS -> preferred() ?: tracks.firstOrNull { it.isDefault } ?: tracks.first()
            SubtitleMode.SMART -> {
                val audioUnderstood = audioLang != null && langs.any { Languages.normalize(it) == audioLang }
                // unknown audio language: assume it's understood (untagged files are usually native)
                if (audioLang == null || audioUnderstood) forcedIn(audioLang)
                else fullIn(langs) ?: forcedIn(audioLang)
            }
            SubtitleMode.DEFAULT -> tracks.firstOrNull { it.isSelected }
                ?: tracks.firstOrNull { it.isDefault }
                ?: forcedIn(audioLang)
        }
    }

    /**
     * The subtitle a title opens with. Precedence: the choice saved for this title ([saved],
     * subtitles off included) > the language picked for its show ([picked], off included) >
     * Settings ([subtitle]) > none. What can't be found in this file falls through to the next.
     */
    fun initialSubtitle(
        tracks: List<SubtitleTrack>,
        audio: AudioTrack?,
        prefs: SubtitleSettings,
        deviceLanguage: String?,
        saved: SavedSubtitle?,
        picked: LanguagePick? = null,
    ): SubtitleTrack? = when (val r = restore(saved, tracks) ?: ShowLanguage.subtitle(picked, tracks)) {
        RestoredSubtitle.Off -> null
        is RestoredSubtitle.Track -> r.track
        null -> subtitle(tracks, audio, prefs, deviceLanguage)
    }

    /**
     * [saved] on this version's [tracks], or null when nothing was saved / the track is gone.
     * Tiers: the same stream (id, only on the version it was made on) with the same language /
     * codec / title → the same language, codec, title and forced / SDH flags (indexes shifted)
     * → the same language and forced flag. Codec and title only count when both sides know them.
     */
    fun restore(saved: SavedSubtitle?, tracks: List<SubtitleTrack>): RestoredSubtitle? {
        val c = saved?.choice ?: return null
        if (c.off) return RestoredSubtitle.Off
        val lang = Languages.normalize(c.language) ?: c.language
        fun langEq(t: SubtitleTrack) = (Languages.normalize(t.language) ?: t.language) == lang
        fun soft(a: String?, b: String?) = a == null || b == null || a.equals(b, ignoreCase = true)
        fun attrs(t: SubtitleTrack) = langEq(t) && soft(t.codec, c.codec) && soft(t.title, c.title)
        val hit = (if (saved.sameSource && c.id != null) tracks.firstOrNull { it.id == c.id && attrs(it) } else null)
            ?: tracks.firstOrNull { attrs(it) && it.isForced == c.forced && it.isHearingImpaired == c.hearingImpaired }
            ?: tracks.firstOrNull { langEq(it) && it.isForced == c.forced }
        return hit?.let { RestoredSubtitle.Track(it) }
    }

    /** Human label for a track list row: "English 5.1" + "EAC3", "English" + "SDH". */
    fun audioLabel(t: AudioTrack): Pair<String, String?> {
        val lang = langName(t.language, t.languageName) ?: t.title ?: "Track ${t.ordinal + 1}"
        val ch = when (t.channels) {
            null, 0 -> null
            1 -> "Mono"
            2 -> "Stereo"
            6 -> "5.1"
            8 -> "7.1"
            else -> "${t.channels}ch"
        }
        val codec = PlaybackDecider.label(t.codec).let { if (t.atmos) "$it Atmos" else it }
        return listOfNotNull(lang, ch).joinToString(" ") to codec
    }

    fun subtitleLabel(t: SubtitleTrack): Pair<String, String?> {
        val lang = langName(t.language, t.languageName) ?: t.title ?: "Subtitles"
        val tag = when {
            t.isLocal -> if (t.isHearingImpaired) "SDH · Downloaded" else "Downloaded"
            t.isForced -> "Forced"
            t.isHearingImpaired -> "SDH"
            else -> t.format.takeIf { it != SubtitleFormat.OTHER }?.name?.replace("_", " ")
        }
        return lang to tag
    }

    private fun langName(code: String?, serverName: String?): String? {
        val known = code?.let { Languages.normalize(it) }?.let { Languages.name(it) }
        return known ?: serverName?.replaceFirstChar { it.uppercase() } ?: code
    }
}
