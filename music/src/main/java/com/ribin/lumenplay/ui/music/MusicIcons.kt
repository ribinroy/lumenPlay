package com.ribin.lumenplay.ui.music

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import com.ribin.lumenplay.ui.components.PlayPause
import com.ribin.lumenplay.ui.components.icon24
import com.ribin.lumenplay.ui.components.in24

/** Music's glyphs, as the web draws them (tv/web/src/music/parts.ts GLYPH). [line]: stroked this wide; else filled. */
enum class MGlyph(path: String?, private val line: Float? = null, extra: String? = null) {
    PLAY("M8 5.3v13.4c0 .9 1 1.5 1.8 1l10.4-6.7c.7-.5.7-1.5 0-2L9.8 4.3C9 3.8 8 4.4 8 5.3Z"),
    PAUSE(null),
    NEXT("M5 6.1v11.8c0 .8.9 1.3 1.6.8l8.4-5.9v5.1a1.2 1.2 0 0 0 1.2 1.2h.6a1.2 1.2 0 0 0 1.2-1.2V6.1a1.2 1.2 0 0 0-1.2-1.2h-.6A1.2 1.2 0 0 0 15 6.1v5.1L6.6 5.3C5.9 4.8 5 5.3 5 6.1Z"),
    PREV("M19 6.1v11.8c0 .8-.9 1.3-1.6.8L9 12.8v5.1a1.2 1.2 0 0 1-1.2 1.2h-.6A1.2 1.2 0 0 1 6 17.9V6.1a1.2 1.2 0 0 1 1.2-1.2h.6A1.2 1.2 0 0 1 9 6.1v5.1l8.4-5.9c.7-.5 1.6 0 1.6.8Z"),
    SHUFFLE("M3 7h3.2c1.7 0 3.2.9 4.1 2.3l3.4 5.4c.9 1.4 2.4 2.3 4.1 2.3H21M18.2 4.2 21 7l-2.8 2.8M21 7h-3.2c-1.3 0-2.5.5-3.4 1.4M3 17h3.2c1.3 0 2.5-.5 3.4-1.4M18.2 14.2 21 17l-2.8 2.8", 2f),
    REPEAT("M4 11V9.5A3.5 3.5 0 0 1 7.5 6H20M17.2 3.2 20 6l-2.8 2.8M20 13v1.5a3.5 3.5 0 0 1-3.5 3.5H4M6.8 20.8 4 18l2.8-2.8", 2f),
    QUEUE("M4 6h16M4 11h9M4 16h6", 2f, "M15 12.5v7l5.5-3.5Z"),
    EXPAND("M5.5 15 12 8.5 18.5 15", 2.3f),
    DOWN("M5.5 9 12 15.5 18.5 9", 2.3f),
    MORE(null),
    NOTE("M9.5 17.5V5.8l9-2v11.7M4.5 17.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0M13.5 15.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0", 1.7f),
    PERSON("M8.2 8.5a3.8 3.8 0 1 0 7.6 0a3.8 3.8 0 1 0-7.6 0M4.8 19.5c1-3.4 3.8-5.2 7.2-5.2s6.2 1.8 7.2 5.2", 1.7f),
    FOLDER("M3.4 7.4c0-1.1.8-1.9 1.9-1.9h3.9l2.2 2.4h7.3c1.1 0 1.9.8 1.9 1.9v7c0 1.1-.8 1.9-1.9 1.9H5.3c-1.1 0-1.9-.8-1.9-1.9Z", 1.7f),
    INTO("M9.5 5.5 16 12l-6.5 6.5", 2.2f),
    WORDS("M5 7h14M5 12h9M5 17h11", 2f),
    GRIP(null),
    STOP(null),
    SOUND("M16.8 9a4.2 4.2 0 0 1 0 6M19.3 6.5a7.8 7.8 0 0 1 0 11", 2f, "M4 9.3v5.4c0 .5.4.9.9.9h3l4.3 3.7c.6.5 1.5.1 1.5-.7V5.4c0-.8-.9-1.2-1.5-.7L7.9 8.4h-3c-.5 0-.9.4-.9.9Z"),
    MUTED("M17 9.5l4.5 5M21.5 9.5l-4.5 5", 2f, "M4 9.3v5.4c0 .5.4.9.9.9h3l4.3 3.7c.6.5 1.5.1 1.5-.7V5.4c0-.8-.9-1.2-1.5-.7L7.9 8.4h-3c-.5 0-.9.4-.9.9Z");

    private val d by lazy { path?.let(::icon24) }
    private val filled by lazy { extra?.let(::icon24) }

    fun draw(scope: DrawScope, c: Color) = scope.in24 {
        when (this@MGlyph) {
            PAUSE -> for (x in listOf(6.2f, 13.6f)) drawRoundRect(c, Offset(x, 4.6f), Size(4.2f, 14.8f), CornerRadius(1.3f))
            STOP -> drawRoundRect(c, Offset(6f, 6f), Size(12f, 12f), CornerRadius(2.6f))
            MORE -> for (x in listOf(5.5f, 12f, 18.5f)) drawCircle(c, 1.8f, Offset(x, 12f))
            GRIP -> for (y in listOf(7f, 12f, 17f)) for (x in listOf(9f, 15f)) drawCircle(c, 1.55f, Offset(x, y))
            else -> {
                d?.let { if (line == null) drawPath(it, c) else drawPath(it, c, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
                filled?.let { drawPath(it, c) }
            }
        }
    }
}

@Composable
fun MIcon(g: MGlyph, color: Color, size: Dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) { g.draw(this, color) }

/** Play, or pause while [playing]. */
@Composable
fun MToggle(playing: Boolean, color: Color, size: Dp, modifier: Modifier = Modifier) =
    PlayPause(playing, size, modifier, play = { MGlyph.PLAY.draw(this, color) }, pause = { MGlyph.PAUSE.draw(this, color) })
