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

    /** From here on a card's colour is a loud one (of 255 between its strongest and its weakest part); that much of the rest stays. */
    private const val LOUD = 72.0
    private const val KEPT = 0.2

    /** A loud [color] calmer: nearer to the grey that is as light, so text on it reads as well as before. Others stay as they are. */
    private fun calm(color: Int): Int {
        val p = parts(color)
        val spread = p.max() - p.min()
        if (spread <= LOUD) return color
        val y = luminance(p)
        val grey = 255 * (if (y <= 0.0031308) 12.92 * y else 1.055 * y.pow(1 / 2.4) - 0.055)
        val k = (LOUD + (spread - LOUD) * KEPT) / spread
        return p.fold(0) { acc, v -> (acc shl 8) or (grey + (v - grey) * k).roundToInt().coerceIn(0, 255) }
    }

    /** Cells a side: 120, 240 and 480 px pictures divide evenly. */
    private const val CELLS = 40
    /** How far apart two colours count as one (of 255 a part). */
    private const val NEAR = 60.0
    /** Still a colour, if a quiet one (of 255 between its strongest and its weakest part). */
    private const val COLORED = 4.0

    /**
     * The colour for a whole card of the cover [px] (0xRRGGBB, [w] x [h]; its middle square): the one that is still a
     * colour once it is dark enough for text, and much of the cover, above all of where the cover melts into the card.
     * (Gold only darkens to brown: the teal beside it is it.) A loud one is calmed: it fills the card. No boxes of colours: the same picture from another
     * decoder gives the same.
     */
    fun card(px: IntArray, w: Int, h: Int): Int {
        val side = min(w, h)
        val dx = (w - side) / 2
        val dy = (h - side) / 2
        fun cut(i: Int) = i * side / CELLS
        val cells = CELLS * CELLS
        val r = DoubleArray(cells)
        val g = DoubleArray(cells)
        val b = DoubleArray(cells)
        val weight = DoubleArray(cells)
        for (y in 0 until CELLS) for (x in 0 until CELLS) {
            val i = y * CELLS + x
            val xs = cut(x) until max(cut(x) + 1, cut(x + 1))
            val ys = cut(y) until max(cut(y) + 1, cut(y + 1))
            for (j in ys) for (k in xs) { val c = px[(j + dy) * w + k + dx]; r[i] += (c shr 16 and 255).toDouble(); g[i] += (c shr 8 and 255).toDouble(); b[i] += (c and 255).toDouble() }
            val n = xs.count() * ys.count()
            r[i] /= n.toDouble(); g[i] /= n.toDouble(); b[i] /= n.toDouble()
            // (the card shows the middle of the cover's height; it melts from 40 % of its width on)
            weight[i] = (0.1 + 0.9 * ((x - 15) / 12.0).coerceIn(0.0, 1.0)) * (if (y < 8 || y > 31) 0.4 else 1.0)
        }
        val all = weight.sum()
        var best: Int? = null
        var most = COLORED
        var main = 0
        var mass = 0.0
        for (y in 0 until CELLS step 2) for (x in 0 until CELLS step 2) { // (a quarter of them is enough to find it)
            val c = y * CELLS + x
            var n = 0.0
            val mean = DoubleArray(3)
            for (o in 0 until cells) {
                val k = weight[o] * (1 - ((r[o] - r[c]) * (r[o] - r[c]) + (g[o] - g[c]) * (g[o] - g[c]) + (b[o] - b[c]) * (b[o] - b[c])) / (NEAR * NEAR))
                if (k > 0) { n += k; mean[0] += k * r[o]; mean[1] += k * g[o]; mean[2] += k * b[o] }
            }
            for (i in 0..2) mean[i] /= n
            val color = mean.fold(0) { acc, v -> (acc shl 8) or v.roundToInt() }
            if (n > mass + 1e-6) { mass = n; main = color }
            if (n < all * 0.02) continue
            val dark = tame(color, CARD)
            val p = parts(dark)
            val score = (p.max() - p.min()) * sqrt(n / all) * (0.4 + 0.6 * p.max() / max(1.0, mean.max()))
            if (score > most + 1e-6) { most = score; best = dark }
        }
        val tone = best ?: tame(main, CARD)
        val top = parts(tone).max()
        return if (top < 16) 0x242830 else if (top < 64) scaled(tone, 64 / top) else calm(tone)
    }
}
