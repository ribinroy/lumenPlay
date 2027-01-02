package com.ribin.lumenplay.ui.phone

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The touch player's gesture maths (as the usual phone video players do it), pure so it is
 * JVM-tested: double-tap a side to skip, swipe across to scrub, swipe up / down on the right
 * for volume and on the left for brightness, pinch for fill / fit.
 */
object PlayerGestures {
    /** What a one-finger drag does, decided once it passes the touch slop. */
    enum class Drag { SCRUB, VOLUME, BRIGHTNESS }

    /** A full-width swipe moves this far (a short title: its whole length). */
    const val SCRUB_FULL_WIDTH_MS = 120_000L

    /** A swipe over this share of the screen height covers the whole volume / brightness range. */
    const val LEVEL_FULL_HEIGHT = 0.7f

    /** Pinch ratios that switch to fill / back to fit. */
    const val PINCH_FILL = 1.12f
    const val PINCH_FIT = 0.89f

    /** Which side a double-tap at [x] skips: -1 back (left third), +1 forward (right third), 0 the middle. */
    fun doubleTapSide(x: Float, width: Float): Int = when {
        width <= 0f -> 0
        x < width / 3f -> -1
        x > width * 2f / 3f -> 1
        else -> 0
    }

    /**
     * Where a double-tap on [side] lands: back [backSec] / forward [fwdSec] from [positionMs],
     * kept inside the title (the last second excluded, as the player's own seek).
     */
    fun doubleTapTarget(positionMs: Long, durationMs: Long, side: Int, backSec: Int, fwdSec: Int): Long {
        val t = positionMs + if (side < 0) -backSec * 1000L else if (side > 0) fwdSec * 1000L else 0L
        return clampPosition(t, durationMs)
    }

    /** The drag kind for a movement of ([dx], [dy]) that started at [startX] on a [width] wide screen. */
    fun dragKind(dx: Float, dy: Float, startX: Float, width: Float): Drag = when {
        abs(dx) >= abs(dy) -> Drag.SCRUB
        startX >= width / 2f -> Drag.VOLUME
        else -> Drag.BRIGHTNESS
    }

    /** The scrub target for a swipe of [dx] px across a [width] px screen, from [startMs]. */
    fun scrubTarget(startMs: Long, dx: Float, width: Float, durationMs: Long): Long {
        if (width <= 0f) return clampPosition(startMs, durationMs)
        val span = if (durationMs > 0) minOf(SCRUB_FULL_WIDTH_MS, durationMs) else SCRUB_FULL_WIDTH_MS
        return clampPosition(startMs + (dx / width * span).toLong(), durationMs)
    }

    /** A level (0..1) after a vertical swipe of [dy] px (up = negative = louder / brighter). */
    fun level(start: Float, dy: Float, height: Float): Float {
        if (height <= 0f) return start.coerceIn(0f, 1f)
        return (start - dy / (height * LEVEL_FULL_HEIGHT)).coerceIn(0f, 1f)
    }

    /** A 0..1 level as a stream volume step out of [max]. */
    fun volumeStep(level: Float, max: Int): Int = (level.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)

    /** Pinch: true = fill, false = fit, null = no change yet, for a finger-distance [ratio]. */
    fun pinch(ratio: Float, filled: Boolean): Boolean? = when {
        !filled && ratio >= PINCH_FILL -> true
        filled && ratio <= PINCH_FIT -> false
        else -> null
    }

    /** "+10 s" / "−30 s": repeated double-taps on one side add up. */
    fun skipLabel(side: Int, totalSec: Int): String = (if (side < 0) "−" else "+") + "$totalSec s"

    fun clampPosition(t: Long, durationMs: Long): Long =
        if (durationMs > 0) t.coerceIn(0L, (durationMs - 1_000L).coerceAtLeast(0L)) else t.coerceAtLeast(0L)
}
