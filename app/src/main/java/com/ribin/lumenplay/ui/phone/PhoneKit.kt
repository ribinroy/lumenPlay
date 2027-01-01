package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.PlayPause
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.width
import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.drawPeople
import com.ribin.lumenplay.ui.player.drawSliders
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType

/*
 * The phone layout's building blocks. Same design language as the TV screens — LumenColors,
 * Manrope (LumenType.style), ServerMark / MarkTile, CodeTiles, SuccessMark, AmbientGlow — at
 * the web app's phone-mode sizes (tv/web/src/styles/mobile/, CSS px == dp), and driven by
 * touch instead of focus: a press dips the element, a tap acts.
 */

/**
 * The TV design, sized for a phone: [BOX] scales TV canvas dp (buttons, cards, chips) and
 * [TEXT] scales TV type (LumenType sp), so a phone keeps the TV's proportions — compact
 * buttons, readable card text — at touch size. (The TV canvas renders 960 dp across a TV; a
 * phone is ~412 dp across and held closer, hence the gentle up-scale.)
 */
object TvScale {
    const val BOX = 1.2f
    const val TEXT = 1.3f
    fun dp(tv: Float) = (tv * BOX).dp
    fun sp(tv: Float) = (tv * TEXT).sp
}

/** Phone type: the TV's LumenType sizes × [TvScale.TEXT] (headings capped for a narrow screen). */
object PT {
    private fun s(tv: Float, w: FontWeight, c: Color, ls: Float = 0f, lh: Float = 0f) =
        LumenType.style(TvScale.sp(tv), w, c, letterSpacing = (ls * TvScale.TEXT).sp, lineHeight = if (lh > 0f) TvScale.sp(lh) else TextUnit.Unspecified)
    private fun f(size: Float, w: FontWeight, c: Color, ls: Float = 0f, lh: Float = 0f) =
        LumenType.style(size.sp, w, c, letterSpacing = ls.sp, lineHeight = if (lh > 0f) lh.sp else TextUnit.Unspecified)

    // onboarding (TV: eyebrow 10, h1 ~40 — capped at 32 on a phone)
    val Eyebrow = s(10f, FontWeight.Bold, LumenColors.Accent, ls = 1.2f)
    val H1 = f(32f, FontWeight.ExtraBold, LumenColors.Text, ls = -0.6f, lh = 38f)
    val H2 = f(26f, FontWeight.ExtraBold, LumenColors.Text, ls = -0.4f, lh = 32f)
    val Lead = s(11.5f, FontWeight.Medium, LumenColors.Muted, lh = 17f)
    val Body = s(10.5f, FontWeight.Medium, LumenColors.Muted, lh = 15f)
    val OptTitle = s(14f, FontWeight.ExtraBold, LumenColors.Text, ls = -0.2f)
    val OptText = s(10f, FontWeight.Medium, LumenColors.Muted, lh = 14.5f)
    val PaneTitle = s(14f, FontWeight.ExtraBold, LumenColors.Text)
    val PaneSub = s(9.5f, FontWeight.Medium, LumenColors.Muted2)
    val Label = s(8.5f, FontWeight.Bold, LumenTokens.Colors.Label, ls = 1.4f)
    val Instr = s(10.5f, FontWeight.Medium, LumenColors.Muted, lh = 15f)
    val Waiting = s(10f, FontWeight.Medium, LumenColors.Text2)
    val Small = s(9.5f, FontWeight.SemiBold, LumenColors.Muted2)
    /** TV `LumenType.Button` (13.5). */
    val Button = s(12f, FontWeight.Bold, LumenTokens.Colors.Button)
    // Home / Details (TV LumenType)
    val RowHead = s(12.5f, FontWeight.Bold, LumenColors.Text, ls = 0.2f)
    val RowSub = s(11f, FontWeight.SemiBold, LumenColors.Muted)
    val Source = s(10f, FontWeight.Bold, LumenColors.Accent, ls = 1.2f)
    val HeroTitle = f(30f, FontWeight.ExtraBold, LumenColors.Text, ls = -0.4f, lh = 36f)
    val HeroMeta = s(11f, FontWeight.Medium, LumenColors.Muted)
    val Overview = s(10.5f, FontWeight.Medium, LumenTokens.Colors.Overview, lh = 15f)
    val CardTitle = s(10.5f, FontWeight.Bold, LumenColors.Text)
    val CardSub = s(8.5f, FontWeight.SemiBold, LumenTokens.Colors.CardSub)
    val Chip = s(8.5f, FontWeight.Bold, LumenTokens.Colors.Chip, ls = 0.5f)
    val Nav = s(11f, FontWeight.SemiBold, LumenColors.Text2, ls = 0.1f)
}

/** Touch press feedback (the web's `:active` scale) + tap (+ [onLongClick]), no ripple. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.press(scale: Float = 0.97f, enabled: Boolean = true, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val k by animateFloatAsState(if (pressed) scale else 1f, spring(dampingRatio = 0.6f, stiffness = 1100f), label = "press")
    this.graphicsLayer { scaleX = k; scaleY = k }.then(
        if (onLongClick == null) Modifier.clickable(src, indication = null, enabled = enabled, onClick = onClick)
        else Modifier.combinedClickable(src, indication = null, enabled = enabled, onLongClick = onLongClick, onClick = onClick),
    )
}

/** The thin white glass rim (CSS `inset 0 0 0 1.5px rgba(255,255,255,.1)`). */
fun Modifier.rim(radius: Dp, color: Color = LumenColors.Border, width: Dp = 1.5.dp): Modifier =
    this.border(width, color, RoundedCornerShape(radius))

/** A server's tint (the cards' / panes' radial glow). */
fun tintOf(kind: ServerKind): Color = when (kind) {
    ServerKind.PLEX -> LumenColors.Plex
    ServerKind.JELLYFIN -> Color(0xFF7A5CD0)
    ServerKind.EMBY -> LumenColors.Emby
}

/**
 * Glass surface: a radial glow of [tint] anchored at ([glowX], [glowY]) (fractions of the box
 * width, dp from the top) over white 5 % on dark, with the white rim. `.opt-*` / `.pane-*`.
 */
fun Modifier.glass(
    radius: Dp,
    tint: Color? = null,
    glowRadius: Dp = 300.dp,
    glowX: Float = 0.15f,
    glowY: Dp = 30.dp,
    strength: Float = 0.2f,
    base: Color = Color(0x0DFFFFFF),
    under: Color = Color.Transparent,
): Modifier = this
    .clip(RoundedCornerShape(radius))
    // frosted: the page's background, blurred, under the tint (Android 12+)
    .backdropBlur(RoundedCornerShape(radius))
    .drawBehind {
        val cr = CornerRadius(radius.toPx())
        if (under != Color.Transparent) drawRoundRect(under, cornerRadius = cr)
        drawRoundRect(base, cornerRadius = cr)
        if (tint != null) {
            val c = Offset(size.width * glowX, glowY.toPx())
            drawRect(
                Brush.radialGradient(
                    0f to tint.copy(alpha = strength), 0.45f to tint.copy(alpha = strength * 0.38f), 1f to tint.copy(alpha = 0f),
                    center = c, radius = glowRadius.toPx(),
                ),
            )
        }
    }
    .rim(radius)

/**
 * The TV's button (`LumenButton`: 38 dp tall, radius 10, 1 dp rim, Manrope bold 13.5) at phone
 * scale. [primary] is the TV's focused look (white, dark text) — on touch the main action
 * stays lit; [accent] = the accent label of the TV's `.pill-btn` (links).
 */
@Composable
fun PillBtn(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    accent: Boolean = false,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** Square, [leading] only ([text] stays its accessible label): Details' ♡ and ⋯. */
    iconOnly: Boolean = false,
    onClick: () -> Unit,
) {
    val h = TvScale.dp(38f)
    val shape = RoundedCornerShape(TvScale.dp(10f))
    Row(
        modifier
            .press(0.96f, enabled, onClick = onClick)
            .height(h)
            .then(
                if (primary) Modifier.background(Color.White, shape)
                else Modifier.backdropBlur(shape).background(LumenColors.Fill, shape).border(1.dp, LumenColors.Border, shape),
            )
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            // tighter than the TV's 18 dp: on a phone the TV padding left "Resume · time left" and
            // "From start" mostly padding
            .then(if (iconOnly) Modifier.width(h).semantics { contentDescription = text } else Modifier.padding(horizontal = TvScale.dp(12f))),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (iconOnly) { leading?.invoke(); return@Row }
        leading?.let { it(); Spacer(Modifier.size(TvScale.dp(6f))) }
        Txt(text, PT.Button.copy(color = when { primary -> LumenColors.OnLight; accent -> LumenColors.Accent; else -> LumenTokens.Colors.Button }))
        trailing?.let { Spacer(Modifier.size(TvScale.dp(5f))); it() }
    }
}

/** Round glass icon button (Back): TV round-button size at phone scale, dark glass with the rim. */
@Composable
fun CircleBtn(modifier: Modifier = Modifier, size: Dp = 44.dp, onClick: () -> Unit, glyph: @Composable () -> Unit) {
    Box(
        modifier.press(0.92f, onClick = onClick).size(size)
            .backdropBlur(CircleShape, 16.dp, LocalScreenBackdrop.current)
            .background(Color(0x800A0D14), CircleShape).border(1.5.dp, LumenColors.Edge, CircleShape),
        contentAlignment = Alignment.Center,
    ) { glyph() }
}

/** Line glyphs drawn like the web's SVG icons (2 px strokes, round caps). */
enum class Glyph { BACK, CHEVRON, CHEVRON_DOWN, CHEVRON_UP, EXTERNAL, PLAY, PAUSE, REPLAY, BACK10, FWD30, KEY, CHECK, CLOSE, AUDIO, SUBS, MOON, SPEED, ZOOM, STACK, CAST, CAST_ON, STOP, MINUS, PLUS, PEOPLE, QUALITY }

private fun DrawScope.drawPlay(color: Color) {
    val u = size.width / 24f
    drawPath(Path().apply { moveTo(7f * u, 4.5f * u); lineTo(19.5f * u, 12f * u); lineTo(7f * u, 19.5f * u); close() }, color)
}
private fun DrawScope.drawPause(color: Color) {
    val u = size.width / 24f
    for (x in listOf(6f, 14f)) drawRoundRect(color, Offset(x * u, 4.5f * u), Size(4f * u, 15f * u), CornerRadius(1.5f * u))
}

/** Play and pause turning into each other ([PlayPause]), as the phone draws them. */
@Composable
internal fun PlayPauseIcon(playing: Boolean, color: Color, size: Dp, modifier: Modifier = Modifier) = PlayPause(playing, size, modifier, play = { drawPlay(color) }, pause = { drawPause(color) })

@Composable
fun GlyphIcon(g: Glyph, color: Color, modifier: Modifier = Modifier, size: Dp = 20.dp, stroke: Dp = 2.2.dp) {
    Canvas(modifier.size(size)) {
        val u = this.size.width / 24f
        val st = Stroke(stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(vararg pts: Float) {
            val p = Path()
            p.moveTo(pts[0] * u, pts[1] * u)
            var i = 2
            while (i < pts.size) { p.lineTo(pts[i] * u, pts[i + 1] * u); i += 2 }
            drawPath(p, color, style = st)
        }
        when (g) {
            Glyph.BACK -> line(15f, 5f, 8f, 12f, 15f, 19f)
            Glyph.CHEVRON -> line(9f, 5f, 16f, 12f, 9f, 19f)
            Glyph.CHEVRON_DOWN -> line(6f, 9f, 12f, 15f, 18f, 9f)
            Glyph.CHEVRON_UP -> line(6f, 15f, 12f, 9f, 18f, 15f)
            Glyph.EXTERNAL -> { line(8f, 16f, 17f, 7f); line(9f, 7f, 17f, 7f, 17f, 15f) }
            Glyph.CHECK -> line(5f, 12.5f, 10f, 17.5f, 19f, 7f)
            Glyph.MINUS -> line(5f, 12f, 19f, 12f)
            Glyph.PLUS -> { line(5f, 12f, 19f, 12f); line(12f, 5f, 12f, 19f) }
            Glyph.CLOSE -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
            Glyph.PLAY -> drawPlay(color)
            Glyph.PAUSE -> drawPause(color)
            Glyph.REPLAY -> {
                drawArc(color, -200f, 290f, false, topLeft = Offset(4f * u, 4f * u), size = Size(16f * u, 16f * u), style = st)
                line(3.5f, 4.5f, 3.8f, 9.2f, 8.5f, 9f)
            }
            Glyph.BACK10, Glyph.FWD30 -> {
                val back = g == Glyph.BACK10
                drawArc(color, if (back) -230f else -130f, 320f, false, topLeft = Offset(3.5f * u, 3.5f * u), size = Size(17f * u, 17f * u), style = st)
                if (back) line(4f, 3.5f, 4.3f, 8.2f, 9f, 8f) else line(20f, 3.5f, 19.7f, 8.2f, 15f, 8f)
            }
            Glyph.KEY -> {
                drawCircle(color, 4f * u, Offset(8f * u, 12f * u), style = st)
                line(12f, 12f, 20f, 12f, 20f, 15f); line(17f, 12f, 17f, 14.5f)
            }
            Glyph.MOON -> {
                val p = Path().apply {
                    moveTo(19f * u, 14.5f * u)
                    cubicTo(14f * u, 16.5f * u, 8f * u, 12f * u, 10f * u, 5f * u)
                    cubicTo(5.5f * u, 6.5f * u, 3.5f * u, 12.5f * u, 7f * u, 16.5f * u)
                    cubicTo(10.5f * u, 20.5f * u, 16.5f * u, 19.5f * u, 19f * u, 14.5f * u); close()
                }
                drawPath(p, color, style = st)
            }
            Glyph.SPEED -> {
                drawArc(color, 135f, 270f, false, topLeft = Offset(3.5f * u, 3.5f * u), size = Size(17f * u, 17f * u), style = st)
                line(12f, 12f, 15.5f, 8.5f)
            }
            Glyph.ZOOM -> { line(4f, 9f, 4f, 4f, 9f, 4f); line(15f, 4f, 20f, 4f, 20f, 9f); line(20f, 15f, 20f, 20f, 15f, 20f); line(9f, 20f, 4f, 20f, 4f, 15f) }
            Glyph.PEOPLE -> drawPeople(color)
            Glyph.QUALITY -> drawSliders(color)
            Glyph.STACK -> {
                drawRoundRect(color, Offset(3f * u, 8f * u), Size(14f * u, 11f * u), CornerRadius(2.2f * u), style = st)
                line(7f, 5f, 19.5f, 5f, 21f, 6.5f, 21f, 15f)
            }
            // the standard Cast mark: a screen open at its lower left, three waves from that corner
            Glyph.CAST, Glyph.CAST_ON -> {
                line(3f, 8.5f, 3f, 6.5f, 4.5f, 5f, 19.5f, 5f, 21f, 6.5f, 21f, 17.5f, 19.5f, 19f, 13.5f, 19f)
                drawArc(color, -90f, 90f, false, topLeft = Offset(-5f * u, 11f * u), size = Size(16f * u, 16f * u), style = st)
                drawArc(color, -90f, 90f, false, topLeft = Offset(-1f * u, 15f * u), size = Size(8f * u, 8f * u), style = st)
                drawCircle(color, 1.4f * u, Offset(3.4f * u, 18.6f * u))
                // connected: the screen fills (Material's cast_connected)
                if (g == Glyph.CAST_ON) drawRoundRect(color.copy(alpha = color.alpha * 0.85f), Offset(7.5f * u, 8.5f * u), Size(10f * u, 7f * u), CornerRadius(1.2f * u))
            }
            Glyph.STOP -> drawRoundRect(color, Offset(6.5f * u, 6.5f * u), Size(11f * u, 11f * u), CornerRadius(2f * u))
            Glyph.AUDIO -> { line(6f, 9f, 6f, 15f); line(10f, 5f, 10f, 19f); line(14f, 8f, 14f, 16f); line(18f, 10.5f, 18f, 13.5f) }
            Glyph.SUBS -> {
                drawRoundRect(color, Offset(3.5f * u, 5.5f * u), Size(17f * u, 13f * u), CornerRadius(3f * u), style = st)
                line(7f, 13.5f, 11f, 13.5f); line(13f, 13.5f, 17f, 13.5f); line(7f, 10.5f, 15f, 10.5f)
            }
        }
    }
}

/**
 * The TV's AmbientGlow (three drifting tinted blobs + vignette, drawn in 960×540 canvas dp),
 * stretched over the whole phone screen — the same component, not a copy.
 */
@Composable
fun PhoneAmbient(tint: Color, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        // uniform "cover" scale from the top-left (the blobs keep their shape; a portrait phone
        // shows the canvas's left part, where the main glow sits)
        val k = maxOf(maxWidth / Grid.W, maxHeight / Grid.H)
        Box(
            Modifier.requiredSize(Grid.W, Grid.H).graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = k; scaleY = k
                // requiredSize centres the canvas box on an axis where it overflows: move it
                // back to the top-left corner
                translationX = ((Grid.W.toPx() - maxWidth.toPx()) / 2f).coerceAtLeast(0f)
                translationY = ((Grid.H.toPx() - maxHeight.toPx()) / 2f).coerceAtLeast(0f)
            },
        ) { AmbientGlow(tint) }
    }
}

/** `.status-pill` — dot + caps label (green = found / connected). */
@Composable
fun PhoneStatusPill(text: String, color: Color = LumenColors.On, modifier: Modifier = Modifier) {
    Row(
        modifier.height(26.dp).background(color.copy(alpha = 0.10f), RoundedCornerShape(13.dp)).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Txt(text, LumenType.style(12.sp, FontWeight.Bold, color, letterSpacing = 0.4.sp), Modifier.padding(start = 8.dp))
    }
}

/** Phone window: edge to edge with the status bar shown (the theme is full-screen for the TV). */
object PhoneWindow {
    fun setUp(activity: ComponentActivity) {
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        @Suppress("DEPRECATION")
        activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    /** Immersive landscape for the player; [on] = false restores the browsing window. */
    fun player(activity: Activity, on: Boolean) {
        val ctl = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (on) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctl.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ctl.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}
