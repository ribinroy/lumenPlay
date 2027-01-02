package com.ribin.lumenplay.core.music

import kotlin.math.abs
import kotlin.math.sign

/**
 * Music by finger on phones: the cover on Now playing swiped to another song, and the now-playing bar
 * pulled up into Now playing. Distances in dp, speeds in dp per ms; right and down are positive. Pure; the
 * same rules as the web app's `music/swipes.ts` (spec/cases/phone-swipes.json).
 */
object PhoneSwipes {
    /** A finger may shake this much and still tap. */
    const val SLOP = 10f
    /** At the window's sides the system's back gesture begins. */
    const val EDGE = 24f
    /** A flick is this quick, and has gone at least this far. */
    private const val FLICK = 0.4f
    private const val FLICK_MIN = 24f
    private const val COVER_SHARE = 0.35f
    /** As far as Now playing has to be pulled down to close. */
    const val PULL = 110f

    enum class Axis { X, Y }

    /** What a finger that moved by ([dx], [dy]) is doing; null = nothing yet. */
    fun axis(dx: Float, dy: Float): Axis? = if (dx * dx + dy * dy < SLOP * SLOP) null else if (abs(dx) >= abs(dy)) Axis.X else Axis.Y

    fun atEdge(x: Float, window: Float): Boolean = x < EDGE || x > window - EDGE

    /** The place in [q] a swipe leads to ([dir]: 1 = next, -1 = previous, whatever has played of this one); null = there is no other song that way. */
    fun neighbour(q: PlayQueue, dir: Int): Int? = (if (dir > 0) q.nextAt(false) else q.prevAt())?.takeIf { it != q.at }

    private fun flicked(d: Float, speed: Float) = abs(d) >= FLICK_MIN && sign(d) == sign(speed)

    /** The cover, [width] wide, is let go after the finger went [dx]: 1 = next, -1 = previous, 0 = it springs back. */
    fun cover(dx: Float, speed: Float, width: Float, next: Boolean, prev: Boolean): Int {
        val far = if (abs(speed) >= FLICK) flicked(dx, speed) else abs(dx) >= width * COVER_SHARE
        return if (!far) 0 else if (dx < 0) (if (next) 1 else 0) else if (prev) -1 else 0
    }

    /** Where the cover is drawn: under the finger, or giving only a little where no song follows. */
    fun pull(offset: Float, width: Float, next: Boolean, prev: Boolean): Float =
        if (if (offset < 0) next else prev) offset else (offset * 0.25f).coerceIn(-width * 0.12f, width * 0.12f)

    /** The bar is let go after the finger went [dy]: Now playing opens. */
    fun opens(dy: Float, speed: Float): Boolean = dy < 0 && if (abs(speed) >= FLICK) flicked(dy, speed) else -dy >= PULL

    /** How far up Now playing is (0..1); [travel]: from the bar to the top. */
    fun follow(dy: Float, travel: Float): Float = if (travel <= 0f) 1f else (-dy / travel).coerceIn(0f, 1f)

    /** How a cover lies on its way, in parts of the way to the next one's place: [x] aside, [y] down; [turn] in degrees. */
    class Lie(val x: Float, val y: Float, val turn: Float, val scale: Float, val alpha: Float)

    /**
     * The covers lie round a large disc that the finger turns, one at its top: [at] = how far this one is from there
     * (0 = it is the cover, 1 / -1 = a neighbour's place, where it is small and gone).
     */
    fun disc(at: Float): Lie {
        val p = at.coerceIn(-1f, 1f)
        // (aside it is where the finger is; the disc gives the rest)
        val r = 1 / kotlin.math.sin(DISC * (Math.PI / 180))
        val a = kotlin.math.asin(p / r)
        val off = kotlin.math.abs(p)
        val t = ((off - 0.1f) / 0.8f).coerceIn(0f, 1f)
        return Lie(p, (r * (1 - kotlin.math.cos(a))).toFloat(), (a * (180 / Math.PI)).toFloat(), 1f - 0.4f * off, 1f - t * t * (3 - 2 * t))
    }
    private const val DISC = 20f
}
