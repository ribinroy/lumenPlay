package com.ribin.lumenplay.core.music

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Text stays readable whatever the cover: a cover's colour is only used as dark as the small grey text
 * over it needs (WCAG: 4.5 to 1). Colours are 0xRRGGBB. Web port: tv/web/src/music/contrast.ts;
 * shared cases: spec/cases/music-contrast.json.
 */
object CoverContrast {
    /** Where a cover's colour lies: how strong at most, on what, and the white haze a panel adds above it. */
    data class Ground(val alpha: Double, val under: Int, val haze: Double)

    /** The page's glow at its heart, under the queue's panel. */
    val GLOW = Ground(0.55, 0x05070D, 0.05)

    /** The now-playing bar's left end. */
    val BAR = Ground(0.4, 0x20242C, 0.0)

    /** A card that is the cover's colour all over. */
    val CARD = Ground(1.0, 0, 0.0)

    /** The faintest small text on these (LumenColors.Muted). */
    const val FAINT = 0xAEB6C4
    private const val NEEDED = 4.6

    private fun parts(c: Int) = doubleArrayOf((c shr 16 and 255).toDouble(), (c shr 8 and 255).toDouble(), (c and 255).toDouble())
    private fun over(top: DoubleArray, alpha: Double, under: DoubleArray) = DoubleArray(3) { top[it] * alpha + under[it] * (1 - alpha) }

    private fun luminance(c: DoubleArray): Double {
        val l = c.map { v -> (v / 255).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) } }
        return 0.2126 * l[0] + 0.7152 * l[1] + 0.0722 * l[2]
    }

    private fun contrast(a: DoubleArray, b: DoubleArray): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    /** How FAINT text reads over [color] on [g]. */
    fun onGround(color: Int, g: Ground): Double =
        contrast(parts(FAINT), over(doubleArrayOf(255.0, 255.0, 255.0), g.haze, over(parts(color), g.alpha, parts(g.under))))

    private fun scaled(c: Int, k: Double): Int = parts(c).fold(0) { acc, v -> (acc shl 8) or (v * k).roundToInt().coerceIn(0, 255) }

    /** [color], darkened in its own hue as far as FAINT needs it on [g]; as it is when it is dark enough. */
    fun tame(color: Int, g: Ground): Int {
        val rgb = color and 0xFFFFFF
        if (onGround(rgb, g) >= NEEDED) return rgb
        var lo = 0.0
        var hi = 1.0
        repeat(12) { val k = (lo + hi) / 2; if (onGround(scaled(rgb, k), g) >= NEEDED) lo = k else hi = k }
        return scaled(rgb, lo)
    }

    /** Still a colour, if a quiet one (of 255 between its strongest and its weakest part). */
    private const val COLORED = 4.0

    /**
     * The colour for a whole card, of a cover's main ones (each with how many points it has): the one that is still a
     * colour once it is dark enough for text, and much of the cover. (Gold only darkens to brown: the teal beside it is it.)
     */
    fun card(colors: List<Pair<Int, Int>>): Int {
        val all = colors.sumOf { it.second }.coerceAtLeast(1).toDouble()
        var best: Int? = null
        var most = COLORED
        for ((c, n) in colors) {
            if (n < all * 0.02) continue
            val dark = tame(c, CARD)
            val p = parts(dark)
            val score = (p.max() - p.min()) * sqrt(n / all) * (0.4 + 0.6 * p.max() / max(1.0, parts(c).max()))
            if (score > most) { most = score; best = dark }
        }
        val tone = best ?: tame(colors.maxByOrNull { it.second }?.first ?: 0, CARD)
        val top = parts(tone).max()
        return if (top < 16) 0x242830 else if (top < 64) scaled(tone, 64 / top) else tone
    }
}
