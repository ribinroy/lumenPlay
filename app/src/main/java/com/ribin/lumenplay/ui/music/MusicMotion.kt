package com.ribin.lumenplay.ui.music

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import com.ribin.lumenplay.ui.components.Txt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.State
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Another song coming in: its name and its cover come from below, run a little over their place and
 * spring back, while the old ones leave upwards; the other way round for the song before. The curve is
 * the web's (tv/web/src/styles/music.css mu-roll, mu-pic-in). Pure, unit-tested.
 */
internal object Roll {
    const val IN_MS = 620
    const val OUT_MS = 270
    private val AT = floatArrayOf(0f, 0.44f, 0.67f, 0.85f, 1f)
    private val NAME = floatArrayOf(1f, -0.14f, 0.05f, -0.015f, 0f)
    private val COVER = floatArrayOf(1.07f, -0.06f, 0.025f, -0.008f, 0f)
    /** A touch larger on the way, so the bounce never shows an edge. */
    private val LARGER = floatArrayOf(1.14f, 1.14f, 1.06f, 1.02f, 1f)
    val Out = CubicBezierEasing(0.2f, 0.7f, 0.4f, 1f)
    private val Swing = CubicBezierEasing(0.4f, 0f, 0.5f, 1f)

    private fun along(v: FloatArray, t: Float): Float {
        if (t >= 1f) return v.last()
        val i = (1 until AT.size).first { t < AT[it] } - 1
        val f = (t.coerceAtLeast(0f) - AT[i]) / (AT[i + 1] - AT[i])
        return v[i] + (v[i + 1] - v[i]) * (if (i == 0) Out else Swing).transform(f)
    }
    /** How far off its place, in its own heights, at [t] (0..1 of [IN_MS]). */
    fun name(t: Float) = along(NAME, t)
    fun cover(t: Float) = along(COVER, t)
    fun larger(t: Float) = along(LARGER, t)

    // ---- the TV's cover: it steps back a little, the next picture pushes the old one out, and it comes forward again ----
    const val SWAP_MS = 700
    private val Push = CubicBezierEasing(0.5f, 0f, 0.2f, 1f)
    private val Step = CubicBezierEasing(0.3f, 0f, 0.3f, 1f)
    /** How far off its place the new picture is, in its own heights; the old one is a height further on. */
    fun push(t: Float) = PUSH * (1f - Push.transform(((t - 0.2f) / 0.58f).coerceIn(0f, 1f)))
    /** How large the whole cover is. */
    fun step(t: Float) = 1f - 0.08f * if (t < 0.7f) Step.transform((t / 0.28f).coerceIn(0f, 1f)) else 1f - Step.transform(((t - 0.7f) / 0.3f).coerceIn(0f, 1f))
    const val PUSH = 1.03f

    fun nameAlpha(t: Float) = (t / 0.22f).coerceIn(0f, 1f)
}

/** 1 while the playing song names nobody ([by]), and on the way there: what stood around that line closes up. */
@Composable
internal fun withoutBy(by: String): State<Float> =
    animateFloatAsState(if (by.isEmpty()) 1f else 0f, tween(if (LocalLightweight.current) 0 else 340, easing = Motion.EaseOut), label = "withoutBy")

/**
 * One line that says [text]; a change rolls it over in the direction [dir] (1 = on, -1 = back; 0 = just
 * there). A change on the way takes over from where the line is. [line]: on the text itself (a focus pill).
 */
@Composable
internal fun RollText(text: String, dir: Int, style: TextStyle, modifier: Modifier = Modifier, line: Modifier = Modifier, align: Alignment = Alignment.CenterStart, delayMs: Long = 0) {
    val light = LocalLightweight.current
    var shown by remember { mutableStateOf(text) }
    var ghost by remember { mutableStateOf<String?>(null) }
    var way by remember { mutableFloatStateOf(1f) }
    val into = remember { Animatable(1f) }
    val out = remember { Animatable(0f) }
    var from by remember { mutableStateOf(0f to 1f) }
    val dirNow by rememberUpdatedState(dir)
    LaunchedEffect(text) {
        if (text == shown) return@LaunchedEffect
        if (dirNow == 0) { shown = text; ghost = null; into.snapTo(1f); return@LaunchedEffect }
        from = way * Roll.name(into.value) to Roll.nameAlpha(into.value)
        out.snapTo(0f); into.snapTo(0f)
        ghost = shown
        way = dirNow.toFloat()
        shown = text
        coroutineScope {
            launch { if (!light) delay(delayMs); out.animateTo(1f, tween(if (light) 120 else Roll.OUT_MS, easing = Roll.Out)); ghost = null }
            launch { if (!light) delay(delayMs); into.animateTo(1f, tween(if (light) 160 else Roll.IN_MS, easing = LinearEasing)) }
        }
    }
    Box(modifier.clipToBounds(), contentAlignment = align) {
        ghost?.let {
            Txt(it, style, Modifier.clearAndSetSemantics { }.graphicsLayer {
                val (y0, a0) = from
                translationY = if (light) 0f else size.height * (y0 + (-1.14f * way - y0) * out.value)
                alpha = a0 * (1f - out.value)
            }.then(line))
        }
        Txt(shown, style, Modifier.graphicsLayer {
            translationY = if (light) 0f else size.height * way * Roll.name(into.value)
            alpha = if (light) into.value else Roll.nameAlpha(into.value)
        }.then(line))
    }
}
