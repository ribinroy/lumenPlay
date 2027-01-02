package com.ribin.lumenplay.data.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import androidx.core.graphics.withRotation
import kotlin.math.hypot
import kotlin.math.max
import kotlin.random.Random

/** Demo mode's record covers, drawn from the album's name as on the web (tv/web/src/music/demoArt.ts). No words on them. */
internal object DemoCovers {
    /** ground, second, mark, light */
    private val INKS = listOf(
        listOf("#16213a", "#2f5d8a", "#f2a65a", "#f7ead7"), listOf("#2a1430", "#7c2f5b", "#f2777a", "#ffe3d0"), listOf("#10282a", "#1f6f68", "#e9c46a", "#f4f1de"),
        listOf("#f0e6d6", "#d9663d", "#1f2a44", "#1f2a44"), listOf("#0f1020", "#4a3fa8", "#7fe0d0", "#eceaff"), listOf("#31201a", "#a4532e", "#f0b56a", "#fbead2"),
        listOf("#dfe7e4", "#5b8a8c", "#20363f", "#20363f"), listOf("#1c1c22", "#58606e", "#e4572e", "#f4f4f6"), listOf("#f3d9c4", "#b5485d", "#3a2340", "#3a2340"),
        listOf("#0c2233", "#2b7fa3", "#cfe8f0", "#ffffff"),
    )

    fun draw(slug: String, size: Int): Bitmap {
        val bmp = createBitmap(size, size)
        val c = Canvas(bmp)
        val seed = DemoArt.hash(slug)
        val rnd = Random(seed)
        val (ground, second, mark, light) = INKS[seed % INKS.size].map { it.toColorInt() }
        val s = size.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun r() = rnd.nextFloat()
        fun rect(x: Float, y: Float, w: Float, h: Float, color: Int, a: Float = 1f) { p.color = color; p.alpha = (a * 255).toInt(); c.drawRect(x, y, x + w, y + h, p) }
        fun disc(x: Float, y: Float, rad: Float, color: Int, a: Float = 1f) { p.color = color; p.alpha = (a * 255).toInt(); c.drawCircle(x, y, rad, p) }
        rect(0f, 0f, s, s, ground)
        when (seed / INKS.size % 7) {
            0 -> { // a low sun over bars of water
                c.drawRect(0f, 0f, s, s * 0.62f, Paint().apply { shader = LinearGradient(0f, 0f, 0f, s * 0.62f, ground, second, Shader.TileMode.CLAMP) })
                disc(s * (0.35f + r() * 0.3f), s * 0.5f, s * 0.24f, mark)
                rect(0f, s * 0.62f, s, s, ground)
                for (i in 0 until 7) { val w = s * (0.5f - i * 0.05f); rect((s - w) / 2 + (r() - 0.5f) * s * 0.1f, s * (0.665f + i * 0.045f), w, s * 0.014f, if (i % 2 == 1) second else mark, 0.85f - i * 0.1f) }
            }
            1 -> { // rings off centre
                val x = s * (0.3f + r() * 0.5f)
                val y = s * (0.35f + r() * 0.3f)
                for (i in 9 downTo 1) disc(x, y, s * 0.085f * i, if (i % 3 == 0) mark else if (i % 2 == 1) second else ground)
            }
            2 -> { // quarter-circle tiles
                val t = s / 4
                for (i in 0 until 16) {
                    val x = i % 4 * t
                    val y = i / 4 * t
                    val k = rnd.nextInt(4)
                    rect(x, y, t + 1, t + 1, listOf(ground, second, ground, mark)[rnd.nextInt(4)])
                    p.color = listOf(mark, light, second)[rnd.nextInt(3)]
                    val cx = x + k % 2 * t
                    val cy = y + (if (k > 1) t else 0f)
                    c.drawArc(RectF(cx - t, cy - t, cx + t, cy + t), floatArrayOf(0f, 90f, 270f, 180f)[k], 90f, true, p)
                }
            }
            3 -> { // nested arches, from the bottom corner
                val left = r() < 0.5f
                for (i in 7 downTo 1) disc(if (left) 0f else s, s, s * 0.145f * i, listOf(ground, mark, second, light)[i % 4])
                disc(s * (if (left) 0.76f else 0.24f), s * 0.24f, s * 0.1f, mark)
            }
            4 -> { // one big slab, leaning
                c.withRotation(Math.toDegrees((r() - 0.5) * 1.1).toFloat(), s / 2, s / 2) { rect(s * 0.24f, -s, s * 0.52f, s * 3, second); rect(s * 0.56f, -s, s * 0.12f, s * 3, mark) }
                disc(s * (0.25f + r() * 0.5f), s * 0.34f, s * 0.13f, light)
            }
            5 -> { // a dot field that swells
                val fx = 0.2f + r() * 0.6f
                val fy = 0.2f + r() * 0.5f
                for (y in 0 until 15) for (x in 0 until 15) {
                    val d = hypot((x + 0.5f) / 15 - fx, (y + 0.5f) / 15 - fy)
                    disc((x + 0.5f) / 15 * s, (y + 0.5f) / 15 * s, s * 0.031f * max(0.12f, 1.15f - d * 1.5f), if (d < 0.24f) mark else if (d < 0.5f) light else second)
                }
            }
            else -> { // two overlapping bodies
                disc(s * 0.38f, s * 0.42f, s * 0.28f, second)
                disc(s * 0.62f, s * 0.55f, s * 0.28f, mark, 0.82f)
                rect(s * 0.08f, s * 0.497f, s * 0.84f, s * 0.006f, light)
            }
        }
        return bmp
    }
}
