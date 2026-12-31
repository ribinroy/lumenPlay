package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The subtitle the user picked for one title (one version of it), so reopening the title —
 * also after the app was closed — restores it ([TrackPicker.restore]). [off] = subtitles were
 * turned off on purpose (an explicit choice, not "nothing saved"). A track is remembered by its
 * [id] (Jellyfin stream index / Plex stream id / `os:<file>` for a file on this device) plus
 * language, codec and title, so it is found again when the server's indexes shift.
 */
data class SubtitleChoice(
    val off: Boolean = false,
    val id: String? = null,
    val language: String? = null,
    val codec: String? = null,
    val title: String? = null,
    val forced: Boolean = false,
    val hearingImpaired: Boolean = false,
    /** When it was made (newest wins; the book keeps the most recent [SubtitleChoiceBook.MAX]). */
    val at: Long = 0L,
    /** The title's tracks shifted by the user (player → Subtitles → Timing), each with its own offset. */
    val offsets: List<SubtitleOffset> = emptyList(),
) {
    companion object {
        val OFF = SubtitleChoice(off = true)

        /** What to remember for [t] (null = off). */
        fun of(t: SubtitleTrack?, at: Long = 0L): SubtitleChoice = if (t == null) OFF.copy(at = at) else SubtitleChoice(
            id = t.id,
            language = Languages.normalize(t.language) ?: t.language,
            codec = t.codec.lowercase(),
            title = t.title,
            forced = t.isForced,
            hearingImpaired = t.isHearingImpaired,
            at = at,
        )
    }
}

/** A saved choice found for a title: [sameSource] = made on this very version (its ids are valid). */
data class SavedSubtitle(val choice: SubtitleChoice, val sameSource: Boolean)

/**
 * Every title's remembered subtitle, keyed by item ([com.ribin.lumenplay.core.model.MediaItem.key])
 * and version (media source id). Pure + immutable; the app's store persists [encode].
 */
class SubtitleChoiceBook private constructor(private val entries: Map<String, SubtitleChoice>) {
    val size: Int get() = entries.size

    /** The choice for [itemKey]'s [sourceId]; else the newest for another version of the title. */
    fun find(itemKey: String, sourceId: String?): SavedSubtitle? {
        entries[key(itemKey, sourceId)]?.let { return SavedSubtitle(it, sameSource = true) }
        val prefix = "$itemKey|"
        return entries.filterKeys { it.startsWith(prefix) }.values.maxByOrNull { it.at }?.let { SavedSubtitle(it, sameSource = false) }
    }

    fun with(itemKey: String, sourceId: String?, choice: SubtitleChoice): SubtitleChoiceBook {
        val next = LinkedHashMap(entries)
        next[key(itemKey, sourceId)] = choice
        if (next.size <= MAX) return SubtitleChoiceBook(next)
        return SubtitleChoiceBook(next.entries.sortedByDescending { it.value.at }.take(MAX).associate { it.key to it.value })
    }

    fun encode(): String = buildJsonObject {
        entries.forEach { (k, c) ->
            put(k, buildJsonObject {
                if (c.off) put("off", true)
                c.id?.let { put("id", it) }
                c.language?.let { put("lang", it) }
                c.codec?.let { put("codec", it) }
                c.title?.let { put("title", it) }
                if (c.forced) put("forced", true)
                if (c.hearingImpaired) put("hi", true)
                put("at", c.at)
                if (c.offsets.isNotEmpty()) put("offsets", SubtitleOffset.encode(c.offsets))
            })
        }
    }.toString()

    companion object {
        const val MAX = 500
        val EMPTY = SubtitleChoiceBook(emptyMap())

        fun key(itemKey: String, sourceId: String?) = "$itemKey|${sourceId.orEmpty()}"

        /** Never throws: unreadable text = an empty book. */
        fun decode(text: String?): SubtitleChoiceBook {
            if (text.isNullOrBlank()) return EMPTY
            val o = runCatching { Js.parseObject(text) }.getOrNull() ?: return EMPTY
            return SubtitleChoiceBook(o.keys.mapNotNull { k ->
                val c = o.obj(k) ?: return@mapNotNull null
                k to SubtitleChoice(
                    off = c.bool("off") == true, id = c.str("id"), language = c.str("lang"), codec = c.str("codec"), title = c.str("title"),
                    forced = c.bool("forced") == true, hearingImpaired = c.bool("hi") == true, at = c.long("at") ?: 0L,
                    offsets = SubtitleOffset.decode(c),
                )
            }.toMap())
        }
    }
}

/** What a saved choice restores to: subtitles [Off], or a [Track] of this version. */
sealed interface RestoredSubtitle {
    data object Off : RestoredSubtitle
    data class Track(val track: SubtitleTrack) : RestoredSubtitle
}
