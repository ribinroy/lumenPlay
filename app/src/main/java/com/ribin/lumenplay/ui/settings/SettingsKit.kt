package com.ribin.lumenplay.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

/*
 * Settings building blocks — mock/assets/settings.css + LumenTV SettingsActivity: premium
 * dark-glass rows (12 dp corners, 4 % fill, 7 % border); focused = 12 % fill + 2 dp accent
 * border + 1.012× (springLift), border fading in 120 ms. Everything animated is read in the
 * draw / layer phase (no recomposition per animation frame).
 */

object SK {
    val Card = LumenColors.Card
    val CardBorder = LumenColors.Border
    val Row = Color(0x0AFFFFFF)
    val RowBorder = Color(0x12FFFFFF)
    val RowFocus = LumenColors.CardFocus
    val Wait = LumenColors.Wait
    val Danger = LumenColors.Danger
    val ToggleOff = Color(0xFF3A4150)

    val Title = LumenType.style(13.sp, FontWeight.SemiBold, LumenColors.Text)
    val Summary = LumenType.style(10.5.sp, FontWeight.Medium, LumenColors.Muted2)
    val Value = LumenType.style(11.5.sp, FontWeight.Bold, LumenColors.Accent)
    val Slab = LumenType.style(10.5.sp, FontWeight.Bold, LumenColors.Accent, letterSpacing = 1.1.sp)
    val H2 = LumenType.style(20.sp, FontWeight.ExtraBold, LumenColors.Text, letterSpacing = (-0.2).sp)
    val Lead = LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Muted2)
    val Body = LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 15.sp)
}

/** Focus visuals of one focusable surface: scale + ring (0..1), both read in draw/layer only. */
class FocusFx(val scale: State<Float>, val ring: State<Float>)

@Composable
fun rememberFocusFx(focused: Boolean, focusScale: Float = 1.012f): FocusFx {
    val scale = animateFloatAsState(if (focused) focusScale else 1f, Motion.springLift(), label = "fxScale")
    val ring = animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST, easing = LinearEasing), label = "fxRing")
    return remember(scale, ring) { FocusFx(scale, ring) }
}

/** Glass fill + border that interpolates to the focused look in the draw phase. */
fun Modifier.glassSurface(
    fx: FocusFx,
    radius: Dp = 12.dp,
    fill: Color = SK.Row,
    border: Color = SK.RowBorder,
    selected: Boolean = false,
): Modifier = this
    .graphicsLayer { val s = fx.scale.value; scaleX = s; scaleY = s }
    .drawBehind {
        val r = fx.ring.value
        val cr = CornerRadius(radius.toPx())
        drawRoundRect(lerp(if (selected) Color(0x1A8FB9FF) else fill, SK.RowFocus, r), cornerRadius = cr)
        val w = (1f + r).dp.toPx()
        val bc = lerp(if (selected) Color(0x998FB9FF) else border, LumenColors.Accent, r)
        drawRoundRect(bc, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(cr.x - w / 2), style = Stroke(w))
    }

/**
 * A focusable glass row. OK (key-up) → [onClick]; held ≥ 450 ms → [onLongPress] (manual
 * timing — combinedClickable's long press is hijacked on the stick). The nav chime plays
 * on user focus moves.
 */
@Composable
fun GlassRow(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    radius: Dp = 12.dp,
    minHeight: Dp = 40.dp,
    onFocus: (Boolean) -> Unit = {},
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val click by rememberUpdatedState(onClick)
    val long by rememberUpdatedState(onLongPress)
    val fx = rememberFocusFx(focused)
    val paneActive = LocalPaneActive.current
    Row(
        modifier
            .onFocusChanged {
                val f = it.isFocused
                if (f && !focused) sound.play()
                if (f != focused) { focused = f; onFocus(f) }
            }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, { if (enabled) click() }, long?.let { l -> { if (enabled) l() } }) }
            .focusProperties { canFocus = paneActive }
            .focusable()
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .glassSurface(fx, radius, selected = selected)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Title + optional summary column (dimmed when disabled). */
@Composable
fun RowScope.RowText(title: String, summary: String?, enabled: Boolean = true, titleStyle: TextStyle = SK.Title) {
    Column(Modifier.weight(1f).graphicsLayer { alpha = if (enabled) 1f else 0.45f; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
        Txt(title, titleStyle)
        if (summary != null) Txt(summary, SK.Summary, Modifier.padding(top = 2.dp), maxLines = 2)
    }
}

/** `.toggle`: 44×22 track; thumb slides with springPress, colours cross-fade 160 ms. */
@Composable
fun Toggle(on: Boolean, enabled: Boolean = true) {
    // read in the draw phase only: a flip redraws, it never recomposes
    val tS = animateFloatAsState(if (on) 1f else 0f, Motion.springPress(), label = "tgl")
    val cS = animateColorAsState(if (on) LumenColors.On else SK.ToggleOff, tween(160), label = "tglC")
    Box(
        Modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f; compositingStrategy = CompositingStrategy.ModulateAlpha }
            .size(44.dp, 22.dp)
            .drawBehind {
                val t = tS.value.coerceIn(-0.1f, 1.1f)
                val c = cS.value
                val bw = 1.5.dp.toPx()
                drawRoundRect(c.copy(alpha = 0.16f * t), cornerRadius = CornerRadius(size.height / 2))
                drawRoundRect(c, topLeft = Offset(bw / 2, bw / 2), size = Size(size.width - bw, size.height - bw), cornerRadius = CornerRadius(size.height / 2), style = Stroke(bw))
                val d = 13.dp.toPx()
                val pad = 4.5.dp.toPx()
                val x = pad + (size.width - 2 * pad - d) * t
                drawCircle(c, d / 2, Offset(x + d / 2, size.height / 2))
            },
    )
}

/** `.pill` value display: accent text on a glass pill, with a ›. */
@Composable
fun ValuePill(text: String, enabled: Boolean = true, dim: Boolean = false, chevron: Boolean = true) {
    val shape = RoundedCornerShape(9.dp)
    Row(
        Modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f; compositingStrategy = CompositingStrategy.ModulateAlpha }
            .widthIn(max = 260.dp)
            .height(26.dp)
            .background(Color(0x14FFFFFF), shape)
            .border(1.dp, SK.CardBorder, shape)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(text, SK.Value.copy(color = if (dim) Color(0xB3AEB6C4) else LumenColors.Accent))
        if (chevron) Txt("›", SK.Value.copy(color = LumenColors.Muted2, fontSize = 14.sp), Modifier.padding(start = 6.dp))
    }
}

/** Small status pill: green "Connected", amber "Waiting", red on an error, grey otherwise. */
enum class Status(val color: Color) { OK(LumenColors.On), WAIT(SK.Wait), OFF(LumenColors.Muted2), ERROR(SK.Danger) }

@Composable
fun StatusPill(text: String, status: Status, modifier: Modifier = Modifier) {
    Row(
        modifier.height(20.dp).background(status.color.copy(alpha = 0.10f), RoundedCornerShape(10.dp)).padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).background(status.color, CircleShape))
        Txt(text, LumenType.style(9.5.sp, FontWeight.Bold, status.color, letterSpacing = 0.3.sp))
    }
}

/** Outlined badge, e.g. "🔒 Read-only" (dim) or "Progress syncs" (green). */
@Composable
fun Badge(text: String, color: Color, lock: Boolean = false, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier.height(18.dp).background(color.copy(alpha = 0.08f), shape).border(1.dp, color.copy(alpha = 0.35f), shape).padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (lock) LockIcon(color, Modifier.size(8.dp))
        Txt(text, LumenType.style(9.5.sp, FontWeight.Bold, color))
    }
}

@Composable
fun LockIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val st = Stroke(w * 0.14f, cap = StrokeCap.Round)
        drawArc(color, 180f, 180f, false, topLeft = Offset(w * 0.22f, h * 0.02f), size = Size(w * 0.56f, h * 0.6f), style = st)
        drawRoundRect(color, topLeft = Offset(w * 0.08f, h * 0.42f), size = Size(w * 0.84f, h * 0.56f), cornerRadius = CornerRadius(w * 0.14f), style = st)
    }
}

/** `.slab` group heading. */
@Composable
fun Slab(text: String, modifier: Modifier = Modifier) {
    Txt(text.uppercase(), SK.Slab, modifier.padding(start = 2.dp, top = 12.dp, bottom = 6.dp))
}

/** Numbered step label ("① SERVER · FOUND ON YOUR NETWORK"). */
@Composable
fun StepLabel(n: Int, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(14.dp).background(Color(0x268FB9FF), CircleShape), contentAlignment = Alignment.Center) {
            Txt("$n", LumenType.style(8.5.sp, FontWeight.ExtraBold, LumenColors.Accent))
        }
        Txt(text.uppercase(), LumenType.style(9.5.sp, FontWeight.Bold, Color(0xCCAEB6C4), letterSpacing = 1.1.sp))
    }
}

/** `.mark-tile`: a server mark on a dark rounded tile. */
@Composable
fun MarkTile(kind: ServerKind, size: Dp = 30.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * 0.3f)
    Box(
        modifier.size(size).background(Color(0x59000000), shape).border(1.dp, Color(0x14FFFFFF), shape),
        contentAlignment = Alignment.Center,
    ) { ServerMark(kind, size = size * 0.53f) }
}

/** Round avatar: initial on a gradient, the account image on top when it loads. */
@Composable
fun Avatar(server: Server?, kind: ServerKind, user: SignedInUser?, size: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val initial = (user?.name?.firstOrNull() ?: '?').uppercaseChar().toString()
    val bg = when (kind) {
        ServerKind.PLEX -> Brush.linearGradient(listOf(Color(0xFF3B4F7A), Color(0xFF1C2540)))
        ServerKind.JELLYFIN -> Brush.linearGradient(listOf(Color(0xFF4A3F6E), Color(0xFF262040)))
        ServerKind.EMBY -> Brush.linearGradient(listOf(Color(0xFF3C5E3A), Color(0xFF1F3020)))
    }
    val px = (size.value * 2).toInt()
    val request = remember(user, server) {
        user?.avatarUrl?.let { resolver.public(ctx, it, px) }
            ?: if (server != null) user?.avatar?.let { resolver.coil(ctx, server, it, px, px) } else null
    }
    Box(modifier.size(size).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        Txt(initial, LumenType.style((size.value * 0.4f).sp, FontWeight.ExtraBold, Color(0xFFE8EEF8)))
        if (request != null) AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

/** `.spin`: a single rotating arc (900 ms linear) — one layer, no recomposition per frame. */
@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 12.dp) {
    val rot = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        while (true) { rot.snapTo(0f); rot.animateTo(360f, tween(900, easing = LinearEasing)) }
    }
    Canvas(modifier.size(size).graphicsLayer { rotationZ = rot.value }) {
        val w = 2.dp.toPx()
        drawCircle(Color(0x408FB9FF), radius = (this.size.minDimension - w) / 2, style = Stroke(w))
        drawArc(LumenColors.Accent, -90f, 90f, false, topLeft = Offset(w / 2, w / 2), size = Size(this.size.width - w, this.size.height - w), style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** A small check / plus / up-down / grip glyph. */
enum class Glyph { CHECK, PLUS, UP_DOWN, GRIP }

@Composable
fun GlyphIcon(glyph: Glyph, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.width / 24f
        val st = Stroke(2.4f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (glyph) {
            Glyph.CHECK -> drawPath(Path().apply { moveTo(4.5f * s, 12.5f * s); lineTo(9.5f * s, 17.5f * s); lineTo(19.5f * s, 6.5f * s) }, color, style = st)
            Glyph.PLUS -> {
                drawLine(color, Offset(12f * s, 5f * s), Offset(12f * s, 19f * s), 2.4f * s, StrokeCap.Round)
                drawLine(color, Offset(5f * s, 12f * s), Offset(19f * s, 12f * s), 2.4f * s, StrokeCap.Round)
            }
            Glyph.UP_DOWN -> {
                drawPath(Path().apply { moveTo(7f * s, 9f * s); lineTo(12f * s, 4f * s); lineTo(17f * s, 9f * s) }, color, style = st)
                drawPath(Path().apply { moveTo(7f * s, 15f * s); lineTo(12f * s, 20f * s); lineTo(17f * s, 15f * s) }, color, style = st)
            }
            Glyph.GRIP -> for (r in 0..2) for (c in 0..1) drawCircle(color, 1.9f * s, Offset((9f + c * 6f) * s, (6f + r * 6f) * s))
        }
    }
}

/** Glass push button (`.pill` button in the server cards): accent text; focus → white fill. */
@Composable
fun PillButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    onFocus: (Boolean) -> Unit = {},
    onClick: () -> Unit,
) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val click by rememberUpdatedState(onClick)
    val scale = remember { Animatable(1f) }
    LaunchedEffect(focused, pressed) {
        if (pressed) scale.animateTo(0.96f, tween(Motion.T_PRESS)) else scale.animateTo(if (focused) 1.06f else 1f, Motion.springPress())
    }
    val fill by animateFloatAsState(if (focused || primary) 1f else 0f, tween(110), label = "pbFill")
    val paneActive = LocalPaneActive.current
    val fg = if (focused || primary) LumenColors.OnLight else LumenColors.Accent
    Box(
        modifier
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); if (f != focused) { focused = f; onFocus(f) }; if (!f) pressed = false }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, { click() }) { p -> pressed = p } }
            .focusProperties { canFocus = paneActive }
            .focusable()
            .height(30.dp)
            .drawBehind {
                val cr = CornerRadius(9.dp.toPx())
                drawRoundRect(lerp(Color(0x14FFFFFF), Color.White, fill), cornerRadius = cr)
                drawRoundRect(lerp(SK.CardBorder, Color.White, fill), cornerRadius = cr, style = Stroke(1.dp.toPx()))
            }
            .padding(horizontal = 15.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, LumenType.style(11.5.sp, FontWeight.Bold, fg)) }
}

/**
 * Registers this focusable as "<section>/<key>" so the pane can restore focus to it (entering
 * from the nav, after a sheet closes). No recomposition when focus moves.
 */
@Composable
fun Modifier.focusKey(vm: SettingsViewModel, section: SettingsSection, key: String): Modifier {
    val fr = remember { FocusRequester() }
    val id = "${section.id}/$key"
    DisposableEffect(id, fr) {
        vm.registerFocus(id, fr)
        onDispose { vm.unregisterFocus(id, fr) }
    }
    return this.focusRequester(fr)
}

/** Glass card container (`.scard`). */
fun Modifier.glassCard(radius: Dp = 16.dp): Modifier = this
    .background(SK.Card, RoundedCornerShape(radius))
    .border(1.dp, SK.CardBorder, RoundedCornerShape(radius))

@Composable
fun HSpace(w: Dp) = Spacer(Modifier.width(w))

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))
