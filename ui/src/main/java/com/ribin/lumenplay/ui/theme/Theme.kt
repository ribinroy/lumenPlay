package com.ribin.lumenplay.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.data.R
import com.ribin.lumenplay.core.prefs.AppSettings

/** Colour tokens — generated from design/tokens.json (LumenTokens). */
object LumenColors {
    private val C = LumenTokens.Colors
    val Bg = C.Bg
    val Accent = C.Accent
    val AccentDeep = C.AccentDeep
    val AccentSoft = C.AccentSoft
    val Text = C.Text
    val Text2 = C.Text2
    val Muted = C.Muted
    val Muted2 = C.Muted2
    val On = C.On
    val Danger = C.Danger
    /** The ♡ (favorite) colour. */
    val Favorite = C.Favorite
    val Wait = C.Wait
    val Card = C.Card                   // rgba(255,255,255,.06)
    val CardFocus = C.CardFocus         // .12
    val Border = C.Border               // .10
    val CardBase = C.CardBase
    val CardPlaceholder = C.CardPlaceholder
    val Plex = C.Plex
    val JellyfinA = C.JellyfinA
    val JellyfinB = C.JellyfinB
    val Emby = C.Emby
    val DefaultAmbient = C.DefaultAmbient
    val OnLight = C.OnLight
    val Rim = C.Rim
    val ProgressTrack = C.ProgressTrack
    val ScrimEnd = C.ScrimEnd
    val Glass = C.Glass                 // white .04: glass panel / row base
    val Fill = C.Fill                   // white .08: chip / divider fill
    val Edge = C.Edge                   // white .14: sheet / control edge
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
private fun LumenTokens.ShadowToken.toShadow() = Shadow(color, Offset(0f, y), blur)
val TextShadowSoft = LumenTokens.Shadows.Soft.toShadow()
val TextShadowTitle = LumenTokens.Shadows.Title.toShadow()
val TextShadowCard = LumenTokens.Shadows.Card.toShadow()

/** Manrope type scale from the mocks (sizes are dp == sp on the 960×540 canvas). */
object LumenType {
    fun style(size: TextUnit, weight: FontWeight, color: Color, letterSpacing: TextUnit = TextUnit.Unspecified, shadow: Shadow? = null, lineHeight: TextUnit = TextUnit.Unspecified) =
        TextStyle(fontFamily = Manrope, fontSize = size, fontWeight = weight, color = color, letterSpacing = letterSpacing, shadow = shadow, lineHeight = lineHeight)

    private fun style(t: LumenTokens.TypeToken) = style(
        t.size.sp, FontWeight(t.weight), t.color,
        letterSpacing = t.letterSpacing?.sp ?: TextUnit.Unspecified,
        shadow = t.shadow?.toShadow(),
    )
    private val T = LumenTokens.Type

    /** `.src` — "PLEX" source line. */
    val Source = style(T.Source)
    /** `.h-title` — Home details title. */
    val HeroTitle = style(T.HeroTitle)
    /** `.meta`. */
    val Meta = style(T.Meta)
    val Overview = style(T.Overview)
    val Clock = style(T.Clock)
    val Nav = style(T.Nav)
    val RowHeading = style(T.RowHeading)
    val RowSub = style(T.RowSub)
    val CardTitle = style(T.CardTitle)
    val CardSub = style(T.CardSub)
    val Chip = style(T.Chip)
    val Button = style(T.Button)
    val Label = style(T.Label)
}

/** Motion tokens — mock/motion.md "Tokens", values from design/tokens.json. */
object Motion {
    private fun <T> spring(t: LumenTokens.SpringToken): FiniteAnimationSpec<T> = androidx.compose.animation.core.spring(dampingRatio = t.dampingRatio, stiffness = t.stiffness)
    fun <T> springFocus(): FiniteAnimationSpec<T> = spring(LumenTokens.Spring.Focus)
    fun <T> springPress(): FiniteAnimationSpec<T> = spring(LumenTokens.Spring.Press)
    fun <T> springRow(): FiniteAnimationSpec<T> = spring(LumenTokens.Spring.Row)
    fun <T> springLift(): FiniteAnimationSpec<T> = spring(LumenTokens.Spring.Lift)
    fun <T> springSize(): FiniteAnimationSpec<T> = spring(LumenTokens.Spring.Size)
    val EaseOut = LumenTokens.Easing.EaseOut
    val EaseIn = LumenTokens.Easing.EaseIn
    const val T_PRESS = LumenTokens.Duration.Press
    const val T_QUICK = LumenTokens.Duration.Quick
    const val T_FAST = LumenTokens.Duration.Fast
    const val T_FADE = LumenTokens.Duration.Fade
    const val T_DIM = LumenTokens.Duration.Dim
    const val T_UI = LumenTokens.Duration.Ui
    const val T_ENTER = LumenTokens.Duration.Enter
    const val T_REVEAL = LumenTokens.Duration.Reveal
    /** Ambient colour cross-fade — LumenTV's real value (its AmbientGlow uses tween(5500)). */
    const val T_AMBIENT = LumenTokens.Duration.Ambient
}

/** Layout constants of the 960×540 design canvas. */
object Grid {
    val W = LumenTokens.Spacing.CanvasW
    val H = LumenTokens.Spacing.CanvasH
    val EdgeX = LumenTokens.Spacing.EdgeX          // content left edge / carousel anchor
    val HeaderTop = LumenTokens.Spacing.HeaderTop
    val HeaderSide = LumenTokens.Spacing.HeaderSide
    val CardGap = LumenTokens.Spacing.CardGap
}

/**
 * "Lightweight mode" (Settings, default OFF = the full LumenTV look). When ON, expensive
 * visuals degrade: ambient blobs stop drifting (static tint), poster reveal is a plain fade,
 * details / row cross-fades are shortened. Layout, focus rim, zoom-on-focus and navigation
 * are identical either way. Provided once at the app root (see LumenPlayRoot).
 */
val LocalLightweight = staticCompositionLocalOf { false }

/**
 * Every user preference (Settings), provided at the app root from the SettingsStore's hot
 * state. Dynamic local: only composables that read it recompose when a setting changes.
 */
val LocalAppSettings = compositionLocalOf { AppSettings.DEFAULT }
