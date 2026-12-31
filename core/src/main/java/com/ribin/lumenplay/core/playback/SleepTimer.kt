package com.ribin.lumenplay.core.playback

/** Player sleep timer choices (OSD → Sleep). */
enum class SleepOption(val minutes: Int?) {
    OFF(null), END_OF_ITEM(null), M30(30), M60(60), M90(90);

    fun label(episode: Boolean): String = when (this) {
        OFF -> "Off"
        END_OF_ITEM -> if (episode) "End of this episode" else "End of this movie"
        else -> "$minutes minutes"
    }
}

/**
 * Sleep timer maths (pure): how long is left, the fade-out volume over the last
 * [FADE_MS], and when it has run out. Positions are media time; clocks are monotonic.
 */
object SleepTimer {
    const val FADE_MS = 10_000L

    /** Deadline (monotonic ms) for a timed option started at [nowMs]; null for Off / end of item. */
    fun deadline(option: SleepOption, nowMs: Long): Long? = option.minutes?.let { nowMs + it * 60_000L }

    /** Time left on the clock ([speed]: how fast the item runs towards its end), or null when the timer is off (or the item's end is unknown). */
    fun remainingMs(option: SleepOption, deadlineMs: Long?, nowMs: Long, positionMs: Long, durationMs: Long, speed: Float = 1f): Long? = when (option) {
        SleepOption.OFF -> null
        SleepOption.END_OF_ITEM -> if (durationMs > 0) PlaybackSpeed.wallMs((durationMs - positionMs).coerceAtLeast(0L), speed) else null
        else -> deadlineMs?.let { (it - nowMs).coerceAtLeast(0L) }
    }

    /** Player volume for [remainingMs]: 1 until the last 10 s, then an eased fade to 0. */
    fun volume(remainingMs: Long?): Float {
        if (remainingMs == null || remainingMs >= FADE_MS) return 1f
        val t = (remainingMs.toFloat() / FADE_MS).coerceIn(0f, 1f)
        return t * t // perceptually smoother than linear
    }

    /** True once the timer has run out. End of item counts as run out within the last 300 ms. */
    fun expired(option: SleepOption, remainingMs: Long?): Boolean = when {
        remainingMs == null -> false
        option == SleepOption.END_OF_ITEM -> remainingMs <= 300L
        else -> remainingMs <= 0L
    }

    /** Short chip label: "Off", "End", "28 min" (rounded up while counting down). */
    fun chipLabel(option: SleepOption, remainingMs: Long?): String = when (option) {
        SleepOption.OFF -> "Off"
        SleepOption.END_OF_ITEM -> "End"
        else -> "${((remainingMs ?: 0L) + 59_999L) / 60_000L} min"
    }
}
