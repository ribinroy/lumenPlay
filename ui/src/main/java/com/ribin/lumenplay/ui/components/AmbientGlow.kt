package com.ribin.lumenplay.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion

/**
 * Ambient colour behind Home: three pre-blurred radial blobs (mock `.amb .b1–.b3`) tinted by
 * the focused card's dominant colour, cross-fading over 5.5 s (LumenTV), each drifting on its own
 * 17 / 23 / 29 s reverse loop (translate ≤ 11 %, scale 0.92–1.14).
 *
 * Cost: the drift is read only inside `graphicsLayer {}` (no recomposition, no relayout,
 * no allocation per frame); a blob's gradient brush is rebuilt only while the colour itself
 * is cross-fading. No runtime blur.
 */
@Composable
fun AmbientGlow(target: Color, modifier: Modifier = Modifier) {
    val lightweight = LocalLightweight.current
    // Ambient tint can be switched off in Settings → Display (keeps the default blue glow).
    val tint = if (LocalAppSettings.current.display.ambientBackground) target else LumenColors.DefaultAmbient
    // LumenTV's slow 5.5 s colour drift (tween(Motion.T_AMBIENT)); Lightweight mode snaps instead, so the
    // blob gradients aren't rebuilt every frame for seconds after each focus move.
    val amb = animateColorAsState(tint, if (lightweight) snap() else tween(Motion.T_AMBIENT), label = "amb")
    val p1: State<Float>
    val p2: State<Float>
    val p3: State<Float>
    if (lightweight) {
        // Lightweight mode: same tinted blobs, parked mid-drift (no infinite animation).
        p1 = HALF; p2 = HALF; p3 = HALF
    } else {
        val tr = rememberInfiniteTransition(label = "ambDrift")
        p1 = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(17_000, easing = LinearEasing), RepeatMode.Reverse), label = "p1")
        p2 = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(23_000, easing = LinearEasing), RepeatMode.Reverse), label = "p2")
        p3 = tr.animateFloat(0f, 1f, infiniteRepeatable(tween(29_000, easing = LinearEasing), RepeatMode.Reverse), label = "p3")
    }
    // Rendered into ONE quarter-resolution offscreen layer and scaled up 4× (bilinear): the
    // content is nothing but soft gradients, so it looks identical, but the GPU fills 1/16
    // of the pixels for the blobs + vignette — the stick's GPU was fill-bound otherwise.
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .requiredSize(AMB_W * Q, AMB_H * Q)
                .align(Alignment.TopStart)
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = 1f / Q; scaleY = 1f / Q
                },
        ) {
            // b1: 560×460 at (-120,-150), amb, .55 — drifts right/down, grows
            Blob(-120.dp * Q, -150.dp * Q, 560.dp * Q, 460.dp * Q, amb, alpha = 0.55f, mix = Color.Transparent, mixAmt = 0f,
                phase = p1, dx = 0.11f, dy = 0.08f, s0 = 0.96f, s1 = 1.14f)
            // b2: 520×420 at (300,160), 60 % amb + 40 % #4f7fd0, .22 — drifts left/up, shrinks
            Blob(300.dp * Q, 160.dp * Q, 520.dp * Q, 420.dp * Q, amb, alpha = 0.22f, mix = Color(0xFF4F7FD0), mixAmt = 0.4f,
                phase = p2, dx = -0.10f, dy = -0.07f, s0 = 1.08f, s1 = 0.92f)
            // b3: 480×420 at (right -140, -120), 70 % amb + 30 % black, .30
            Blob(620.dp * Q, -120.dp * Q, 480.dp * Q, 420.dp * Q, amb, alpha = 0.30f, mix = Color.Black, mixAmt = 0.3f,
                phase = p3, dx = -0.09f, dy = 0.10f, s0 = 0.94f, s1 = 1.10f)
            Vignette()
        }
    }
}

/** Ambient layer resolution factor: drawn at 1/4 size (Q = 0.25 → scaled by 4). */
private const val Q = 0.25f
private val AMB_W = 960.dp
private val AMB_H = 540.dp

private val BLUR = 60.dp

private val HALF: State<Float> = mutableFloatStateOf(0.5f)

@Composable
private fun BoxScope.Blob(
    x: Dp, y: Dp, w: Dp, h: Dp, color: State<Color>, alpha: Float, mix: Color, mixAmt: Float,
    phase: State<Float>, dx: Float, dy: Float, s0: Float, s1: Float,
) {
    // the box grows by the mock's 60 dp blur on every side, and the gradient reaches
    // transparent INSIDE it (radius = half the short side): no clipped edge, ever
    Box(
        Modifier
            .offset(x - BLUR * Q, y - BLUR * Q)
            .size(w + BLUR * Q * 2, h + BLUR * Q * 2)
            .graphicsLayer {
                val p = phase.value
                translationX = size.width * dx * p
                translationY = size.height * dy * p
                val s = s0 + (s1 - s0) * p
                scaleX = s; scaleY = s
            }
            .drawWithCache {
                // CSS: radial-gradient(circle, c, transparent 66%) + blur(60px) ≈ a wider,
                // multi-stop soft falloff (pre-blurred — no RenderEffect). The gradient is a
                // WHITE alpha falloff built once per size; the colour is applied as a tint
                // filter at draw time, so the slow 5.5 s colour cross-fade never rebuilds the
                // shader (no per-frame Brush allocation) — only the cheap filter changes.
                val r = minOf(size.width, size.height) / 2f
                // eased (smoothstep-like) tail: a linear fade's slope kink at the edge reads
                // as a visible "rectangle" seam on the dark background (Mach banding)
                val brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = alpha),
                    0.2f to Color.White.copy(alpha = alpha * 0.86f),
                    0.4f to Color.White.copy(alpha = alpha * 0.6f),
                    0.6f to Color.White.copy(alpha = alpha * 0.32f),
                    0.75f to Color.White.copy(alpha = alpha * 0.15f),
                    0.88f to Color.White.copy(alpha = alpha * 0.05f),
                    1f to Color.Transparent,
                    center = Offset(size.width / 2f, size.height / 2f),
                    radius = r,
                )
                var lastColor = Color.Unspecified
                var filter: ColorFilter? = null
                onDrawBehind {
                    val c = if (mixAmt > 0f) lerp(color.value, mix, mixAmt) else color.value
                    if (c != lastColor || filter == null) {
                        lastColor = c
                        filter = ColorFilter.tint(c.copy(alpha = 1f), BlendMode.Modulate)
                    }
                    drawRect(brush, colorFilter = filter)
                }
            },
    )
}

/** `radial-gradient(120% 90% at 40% 30%, transparent 55%, rgba(0,0,0,.55) 100%)` — static, cached. */
@Composable
fun Vignette(modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxSize().drawWithCache {
            val cx = size.width * 0.4f
            val cy = size.height * 0.3f
            val rx = size.width * 1.2f * 0.75f
            val ry = size.height * 0.9f * 0.95f
            val brush = Brush.radialGradient(
                0f to Color.Transparent, 0.55f to Color.Transparent, 1f to Color(0x8C000000),
                center = Offset(cx, cy), radius = rx,
            )
            onDrawBehind {
                // ellipse: draw a circular gradient squashed vertically around its centre
                scale(1f, ry / rx, pivot = Offset(cx, cy)) {
                    drawRect(brush, topLeft = Offset(-size.width, -size.height * 2f), size = Size(size.width * 3f, size.height * 5f))
                }
            }
        },
    )
}
