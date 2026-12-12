// GENERATED — edit design/tokens.json, then run `node design/generate.mjs`. Do not edit by hand.
package com.ribin.lumenplay.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Raw design tokens (design/tokens.json). Use them through Theme.kt (LumenColors, LumenType, Motion, Grid). */
object LumenTokens {
    @Immutable class ShadowToken(val color: Color, val y: Float, val blur: Float)
    /** [size] / [letterSpacing] in sp, [weight] 100…900. */
    @Immutable class TypeToken(val size: Float, val weight: Int, val color: Color, val letterSpacing: Float?, val shadow: ShadowToken?)
    @Immutable class SpringToken(val dampingRatio: Float, val stiffness: Float)
    @Immutable class TouchDims(val gutter: Dp, val cardGap: Dp, val posterW: Dp, val posterH: Dp, val landW: Dp, val landH: Dp, val backdropH: Dp)

    object Colors {
        val Bg = Color(0xFF05070D)
        val Accent = Color(0xFF8FB9FF)
        val AccentDeep = Color(0xFF7FA6FF)
        val AccentSoft = Color(0xFFCFE0FF)
        val Text = Color(0xFFFFFFFF)
        val Text2 = Color(0xFFEEF1F6)
        val Muted = Color(0xFFAEB6C4)
        val Muted2 = Color(0xFF8A93A6)
        val On = Color(0xFF63D6A0)
        val Danger = Color(0xFFFF8A80)
        val Favorite = Color(0xFFFF7D95)
        val Wait = Color(0xFFE7B24A)
        val OnLight = Color(0xFF0A0E16)
        val Card = Color(0x0FFFFFFF)
        val CardFocus = Color(0x1FFFFFFF)
        val Border = Color(0x1AFFFFFF)
        val CardBase = Color(0xFF151A24)
        val CardPlaceholder = Color(0xFF26324A)
        val Plex = Color(0xFFE5A00D)
        val JellyfinA = Color(0xFFAA5CC3)
        val JellyfinB = Color(0xFF00A4DC)
        val Emby = Color(0xFF52B54B)
        val DefaultAmbient = Color(0xFF2F6FB0)
        val Overview = Color(0xD1AEB6C4)
        val CardSub = Color(0xB8FFFFFF)
        val Chip = Color(0xFFDDE3EE)
        val Button = Color(0xFFE6EAF2)
        val Label = Color(0xB3AEB6C4)
        val Rim = Color(0xF2FFFFFF)
        val ProgressTrack = Color(0x38FFFFFF)
        val ScrimEnd = Color(0xE6000000)
        val Glass = Color(0x0AFFFFFF)
        val Fill = Color(0x14FFFFFF)
        val Edge = Color(0x24FFFFFF)
    }

    object Shadows {
        val Soft = ShadowToken(Color(0xD9000000), 1f, 10f)
        val Title = ShadowToken(Color(0x80000000), 2f, 18f)
        val Card = ShadowToken(Color(0x99000000), 1f, 4f)
    }

    object Type {
        val Source = TypeToken(10f, 700, Colors.Accent, 1.2f, null)
        val HeroTitle = TypeToken(32f, 800, Colors.Text, -0.4f, Shadows.Title)
        val Meta = TypeToken(13f, 500, Colors.Muted, null, null)
        val Overview = TypeToken(12f, 500, Colors.Overview, null, null)
        val Clock = TypeToken(15f, 500, Colors.Text2, null, Shadows.Soft)
        val Nav = TypeToken(12.5f, 600, Colors.Text2, 0.1f, null)
        val RowHeading = TypeToken(12.5f, 700, Colors.Text, 0.2f, null)
        val RowSub = TypeToken(11f, 600, Colors.Muted, null, null)
        val CardTitle = TypeToken(10.5f, 700, Colors.Text, null, null)
        val CardSub = TypeToken(8.5f, 600, Colors.CardSub, null, null)
        val Chip = TypeToken(8.5f, 700, Colors.Chip, 0.5f, null)
        val Button = TypeToken(13.5f, 700, Colors.Button, null, null)
        val Label = TypeToken(10f, 700, Colors.Label, 1.2f, null)
    }

    object Radius {
        val Card = 12.dp
        val GlassRow = 12.dp
        val Button = 10.dp
        val PillButton = 9.dp
        val Chip = 4.dp
        val Badge = 3.9.dp
        val Pill = 99.dp
    }

    object Spacing {
        val CanvasW = 960.dp
        val CanvasH = 540.dp
        val EdgeX = 48.dp
        val HeaderTop = 22.dp
        val HeaderSide = 36.dp
        val CardGap = 12.dp
    }

    /** Durations in ms. */
    object Duration {
        const val Press = 70
        const val Quick = 110
        const val Fast = 120
        const val Fade = 160
        const val Dim = 180
        const val Ui = 200
        const val Enter = 320
        const val Reveal = 450
        const val Ambient = 5500
    }

    object Easing {
        val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
        val EaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    }

    object Spring {
        val Focus = SpringToken(0.7f, 1100f)
        val Press = SpringToken(0.6f, 1100f)
        val Row = SpringToken(0.9f, 700f)
        val Lift = SpringToken(0.75f, 900f)
        val Size = SpringToken(0.85f, 500f)
    }

    object Card {
        val LandscapeH = 114.dp
        val PosterH = 125.dp
        const val FocusScale = 1.1f
        const val PressScale = 0.96f
        const val RowDim = 0.72f
        val RimWidth = 1.5.dp
        val ProgressH = 3.dp
        val Inset = 6.dp
        val TextStart = 9.dp
        val TextEnd = 8.dp
        val TextBottom = 9.dp
        val EnterRise = 8.dp
    }

    object Phone {
        const val MaxShortSide = 600
        val TabBarH = 58.dp
        val Portrait = TouchDims(gutter = 18.dp, cardGap = 12.dp, posterW = 160.dp, posterH = 240.dp, landW = 233.dp, landH = 131.dp, backdropH = 320.dp)
        val Landscape = TouchDims(gutter = 24.dp, cardGap = 12.dp, posterW = 109.dp, posterH = 163.dp, landW = 233.dp, landH = 131.dp, backdropH = 300.dp)
        val Tablet = TouchDims(gutter = 32.dp, cardGap = 16.dp, posterW = 133.dp, posterH = 200.dp, landW = 293.dp, landH = 165.dp, backdropH = 480.dp)
        val TabletLandscape = TouchDims(gutter = 32.dp, cardGap = 16.dp, posterW = 133.dp, posterH = 200.dp, landW = 293.dp, landH = 165.dp, backdropH = 420.dp)
    }
}
