package com.ribin.lumenplay.ui.delete

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

/**
 * The destructive button that must be HELD: remote OK held (TV) or a touch held (phone) fills
 * the pill with the danger colour over [holdMs]; reaching the end runs [onConfirmed] once.
 * Letting go early (key up, finger up, focus lost) drains the fill and nothing happens. A tap
 * or a short OK press does nothing at all.
 */
@Composable
fun HoldToDelete(
    modifier: Modifier = Modifier,
    holdMs: Int = DeleteState.HOLD_MS,
    height: Dp = 30.dp,
    radius: Dp = 9.dp,
    fontSize: TextUnit = 11.5.sp,
    onConfirmed: () -> Unit,
) {
    val confirmed by rememberUpdatedState(onConfirmed)
    var holding by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var fired by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(holding) {
        if (fired) return@LaunchedEffect
        if (holding) {
            progress.animateTo(1f, tween(((1f - progress.value) * holdMs).toInt().coerceAtLeast(1), easing = LinearEasing))
            // only reached when the hold lasted (letting go restarts this effect, cancelling the fill)
            fired = true
            confirmed()
        } else {
            progress.animateTo(0f, tween(DRAIN_MS))
        }
    }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, tween(110), label = "holdScale")
    val danger = LumenColors.Danger
    val label = if (holding && !fired) DeleteCopyText.HOLDING else DeleteCopyText.HOLD_LABEL
    Box(
        modifier
            .semantics { contentDescription = DeleteCopyText.HOLD_LABEL }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { focused = it.isFocused; if (!it.isFocused) holding = false }
            .onPreviewKeyEvent { e ->
                val k = e.nativeKeyEvent
                if (k.keyCode !in OK_KEYS) return@onPreviewKeyEvent false
                when (k.action) {
                    KeyEvent.ACTION_DOWN -> holding = true
                    KeyEvent.ACTION_UP -> holding = false
                }
                true
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    holding = true
                    try { tryAwaitRelease() } finally { holding = false }
                })
            }
            .focusable()
            .height(height)
            .drawBehind {
                val cr = CornerRadius(radius.toPx())
                drawRoundRect(danger.copy(alpha = if (focused) 0.22f else 0.12f), cornerRadius = cr)
                clipRect(right = size.width * progress.value) {
                    drawRoundRect(danger.copy(alpha = 0.9f), size = Size(size.width, size.height), cornerRadius = cr)
                }
                drawRoundRect(danger.copy(alpha = if (focused) 1f else 0.55f), cornerRadius = cr, style = Stroke((if (focused) 1.5f else 1f).dp.toPx()))
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Txt(label, LumenType.style(fontSize, FontWeight.Bold, if (progress.value > 0.5f) LumenColors.OnLight else LumenColors.Text))
    }
}

private const val DRAIN_MS = 220
private val OK_KEYS = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)
