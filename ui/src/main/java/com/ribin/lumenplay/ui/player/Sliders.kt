package com.ribin.lumenplay.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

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
