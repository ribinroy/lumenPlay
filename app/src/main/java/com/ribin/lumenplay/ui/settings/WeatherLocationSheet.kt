package com.ribin.lumenplay.ui.settings

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.weather.Place
import com.ribin.lumenplay.core.weather.WeatherLocationCopy as Copy
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.delay

/**
 * Settings → Display → Weather location (web twin: tv/web/src/ui/weatherSheet.ts): "Automatic"
 * (found from the internet connection) or a place found by name. Typing searches after
 * [Copy.DEBOUNCE_MS] once [Copy.MIN_CHARS] letters are in; the keyboard's Search key searches at
 * once and moves to the first result. OK on a result saves it and closes; the current choice is
 * marked. The TV keyboard opens when the field takes focus (as in the other text sheets).
 */
@Composable
fun BoxScope.WeatherLocationSheet(vm: SettingsViewModel, onClose: () -> Unit) {
    val saved by vm.weatherPlace.collectAsState()
    var query by remember { mutableStateOf("") }
    /** The last search's places; null = waiting for / running a search. */
    var results by remember { mutableStateOf<List<Place>?>(null) }
    /** Bumped by the keyboard's Search key: search now, then focus the first result. */
    var now by remember { mutableIntStateOf(0) }
    var jump by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val auto = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    val firstResult = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    LaunchedEffect(query, now) {
        if (!Copy.searchable(query)) { results = emptyList(); jump = false; return@LaunchedEffect }
        results = null
        if (!jump) delay(Copy.DEBOUNCE_MS)
        results = vm.searchWeatherPlaces(query.trim())
    }
    LaunchedEffect(results, jump) {
        val r = results ?: return@LaunchedEffect
        if (!jump) return@LaunchedEffect
        jump = false
        if (r.isNotEmpty()) { delay(16); runCatching { firstResult.requestFocus() } }
    }
    val pick: (Place?) -> Unit = { p -> vm.setWeatherPlace(p); onClose() }

    SideSheet(Copy.TITLE, Copy.SHEET_SUBTITLE, onClose, width = 380.dp) {
        GlassRow(Modifier.focusRequester(auto), selected = saved == null, minHeight = 36.dp, onClick = { pick(null) }) {
            RowText(Copy.AUTOMATIC, Copy.AUTOMATIC_SUB)
            if (saved == null) CheckDot()
        }
        Txt(Copy.SEARCH_LABEL.uppercase(), LumenType.Label, Modifier.padding(start = 2.dp, top = 14.dp, bottom = 6.dp))
        val shape = RoundedCornerShape(10.dp)
        BasicTextField(
            value = query,
            onValueChange = { query = it.take(100) },
            singleLine = true,
            textStyle = LumenType.style(14.sp, FontWeight.SemiBold, LumenColors.Text),
            cursorBrush = SolidColor(LumenColors.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(
                onSearch = { keyboard?.hide(); if (Copy.searchable(query)) { jump = true; now++ } },
                onDone = { keyboard?.hide(); if (Copy.searchable(query)) { jump = true; now++ } },
            ),
            modifier = Modifier
                .focusRequester(field)
                .onFocusChanged { fieldFocused = it.isFocused }
                // a single-line field keeps Up / Down for its cursor: here they leave it, to
                // Automatic above and the results below (as on the web: wireFields)
                .onPreviewKeyEvent { e ->
                    val ev = e.nativeKeyEvent
                    if (ev.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                    when (ev.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> { keyboard?.hide(); runCatching { auto.requestFocus() }; true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            keyboard?.hide()
                            if (Copy.searchable(query) && !results.isNullOrEmpty()) runCatching { firstResult.requestFocus() }
                            true
                        }
                        else -> false
                    }
                }
                .fillMaxWidth()
                .height(40.dp)
                .background(Color(0x14FFFFFF), shape)
                // the focused field's ring (web .sheet-field.focused)
                .border(1.5.dp, if (fieldFocused) LumenColors.Accent.copy(alpha = 0.55f) else Color.Transparent, shape)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            decorationBox = { inner ->
                Box {
                    if (query.isEmpty()) Txt(Copy.PLACEHOLDER, LumenType.style(14.sp, FontWeight.Medium, Color(0x668A93A6)))
                    inner()
                }
            },
        )
        val status = Copy.status(query, results?.size)
        if (status != null) {
            Row(Modifier.padding(top = 10.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (status == Copy.SEARCHING) { Spinner(); HSpace(8.dp) }
                Txt(status, SK.Body, maxLines = 2)
            }
        }
        val list = if (Copy.searchable(query)) results.orEmpty() else emptyList()
        if (list.isNotEmpty()) {
            VSpace(8.dp)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp)) {
                itemsIndexed(list, key = { i, p -> "$i:${p.lat},${p.lon}" }) { i, p ->
                    val (title, sub) = Copy.row(p)
                    val on = Copy.same(saved, p)
                    GlassRow(
                        modifier = if (i == 0) Modifier.focusRequester(firstResult) else Modifier,
                        selected = on,
                        minHeight = 36.dp,
                        onClick = { pick(p) },
                    ) {
                        RowText(title, sub)
                        if (on) CheckDot()
                    }
                }
            }
        }
    }
}

/** The accent check of a picked option (as in [OptionSheet]). */
@Composable
private fun CheckDot() {
    Box(Modifier.size(18.dp).background(LumenColors.Accent, CircleShape), contentAlignment = Alignment.Center) {
        GlyphIcon(Glyph.CHECK, LumenColors.OnLight, Modifier.size(11.dp))
    }
}
