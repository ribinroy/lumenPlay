package com.ribin.lumenplay.ui.player

import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.playback.SubtitleTiming
import com.ribin.lumenplay.core.playback.TimingHold
import com.ribin.lumenplay.core.player.PlayerUi
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.showing
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

// Subtitles → Timing (TV): a small glass control at the bottom, no scrim: the film plays on and
// the subtitle, lifted just above it, shows the change at once. The phone's is PhoneSubtitleTiming.

/** The track sheet's "Timing" row: its tag, and whether it can be used (null: subtitles are off). */
data class TimingRow(val tag: String, val enabled: Boolean)

fun timingRow(ui: PlayerUi): TimingRow? {
    val t = ui.subtitleTrack ?: return null
    val why = SubtitleTiming.blocked(ui.subtitleBurned, t.codec)
    return TimingRow(why ?: SubtitleTiming.label(ui.subtitleOffsetMs), why == null)
}

/** The control's rows for the remote: ←/→ on the stepper shift the subtitle, ↓ reaches Reset. */
internal object TimingKeys {
    const val STEPPER = 0
    const val RESET = 1

    /** The offset after a ← / → key-down (null: not one, or a repeat that came too soon). */
    fun shifted(code: Int, repeat: Boolean, now: Long, ms: Int, hold: TimingHold): Int? {
        val dir = when (code) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> return null }
        val by = hold.step(repeat, now)
        return if (by == 0) null else SubtitleTiming.clamp(ms + dir * by)
    }

    fun move(code: Int, row: Int): Int = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> STEPPER
        KeyEvent.KEYCODE_DPAD_DOWN -> RESET
        else -> row
    }
}

/** Screen fraction bottom subtitles clear while the control shows (its top + a gap). */
internal const val TIMING_LIFT = (28f + 136f + 14f) / 540f

@Composable
fun BoxScope.SubtitleTimingPanel(open: Boolean, offsetMs: Int, row: Int, pressed: Boolean) {
    val pState = animateFloatAsState(if (open) 1f else 0f, tween(if (open) 200 else 160, easing = if (open) Motion.EaseOut else Motion.EaseIn), label = "timing")
    val p by pState
    if (!pState.showing()) return
    Column(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp).width(300.dp)
            .graphicsLayer { alpha = p; translationY = (1f - p) * 24.dp.toPx() }
            .background(OsdGlass.Fill, OsdGlass.Shape).border(1.dp, OsdGlass.Rim, OsdGlass.Shape)
            .padding(horizontal = 14.dp, vertical = 14.dp),
    ) {
        Txt(SubtitleTiming.TITLE, LumenType.Label, Modifier.padding(start = 8.dp, bottom = 8.dp))
        Stepper(offsetMs, focused = row == TimingKeys.STEPPER)
        Box(Modifier.height(6.dp))
        SheetRow(SubtitleTiming.RESET, focused = row == TimingKeys.RESET, pressed = pressed && row == TimingKeys.RESET)
    }
}

/** − value + in one pill (the sheet rows' focus look); the end just used lights up for a moment. */
@Composable
private fun Stepper(offsetMs: Int, focused: Boolean) {
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "stepBg")
    val fg by animateColorAsState(if (focused) LumenColors.OnLight else LumenTokens.Colors.Button, tween(Motion.T_QUICK), label = "stepFg")
    var last by remember { mutableIntStateOf(offsetMs) }
    var lit by remember { mutableIntStateOf(0) }
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(offsetMs) {
        if (offsetMs != last) { lit = if (offsetMs > last) 1 else -1; touched = true }
        last = offsetMs
        if (touched) { delay(180); lit = 0; touched = false }
    }
    Row(
        Modifier.fillMaxWidth().height(44.dp).background(lerp(LumenColors.Glass, Color.White, bg), OsdGlass.PillShape).padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        End(PlayerGlyph.MINUS, fg, lit < 0)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Txt(SubtitleTiming.label(offsetMs), LumenType.style(15.sp, FontWeight.ExtraBold, fg).copy(fontFeatureSettings = "tnum"))
            SubtitleTiming.direction(offsetMs)?.let { Txt("  $it", LumenType.style(11.sp, FontWeight.SemiBold, lerp(Color(0xF2AEB6C4), Color(0xB30A0E16), bg))) }
        }
        End(PlayerGlyph.PLUS, fg, lit > 0)
    }
}

@Composable
private fun End(g: PlayerGlyph, fg: Color, lit: Boolean) {
    val a by animateFloatAsState(if (lit) 0.22f else 0.08f, tween(Motion.T_QUICK), label = "stepEnd")
    Box(Modifier.size(30.dp).background(fg.copy(alpha = a), CircleShape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(15.dp)) { drawGlyph(g, fg) }
    }
}
