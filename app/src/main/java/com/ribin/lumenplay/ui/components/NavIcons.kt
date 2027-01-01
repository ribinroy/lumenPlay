package com.ribin.lumenplay.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser

/** A path in the icons' 24-unit box. */
internal fun icon24(d: String): Path = PathParser().parsePathString(d).toPath()

/** Draw in the 24-unit box, whatever the real size. */
internal inline fun DrawScope.in24(block: DrawScope.() -> Unit) {
    val s = size.width / 24f
    scale(s, s, pivot = Offset.Zero, block = block)
}

private val Line = Stroke(2.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val HOME by lazy { icon24("M3.2 11.2 12 3.8l8.8 7.4M5.6 9.4v8.8a2 2 0 0 0 2 2h8.8a2 2 0 0 0 2-2V9.4M9.8 20v-5.4h4.4V20") }
private val MOVIES by lazy { icon24("M5.6 4h12.8a2.6 2.6 0 0 1 2.6 2.6v10.8a2.6 2.6 0 0 1-2.6 2.6h-12.8a2.6 2.6 0 0 1-2.6-2.6v-10.8a2.6 2.6 0 0 1 2.6-2.6ZM7.6 4v16M16.4 4v16M3 9.3h4.6M3 14.7h4.6M16.4 9.3H21M16.4 14.7H21") }
private val SHOWS by lazy { icon24("M5.6 8.6h9.2a2.6 2.6 0 0 1 2.6 2.6v6.2a2.6 2.6 0 0 1-2.6 2.6h-9.2a2.6 2.6 0 0 1-2.6-2.6v-6.2a2.6 2.6 0 0 1 2.6-2.6ZM7.4 4.2h10.8a2.8 2.8 0 0 1 2.8 2.8v8.6") }
private val SHOWS_PLAY by lazy { icon24("M8.6 11.7v5.2l4.3-2.6Z") }
private val LIVE by lazy { icon24("M5.6 7h12.8a2.6 2.6 0 0 1 2.6 2.6v7.3a2.6 2.6 0 0 1-2.6 2.6h-12.8a2.6 2.6 0 0 1-2.6-2.6v-7.3a2.6 2.6 0 0 1 2.6-2.6ZM8 3l4 4 4-4") }
private val MUSIC by lazy { icon24("M9.2 17.6V6.2L19 4v11.4M4 17.6a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0M13.8 15.4a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0") }

/** The header's and the phone tab bar's icons (the web draws the same: tv/web/src/ui/chrome.ts TAB_ICONS). */
fun DrawScope.navIcon(tab: NavTab, fg: Color) {
    when (tab) {
        NavTab.HOME -> in24 { drawPath(HOME, fg, style = Line) }
        NavTab.MOVIES -> in24 { drawPath(MOVIES, fg, style = Line) }
        NavTab.SHOWS -> in24 { drawPath(SHOWS, fg, style = Line); drawPath(SHOWS_PLAY, fg); drawPath(SHOWS_PLAY, fg, style = Stroke(1f, join = StrokeJoin.Round)) }
        NavTab.LIVE -> in24 { drawPath(LIVE, fg, style = Line) }
        NavTab.MUSIC -> in24 { drawPath(MUSIC, fg, style = Line) }
        NavTab.FAVORITES -> drawHeart(false, fg)
        NavTab.SEARCH -> in24 {
            drawCircle(fg, radius = 6.5f, center = Offset(10.5f, 10.5f), style = Stroke(2.3f))
            drawLine(fg, Offset(15.4f, 15.4f), Offset(20f, 20f), strokeWidth = 2.4f, cap = StrokeCap.Round)
        }
        NavTab.SETTINGS -> drawGear(fg, size.width / 24f)
    }
}
