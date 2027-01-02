package com.ribin.lumenplay.ui.components

import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Cold-start intro: the Spectrum mark animates itself into place (mock: mock/icons/animated).
 * The white card zooms in alone, swings to −20° on its bottom-left corner, then swings quickly
 * back and leaves the amber, violet and cyan cards behind as it passes their angles, settling
 * on the static logo. The app loads underneath; the overlay holds the final logo until [ready]
 * (at most [MAX_HOLD_S]) and then fades out. Any key skips it (and is swallowed by the caller).
 */
@Composable
fun LaunchIntro(ready: Boolean, skip: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    // "Remove animations" in the system settings → no intro at all
    val animationsOff = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    var t by remember { mutableFloatStateOf(0f) }
    var fade by remember { mutableFloatStateOf(1f) }
    val readyNow by rememberUpdatedState(ready)
    val skipNow by rememberUpdatedState(skip)
    val done by rememberUpdatedState(onDone)

    LaunchedEffect(Unit) {
        if (animationsOff) { done(); return@LaunchedEffect }
        val start = withFrameNanos { it }
        var fadeFrom = -1f
        while (true) {
            val now = withFrameNanos { it }
            val s = (now - start) / 1e9f
            t = min(s, IntroMotion.DURATION)
            val canLeave = (s >= IntroMotion.DURATION && readyNow) || s >= MAX_HOLD_S || skipNow
            if (canLeave && fadeFrom < 0f) fadeFrom = s
            if (fadeFrom >= 0f) {
                val u = ((s - fadeFrom) / (if (skipNow) SKIP_FADE_S else FADE_S)).coerceIn(0f, 1f)
                fade = 1f - u
                if (u >= 1f) break
            }
        }
        done()
    }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = fade }
            .background(Brush.radialGradient(listOf(Color(0xFF141B33), LumenColors.Bg), radius = 900f)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(150.dp).graphicsLayer { scaleX = 1f + (1f - fade) * 0.06f; scaleY = scaleX }) {
            drawMark(t)
        }
    }
}

private const val MAX_HOLD_S = 4f
private const val FADE_S = 0.3f
private const val SKIP_FADE_S = 0.15f

/** The pose engine from the mock (index.html), in the logo's 100-unit space (viewBox 12..88). */
internal object IntroMotion {
    const val DURATION = 1.35f

    /** A card pose: bottom-left corner (x, y) and angle in degrees. */
    data class Pose(val x: Float, val y: Float, val angle: Float)

    private fun rotAbout(x: Float, y: Float, deg: Float, cx: Float = 50f, cy: Float = 56f): Pair<Float, Float> {
        val r = Math.toRadians(deg.toDouble())
        val c = cos(r).toFloat(); val s = sin(r).toFloat()
        val dx = x - cx; val dy = y - cy
        return (cx + dx * c - dy * s) to (cy + dx * s + dy * c)
    }

    private val START = Pose(22f, 69f, -20f)
    private val FINAL = rotAbout(26f, 74f, 8f).let { Pose(it.first, it.second, 8f) }

    class Card(val color: Color, val angle: Float, dx: Float, dy: Float) {
        val home = rotAbout(26f - dx, 74f - dy, angle).let { Pose(it.first, it.second, angle) }
    }

    val CARDS = listOf(
        Card(Color(0xFFFFB35C), -18f, 6f, 8f),
        Card(Color(0xFF9B7BFF), -9f, 4f, 6f),
        Card(Color(0xFF38D0E6), 0f, 2f, 4f),
    )

    private fun clamp(v: Float) = v.coerceIn(0f, 1f)
    private fun lerp(a: Float, b: Float, u: Float) = a + (b - a) * u
    fun easeInOut(u: Float) = if (u < .5f) 4 * u * u * u else 1 - (-2 * u + 2).pow(3) / 2
    private fun easeOut(u: Float) = 1 - (1 - u).pow(3)
    private fun backOut(u: Float): Float { val k = 2.2f; return 1 + (k + 1) * (u - 1).pow(3) + k * (u - 1).pow(2) }
    private fun seg(t: Float, t0: Float, t1: Float) = clamp((t - t0) / (t1 - t0))

    fun zoom(t: Float) = if (t < .35f) backOut(seg(t, 0f, .35f)) else 1f

    fun front(t: Float): Pose {
        val a = when {
            t < .78f -> lerp(0f, -20f, easeInOut(seg(t, .42f, .78f)))      // swing out, corner pinned
            t < 1.1f -> lerp(-20f, 11f, easeOut(seg(t, .78f, 1.1f)))        // fast swing back (overshoot)
            else -> lerp(11f, 8f, easeInOut(seg(t, 1.1f, DURATION)))       // settle on the logo
        }
        val u = if (t < .78f) 0f else (a + 20f) / 28f
        return Pose(lerp(START.x, FINAL.x, u), lerp(START.y, FINAL.y, u), a)
    }

    /** null = not visible yet. Rides under the front card until the front reaches its angle. */
    fun card(t: Float, card: Card, front: Pose): Pair<Pose, Float>? {
        if (t < .78f) return null
        val ride = clamp((front.angle + 20f) / (card.angle + 24f))
        val e = easeInOut(ride)
        val pose = Pose(lerp(front.x, card.home.x, e), lerp(front.y, card.home.y, e), min(front.angle, card.angle))
        return pose to clamp(ride / .12f)
    }
}

private val FRONT_BRUSH = Brush.verticalGradient(listOf(Color.White, Color(0xFFD9E6FF)), startY = 36f, endY = 74f)
private val PLAY = Color(0xFF141B31)
private val PLAY_PATH = Path().apply {
    moveTo(48.6f, 49.3f); quadraticBezierTo(48.6f, 47.5f, 50.2f, 48.4f)
    lineTo(61f, 54.3f); quadraticBezierTo(62.1f, 55f, 61f, 55.7f)
    lineTo(50.2f, 61.6f); quadraticBezierTo(48.6f, 62.5f, 48.6f, 60.7f); close()
}
private val CARD_TOP_LEFT = Offset(26f, 36f)
private val CARD_SIZE = Size(56f, 38f)
private val CARD_RADIUS = CornerRadius(8f)

private fun DrawScope.drawMark(t: Float) {
    val unit = size.width / 76f
    withTransform({ scale(unit, unit, pivot = Offset.Zero); translate(-12f, -12f) }) {
        val front = IntroMotion.front(t)
        for (c in IntroMotion.CARDS) {
            val (pose, alpha) = IntroMotion.card(t, c, front) ?: continue
            atPose(pose) { drawRoundRect(c.color, CARD_TOP_LEFT, CARD_SIZE, CARD_RADIUS, alpha = alpha) }
        }
        val z = IntroMotion.zoom(t)
        atPose(front) {
            withTransform({ scale(z, z, pivot = Offset(54f, 55f)) }) {
                drawRoundRect(FRONT_BRUSH, CARD_TOP_LEFT, CARD_SIZE, CARD_RADIUS)
                drawPath(PLAY_PATH, PLAY)
            }
        }
    }
}

/** translate(P) rotate(angle) translate(−26, −74): the card's bottom-left corner sits at P. */
private inline fun DrawScope.atPose(p: IntroMotion.Pose, block: DrawScope.() -> Unit) =
    withTransform({ translate(p.x, p.y); rotate(p.angle, pivot = Offset.Zero); translate(-26f, -74f) }, block)
