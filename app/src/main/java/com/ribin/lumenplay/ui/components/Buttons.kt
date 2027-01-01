package com.ribin.lumenplay.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.width
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowSoft

enum class ButtonIcon { PLAY, RESTART, TRAILER, CHECK, MORE,
    /** ♡ outline (not a favorite) / filled in the favorite colour. */
    HEART, HEART_ON,
    /** Watch together: two people. */
    PEOPLE }

/** Two people (web playerOsd.ts `G.people`), stroked. */
fun DrawScope.drawPeople(c: Color) {
    val s = size.width / 24f
    val st = Stroke(2.2f * s, cap = StrokeCap.Round)
    drawCircle(c, 3.5f * s, Offset(9f * s, 8.5f * s), style = st)
    drawArc(c, 180f, 180f, false, Offset(2.8f * s, 13.3f * s), Size(12.4f * s, 12.4f * s), style = st)
    drawArc(c, -68f, 136f, false, Offset(11.7f * s, 5f * s), Size(7f * s, 7f * s), style = st)
    drawArc(c, -68f, 68f, false, Offset(8.8f * s, 13.3f * s), Size(12.4f * s, 12.4f * s), style = st)
}

/**
 * `.btn` (§8): 38 dp glass pill. Focus → scale 1.06 (springPress, pivot left like the
 * mock), fill → white + text near-black in 110 ms. OK down → 0.96 in 70 ms; the action fires
 * on key-up and the button springs back.
 */
@Composable
fun LumenButton(
    text: String,
    icon: ButtonIcon?,
    modifier: Modifier = Modifier,
    sub: String? = null,
    /**
     * Icon only (a 38 dp square) until focused, then [text] slides out to the icon's right
     * (Details' Play from start · ♡ · ⋯). [text] is the accessible label either way.
     */
    reveal: Boolean = false,
    /**
     * Caps the focus zoom's growth (the 1.06 grows a wide button ~10 dp into its neighbour's gap):
     * Details' primary uses 4 dp so the row's gaps stay even. A reveal button never zooms — its
     * label slides out instead, which moves its neighbours along.
     */
    maxGrow: Dp? = null,
    onFocused: () -> Unit = {},
    onClick: () -> Unit,
) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(focused, pressed) {
        if (pressed) scale.animateTo(0.96f, tween(Motion.T_PRESS)) else scale.animateTo(if (focused && !reveal) 1.06f else 1f, Motion.springPress())
    }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "btnFill")
    val fg by animateColorAsState(if (focused) LumenColors.OnLight else Color(0xFFE6EAF2), tween(110), label = "btnFg")
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier
            .graphicsLayer {
                // the zoom's growth, capped by [maxGrow] (press shrink scales the same way)
                val k = if (maxGrow != null && size.width > 0f) minOf(1f, maxGrow.toPx() / (0.06f * size.width)) else 1f
                val sc = 1f + (scale.value - 1f) * k
                scaleX = sc; scaleY = sc
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .onFocusChanged { val f = it.isFocused; if (f && !focused) { sound.play(); onFocused() }; focused = f; if (!f) pressed = false }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick) { p -> pressed = p } }
            .focusable()
            .height(38.dp)
            .then(if (reveal) Modifier.semantics { contentDescription = text } else Modifier)
            .background(androidx.compose.ui.graphics.lerp(LumenColors.Fill, Color.White, fill), shape)
            .border(1.dp, androidx.compose.ui.graphics.lerp(LumenColors.Border, Color.White, fill), shape)
            // reveal: (38 − 15) / 2 each side, so the collapsed button is exactly square
            .padding(horizontal = if (reveal) 11.5.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (reveal) Arrangement.Start else Arrangement.spacedBy(7.dp),
    ) {
        if (icon != null) { if (reveal) Canvas(Modifier.size(15.dp)) { drawIcon(icon, fg) } else TrimmedIcon(icon, 15.dp) { fg } }
        if (!reveal) Txt(text, LumenType.Button.copy(color = fg))
        else AnimatedVisibility(
            visible = focused,
            enter = expandHorizontally(tween(220, easing = Motion.EaseOut), expandFrom = Alignment.Start) + fadeIn(tween(160, delayMillis = 60)),
            exit = shrinkHorizontally(tween(180, easing = Motion.EaseOut), shrinkTowards = Alignment.Start) + fadeOut(tween(90)),
        ) {
            Txt(text, LumenType.Button.copy(color = fg), Modifier.padding(start = 5.dp, end = 6.5.dp))
        }
        if (sub != null) Txt("· $sub", LumenType.Button.copy(color = fg.copy(alpha = 0.6f), fontWeight = FontWeight.SemiBold))
    }
}

/**
 * An icon beside a label. The play triangle fills only 7–20 of its 24 wide box; the empty sides are
 * left out, so the gap to the label is the one the button sets (web styles.css `.with-icon`).
 */
@Composable
fun TrimmedIcon(icon: ButtonIcon, size: Dp, color: () -> Color) {
    if (icon != ButtonIcon.PLAY) { Canvas(Modifier.size(size)) { drawIcon(icon, color()) }; return }
    Canvas(Modifier.size(size * (13f / 24f), size)) {
        val s = this.size.height / 24f
        drawPath(Path().apply { moveTo(0f, 4.5f * s); lineTo(0f, 19.5f * s); lineTo(13f * s, 12f * s); close() }, color())
    }
}

fun DrawScope.drawIcon(icon: ButtonIcon, c: Color) {
    val s = size.width / 24f
    when (icon) {
        ButtonIcon.PLAY -> drawPath(Path().apply { moveTo(7f * s, 4.5f * s); lineTo(7f * s, 19.5f * s); lineTo(20f * s, 12f * s); close() }, c)
        ButtonIcon.RESTART -> {
            val st = Stroke(2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawArc(c, 200f, 290f, false, topLeft = Offset(3.5f * s, 3.5f * s), size = Size(17f * s, 17f * s), style = st)
            drawPath(Path().apply { moveTo(3.5f * s, 4f * s); lineTo(3.5f * s, 9f * s); lineTo(8.5f * s, 9f * s) }, c, style = st)
        }
        ButtonIcon.TRAILER -> {
            drawRoundRect(c, Offset(3f * s, 5f * s), Size(18f * s, 14f * s), CornerRadius(3f * s), style = Stroke(2.4f * s))
            drawPath(Path().apply { moveTo(10f * s, 9.2f * s); lineTo(10f * s, 14.8f * s); lineTo(14.6f * s, 12f * s); close() }, c)
        }
        ButtonIcon.MORE -> for (x in listOf(5f, 12f, 19f)) drawCircle(c, 2.1f * s, Offset(x * s, 12f * s))
        ButtonIcon.PEOPLE -> drawPeople(c)
        ButtonIcon.HEART -> drawHeart(false, c)
        ButtonIcon.HEART_ON -> drawHeart(true, c)
        ButtonIcon.CHECK -> drawPath(
            Path().apply { moveTo(4.5f * s, 12.5f * s); lineTo(9f * s, 17f * s); lineTo(19.5f * s, 6.5f * s) }, c,
            style = Stroke(2.6f * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** Mock `.ro`: a disabled round check + a two-line notice, e.g. "Not in your library / On your Plex Watchlist" (not focusable). */
@Composable
fun ReadOnlyHint(title: String, reason: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(38.dp).border(1.dp, LumenColors.Fill, CircleShape).background(Color(0x08FFFFFF), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Canvas(Modifier.size(14.dp).graphicsLayer { alpha = 0.3f }) { drawIcon(ButtonIcon.CHECK, Color.White) } }
        Column {
            val st = LumenType.style(9.5.sp, FontWeight.SemiBold, Color(0xCCA0A8B8), shadow = TextShadowSoft)
            Txt(title, st)
            Txt(reason, st)
        }
    }
}

/**
 * `.vchip` version picker chip: server mark tile, "4K HDR10 · Atmos" / "Plex · 58.2 GB",
 * selected → accent border + tint + check. Focus → 1.012× (springLift) + 2 dp accent border.
 */
@Composable
fun VersionChip(
    kind: ServerKind, title: String, sub: String, selected: Boolean,
    modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit,
) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val scale by animateFloatAsState(if (focused) 1.012f else 1f, Motion.springLift(), label = "vchip")
    val ring by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "vring")
    val shape = RoundedCornerShape(10.dp)
    val border = when {
        focused -> LumenColors.Accent
        selected -> LumenColors.Accent.copy(alpha = 0xBF / 255f)
        else -> LumenColors.Border
    }
    Row(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); focused = f }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick) }
            .focusable(enabled)
            .height(40.dp)
            .background(if (selected) LumenColors.Accent.copy(alpha = 0x1A / 255f) else Color(0x0DFFFFFF), shape)
            .border((1f + ring).dp, border, shape)
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(22.dp).background(Color(0x59000000), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            ServerMark(kind, size = 12.dp)
        }
        Column {
            Txt(title, LumenType.style(12.sp, FontWeight.Bold, Color.White))
            Txt(sub, LumenType.style(9.5.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.padding(top = 1.dp))
        }
        if (selected) Box(Modifier.padding(start = 4.dp).size(14.dp).background(LumenColors.Accent, CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(8.dp)) { drawIcon(ButtonIcon.CHECK, LumenColors.OnLight) }
        }
    }
}

