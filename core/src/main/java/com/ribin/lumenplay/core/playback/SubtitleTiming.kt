package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Subtitle timing (player → Subtitles → Timing): a subtitle that doesn't line up is shifted by an
 * offset in media time, so it stays right at any playback speed. Positive = the subtitle appears
 * later. Pure; the web app's port is tv/web/src/subtitleTiming.ts (spec/cases/subtitle-timing.json).
 */
object SubtitleTiming {
    /** One press of − / +. */
    const val STEP_MS = 100
    /** The furthest a subtitle can be shifted, either way. */
    const val MAX_MS = 30_000
    /** A held − / + steps at most this often … */
    const val HOLD_EVERY_MS = 100L
    /** … and a touch / mouse hold starts repeating after this long (a remote repeats by itself). */
    const val HOLD_DELAY_MS = 400L

    const val ROW = "Timing"
    const val TITLE = "SUBTITLE TIMING"
    const val RESET = "Reset"
    const val IN_SYNC = "In sync"

    /** Why a subtitle can't be shifted (the row is shown disabled with it). */
    const val BURNED = "Part of the picture"
    const val CAPTIONS = "Not for TV captions"
    const val UNSUPPORTED = "Not on this TV"

    fun clamp(ms: Int): Int = ms.coerceIn(-MAX_MS, MAX_MS)

    /** The [nth] step of a hold (0 = the press itself): 0.1 s, then 0.2 s, then 0.5 s at a time. */
    fun holdStepMs(nth: Int): Int = when {
        nth <= 15 -> STEP_MS
        nth <= 35 -> 2 * STEP_MS
        else -> 5 * STEP_MS
    }

    /** "+0.5 s", "−1.2 s", "In sync". */
    fun label(ms: Int): String {
        if (ms == 0) return IN_SYNC
        val tenths = (kotlin.math.abs(ms) + STEP_MS / 2) / STEP_MS
        return "${if (ms > 0) "+" else "−"}${tenths / 10}.${tenths % 10} s"
    }

    /** What the offset does to the subtitle: "later" / "earlier" (null: in sync). */
    fun direction(ms: Int): String? = if (ms > 0) "later" else if (ms < 0) "earlier" else null

    /**
     * Why the subtitle shown can't be shifted, or null when it can: the server drew it into the
     * picture ([burned]), it is TV captions carried in the video stream, or this player can't
     * ([supported] false: a Samsung model without AVPlay's subtitle sync).
     */
    fun blocked(burned: Boolean, codec: String?, supported: Boolean = true): String? = when {
        burned -> BURNED
        SubtitleFormat.of(codec) == SubtitleFormat.CC -> CAPTIONS
        !supported -> UNSUPPORTED
        else -> null
    }
}

/** A held − / + (key repeats, or a touch / mouse hold's ticks): how far each step moves. */
class TimingHold {
    private var nth = 0
    private var lastAt = 0L

    /** A key-down at [now] ([repeat] = an auto-repeat of a held key): ms to move, 0 = too soon after the last. */
    fun step(repeat: Boolean, now: Long): Int {
        if (!repeat) nth = 0
        else {
            if (now - lastAt in 0 until SubtitleTiming.HOLD_EVERY_MS) return 0
            nth++
        }
        lastAt = now
        return SubtitleTiming.holdStepMs(nth)
    }
}

/**
 * One subtitle track's offset, kept with the title's [SubtitleChoice]. The track is remembered as
 * a choice is (id + language, codec, title, flags), so it is found again when indexes shift.
 */
data class SubtitleOffset(
    val id: String?,
    val language: String?,
    val codec: String?,
    val title: String?,
    val forced: Boolean,
    val hearingImpaired: Boolean,
    val ms: Int,
) {
    private fun same(t: SubtitleTrack): Boolean = (Languages.normalize(t.language) ?: t.language) == language &&
        soft(t.codec, codec) && soft(t.title, title)

    private fun soft(a: String?, b: String?) = a == null || b == null || a.equals(b, ignoreCase = true)

    companion object {
        fun of(t: SubtitleTrack, ms: Int): SubtitleOffset {
            val c = SubtitleChoice.of(t)
            return SubtitleOffset(c.id, c.language, c.codec, c.title, c.forced, c.hearingImpaired, ms)
        }

        /**
         * [t]'s own entry: the same stream, else one that looks the same and whose stream is gone
         * from [tracks] (indexes shifted) — never one that belongs to another track of the title.
         */
        private fun entry(all: List<SubtitleOffset>, t: SubtitleTrack, tracks: List<SubtitleTrack>): SubtitleOffset? =
            all.firstOrNull { it.id == t.id && it.same(t) }
                ?: all.firstOrNull { o ->
                    o.same(t) && o.forced == t.isForced && o.hearingImpaired == t.isHearingImpaired &&
                        tracks.none { it.id == o.id && o.same(it) }
                }

        /** [t]'s offset in ms (0 = none saved); [tracks] = the title's subtitles. */
        fun find(all: List<SubtitleOffset>, t: SubtitleTrack?, tracks: List<SubtitleTrack>): Int =
            t?.let { entry(all, it, tracks) }?.ms ?: 0

        /** [all] with [t] at [ms] (0 = forgotten); the other tracks keep theirs. */
        fun with(all: List<SubtitleOffset>, t: SubtitleTrack, ms: Int, tracks: List<SubtitleTrack>): List<SubtitleOffset> {
            val rest = entry(all, t, tracks)?.let { all - it } ?: all
            return if (ms == 0) rest else rest + of(t, SubtitleTiming.clamp(ms))
        }

        internal fun encode(all: List<SubtitleOffset>): JsonArray = buildJsonArray {
            all.forEach { o ->
                add(buildJsonObject {
                    o.id?.let { put("id", it) }
                    o.language?.let { put("lang", it) }
                    o.codec?.let { put("codec", it) }
                    o.title?.let { put("title", it) }
                    if (o.forced) put("forced", true)
                    if (o.hearingImpaired) put("hi", true)
                    put("ms", o.ms)
                })
            }
        }

        internal fun decode(choice: JsonObject): List<SubtitleOffset> = choice.arr("offsets").orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val ms = o.int("ms") ?: return@mapNotNull null
            SubtitleOffset(o.str("id"), o.str("lang"), o.str("codec"), o.str("title"), o.bool("forced") == true, o.bool("hi") == true, SubtitleTiming.clamp(ms))
        }
    }
}
