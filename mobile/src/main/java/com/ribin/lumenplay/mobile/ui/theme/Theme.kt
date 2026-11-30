package com.ribin.lumenplay.mobile.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.mobile.R

/** LumenTV / LumenPlay dark-glass palette (same values as the TV app's LumenColors). */
object Lumen {
    val Bg = Color(0xFF05070D)
    val Accent = Color(0xFF8FB9FF)
    val AccentDeep = Color(0xFF7FA6FF)
    val AccentSoft = Color(0xFFCFE0FF)
    val Text = Color(0xFFFFFFFF)
    val Text2 = Color(0xFFEEF1F6)
    val Muted = Color(0xFFAEB6C4)
    val Muted2 = Color(0xFF8A93A6)
    val Card = Color(0x0FFFFFFF)
    val Border = Color(0x1AFFFFFF)
    val CardBase = Color(0xFF151A24)
    val Plex = Color(0xFFE5A00D)
    val Jellyfin = Color(0xFFAA5CC3)
    val Emby = Color(0xFF52B54B)
    val OnLight = Color(0xFF0A0E16)
    val Progress = Brush.horizontalGradient(listOf(AccentSoft, AccentDeep))

    fun of(kind: ServerKind) = when (kind) {
        ServerKind.PLEX -> Plex
        ServerKind.JELLYFIN -> Jellyfin
        ServerKind.EMBY -> Emby
    }
}

val Manrope = FontFamily(
    Font(R.font.manrope_regular, FontWeight.Normal),
    Font(R.font.manrope_regular, FontWeight.Medium),
    Font(R.font.manrope_semibold, FontWeight.SemiBold),
    Font(R.font.manrope_bold, FontWeight.Bold),
    Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
)

private val scheme = darkColorScheme(
    primary = Lumen.Accent,
    onPrimary = Lumen.OnLight,
    primaryContainer = Lumen.AccentDeep,
    secondary = Lumen.AccentSoft,
    background = Lumen.Bg,
    onBackground = Lumen.Text,
    surface = Color(0xFF0C111B),
    onSurface = Lumen.Text,
    surfaceVariant = Lumen.CardBase,
    onSurfaceVariant = Lumen.Muted,
    surfaceContainer = Color(0xFF111723),
    surfaceContainerHigh = Color(0xFF161D2B),
    outline = Color(0x33FFFFFF),
    error = Color(0xFFFF8A80),
)

private fun t(size: Int, weight: FontWeight, line: Int) =
    TextStyle(fontFamily = Manrope, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp)

/** Sizes from the web app's phone mode (styles/mobile): titles 28 / 36, rows 17, cards 13. */
private val typography = Typography(
    displaySmall = t(28, FontWeight.ExtraBold, 36),
    headlineMedium = t(24, FontWeight.ExtraBold, 30),
    headlineSmall = t(20, FontWeight.Bold, 26),
    titleLarge = t(18, FontWeight.Bold, 24),
    titleMedium = t(17, FontWeight.Bold, 22),
    titleSmall = t(14, FontWeight.Bold, 20),
    bodyLarge = t(16, FontWeight.Medium, 23),
    bodyMedium = t(14, FontWeight.Medium, 20),
    bodySmall = t(13, FontWeight.Medium, 18),
    labelLarge = t(15, FontWeight.Bold, 20),
    labelMedium = t(12, FontWeight.Bold, 16),
    labelSmall = t(11, FontWeight.Bold, 14),
)

@Composable
fun LumenMobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
