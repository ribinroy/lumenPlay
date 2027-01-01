package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The language (and kind) of the track the user picked while watching a show, so its other
 * episodes use it too; a movie keeps its own. No stream ids: every file has its own tracks.
 * [off] = subtitles turned off on purpose.
 */
data class LanguagePick(
    val off: Boolean = false,
    /** Normalised where we know it; null = the track had none (then only untagged tracks match). */
    val language: String? = null,
    val forced: Boolean = false,
    val hearingImpaired: Boolean = false,
    val commentary: Boolean = false,
    /** The track's own name ("Signs & Songs"): tells two tracks of one language apart. */
    val title: String? = null,
) {
    companion object {
        fun of(t: AudioTrack) = LanguagePick(language = lang(t.language), commentary = commentary(t.title), title = t.title)

        /** null = subtitles off. */
        fun of(t: SubtitleTrack?) = if (t == null) LanguagePick(off = true) else LanguagePick(
            language = lang(t.language), forced = t.isForced, hearingImpaired = t.isHearingImpaired,
            commentary = commentary(t.title), title = t.title,
        )

        internal fun lang(l: String?) = Languages.normalize(l) ?: l?.trim()?.lowercase()?.ifEmpty { null }

        private val COMMENTARY = Regex("comment|kommentar|comentari", RegexOption.IGNORE_CASE)
        internal fun commentary(title: String?) = title != null && COMMENTARY.containsMatchIn(title)
    }
}

/** What was picked for one show or movie: each part null until the user picks one. */
data class TitleLanguages(val audio: LanguagePick? = null, val subtitle: LanguagePick? = null, val at: Long = 0L)

/**
 * The rules of the language kept per show (spec/cases/show-language.json binds them to the web app).
 * [TrackPicker] puts them between a title's own saved subtitle and Settings.
 */
object ShowLanguage {
    /** What a pick is remembered under: an episode's show by name, a movie by its provider ids — the same on every server. */
    fun key(item: MediaItem): String? =
        if (item.type == MediaType.EPISODE) PlayableFiles.seriesKey(item) else VersionRanking.titleKey(listOf(item))

    /**
     * The track of [tracks] in [pick]'s language, or null (the normal rule decides). A commentary
     * is only chosen when one was picked; without one here, the language's regular track is. Then
     * the track of the same name, the server's pick, the most channels.
     */
    fun audio(pick: LanguagePick?, tracks: List<AudioTrack>): AudioTrack? {
        if (pick == null || pick.off) return null
        return tracks.filter { LanguagePick.lang(it.language) == pick.language && (pick.commentary || !LanguagePick.commentary(it.title)) }
            .sortedWith(compareBy(
                { LanguagePick.commentary(it.title) != pick.commentary }, { !sameName(it.title, pick.title) },
                { !it.isSelected && !it.isDefault }, { -(it.channels ?: 0) },
            )).firstOrNull()
    }

    /**
     * What [pick] gives on [tracks], or null (the normal rule decides). Forced stays forced: an
     * episode with that language but no forced track shows none. A full subtitle never becomes a
     * forced one; SDH and regular stand in for each other; commentary as for [audio].
     */
    fun subtitle(pick: LanguagePick?, tracks: List<SubtitleTrack>): RestoredSubtitle? {
        if (pick == null) return null
        if (pick.off) return RestoredSubtitle.Off
        val inLanguage = tracks.filter { LanguagePick.lang(it.language) == pick.language }
        val hit = inLanguage.filter { it.isForced == pick.forced && (pick.commentary || !LanguagePick.commentary(it.title)) }
            .sortedWith(compareBy(
                { LanguagePick.commentary(it.title) != pick.commentary }, { it.isHearingImpaired != pick.hearingImpaired },
                { !sameName(it.title, pick.title) }, { it.format.isImage }, { !it.isDefault },
            )).firstOrNull()
        return when {
            hit != null -> RestoredSubtitle.Track(hit)
            pick.forced && inLanguage.isNotEmpty() -> RestoredSubtitle.Off
            else -> null
        }
    }

    private fun sameName(a: String?, b: String?) = !a.isNullOrBlank() && a.equals(b, ignoreCase = true)
}

/** One profile's picks by [ShowLanguage.key]. Pure + immutable; the store persists [encode]. */
class ShowLanguageBook private constructor(private val entries: Map<String, TitleLanguages>) {
    val size: Int get() = entries.size

    fun find(key: String?): TitleLanguages? = entries[key]

    fun withAudio(key: String, pick: LanguagePick, at: Long) = with(key, (entries[key] ?: TitleLanguages()).copy(audio = pick, at = at))

    fun withSubtitle(key: String, pick: LanguagePick, at: Long) = with(key, (entries[key] ?: TitleLanguages()).copy(subtitle = pick, at = at))

    private fun with(key: String, t: TitleLanguages): ShowLanguageBook {
        val next = entries + (key to t)
        if (next.size <= MAX) return ShowLanguageBook(next)
        return ShowLanguageBook(next.entries.sortedByDescending { it.value.at }.take(MAX).associate { it.key to it.value })
    }

    fun encode(): String = buildJsonObject {
        entries.forEach { (k, t) ->
            put(k, buildJsonObject {
                t.audio?.let { put("audio", json(it)) }
                t.subtitle?.let { put("sub", json(it)) }
                put("at", t.at)
            })
        }
    }.toString()

    companion object {
        const val MAX = 500
        val EMPTY = ShowLanguageBook(emptyMap())

        private fun json(p: LanguagePick) = buildJsonObject {
            if (p.off) put("off", true)
            p.language?.let { put("lang", it) }
            if (p.forced) put("forced", true)
            if (p.hearingImpaired) put("hi", true)
            if (p.commentary) put("commentary", true)
            p.title?.let { put("title", it) }
        }

        private fun pick(o: JsonObject?): LanguagePick? = o?.let {
            LanguagePick(
                off = it.bool("off") == true, language = it.str("lang"), forced = it.bool("forced") == true,
                hearingImpaired = it.bool("hi") == true, commentary = it.bool("commentary") == true, title = it.str("title"),
            )
        }

        /** Never throws: unreadable text = an empty book. */
        fun decode(text: String?): ShowLanguageBook {
            if (text.isNullOrBlank()) return EMPTY
            val o = runCatching { Js.parseObject(text) }.getOrNull() ?: return EMPTY
            return ShowLanguageBook(o.keys.mapNotNull { k ->
                val t = o.obj(k) ?: return@mapNotNull null
                k to TitleLanguages(pick(t.obj("audio")), pick(t.obj("sub")), t.long("at") ?: 0L)
            }.toMap())
        }
    }
}
