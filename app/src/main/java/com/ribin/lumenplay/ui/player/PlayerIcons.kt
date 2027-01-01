package com.ribin.lumenplay.ui.player

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.ribin.lumenplay.ui.components.drawPeople

/** Player glyphs, drawn from the mock's 24×24 SVG paths (no icon fonts / vector assets). */
enum class PlayerGlyph { PLAY, PAUSE, SKIP_BACK, SKIP_FWD, AUDIO, SUBTITLES, CHECK, NEXT, MOON, SEARCH, SPEED, CLOCK, MINUS, PLUS, PEOPLE, QUALITY }

/** Quality: two sliders (24-unit square). */
fun DrawScope.drawSliders(c: Color) {
    val s = size.width / 24f
    val st = Stroke(2.2f * s, cap = StrokeCap.Round)
    fun line(x0: Float, x1: Float, y: Float) = drawLine(c, Offset(x0 * s, y * s), Offset(x1 * s, y * s), st.width, StrokeCap.Round)
    line(3.5f, 11f, 7.5f); line(17f, 20.5f, 7.5f)
    line(3.5f, 7f, 16.5f); line(13f, 20.5f, 16.5f)
    drawCircle(c, 3f * s, Offset(14f * s, 7.5f * s), style = st)
    drawCircle(c, 3f * s, Offset(10f * s, 16.5f * s), style = st)
}

fun DrawScope.drawGlyph(g: PlayerGlyph, c: Color) {
    val s = size.width / 24f
    val line = Stroke(2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (g) {
        PlayerGlyph.PLAY -> drawPath(Path().apply { moveTo(7.5f * s, 4.5f * s); lineTo(7.5f * s, 19.5f * s); lineTo(19.5f * s, 12f * s); close() }, c)
        PlayerGlyph.PAUSE -> {
            drawRoundRect(c, Offset(6f * s, 4.5f * s), Size(4f * s, 15f * s), CornerRadius(1.2f * s))
            drawRoundRect(c, Offset(14f * s, 4.5f * s), Size(4f * s, 15f * s), CornerRadius(1.2f * s))
        }
        // "M4 12a8 8 0 1 0 2.4-5.7" + "M4 4.5v4.5h4.5"
        PlayerGlyph.SKIP_BACK -> {
            drawArc(c, 225f, 315f, false, Offset(4f * s, 4f * s), Size(16f * s, 16f * s), style = line)
            drawPath(Path().apply { moveTo(4f * s, 4.5f * s); lineTo(4f * s, 9f * s); lineTo(8.5f * s, 9f * s) }, c, style = line)
        }
        PlayerGlyph.SKIP_FWD -> {
            drawArc(c, 0f, 315f, false, Offset(4f * s, 4f * s), Size(16f * s, 16f * s), style = line)
            drawPath(Path().apply { moveTo(20f * s, 4.5f * s); lineTo(20f * s, 9f * s); lineTo(15.5f * s, 9f * s) }, c, style = line)
        }
        // "M4 10v4M8 7v10M12 4v16M16 8v8M20 11v2"
        PlayerGlyph.AUDIO -> {
            val st = Stroke(2.2f * s, cap = StrokeCap.Round)
            listOf(4f to (10f to 14f), 8f to (7f to 17f), 12f to (4f to 20f), 16f to (8f to 16f), 20f to (11f to 13f)).forEach { (x, y) ->
                drawLine(c, Offset(x * s, y.first * s), Offset(x * s, y.second * s), st.width, StrokeCap.Round)
            }
        }
        // rect 3,5 18×14 r3 + "M7 11h4M13 11h4M7 15h7"
        PlayerGlyph.SUBTITLES -> {
            val st = Stroke(2.2f * s, cap = StrokeCap.Round)
            drawRoundRect(c, Offset(3f * s, 5f * s), Size(18f * s, 14f * s), CornerRadius(3f * s), style = st)
            drawLine(c, Offset(7f * s, 11f * s), Offset(11f * s, 11f * s), st.width, StrokeCap.Round)
            drawLine(c, Offset(13f * s, 11f * s), Offset(17f * s, 11f * s), st.width, StrokeCap.Round)
            drawLine(c, Offset(7f * s, 15f * s), Offset(14f * s, 15f * s), st.width, StrokeCap.Round)
        }
        PlayerGlyph.CHECK -> drawPath(
            Path().apply { moveTo(4.5f * s, 12.5f * s); lineTo(9f * s, 17f * s); lineTo(19.5f * s, 6.5f * s) }, c,
            style = Stroke(2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        PlayerGlyph.PEOPLE -> drawPeople(c)
        PlayerGlyph.QUALITY -> drawSliders(c)
        // crescent: a disc with an offset disc cut out
        PlayerGlyph.MOON -> {
            val disc = Path().apply { addOval(Rect(Offset(12f * s, 12.5f * s), 8.5f * s)) }
            val cut = Path().apply { addOval(Rect(Offset(17.5f * s, 7.5f * s), 7f * s)) }
            drawPath(Path.combine(PathOperation.Difference, disc, cut), c)
        }
        // a dial open at the bottom (r 8.5) + its needle, "M12 12L15.5 8.5"
        PlayerGlyph.SPEED -> {
            val st = Stroke(2.2f * s, cap = StrokeCap.Round)
            drawArc(c, 135f, 270f, false, Offset(3.5f * s, 3.5f * s), Size(17f * s, 17f * s), style = st)
            drawLine(c, Offset(12f * s, 12f * s), Offset(15.5f * s, 8.5f * s), st.width, StrokeCap.Round)
        }
        // circle c(10.5,10.5) r6.5 + "M15.5 15.5l4.5 4.5"
        PlayerGlyph.SEARCH -> {
            val st = Stroke(2.4f * s, cap = StrokeCap.Round)
            drawCircle(c, 6.5f * s, Offset(10.5f * s, 10.5f * s), style = st)
            drawLine(c, Offset(15.5f * s, 15.5f * s), Offset(20f * s, 20f * s), st.width, StrokeCap.Round)
        }
        // circle c(12,12) r8.5 + "M12 7.5v4.5l3 2"
        PlayerGlyph.CLOCK -> {
            val st = Stroke(2.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawCircle(c, 8.5f * s, Offset(12f * s, 12f * s), style = st)
            drawPath(Path().apply { moveTo(12f * s, 7.5f * s); lineTo(12f * s, 12f * s); lineTo(15f * s, 14f * s) }, c, style = st)
        }
        PlayerGlyph.MINUS -> drawLine(c, Offset(5f * s, 12f * s), Offset(19f * s, 12f * s), 2.6f * s, StrokeCap.Round)
        PlayerGlyph.PLUS -> {
            drawLine(c, Offset(5f * s, 12f * s), Offset(19f * s, 12f * s), 2.6f * s, StrokeCap.Round)
            drawLine(c, Offset(12f * s, 5f * s), Offset(12f * s, 19f * s), 2.6f * s, StrokeCap.Round)
        }
        PlayerGlyph.NEXT -> {
            drawPath(Path().apply { moveTo(5f * s, 5f * s); lineTo(5f * s, 19f * s); lineTo(16f * s, 12f * s); close() }, c)
            drawRoundRect(c, Offset(16.5f * s, 5f * s), Size(2.8f * s, 14f * s), CornerRadius(1f * s))
        }
    }
}
