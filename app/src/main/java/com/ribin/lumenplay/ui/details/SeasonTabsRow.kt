package com.ribin.lumenplay.ui.details

import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.ui.music.LocalMusicUi
import com.ribin.lumenplay.core.library.SeasonTabs
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/** A focused tab switches the row after this pause (passing over tabs doesn't load each season). */
const val SEASON_SWITCH_DELAY_MS = 200L

/**
 * Details' season tabs (more than one season; web `.season-tab`): the top nav's pills — the
 * shown season white with an accent dot under it, the others dim; focus fills the pill white.
 * Focusing a tab shows its season after [SEASON_SWITCH_DELAY_MS] (OK: at once). Entering the
 * row (Down from the buttons, Up from the episodes) lands on the shown season.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SeasonTabsRow(tabs: List<SeasonTabs.Tab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val music = LocalMusicUi.current?.bar
    val requesters = remember(tabs.size) { List(tabs.size) { FocusRequester() } }
    val select by rememberUpdatedState(onSelect)
    var pending by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pending) {
        val i = pending ?: return@LaunchedEffect
        delay(SEASON_SWITCH_DELAY_MS)
        select(i)
    }
    Row(
        modifier
            .focusProperties { enter = { requesters.getOrNull(selected)?.takeIf { music?.returning != true } ?: FocusRequester.Default } }
            .focusGroup()
            .horizontalScroll(rememberScrollState())
            // room for the selected tab's dot under its pill
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, tab ->
            SeasonTab(
                label = tab.label, selected = i == selected,
                modifier = Modifier.focusRequester(requesters[i]),
                onFocused = { pending = i },
                onClick = { pending = null; select(i) },
            )
        }
    }
}

@Composable
private fun SeasonTab(label: String, selected: Boolean, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val sound = LocalNavSound.current
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "tabFill")
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, Motion.springPress(), label = "tabScale")
    val fg by animateColorAsState(
        when { focused -> LumenColors.OnLight; selected -> Color.White; else -> LumenColors.Text2.copy(alpha = 0x7A / 255f) }, tween(110), label = "tabFg",
    )
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { val f = it.isFocused; if (f && !focused) { sound.play(); onFocused() }; focused = f }
            .onKeyEvent { e -> e.nativeKeyEvent.let { ev -> ev.keyCode != KeyEvent.KEYCODE_DPAD_UP && ev.keyCode != KeyEvent.KEYCODE_DPAD_DOWN && keys.handle(ev, onClick) } }
            .focusable()
            .background(Color.White.copy(alpha = 0.94f * fill), RoundedCornerShape(99.dp))
            .height(24.dp)
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Txt(label, LumenType.Nav.copy(fontSize = 11.5.sp, color = fg))
        if (selected) {
            Box(Modifier.align(Alignment.BottomCenter).offset(y = 8.dp).size(4.dp).graphicsLayer { alpha = 1f - fill }.background(LumenColors.Accent, CircleShape))
        }
    }
}
