package com.ribin.lumenplay.ui.kids

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.kids.KidsFilter
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.phone.BigToggle
import com.ribin.lumenplay.ui.phone.PT
import com.ribin.lumenplay.ui.phone.PadKey
import com.ribin.lumenplay.ui.phone.PillBtn
import com.ribin.lumenplay.ui.phone.PinError
import com.ribin.lumenplay.ui.phone.SettingsRow
import com.ribin.lumenplay.ui.phone.ValuePill
import com.ribin.lumenplay.ui.phone.rememberToggleTick
import com.ribin.lumenplay.ui.settings.SettingsViewModel
import com.ribin.lumenplay.ui.settings.SheetRequest
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.launch

/** The Kids PIN pad for touch: inside a bottom sheet, or as the page in front of Settings. */
@Composable
fun KidsPinTouch(graph: AppGraph, choose: Boolean, onCancel: () -> Unit, onPin: suspend (String) -> Unit) {
    val s = rememberKidsPin(graph.kids, choose, onPin)
    val scope = rememberCoroutineScope()
    var forgot by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    BackHandler(enabled = forgot) { forgot = false }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(s.refused) { if (s.refused > 0) for (x in listOf(10f, -8f, 6f, -4f, 2f, 0f)) shake.animateTo(x, tween(45)) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (forgot) {
            Txt(KidsCopy.FORGOT_TITLE, PT.OptTitle)
            Txt(KidsCopy.FORGOT_TEXT, PT.Body.copy(textAlign = TextAlign.Center), Modifier.padding(top = 8.dp), maxLines = 6)
            PillBtn(KidsCopy.FORGOT_ACTION, Modifier.padding(top = 18.dp).fillMaxWidth(), accent = true, enabled = !leaving) {
                leaving = true
                scope.launch { graph.profiles.removeKidsSigningOut() }
            }
            PillBtn("Cancel", Modifier.padding(top = 10.dp).fillMaxWidth()) { forgot = false }
            return@Column
        }
        Txt(s.title, PT.OptTitle)
        Txt(s.sub.ifEmpty { " " }, PT.Small.copy(color = if (s.isError) PinError else LumenColors.Muted, textAlign = TextAlign.Center), Modifier.padding(top = 4.dp), maxLines = 2)
        val density = LocalDensity.current
        Row(
            Modifier.padding(top = 16.dp).graphicsLayer { translationX = with(density) { shake.value.dp.toPx() } },
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) { repeat(4) { PinDot(it < s.filled, 13.dp) } }
        Column(Modifier.padding(top = 18.dp).graphicsLayer { alpha = if (s.open) 1f else 0.45f }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("123", "456", "789", "x0<").forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    line.forEach { k ->
                        val label = when (k) { '<' -> "⌫"; 'x' -> "Cancel"; else -> k.toString() }
                        PadKey(label) { when (k) { '<' -> s.back(); 'x' -> onCancel(); else -> s.press(k) } }
                    }
                }
            }
        }
        if (!choose) PillBtn(KidsCopy.FORGOT, Modifier.padding(top = 16.dp)) { forgot = true }
    }
}

/** Settings → Kids on phones: the TV's rows. */
@Composable
fun PhoneKidsRows(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    var notice by remember { mutableStateOf<String?>(null) }
    val k = rememberKidsSettings(vm.graph, openSheet) { notice = it }
    val tick = rememberToggleTick()
    Column {
        SettingsRow(KidsCopy.TOGGLE, notice ?: KidsCopy.TOGGLE_SUMMARY, onClick = { tick(); k.toggle() }) { BigToggle(k.on, true) }
        SettingsRow(KidsCopy.AGE, KidsCopy.AGE_SUMMARY, onClick = k::pickAge) { ValuePill(KidsFilter.ageLabel(k.filter.maxAge)) }
        SettingsRow(KidsCopy.UNRATED, KidsCopy.UNRATED_SUMMARY, onClick = { tick(); k.toggleUnrated() }) { BigToggle(k.filter.showUnrated, true) }
        if (k.on) SettingsRow(KidsCopy.CHANGE_PIN, null, onClick = k::changePin)
        if (k.on && !k.active) SettingsRow(KidsCopy.SWITCH, KidsCopy.SWITCH_SUMMARY, onClick = k::switchTo)
        Txt(KidsCopy.HONEST, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(start = 6.dp, end = 6.dp, top = 14.dp), maxLines = 4)
    }
}
