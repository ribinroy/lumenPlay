package com.ribin.lumenplay.ui.player.engine

/**
 * The subtitle cues read so far, by their own time (µs). Unlike Media3's own resolver it keeps
 * what has already been shown, so a subtitle can be moved later (its past comes back) as well as
 * earlier. Pure ([T] = one cue or group), JVM-tested.
 */
class CueTimeline<T>(
    /** The next cue replaces the one before it (picture subtitles); else overlapping cues show together. */
    private val replace: Boolean = false,
) {
    /** [endUs] null = until the next cue. */
    data class Entry<T>(val startUs: Long, val endUs: Long?, val value: T)

    private val entries = ArrayList<Entry<T>>()

    fun add(e: Entry<T>) {
        var i = entries.size
        while (i > 0 && entries[i - 1].startUs > e.startUs) i--
        entries.add(i, e)
    }

    /**
     * What shows at [timeUs], in display order: by start, then the longer cue first (the shorter
     * one is drawn over it, as in Media3).
     */
    fun at(timeUs: Long): List<Entry<T>> {
        if (replace) {
            val last = entries.lastOrNull { it.startUs <= timeUs } ?: return emptyList()
            return if (last.endUs == null || timeUs < last.endUs) listOf(last) else emptyList()
        }
        val out = ArrayList<Entry<T>>(2)
        for (e in entries) {
            if (e.startUs > timeUs) break
            if (e.endUs == null || timeUs < e.endUs) out.add(e)
        }
        return if (out.size < 2) out else out.sortedWith(compareBy({ it.startUs }, { -(it.endUs ?: Long.MAX_VALUE) }))
    }

    /** Something still starts or ends after [timeUs]. */
    fun changesAfter(timeUs: Long): Boolean = entries.any { it.startUs > timeUs || (it.endUs != null && it.endUs > timeUs) }

    /** Forget cues over before [timeUs] (with [replace], the last one before it still counts). */
    fun dropBefore(timeUs: Long) {
        while (entries.isNotEmpty()) {
            val end = entries[0].endUs ?: entries.getOrNull(1)?.startUs ?: return
            if (end >= timeUs) return
            entries.removeAt(0)
        }
    }

    fun clear() = entries.clear()
}
