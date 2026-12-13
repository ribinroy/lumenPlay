package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.model.MediaItem

/**
 * Local resume memory for the title playing (both servers; stays on the device). Records
 * only once the title has really played — never for a failed or unopened stream — and the
 * ticker's periodic save is due every [INTERVAL_MS]. Pure (clock and store are injected).
 */
class ResumeRecorder(
    private val clock: () -> Long = System::currentTimeMillis,
    private val store: (item: MediaItem, positionMs: Long, durationMs: Long?, ended: Boolean) -> Unit,
) {
    /** This title really played (set on the first isPlaying; cleared for a new title). */
    var everPlayed = false
        private set

    private var lastAt = 0L

    fun played() {
        everPlayed = true
    }

    /** A new title: nothing played yet. */
    fun reset() {
        everPlayed = false
    }

    /** The ticker's periodic save is due. */
    fun due(): Boolean = clock() - lastAt > INTERVAL_MS

    /** Remember where [item] stopped ([ended]: at its end). Skipped before it played or after an error. */
    fun record(item: MediaItem?, positionMs: Long, durationMs: Long, ended: Boolean = false, failed: Boolean = false) {
        if (item == null || !everPlayed || failed) return
        lastAt = clock()
        val d = durationMs.takeIf { it > 0 }
        store(item, if (ended) (d ?: positionMs) else positionMs, d, ended)
    }

    companion object {
        const val INTERVAL_MS = 10_000L
    }
}
