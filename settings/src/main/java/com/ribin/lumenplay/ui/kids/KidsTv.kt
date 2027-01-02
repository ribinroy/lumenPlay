package com.ribin.lumenplay.ui.kids

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.kids.KidsFilter
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.ui.components.LumenButton
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.profiles.ErrorColor
import com.ribin.lumenplay.ui.profiles.PadKey
import com.ribin.lumenplay.ui.profiles.Panel
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.RowText
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.SettingsViewModel
import com.ribin.lumenplay.ui.settings.SheetRequest
import com.ribin.lumenplay.ui.settings.ToggleRow
import com.ribin.lumenplay.ui.settings.ValueRow
import com.ribin.lumenplay.ui.settings.focusKey
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.launch

/**
 * The Kids PIN pad on TV: "Who's watching?"'s glass keypad (D-pad + OK, or the remote's digit
 * keys), four dots, and "Forgot PIN?" under it. [choose] = set a PIN (typed twice). Back = [onCancel].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun KidsPinPanel(graph: AppGraph, choose: Boolean, onCancel: () -> Unit, onPin: suspend (String) -> Unit) {
    val s = rememberKidsPin(graph.kids, choose, onPin)
    val scope = rememberCoroutineScope()
    var forgot by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    BackHandler { if (forgot) forgot = false else onCancel() }
    val first = remember { FocusRequester() }
    LaunchedEffect(forgot, s.title) { first.requestWhenAttached() }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(s.refused) { if (s.refused > 0) for (x in listOf(10f, -8f, 6f, -4f, 2f, 0f)) shake.animateTo(x, tween(45)) }

    Panel(
        width = if (forgot) 380.dp else 300.dp,
        // focus never leaves the panel for the screen behind it
        modifier = Modifier.focusProperties { exit = { if (it == FocusDirection.Exit) FocusRequester.Default else FocusRequester.Cancel } }.focusGroup()
            .onPreviewKeyEvent { e ->
                val ev = e.nativeKeyEvent
                if (forgot || ev.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (ev.keyCode) {
                    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> { s.press('0' + (ev.keyCode - KeyEvent.KEYCODE_0)); true }
                    in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> { s.press('0' + (ev.keyCode - KeyEvent.KEYCODE_NUMPAD_0)); true }
                    KeyEvent.KEYCODE_DEL -> { s.back(); true }
                    else -> false
                }
            },
    ) {
        if (forgot) {
            Txt(KidsCopy.FORGOT_TITLE, LumenType.style(15.sp, FontWeight.Bold, Color.White))
            Txt(
                KidsCopy.FORGOT_TEXT, LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 16.sp).copy(textAlign = TextAlign.Center),
                Modifier.padding(top = 8.dp).width(320.dp), maxLines = 5,
            )
            Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LumenButton("Cancel", null, Modifier.focusRequester(first)) { forgot = false }
                LumenButton(KidsCopy.FORGOT_ACTION, null) { if (!leaving) { leaving = true; scope.launch { graph.profiles.removeKidsSigningOut() } } }
            }
            return@Panel
        }
        Txt(s.title, LumenType.style(15.sp, FontWeight.Bold, Color.White))
        Txt(s.sub.ifEmpty { " " }, LumenType.style(11.sp, FontWeight.Medium, if (s.isError) ErrorColor else LumenColors.Muted), Modifier.padding(top = 4.dp))
        val density = LocalDensity.current
        Row(
            Modifier.padding(top = 14.dp).graphicsLayer { translationX = with(density) { shake.value.dp.toPx() } },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) { repeat(4) { PinDot(it < s.filled, 11.dp) } }
        Column(
            Modifier.padding(top = 16.dp).graphicsLayer { alpha = if (s.open) 1f else 0.45f },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("123", "456", "789", "<0x").forEachIndexed { r, line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { k ->
                        val label = when (k) { '<' -> "⌫"; 'x' -> "Cancel"; else -> k.toString() }
                        PadKey(label, if (r == 0 && k == '1') Modifier.focusRequester(first) else Modifier) {
                            when (k) { '<' -> s.back(); 'x' -> onCancel(); else -> s.press(k) }
                        }
                    }
                }
            }
        }
        if (!choose) Box(Modifier.padding(top = 12.dp)) { PadKey(KidsCopy.FORGOT, Modifier, width = 208.dp) { forgot = true } }
    }
}

/** One of the PIN's dots (never the digit). */
@Composable
fun PinDot(on: Boolean, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size)
            .border(1.5.dp, if (on) Color.White else Color(0x66FFFFFF), CircleShape)
            .background(if (on) Color.White else Color.Transparent, CircleShape),
    )
}

/** Settings in Kids: the PIN first (asked again each time Settings opens or the app comes back). */
@Composable
fun KidsSettingsGate(graph: AppGraph, onExit: () -> Unit, content: @Composable () -> Unit) {
    val state by graph.kids.state.collectAsState()
    val open by graph.kids.settingsOpen.collectAsState()
    if (state?.active != true || open) content()
    else Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        KidsPinPanel(graph, choose = false, onCancel = onExit) { graph.kids.openSettings() }
    }
}

/** Settings → Kids. */
@Composable
fun KidsSection(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    var notice by remember { mutableStateOf<String?>(null) }
    val k = rememberKidsSettings(vm.graph, openSheet) { notice = it }
    val section = SettingsSection.KIDS
    val listState = remember { vm.listState(section) }
    @Composable fun key(id: String) = Modifier.focusKey(vm, section, id)
    fun focus(id: String): (Boolean) -> Unit = { if (it) vm.lastFocusedKey[section] = id }
    LazyColumn(
        state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 56.dp),
    ) {
        item(key = "on") { ToggleRow(KidsCopy.TOGGLE, notice ?: KidsCopy.TOGGLE_SUMMARY, k.on, true, key("on"), focus("on"), k::toggle) }
        item(key = "age") { ValueRow(KidsCopy.AGE, KidsCopy.AGE_SUMMARY, KidsFilter.ageLabel(k.filter.maxAge), true, key("age"), focus("age"), k::pickAge) }
        item(key = "unrated") { ToggleRow(KidsCopy.UNRATED, KidsCopy.UNRATED_SUMMARY, k.filter.showUnrated, true, key("unrated"), focus("unrated"), k::toggleUnrated) }
        if (k.on) item(key = "pin") { GlassRow(key("pin"), onFocus = focus("pin"), onClick = k::changePin) { RowText(KidsCopy.CHANGE_PIN, null) } }
        if (k.on && !k.active) item(key = "switch") { GlassRow(key("switch"), onFocus = focus("switch"), onClick = k::switchTo) { RowText(KidsCopy.SWITCH, KidsCopy.SWITCH_SUMMARY) } }
        item(key = "honest") { Txt(KidsCopy.HONEST, SK.Summary, Modifier.padding(start = 2.dp, top = 8.dp), maxLines = 3) }
    }
}
