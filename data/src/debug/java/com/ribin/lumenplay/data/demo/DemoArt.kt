package com.ribin.lumenplay.data.demo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.asImage
import coil3.toAndroidUri
import coil3.decode.DataSource
import coil3.fetch.ImageFetchResult
import coil3.fetch.Fetcher
import coil3.request.Options
import com.ribin.lumenplay.data.R
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Debug demo mode's artwork: every poster, backdrop, episode still and portrait is drawn on
 * the device from the title's name (abstract gradients, shapes and type) — no network, no
 * real artwork. Served to Coil for the fake servers' URLs by [Factory].
 */
internal object DemoArt {

    /** Coil fetcher for `http://media.local…/demo/<kind>/<slug>` (demo mode only). */
    class Factory(private val context: Context) : Fetcher.Factory<CoilUri> {
        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            // Coil 3 hands over its own Uri type
            val u: Uri = data.toAndroidUri()
            if (!DemoMode.active || u.host != DemoCatalog.HOST) return null
            // Plex: the art path rides in the transcoder's `url` parameter; Jellyfin: the path itself
            val path = u.getQueryParameter("url") ?: u.path ?: return null
            val parts = path.substringAfter("/demo/", "").split('/')
            if (parts.size < 2) return null
            val w = (u.getQueryParameter("width") ?: u.getQueryParameter("maxWidth"))?.toIntOrNull() ?: 600
            val h = (u.getQueryParameter("height") ?: u.getQueryParameter("maxHeight"))?.toIntOrNull() ?: 900
            return Fetcher {
                val bmp = render(context, parts[0], parts[1], w, h)
                ImageFetchResult(bmp.asImage(), isSampled = false, dataSource = DataSource.MEMORY)
            }
        }
    }

    private class Palette(val deep: Int, val mid: Int, val accent: Int, val light: Int)

    private val PALETTES = listOf(
        Palette(0xFF0B1F2A.toInt(), 0xFF13505B.toInt(), 0xFFE07A3F.toInt(), 0xFFF6C28B.toInt()), // teal / ember
        Palette(0xFF140F2D.toInt(), 0xFF3B1E54.toInt(), 0xFFD9527A.toInt(), 0xFFF7B267.toInt()), // violet dusk
        Palette(0xFF0E1A14.toInt(), 0xFF24453A.toInt(), 0xFF8FB996.toInt(), 0xFFEAD7A4.toInt()), // forest
        Palette(0xFF06141F.toInt(), 0xFF0E3B5C.toInt(), 0xFF3FA7D6.toInt(), 0xFFCDEDF6.toInt()), // ocean
        Palette(0xFF120709.toInt(), 0xFF4A0F17.toInt(), 0xFFC0392B.toInt(), 0xFFF5D0C5.toInt()), // crimson
        Palette(0xFF1A1208.toInt(), 0xFF5C3A12.toInt(), 0xFFD98E32.toInt(), 0xFFF9E0AE.toInt()), // desert gold
        Palette(0xFF0A1320.toInt(), 0xFF2A4466.toInt(), 0xFF9CC3E6.toInt(), 0xFFF2F6FA.toInt()), // ice
        Palette(0xFF0A0716.toInt(), 0xFF2B0F4C.toInt(), 0xFFFF3CAC.toInt(), 0xFF2BD2FF.toInt()), // neon
        Palette(0xFF120C0A.toInt(), 0xFF3D2418.toInt(), 0xFFB8673C.toInt(), 0xFFF0C9A0.toInt()), // copper
        Palette(0xFF06171A.toInt(), 0xFF0F4C4C.toInt(), 0xFF2EC4B6.toInt(), 0xFFE0FBFC.toInt()), // jade
    )

    private enum class Motif { HORIZON, ORBS, ARCS, MONOLITH, WAVES, PLANET }

    internal fun hash(s: String): Int {
        var h = 1125899907
        s.forEach { h = 31 * h + it.code }
        return h and 0x7FFFFFFF
    }

    /** Title shown on a poster, from the slug's catalogue entry (falls back to the slug). */
    private fun titleOf(slug: String): Pair<String, String?> {
        DemoRequests.titleOf(slug)?.let { return it }
        val all = DemoCatalog.data.values.flatMap { it.all }
        val t = all.firstOrNull { it.poster?.path?.endsWith("/$slug") == true }
        return (t?.title ?: slug.replace('-', ' ')) to t?.year?.toString()
    }

    fun render(ctx: Context, kind: String, slug: String, reqW: Int, reqH: Int): Bitmap {
        if (kind == "logo") return logo(ctx, slug, reqW, reqH)
        if (kind == "cover") return DemoCovers.draw(slug, min(reqW, reqH).coerceIn(32, 720))
        if (kind == "channel") return DemoLive.logo(slug, reqW, reqH)
        val (aw, ah) = when (kind) {
            "poster" -> 2f to 3f
            "person" -> 1f to 1f
            else -> 16f to 9f
        }
        // fit the art's own aspect inside the requested box (capped: a full-screen backdrop at most)
        val box = min(reqW / aw, reqH / ah)
        val w = (aw * box).toInt().coerceIn(32, 1920)
        val h = (ah * box).toInt().coerceIn(32, 1920)
        val base = if (kind == "still") slug.substringBeforeLast('-').substringBeforeLast('-') else slug
        val seed = hash(base)
        val rnd = Random(hash(slug))
        val pal = PALETTES[seed % PALETTES.size]
        val motif = Motif.entries[(seed / PALETTES.size) % Motif.entries.size]
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (kind == "person") { portrait(c, w, h, pal, rnd); return bmp }
        scene(c, w.toFloat(), h.toFloat(), pal, if (kind == "still") Motif.entries[((seed xor hash(slug)) and 0x7FFFFFFF) % Motif.entries.size] else motif, rnd, poster = kind == "poster")
        vignette(c, w.toFloat(), h.toFloat(), if (kind == "poster") 0.55f else 0.35f)
        if (kind == "poster") typeset(ctx, c, w.toFloat(), h.toFloat(), pal, slug, seed)
        return bmp
    }

    // ------------------------------------------------------------------ scenes

    private fun scene(c: Canvas, w: Float, h: Float, p: Palette, motif: Motif, rnd: Random, poster: Boolean) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // poster scenes sit in the upper two thirds (type below); wide art uses the full frame
        val horizonY = if (poster) h * 0.74f else h * (0.55f + rnd.nextFloat() * 0.12f)
        when (motif) {
            Motif.HORIZON -> {
                paint.shader = LinearGradient(0f, 0f, 0f, horizonY, intArrayOf(p.deep, p.mid, blend(p.accent, p.mid, 0.4f)), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, paint)
                val sx = w * (0.3f + rnd.nextFloat() * 0.4f)
                val r = min(w, h) * (if (poster) 0.16f else 0.12f)
                glow(c, sx, horizonY - r * 0.6f, r * 3.2f, p.light, 0.45f)
                paint.shader = null; paint.color = p.light
                c.drawCircle(sx, horizonY - r * 0.6f, r, paint)
                for (layer in 0 until 4) {
                    val t = layer / 3f
                    val col = blend(blend(p.mid, p.deep, 0.35f + 0.65f * t), Color.BLACK, t * 0.5f)
                    ridge(c, w, h, horizonY - h * 0.06f + layer * h * 0.07f, h * (0.10f - layer * 0.015f), col, rnd)
                }
            }
            Motif.ORBS -> {
                c.drawColor(p.deep)
                repeat(5) { i ->
                    val col = listOf(p.accent, p.mid, p.light, p.accent, p.mid)[i]
                    glow(c, w * rnd.nextFloat(), h * (0.1f + rnd.nextFloat() * 0.6f), max(w, h) * (0.25f + rnd.nextFloat() * 0.3f), col, 0.55f - i * 0.06f)
                }
                paint.style = Paint.Style.STROKE; paint.strokeWidth = max(1f, w * 0.004f)
                val cx = w * 0.5f; val cy = if (poster) h * 0.7f else h * 0.38f
                for (k in 1..6) { paint.color = withAlpha(p.light, 0.18f - k * 0.02f); c.drawCircle(cx, cy, min(w, h) * 0.08f * k, paint) }
            }
            Motif.ARCS -> {
                paint.shader = LinearGradient(0f, 0f, w, h, p.mid, p.deep, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, paint); paint.shader = null
                val cx = if (rnd.nextBoolean()) w * 1.05f else -w * 0.05f
                val cy = h * 0.15f
                paint.style = Paint.Style.STROKE
                for (k in 1..14) {
                    paint.strokeWidth = max(w, h) * (0.008f + (k % 3) * 0.006f)
                    paint.color = withAlpha(if (k % 2 == 0) p.accent else p.light, 0.55f - k * 0.03f)
                    c.drawCircle(cx, cy, max(w, h) * 0.07f * k, paint)
                }
                paint.style = Paint.Style.FILL; paint.color = p.light
                c.drawCircle(w * (0.25f + rnd.nextFloat() * 0.5f), h * (if (poster) 0.7f else 0.42f), min(w, h) * 0.035f, paint)
            }
            Motif.MONOLITH -> {
                paint.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(p.deep, p.mid, p.deep), null, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, paint)
                glow(c, w * 0.5f, horizonY, w * 0.9f, p.accent, 0.4f)
                val bw = w * (if (poster) 0.16f else 0.07f)
                val bh = h * (if (poster) 0.24f else 0.55f)
                val x0 = w * (0.42f + rnd.nextFloat() * 0.1f)
                paint.shader = LinearGradient(x0, horizonY - bh, x0 + bw, horizonY, p.light, p.accent, Shader.TileMode.CLAMP)
                c.drawRect(x0, horizonY - bh, x0 + bw, horizonY, paint)
                paint.shader = LinearGradient(0f, horizonY, 0f, h, withAlpha(p.accent, 0.35f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                val shadow = Path().apply { moveTo(x0, horizonY); lineTo(x0 + bw, horizonY); lineTo(x0 + bw * 4f, h); lineTo(x0 - bw * 1.5f, h); close() }
                c.drawPath(shadow, paint)
                paint.shader = null; paint.color = withAlpha(p.light, 0.5f); paint.strokeWidth = max(1f, h * 0.003f)
                c.drawLine(0f, horizonY, w, horizonY, paint)
            }
            Motif.WAVES -> {
                paint.shader = LinearGradient(0f, 0f, 0f, h, p.mid, p.deep, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, h, paint)
                glow(c, w * 0.7f, h * 0.2f, w * 0.6f, p.light, 0.35f)
                for (k in 0 until 7) {
                    val y = horizonY - h * 0.08f + k * h * 0.06f
                    val amp = h * (0.02f + rnd.nextFloat() * 0.025f)
                    val ph = rnd.nextFloat() * 6f
                    val path = Path().apply {
                        moveTo(0f, h); lineTo(0f, y)
                        var x = 0f
                        while (x <= w) { lineTo(x, y + amp * sin(x / w * 2 * PI * 1.6 + ph).toFloat()); x += w / 48f }
                        lineTo(w, h); close()
                    }
                    paint.shader = LinearGradient(0f, y - amp, 0f, h, blend(p.accent, p.mid, k / 7f), p.deep, Shader.TileMode.CLAMP)
                    c.drawPath(path, paint)
                }
            }
            Motif.PLANET -> {
                c.drawColor(p.deep)
                paint.color = p.light
                repeat((w * h / 9000f).toInt().coerceAtMost(500)) {
                    paint.alpha = (40 + rnd.nextInt(170))
                    c.drawCircle(w * rnd.nextFloat(), h * rnd.nextFloat(), max(0.6f, w * 0.0018f * rnd.nextFloat() * 2f), paint)
                }
                val r = min(w, h) * (if (poster) 0.24f else 0.34f)
                val cx = w * (if (poster) 0.5f else 0.66f); val cy = if (poster) h * 0.7f else h * 0.55f
                glow(c, cx, cy, r * 1.8f, p.accent, 0.35f)
                paint.alpha = 255
                paint.shader = RadialGradient(cx - r * 0.45f, cy - r * 0.45f, r * 1.6f, intArrayOf(p.light, p.accent, p.mid, p.deep), floatArrayOf(0f, 0.25f, 0.6f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(cx, cy, r, paint)
                paint.shader = null; paint.style = Paint.Style.STROKE; paint.strokeWidth = max(1f, r * 0.03f)
                paint.color = withAlpha(p.light, 0.45f)
                c.save(); c.rotate(-18f, cx, cy)
                c.drawOval(cx - r * 1.7f, cy - r * 0.28f, cx + r * 1.7f, cy + r * 0.28f, paint)
                c.restore()
            }
        }
    }

    private fun ridge(c: Canvas, w: Float, h: Float, baseY: Float, amp: Float, color: Int, rnd: Random) {
        val n = 9
        val ys = FloatArray(n + 1) { baseY - amp * rnd.nextFloat() }
        val path = Path().apply {
            moveTo(0f, h); lineTo(0f, ys[0])
            for (i in 1..n) {
                val x0 = w * (i - 1) / n; val x1 = w * i / n
                quadTo((x0 + x1) / 2f, ys[i] - amp * 0.6f * rnd.nextFloat(), x1, ys[i])
            }
            lineTo(w, h); close()
        }
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun glow(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(x, y, max(1f, r), intArrayOf(withAlpha(color, alpha), withAlpha(color, alpha * 0.35f), Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
    }

    private fun vignette(c: Canvas, w: Float, h: Float, strength: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(w / 2, h * 0.45f, max(w, h) * 0.85f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, withAlpha(Color.BLACK, strength)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
    }

    /** Poster type: title (fitted, up to three lines), a rule and the year, under a dark head. */
    private fun typeset(ctx: Context, c: Canvas, w: Float, h: Float, p: Palette, slug: String, seed: Int) {
        val (title, year) = titleOf(slug)
        // type in the upper middle: the apps draw badges over the card's top and their own
        // title over its bottom edge
        val band = Paint().apply {
            shader = LinearGradient(0f, h * 0.08f, 0f, h * 0.58f, intArrayOf(Color.TRANSPARENT, withAlpha(p.deep, 0.7f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, h * 0.08f, w, h * 0.58f, band)
        val serif = seed % 2 == 0
        val face = if (serif) Typeface.create(Typeface.SERIF, Typeface.BOLD)
        else ResourcesCompat.getFont(ctx, R.font.manrope_extrabold) ?: Typeface.DEFAULT_BOLD
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            color = p.light
            letterSpacing = if (serif) 0.02f else 0.12f
            setShadowLayer(w * 0.02f, 0f, w * 0.006f, withAlpha(Color.BLACK, 0.6f))
        }
        val text = if (serif) title else title.uppercase()
        val maxW = (w * 0.8f).toInt()
        var size = w * (if (serif) 0.13f else 0.105f)
        var layout: StaticLayout
        while (true) {
            tp.textSize = size
            layout = StaticLayout.Builder.obtain(text, 0, text.length, tp, maxW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setLineSpacing(0f, 0.92f).setIncludePad(false).build()
            val widest = (0 until layout.lineCount).maxOf { layout.getLineWidth(it) }
            if ((layout.lineCount <= 3 && widest <= maxW && layout.height <= h * 0.24f && !brokenWord(layout, text)) || size < w * 0.05f) break
            size *= 0.92f
        }
        val top = h * 0.2f
        val bottom = top + layout.height
        c.save(); c.translate((w - maxW) / 2f, top); layout.draw(c); c.restore()
        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(p.accent, 0.9f); strokeWidth = max(1f, w * 0.006f) }
        c.drawLine(w * 0.42f, bottom + h * 0.025f, w * 0.58f, bottom + h * 0.025f, rule)
        if (year != null) {
            val yp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = ResourcesCompat.getFont(ctx, R.font.manrope_semibold) ?: Typeface.DEFAULT
                textSize = w * 0.045f; color = withAlpha(p.light, 0.8f); letterSpacing = 0.35f; textAlign = Paint.Align.CENTER
            }
            c.drawText(year, w / 2f, bottom + h * 0.075f, yp)
        }
    }

    /**
     * A clear logo: the title set on a TRANSPARENT bitmap cropped to the type (so its aspect is
     * the logo's own), fitted inside [reqW]×[reqH]. Serif titles in the palette's light colour;
     * sans titles upper case, tracked, with an accent rule under them; [DARK_LOGOS] in the deep
     * colour (dark logos exist: the drop shadow must keep them readable). Web: demoArt.ts demoLogo.
     */
    private fun logo(ctx: Context, slug: String, reqW: Int, reqH: Int): Bitmap {
        val seed = hash(slug)
        val pal = PALETTES[seed % PALETTES.size]
        val title = titleOf(slug).first
        val serif = seed % 2 == 0
        val text = if (serif) title else title.uppercase()
        val boxW = reqW.coerceIn(32, 1920).toFloat()
        val boxH = reqH.coerceIn(16, 1080).toFloat()
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (serif) Typeface.create(Typeface.SERIF, Typeface.BOLD)
            else ResourcesCompat.getFont(ctx, R.font.manrope_extrabold) ?: Typeface.DEFAULT_BOLD
            letterSpacing = if (serif) 0f else 0.12f
            color = if (slug in DARK_LOGOS) pal.deep else pal.light
        }
        // type height: the glyphs fill ~80 % of the box (the rule takes the rest under sans titles)
        val lineK = if (serif) 1.25f else 1.45f
        var size = boxH / lineK
        tp.textSize = size
        val natural = tp.measureText(text)
        if (natural > boxW) { size *= boxW / natural; tp.textSize = size }
        val w = tp.measureText(text).toInt().coerceAtLeast(8)
        val h = (size * lineK).toInt().coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawText(text, 0f, size * 1.0f, tp)
        if (!serif) {
            val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.accent; strokeWidth = max(1f, size * 0.08f) }
            c.drawLine(w * 0.02f, size * 1.25f, w * 0.34f, size * 1.25f, rule)
        }
        return bmp
    }

    /** Demo titles whose logo is dark (deep palette colour) instead of light. */
    private val DARK_LOGOS = setOf("cobalt-summer")

    /** True if the layout split a word across lines (shrink the type instead). */
    private fun brokenWord(l: StaticLayout, text: String): Boolean =
        (0 until l.lineCount - 1).any { i -> val end = l.getLineEnd(i); end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit() }

    /** Cast portrait: soft backdrop + a simple head-and-shoulders silhouette. */
    private fun portrait(c: Canvas, w: Int, h: Int, p: Palette, rnd: Random) {
        val fw = w.toFloat(); val fh = h.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, fw, fh, p.mid, p.deep, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, paint)
        glow(c, fw * (0.2f + rnd.nextFloat() * 0.6f), fh * 0.25f, fw * 0.8f, p.accent, 0.5f)
        paint.shader = LinearGradient(0f, fh * 0.2f, 0f, fh, blend(p.light, p.mid, 0.55f), blend(p.mid, p.deep, 0.4f), Shader.TileMode.CLAMP)
        c.drawCircle(fw * 0.5f, fh * 0.4f, fw * 0.17f, paint)
        c.drawOval(fw * 0.18f, fh * 0.64f, fw * 0.82f, fh * 1.25f, paint)
    }

    // ------------------------------------------------------------------ colour helpers

    private fun withAlpha(color: Int, a: Float) = Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun blend(a: Int, b: Int, t: Float): Int {
        val u = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) * (1 - u) + Color.red(b) * u).toInt(),
            (Color.green(a) * (1 - u) + Color.green(b) * u).toInt(),
            (Color.blue(a) * (1 - u) + Color.blue(b) * u).toInt(),
        )
    }
}
