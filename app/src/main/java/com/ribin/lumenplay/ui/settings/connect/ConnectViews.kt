package com.ribin.lumenplay.ui.settings.connect

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.Avatar
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Tile metrics: compact in Settings, large on Onboarding. */
data class TileSpec(val w: Dp, val h: Dp, val gap: Dp, val font: TextUnit, val radius: Dp)

val TilesSmall = TileSpec(26.dp, 34.dp, 6.dp, 19.sp, 8.dp)
val TilesLarge = TileSpec(42.dp, 58.dp, 6.dp, 32.sp, 10.dp)

/**
 * `.code` tiles (motion §11): each character drops in (translateY −10 dp → 0 + fade), 35 ms
 * stagger, 220 ms each (easeOut). A new code flips the old characters out (fade + 6 dp up,
 * 120 ms) before the new ones drop in. 6-digit codes get a gap after 3. All motion is read
 * in the layer phase.
 */
@Composable
fun CodeTiles(code: String, spec: TileSpec, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(code) }
    val out = remember { Animatable(0f) }
    val inn = remember { List(MAX) { Animatable(0f) } }
    LaunchedEffect(code) {
        if (shown != code && shown.isNotEmpty()) {
            out.animateTo(1f, tween(Motion.T_FAST, easing = Motion.EaseIn))
        }
        shown = code
        inn.forEach { it.snapTo(0f) }
        out.snapTo(0f)
        coroutineScopeLaunchStagger(inn, code.length)
    }
    val chars = shown.take(MAX)
    val density = LocalDensity.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        chars.forEachIndexed { i, ch ->
            if (i > 0) Spacer(Modifier.width(if (chars.length == 6 && i == 3) spec.gap * 2.4f else spec.gap))
            val a = inn[i]
            Box(
                Modifier
                    .graphicsLayer {
                        val o = out.value
                        val p = a.value
                        alpha = p * (1f - o)
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        translationY = with(density) { (-10).dp.toPx() * (1f - p) - 6.dp.toPx() * o }
                    }
                    .size(spec.w, spec.h)
                    .drawBehind {
                        val cr = CornerRadius(spec.radius.toPx())
                        drawRoundRect(Color(0x12FFFFFF), cornerRadius = cr)
                        drawRoundRect(LumenColors.CardFocus, cornerRadius = cr, style = Stroke(1.dp.toPx()))
                    },
                contentAlignment = Alignment.Center,
            ) { Txt(ch.toString(), LumenType.style(spec.font, FontWeight.ExtraBold, LumenColors.Text)) }
        }
    }
}

private const val MAX = 8

private suspend fun coroutineScopeLaunchStagger(list: List<Animatable<Float, AnimationVector1D>>, n: Int) = coroutineScope {
    for (i in 0 until minOf(n, list.size)) {
        launch { delay(35L * i); list[i].animateTo(1f, tween(220, easing = Motion.EaseOut)) }
    }
}

/** "◌ Waiting for approval…            expires 4:52" (the countdown ticks without animation). */
@Composable
fun WaitingLine(expiresAtMs: Long?, modifier: Modifier = Modifier, text: String = "Waiting for approval…") {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Spinner(size = 12.dp)
        Txt(text, LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Text2), Modifier.padding(start = 8.dp).weight(1f))
        if (expiresAtMs != null) ExpiresText(expiresAtMs)
    }
}

@Composable
fun ExpiresText(expiresAtMs: Long) {
    val left by produceState(remaining(expiresAtMs), expiresAtMs) {
        while (true) { value = remaining(expiresAtMs); delay(1000) }
    }
    Txt("expires ${left / 60}:${(left % 60).toString().padStart(2, '0')}", LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted2))
}

private fun remaining(at: Long) = ((at - System.currentTimeMillis()) / 1000).coerceAtLeast(0)

/**
 * Success (motion §11): green ring draws (260 ms) → check draws (200 ms) → avatar +
 * "Signed in as <name>" fade/slide up 8 dp (200 ms, 60 ms after the check).
 */
@Composable
fun SuccessMark(state: CodeState.Success, kind: ServerKind, ringSize: Dp, modifier: Modifier = Modifier) {
    val ring = remember { Animatable(0f) }
    val check = remember { Animatable(0f) }
    val text = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        ring.animateTo(1f, tween(260, easing = Motion.EaseOut))
        launch { delay(260); text.animateTo(1f, tween(Motion.T_UI, easing = Motion.EaseOut)) }
        check.animateTo(1f, tween(Motion.T_UI, easing = Motion.EaseOut))
    }
    val measure = remember { PathMeasure() }
    val seg = remember { Path() }
    val density = LocalDensity.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(ringSize)) {
            val w = 2.dp.toPx()
            val r = (size.minDimension - w) / 2
            drawCircle(LumenColors.On.copy(alpha = 0.12f * ring.value), r)
            drawArc(LumenColors.On, -90f, 360f * ring.value, false, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(w))
            if (check.value > 0f) {
                val s = size.width / 24f
                val full = Path().apply { moveTo(7.5f * s, 12.5f * s); lineTo(10.6f * s, 15.6f * s); lineTo(16.8f * s, 9f * s) }
                measure.setPath(full, false)
                seg.reset()
                measure.getSegment(0f, measure.length * check.value, seg, true)
                drawPath(seg, LumenColors.On, style = Stroke(2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        Column(
            Modifier.padding(top = 14.dp).graphicsLayer {
                alpha = text.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
                translationY = with(density) { 8.dp.toPx() } * (1f - text.value)
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Avatar(state.server, kind, state.user, 26.dp)
                Txt("Signed in as ${state.user?.name ?: "you"}", LumenType.style(15.sp, FontWeight.Bold, LumenColors.Text))
            }
            Txt(state.detail, SK.Body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 6.dp))
        }
    }
}
