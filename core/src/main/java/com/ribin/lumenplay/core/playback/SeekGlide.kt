package com.ribin.lumenplay.core.playback

import kotlin.math.abs

/**
 * Where the player's bar is drawn while it catches up with a seek. A seek moves the real position
 * at once (the times and the server see that one); the bar glides there in [GLIDE_MS], easing out.
 * What is animated is the distance still to go, not the position: playback, a held key or the
 * next press move the target underneath and the bar stays one continuous movement.
 *
 * Only a seek glides: a jump of at least [JUMP_MS] within [WINDOW_MS] of [seeked]. Everything
 * else (opening, resuming, another title, a correction out of the blue) is shown at once.
 * Port: tv/web/src/seekGlide.ts; cases: spec/cases/seek-glide.json.
 */
class SeekGlide {
    private var target = 0L
    private var scale: Long? = null
    private var behind = 0.0
    private var since = 0L
    private var seekedAt: Long? = null

    /** The user (or the group, Skip intro …) moved the position, or is about to. */
    fun seeked(now: Long) { seekedAt = now }

    /**
     * The position is [posMs] now. [scale]: what the bar stands for (the duration, a programme);
     * another one = at once. [follow]: a held key moves it every frame (no glide of its own; one
     * under way runs out on top). [still]: no animation (lightweight mode, reduced motion, a finger).
     */
    fun place(posMs: Long, scale: Long, now: Long, follow: Boolean = false, still: Boolean = false) {
        if (still || this.scale != scale) behind = 0.0
        else if (!follow && abs(posMs - target) >= JUMP_MS) {
            val from = at(now)
            behind = if (seekedAt?.let { now - it <= WINDOW_MS } == true) posMs - from else 0.0
            since = now
        }
        target = posMs
        this.scale = scale
    }

    /** Where to draw the bar, in ms. */
    fun at(now: Long): Double {
        if (!moving(now)) return target.toDouble()
        val left = 1.0 - (now - since).coerceAtLeast(0L).toDouble() / GLIDE_MS
        return target - behind * left * left * left
    }

    fun moving(now: Long): Boolean = behind != 0.0 && now - since < GLIDE_MS

    /** The bar was away: the next [place] is shown at once. */
    fun reset() { scale = null }

    companion object {
        const val GLIDE_MS = 180L
        const val JUMP_MS = 750L
        const val WINDOW_MS = 8_000L
    }
}
