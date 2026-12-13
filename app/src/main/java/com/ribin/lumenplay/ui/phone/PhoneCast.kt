package com.ribin.lumenplay.ui.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.cast.CastHub
import com.ribin.lumenplay.cast.CastNowPlaying
import com.ribin.lumenplay.cast.CastUiState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * Google Cast on phones (cast/CastHub): the Cast button (only while a device is on the network
 * or a session runs), the device chooser sheet, and the "Casting to …" mini controller.
 */

/** Details' Cast button: a square glass pill like ♡ / ⋯ (accent while connected). */
@Composable
fun CastPill(state: CastUiState) {
    if (!state.buttonVisible) return
    PillBtn(
        if (state.connected) "Casting to ${state.connectedTo}" else "Cast to a device", iconOnly = true,
        leading = { CastGlyph(state, 18.dp) },
    ) { CastHub.sheetOpen.value = true }
}

/** The phone player's Cast button (top right, round glass like the TV's OSD buttons). */
@Composable
fun CastRound(state: CastUiState, modifier: Modifier = Modifier) {
    if (!state.buttonVisible) return
    CircleBtn(modifier.semantics { contentDescription = "Cast to a device" }, size = 40.dp, onClick = { CastHub.sheetOpen.value = true }) {
        CastGlyph(state, 20.dp)
    }
}

@Composable
private fun CastGlyph(state: CastUiState, size: Dp) {
    if (state.connecting) Spinner(size = size * 0.8f)
    else GlyphIcon(if (state.connected) Glyph.CAST_ON else Glyph.CAST, if (state.connected) LumenColors.Accent else Color.White, size = size, stroke = 2.dp)
}

/**
 * The device chooser (not connected: the devices found; a tap connects, then [onConnected]) or,
 * connected, "Casting to <device>" with Stop casting.
 */
@Composable
fun CastSheet(state: CastUiState, onConnected: (() -> Unit)? = null) {
    val open by CastHub.sheetOpen.collectAsState()
    val title = if (state.connected) "Casting to ${state.connectedTo}" else "Cast to"
    PhoneSheet(open, title, onDismiss = { CastHub.sheetOpen.value = false }) {
        if (state.connected) {
            Txt(state.now?.let { "Playing ${it.title}" } ?: "Play a title and it plays on the TV.", PT.Lead, Modifier.padding(bottom = 16.dp), maxLines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // from the player: send what plays here to the TV
                if (onConnected != null) PillBtn("Play on ${state.connectedTo}", primary = true, leading = { GlyphIcon(Glyph.CAST_ON, LumenColors.OnLight, size = 16.dp) }) {
                    CastHub.sheetOpen.value = false; onConnected()
                }
                PillBtn("Stop casting", primary = onConnected == null, leading = { GlyphIcon(Glyph.STOP, if (onConnected == null) LumenColors.OnLight else Color.White, size = 16.dp) }) {
                    CastHub.disconnect(); CastHub.sheetOpen.value = false
                }
            }
        } else {
            if (state.devices.isEmpty()) Txt("Looking for Cast devices on this network…", PT.Lead, Modifier.padding(bottom = 8.dp))
            state.devices.forEach { d ->
                SheetOption(d.name, d.detail, selected = false) {
                    CastHub.sheetOpen.value = false
                    CastHub.connect(d, onConnected)
                }
            }
            Txt("Plays on the TV from your own server. Progress syncs as on this phone.", PT.Small, Modifier.padding(top = 14.dp, start = 4.dp), maxLines = 3)
        }
    }
}

/**
 * The "Casting to <device>" mini controller: glass bar over the bottom of the page (above the
 * tab bar), title + progress, ⏪ · play / pause · ⏩ · stop. A tap on the text opens the sheet.
 */
@Composable
fun BoxScope.CastMiniController(state: CastUiState, bottom: Dp, backSec: Int = 10, fwdSec: Int = 30) {
    val now = state.now
    AnimatedVisibility(
        now != null && state.connected, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom),
        enter = slideInVertically(tween(240, easing = Motion.EaseOut)) { it / 2 } + fadeIn(tween(Motion.T_UI)),
        exit = slideOutVertically(tween(Motion.T_DIM, easing = Motion.EaseIn)) { it / 2 } + fadeOut(tween(Motion.T_FADE)),
    ) {
        val n = now ?: return@AnimatedVisibility
        MiniBar(n, state.connectedTo ?: "", backSec, fwdSec)
    }
    // a failed cast: say so for a few seconds
    val error = state.error
    if (error != null) {
        LaunchedEffect(error) { delay(4_000); CastHub.clearError() }
        Box(
            Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 84.dp, start = 16.dp, end = 16.dp)
                .glass(14.dp, under = Color(0xE60A0D14)).padding(horizontal = 16.dp, vertical = 12.dp),
        ) { Txt(error, PT.Body.copy(color = LumenColors.Text), maxLines = 3) }
    }
}

@Composable
private fun MiniBar(n: CastNowPlaying, device: String, backSec: Int, fwdSec: Int) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.padding(horizontal = 10.dp).widthIn(max = 620.dp).fillMaxWidth()
            // opaque under the glass: the bar sits over cards / text (no blur before Android 12)
            .background(Color(0xF50A0D14), shape)
            .glass(18.dp, tint = n.kind?.let(::tintOf), glowX = 0.1f, glowY = 20.dp, strength = 0.28f, under = Color(0xEB0A0D14))
            .border(1.dp, LumenColors.Border, shape),
    ) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 14.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).press(0.98f) { CastHub.sheetOpen.value = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(Glyph.CAST_ON, LumenColors.Accent, size = 13.dp, stroke = 1.6.dp)
                    Spacer(Modifier.size(6.dp))
                    Txt("CASTING TO ${device.uppercase()}", PT.Label.copy(color = LumenColors.Accent, letterSpacing = 0.9.sp), maxLines = 1)
                }
                Txt(n.title, LumenType.style(PT.CardTitle.fontSize * 1.08f, FontWeight.ExtraBold, Color.White), Modifier.padding(top = 3.dp), maxLines = 1)
                n.subtitle?.let { Txt(it, PT.Small, maxLines = 1) }
            }
            MiniBtn(Glyph.BACK10, "Back $backSec seconds") { CastHub.seekBy(-backSec * 1000L) }
            Box(
                Modifier.press(0.92f) { CastHub.togglePlay() }.size(42.dp).clip(CircleShape).background(Color.White).semantics { contentDescription = if (n.playing) "Pause" else "Play" },
                contentAlignment = Alignment.Center,
            ) {
                if (n.buffering) Spinner(size = 18.dp)
                else GlyphIcon(if (n.playing) Glyph.PAUSE else Glyph.PLAY, LumenColors.OnLight, size = 18.dp)
            }
            MiniBtn(Glyph.FWD30, "Forward $fwdSec seconds") { CastHub.seekBy(fwdSec * 1000L) }
            MiniBtn(Glyph.STOP, "Stop casting") { CastHub.disconnect() }
        }
        // progress along the bottom edge
        val p = if (n.durationMs > 0) (n.positionMs.toFloat() / n.durationMs).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0x1FFFFFFF))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(p).background(LumenColors.ProgressBrush))
        }
    }
}

@Composable
private fun MiniBtn(g: Glyph, label: String, onClick: () -> Unit) {
    Box(Modifier.press(0.9f, onClick = onClick).size(44.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        GlyphIcon(g, Color.White, size = 21.dp, stroke = 2.dp)
    }
}
