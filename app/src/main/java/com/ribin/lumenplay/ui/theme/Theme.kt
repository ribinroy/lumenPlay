package com.ribin.lumenplay.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.R

/** Colour tokens — mock/assets/lumen.css `:root`. */
object LumenColors {
    val Bg = Color(0xFF05070D)
    val Accent = Color(0xFF8FB9FF)
    val AccentDeep = Color(0xFF7FA6FF)
    val AccentSoft = Color(0xFFCFE0FF)
    val Text = Color(0xFFFFFFFF)
    val Text2 = Color(0xFFEEF1F6)
    val Muted = Color(0xFFAEB6C4)
    val Muted2 = Color(0xFF8A93A6)
    val On = Color(0xFF63D6A0)
    val Card = Color(0x0FFFFFFF)        // rgba(255,255,255,.06)
    val CardFocus = Color(0x1FFFFFFF)   // .12
    val Border = Color(0x1AFFFFFF)      // .10
    val CardBase = Color(0xFF151A24)
    val Plex = Color(0xFFE5A00D)
    val JellyfinA = Color(0xFFAA5CC3)
    val JellyfinB = Color(0xFF00A4DC)
    val Emby = Color(0xFF52B54B)
    val DefaultAmbient = Color(0xFF2F6FB0)
    val OnLight = Color(0xFF0A0E16)
    val ProgressBrush = Brush.horizontalGradient(listOf(AccentSoft, AccentDeep))
}

val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_medium, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
    Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
)

/** Soft drop shadow for text over bright art (never a boxed scrim). */
val TextShadowSoft = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 1f), 10f)
val TextShadowTitle = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 2f), 18f)
val TextShadowCard = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1f), 4f)

/** Manrope type scale from the mocks (sizes are dp == sp on the 960×540 canvas). */
object LumenType {
    fun style(size: TextUnit, weight: FontWeight, color: Color, letterSpacing: TextUnit = TextUnit.Unspecified, shadow: Shadow? = null, lineHeight: TextUnit = TextUnit.Unspecified) =
        TextStyle(fontFamily = Manrope, fontSize = size, fontWeight = weight, color = color, letterSpacing = letterSpacing, shadow = shadow, lineHeight = lineHeight)

    /** `.src` — "PLEX" source line. */
    val Source = style(10.sp, FontWeight.Bold, LumenColors.Accent, letterSpacing = 1.2.sp)
    /** `.h-title` — Home details title. */
    val HeroTitle = style(32.sp, FontWeight.ExtraBold, LumenColors.Text, letterSpacing = (-0.4).sp, shadow = TextShadowTitle)
    /** `.meta`. */
    val Meta = style(13.sp, FontWeight.Medium, LumenColors.Muted)
    val Overview = style(12.sp, FontWeight.Medium, Color(0xD1AEB6C4))
    val Clock = style(15.sp, FontWeight.Medium, LumenColors.Text2, shadow = TextShadowSoft)
    val Nav = style(12.5.sp, FontWeight.SemiBold, LumenColors.Text2, letterSpacing = 0.1.sp)
    val RowHeading = style(12.5.sp, FontWeight.Bold, LumenColors.Text, letterSpacing = 0.2.sp)
    val RowSub = style(11.sp, FontWeight.SemiBold, LumenColors.Muted)
    val CardTitle = style(10.5.sp, FontWeight.Bold, LumenColors.Text)
    val CardSub = style(8.5.sp, FontWeight.SemiBold, Color(0xB8FFFFFF))
    val Chip = style(8.5.sp, FontWeight.Bold, Color(0xFFDDE3EE), letterSpacing = 0.5.sp)
    val Button = style(13.5.sp, FontWeight.Bold, Color(0xFFE6EAF2))
    val Label = style(10.sp, FontWeight.Bold, Color(0xB3AEB6C4), letterSpacing = 1.2.sp)
}

/** Motion tokens — mock/motion.md "Tokens". */
object Motion {
    fun <T> springFocus(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.7f, stiffness = 1100f)
    fun <T> springPress(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.6f, stiffness = 1100f)
    fun <T> springRow(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.9f, stiffness = 700f)
    fun <T> springLift(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.75f, stiffness = 900f)
    fun <T> springSize(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.85f, stiffness = 500f)
    val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val EaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    const val T_FAST = 120
    const val T_UI = 200
    const val T_REVEAL = 450
    /** Ambient colour cross-fade — LumenTV's real value (its AmbientGlow uses tween(5500)). */
    const val T_AMBIENT = 5500
}

/** Layout constants of the 960×540 design canvas. */
object Grid {
    val W = 960.dp
    val H = 540.dp
    val EdgeX = 48.dp          // content left edge / carousel anchor
    val HeaderTop = 22.dp
    val HeaderSide = 36.dp
}

/**
 * "Lightweight mode" (Settings, default OFF = the full LumenTV look). When ON, expensive
 * visuals degrade: ambient blobs stop drifting (static tint), poster reveal is a plain fade,
 * details / row cross-fades are shortened. Layout, focus rim, zoom-on-focus and navigation
 * are identical either way. Provided once at the app root (see LumenPlayRoot).
 */
val LocalLightweight = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * Every user preference (Settings), provided at the app root from the SettingsStore's hot
 * state. Dynamic local: only composables that read it recompose when a setting changes.
 */
val LocalAppSettings = androidx.compose.runtime.compositionLocalOf { com.ribin.lumenplay.core.prefs.AppSettings.DEFAULT }
