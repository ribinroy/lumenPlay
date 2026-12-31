package com.ribin.lumenplay.ui.components

import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/** A short screen notice (e.g. a card-menu write the server refused); clears itself after 2.6 s. */
@Composable
fun rememberNotice(): MutableState<String?> {
    val notice = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice.value) { if (notice.value != null) { delay(2600); notice.value = null } }
    return notice
}

/** The notice line, bottom centre (Home's style). */
@Composable
fun BoxScope.Notice(text: String?) {
    text?.let {
        Txt(it, LumenType.style(12.sp, FontWeight.Medium, Color(0xFFBFD0EA)), Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
    }
}

/** One option of the long-press card menu. Disabled options are shown greyed and skipped by focus. */
data class MenuOption(val label: String, val hint: String? = null, val enabled: Boolean = true, val action: () -> Unit = {})

/**
 * Long-press options sheet (LumenTV `CardMenu`): dim scrim + dark glass sheet, focus trapped
 * inside (Up/Down moved by hand so 2-D search can't fall through to the cards behind).
 */
@Composable
fun BoxScope.CardMenu(title: MergedTitle, options: List<MenuOption>, onDismiss: () -> Unit) =
    CardMenu(title.primary.server.kind.takeIf { !title.primary.fromRequests }, Format.cardTitle(title.primary), Format.cardSub(title.primary, long = true), null, options, onDismiss)

/** The sheet itself: a source mark ([kind] null = none), [title] and [sub], then (an episode's info) [body], then the options. */
@Composable
fun BoxScope.CardMenu(kind: ServerKind?, title: String, sub: String?, body: String?, options: List<MenuOption>, onDismiss: () -> Unit) {
    val enabledIdx = options.indices.filter { options[it].enabled }
    val requesters = remember(options.size) { List(options.size) { FocusRequester() } }
    LaunchedEffect(Unit) { enabledIdx.firstOrNull()?.let { runCatching { requesters[it].requestFocus() } } }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(Motion.T_DIM)) }
    HeaderModal() // the app-wide header dims under this scrim too
    Box(Modifier.matchParentSize().graphicsLayer { alpha = appear.value }.background(Color(0xB805070D)))
    Column(
        Modifier
            .align(Alignment.Center)
            .width(300.dp)
            .graphicsLayer {
                alpha = appear.value
                val s = 0.96f + 0.04f * appear.value
                scaleX = s; scaleY = s
            }
            .background(Brush.verticalGradient(listOf(Color(0xFF1A2130), Color(0xFF11161F))), RoundedCornerShape(18.dp))
            .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Row(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            kind?.let { SourceBadge(it, size = 18.dp); Spacer(Modifier.width(9.dp)) }
            Column {
                Txt(title, LumenType.style(15.sp, FontWeight.ExtraBold, Color.White))
                sub?.let { Txt(it, LumenType.style(11.sp, FontWeight.Medium, Color(0xFF9AA3B2))) }
            }
        }
        body?.let {
            Txt(it, LumenType.style(12.sp, FontWeight.Medium, Color(0xDBD6DCE6), lineHeight = 17.5.sp), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), maxLines = 10)
        }
        options.forEachIndexed { i, opt ->
            val pos = enabledIdx.indexOf(i)
            MenuRow(
                opt,
                Modifier.focusRequester(requesters[i]),
                onUp = { if (pos > 0) runCatching { requesters[enabledIdx[pos - 1]].requestFocus() } },
                onDown = { if (pos >= 0 && pos < enabledIdx.lastIndex) runCatching { requesters[enabledIdx[pos + 1]].requestFocus() } },
                onBack = onDismiss,
            )
        }
    }
}

@Composable
private fun MenuRow(opt: MenuOption, modifier: Modifier, onUp: () -> Unit, onDown: () -> Unit, onBack: () -> Unit) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "menuRow")
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); focused = f }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isSelectKey(ev.keyCode) -> keys.handle(ev, opt.action, opt.action)
                    ev.action != KeyEvent.ACTION_DOWN -> false
                    ev.keyCode == KeyEvent.KEYCODE_BACK -> { onBack(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_UP -> { onUp(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> { onDown(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
            .then(if (opt.enabled) Modifier.focusable() else Modifier)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.92f * bg), shape)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val fg = when {
            focused -> LumenColors.OnLight
            !opt.enabled -> Color(0x66E6EAF2)
            else -> Color(0xFFE6EAF2)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(opt.label, LumenType.style(13.sp, FontWeight.SemiBold, fg))
            opt.hint?.let { Txt("  ·  $it", LumenType.style(11.sp, FontWeight.Medium, fg.copy(alpha = fg.alpha * 0.8f))) }
        }
    }
}
