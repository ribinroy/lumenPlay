package com.ribin.lumenplay.ui.phone

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.playback.SubtitleTiming
import com.ribin.lumenplay.core.playback.TimingHold
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.player.OsdGlass
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Subtitles → Timing on phones: the TV's control (SubtitleTimingPanel) for touch — − / + (hold to
 * go faster), the offset, Reset — at the bottom over the playing film. [onLift] = the part of the
 * screen it takes, which the subtitles move up by. A tap on the picture or Back closes it.
 */
@Composable
fun BoxScope.PhoneSubtitleTiming(open: Boolean, offsetMs: Int, onChange: (Int) -> Unit, onLift: (Float) -> Unit, onClose: () -> Unit) {
    if (open) {
        BackHandler(onBack = onClose)
        val close by rememberUpdatedState(onClose)
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } })
    }
    val now by rememberUpdatedState(offsetMs)
    val change by rememberUpdatedState(onChange)
    val lift by rememberUpdatedState(onLift)
    val screenH = LocalWindowInfo.current.containerSize.height
    AnimatedVisibility(
        open, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
        enter = fadeIn(tween(Motion.T_UI)) + slideInVertically(tween(240, easing = Motion.EaseOut)) { it / 3 },
        exit = fadeOut(tween(Motion.T_FADE)) + slideOutVertically(tween(Motion.T_DIM, easing = Motion.EaseIn)) { it / 3 },
    ) {
        val shape = RoundedCornerShape(22.dp)
        Column(
            Modifier.widthIn(max = 400.dp).fillMaxWidth()
                .onGloballyPositioned { c -> if (screenH > 0) lift(((screenH - c.positionInRoot().y) / screenH + 0.02f).coerceIn(0f, 0.8f)) }
                .background(OsdGlass.Fill, shape).border(1.dp, OsdGlass.Rim, shape)
                .pointerInput(Unit) { detectTapGestures { } } // (a tap beside the buttons doesn't close it)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Txt(SubtitleTiming.TITLE, PT.Label, Modifier.padding(start = 4.dp, bottom = 10.dp))
            Row(
                Modifier.fillMaxWidth().background(LumenColors.Glass, RoundedCornerShape(18.dp)).padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StepButton(plus = false) { by -> change(SubtitleTiming.clamp(now - by)) }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Txt(SubtitleTiming.label(offsetMs), PT.OptTitle.copy(fontFeatureSettings = "tnum"))
                    SubtitleTiming.direction(offsetMs)?.let { Txt("  $it", PT.Small) }
                }
                StepButton(plus = true) { by -> change(SubtitleTiming.clamp(now + by)) }
            }
            Box(
                Modifier.padding(top = 8.dp).fillMaxWidth().height(48.dp).graphicsLayer { alpha = if (offsetMs == 0) 0.4f else 1f }
                    .press(0.98f, enabled = offsetMs != 0) { change(0) },
                contentAlignment = Alignment.Center,
            ) { Txt(SubtitleTiming.RESET, PT.Button.copy(color = LumenColors.Accent)) }
        }
    }
}

/** − or +: a step when it goes down, more while held (core [TimingHold]). */
@Composable
private fun StepButton(plus: Boolean, onStep: (Int) -> Unit) {
    val step by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    var down by remember { mutableStateOf(false) }
    Box(
        Modifier.size(56.dp)
            .semantics {
                role = Role.Button
                contentDescription = if (plus) "Subtitles later" else "Subtitles earlier"
                onClick { step(SubtitleTiming.STEP_MS); true }
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    down = true
                    val hold = TimingHold()
                    step(hold.step(repeat = false, SystemClock.uptimeMillis()))
                    val ticks = scope.launch {
                        delay(SubtitleTiming.HOLD_DELAY_MS)
                        while (true) {
                            hold.step(repeat = true, SystemClock.uptimeMillis()).let { if (it > 0) step(it) }
                            delay(SubtitleTiming.HOLD_EVERY_MS)
                        }
                    }
                    try { tryAwaitRelease() } finally { ticks.cancel(); down = false }
                })
            }
            .graphicsLayer { val k = if (down) 0.94f else 1f; scaleX = k; scaleY = k }
            .background(if (down) LumenColors.CardFocus else LumenColors.Fill, CircleShape),
        contentAlignment = Alignment.Center,
    ) { GlyphIcon(if (plus) Glyph.PLUS else Glyph.MINUS, LumenColors.Text, size = 22.dp, stroke = 2.4.dp) }
}
