package com.ribin.lumenplay.ui.search

import androidx.compose.foundation.layout.widthIn
import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

/** Keyboard layout: a–z then 0–9 in a 6 × 6 grid, then two action rows. */
internal const val KB_COLS = 6
internal val KB_CHARS = ("abcdefghijklmnopqrstuvwxyz" + "1234567890").toList()
internal val KEY_W = 36.dp
internal val KEY_H = 30.dp
internal val KEY_GAP = 6.dp
internal val KB_WIDTH = KEY_W * KB_COLS + KEY_GAP * (KB_COLS - 1)

/** Focus targets on the left panel (recent chips above, keys by index, then the action keys). */
internal sealed interface KbTarget {
    data class Char(val index: Int) : KbTarget
    data object Space : KbTarget
    data object Delete : KbTarget
    data object Clear : KbTarget
    data object Voice : KbTarget
    data object Ime : KbTarget
    data class Recent(val index: Int) : KbTarget
}

enum class KeyIcon { SPACE, DELETE, MIC, KEYBOARD, CLOCK }

/**
 * A keyboard key in LumenTV's glass language (§8 buttons): glass at rest; focus → white fill,
 * near-black glyph (110 ms) and 1.06× with springPress; OK down dips to 0.96, fires on key-up.
 * [onLongPress] (held ≥ 450 ms, manual timing) for e.g. "hold ⌫ to clear".
 */
@Composable
internal fun KeyCap(
    label: String?,
    modifier: Modifier = Modifier,
    width: Dp = KEY_W,
    icon: KeyIcon? = null,
    labelSize: Float = 13f,
    onFocused: () -> Unit = {},
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(focused, pressed) {
        if (pressed) scale.animateTo(0.96f, tween(Motion.T_PRESS)) else scale.animateTo(if (focused) 1.06f else 1f, Motion.springPress())
    }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "keyFill")
    val fg by animateColorAsState(if (focused) LumenColors.OnLight else Color(0xFFE6EAF2), tween(110), label = "keyFg")
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .onFocusChanged { val f = it.isFocused; if (f && !focused) { sound.play(); onFocused() }; focused = f; if (!f) pressed = false }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick, onLongPress) { p -> pressed = p } }
            .focusable()
            .width(width)
            .height(KEY_H)
            .background(lerp(LumenColors.Card, Color.White.copy(alpha = 0.95f), fill), shape)
            .border(1.dp, lerp(LumenColors.Border, Color.Transparent, fill), shape),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) Canvas(Modifier.size(13.dp)) { drawKeyIcon(icon, fg) }
        if (label != null) Txt(
            label, LumenType.style(labelSize.sp, FontWeight.Bold, fg, letterSpacing = 0.2.sp),
            if (icon != null) Modifier.padding(start = 6.dp) else Modifier,
        )
    }
}

/** Simple line glyphs (24-unit grid), built per draw from cached geometry only. */
fun DrawScope.drawKeyIcon(icon: KeyIcon, c: Color) {
    val s = size.width / 24f
    val st = Stroke(2.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (icon) {
        KeyIcon.SPACE -> drawPath(Path().apply { moveTo(4f * s, 11f * s); lineTo(4f * s, 16f * s); lineTo(20f * s, 16f * s); lineTo(20f * s, 11f * s) }, c, style = st)
        KeyIcon.DELETE -> {
            drawPath(Path().apply { moveTo(8.5f * s, 5f * s); lineTo(21f * s, 5f * s); lineTo(21f * s, 19f * s); lineTo(8.5f * s, 19f * s); lineTo(2.5f * s, 12f * s); close() }, c, style = st)
            drawLine(c, Offset(11.5f * s, 9f * s), Offset(17.5f * s, 15f * s), st.width, StrokeCap.Round)
            drawLine(c, Offset(17.5f * s, 9f * s), Offset(11.5f * s, 15f * s), st.width, StrokeCap.Round)
        }
        KeyIcon.MIC -> {
            drawRoundRect(c, Offset(8.5f * s, 2.5f * s), Size(7f * s, 12f * s), CornerRadius(3.5f * s), style = st)
            drawArc(c, 0f, 180f, false, Offset(5f * s, 6.5f * s), Size(14f * s, 12f * s), style = st)
            drawLine(c, Offset(12f * s, 18.5f * s), Offset(12f * s, 21.5f * s), st.width, StrokeCap.Round)
        }
        KeyIcon.KEYBOARD -> {
            drawRoundRect(c, Offset(2.5f * s, 5.5f * s), Size(19f * s, 13f * s), CornerRadius(2.5f * s), style = st)
            for (x in listOf(7f, 12f, 17f)) drawCircle(c, 1.1f * s, Offset(x * s, 10f * s))
            drawLine(c, Offset(8f * s, 14.5f * s), Offset(16f * s, 14.5f * s), st.width, StrokeCap.Round)
        }
        KeyIcon.CLOCK -> {
            drawCircle(c, 8.5f * s, Offset(12f * s, 12f * s), style = st)
            drawPath(Path().apply { moveTo(12f * s, 7.5f * s); lineTo(12f * s, 12f * s); lineTo(15f * s, 14f * s) }, c, style = st)
        }
    }
}

/**
 * The on-screen keyboard: 6 × 6 character keys, [Space · ⌫ · Clear], and [Voice · Keyboard]
 * (the system IME — with its own mic on most TV keyboards). D-pad moves are routed by hand
 * ([onMove]) so focus never wanders into the results or the nav by accident.
 */
@Composable
internal fun SearchKeyboard(
    requester: (KbTarget) -> FocusRequester,
    canVoice: Boolean,
    onFocused: (KbTarget) -> Unit,
    onMove: (KbTarget, Int) -> Boolean,
    onChar: (Char) -> Unit,
    onSpace: () -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onVoice: () -> Unit,
    onIme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    fun Modifier.target(t: KbTarget) = this
        .focusRequester(requester(t))
        .onPreviewKeyEvent { e ->
            val ev = e.nativeKeyEvent
            ev.action == KeyEvent.ACTION_DOWN && ev.keyCode in DPAD && onMove(t, ev.keyCode)
        }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(KEY_GAP)) {
        KB_CHARS.chunked(KB_COLS).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                row.forEachIndexed { c, ch ->
                    val t = KbTarget.Char(r * KB_COLS + c)
                    KeyCap(ch.toString(), Modifier.target(t), onFocused = { onFocused(t) }) { onChar(ch) }
                }
            }
        }
        Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
            val small = (KB_WIDTH - KEY_GAP * 2 - 98.dp) / 2
            KeyCap("space", Modifier.target(KbTarget.Space), width = 98.dp, icon = KeyIcon.SPACE, labelSize = 11f,
                onFocused = { onFocused(KbTarget.Space) }, onClick = onSpace)
            KeyCap(null, Modifier.target(KbTarget.Delete), width = small, icon = KeyIcon.DELETE,
                onFocused = { onFocused(KbTarget.Delete) }, onLongPress = onClear, onClick = onDelete)
            KeyCap("clear", Modifier.target(KbTarget.Clear), width = small, labelSize = 11f,
                onFocused = { onFocused(KbTarget.Clear) }, onClick = onClear)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
            if (canVoice) {
                val half = (KB_WIDTH - KEY_GAP) / 2
                KeyCap("voice", Modifier.target(KbTarget.Voice), width = half, icon = KeyIcon.MIC, labelSize = 11f,
                    onFocused = { onFocused(KbTarget.Voice) }, onClick = onVoice)
                KeyCap("keyboard", Modifier.target(KbTarget.Ime), width = half, icon = KeyIcon.KEYBOARD, labelSize = 11f,
                    onFocused = { onFocused(KbTarget.Ime) }, onClick = onIme)
            } else {
                KeyCap("system keyboard", Modifier.target(KbTarget.Ime), width = KB_WIDTH, icon = KeyIcon.KEYBOARD, labelSize = 11f,
                    onFocused = { onFocused(KbTarget.Ime) }, onClick = onIme)
            }
        }
    }
}

private val DPAD = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

/**
 * A recent search as a chip above the keyboard: glass at rest (like the keys), clock glyph +
 * the query; focus → white pill with near-black text (110 ms; no zoom: the row clips).
 */
@Composable
internal fun RecentChip(text: String, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "recentFill")
    val fg = lerp(Color(0xDDEEF1F6), LumenColors.OnLight, fill)
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .onFocusChanged { val f = it.isFocused; if (f && !focused) { sound.play(); onFocused() }; focused = f }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick) }
            .focusable()
            .height(24.dp)
            .widthIn(max = 150.dp)
            .background(lerp(LumenColors.Card, Color.White.copy(alpha = 0.95f), fill), shape)
            .border(1.dp, lerp(LumenColors.Border, Color.Transparent, fill), shape)
            .padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(11.dp)) { drawKeyIcon(KeyIcon.CLOCK, fg.copy(alpha = 0.8f)) }
        Txt(text, LumenType.style(11.5.sp, FontWeight.SemiBold, fg), Modifier.padding(start = 6.dp))
    }
}
