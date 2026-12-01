package com.ribin.lumenplay.ui.settings

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

private const val KEY_ADD = "add_row"

/**
 * Settings → Home screen (mock/settings-home.png): every Home row with its source and a
 * switch (OK toggles), hold OK to pick a row up and move it with ▲▼ (OK places, Back
 * cancels — LumenTV dock-edit style), "Add row", and a live mini preview of Home.
 * Edits stay in the ViewModel's working copy and are committed debounced, so Home reloads
 * once per burst of changes (never per keypress).
 */
@Composable
fun HomeRowsSection(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    val rows by vm.homeRows.collectAsState()
    val settings = vm.settings.collectAsState()
    var moving by remember { mutableStateOf<String?>(null) }
    var original by remember { mutableStateOf<List<String>?>(null) }
    val listState = remember { vm.listState(SettingsSection.HOME) }

    val active = LocalPaneActive.current
    val genres by vm.genres.collectAsState()
    LaunchedEffect(active) { if (active) vm.loadGenres() }
    LaunchedEffect(active) { if (!active && moving != null) { vm.endMove(original, commit = false); moving = null; original = null } }
    BackHandler(enabled = moving != null && active) {
        vm.endMove(original, commit = false); moving = null; original = null
    }
    // keep the row being moved on screen
    LaunchedEffect(moving, rows) {
        val k = moving ?: return@LaunchedEffect
        val i = rows.indexOfFirst { it.key == k }
        val info = listState.layoutInfo
        val first = info.visibleItemsInfo.firstOrNull()?.index ?: return@LaunchedEffect
        val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
        if (i <= first) listState.animateScrollToItem((i - 1).coerceAtLeast(0))
        else if (i >= last) listState.animateScrollToItem((i - 6).coerceAtLeast(0))
    }

    Row(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.width(430.dp).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            contentPadding = PaddingValues(start = 6.dp, end = 10.dp, top = 2.dp, bottom = 56.dp),
        ) {
            itemsIndexed(rows, key = { _, r -> r.key }) { i, r ->
                val isMoving = moving == r.key
                HomeRowLine(
                    index = i + 1,
                    row = r,
                    moving = isMoving,
                    dimmed = moving != null && !isMoving,
                    modifier = Modifier
                        .animateItem(fadeInSpec = tween(Motion.T_UI), placementSpec = Motion.springRow(), fadeOutSpec = tween(150))
                        .focusKey(vm, SettingsSection.HOME, r.key)
                        .onPreviewKeyEvent { e ->
                            val ev = e.nativeKeyEvent
                            if (!isMoving || ev.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                            when (ev.keyCode) {
                                KeyEvent.KEYCODE_DPAD_UP -> { vm.moveRow(r.key, -1); true }
                                KeyEvent.KEYCODE_DPAD_DOWN -> { vm.moveRow(r.key, +1); true }
                                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                                else -> false
                            }
                        },
                    onFocus = { if (it) vm.lastFocusedKey[SettingsSection.HOME] = r.key },
                    onClick = {
                        if (isMoving) { vm.endMove(original, commit = true); moving = null; original = null }
                        else if (moving == null) vm.toggleRow(r.key)
                    },
                    onLongPress = {
                        if (moving == null) { original = vm.rowOrder(); moving = r.key }
                    },
                )
            }
            item(key = KEY_ADD) {
                AddRowLine(
                    Modifier.focusKey(vm, SettingsSection.HOME, KEY_ADD),
                    onFocus = { if (it) vm.lastFocusedKey[SettingsSection.HOME] = KEY_ADD },
                ) {
                    val off = rows.filter { !it.enabled }.map { SheetOption(it.key, it.title, it.source) }
                    val present = rows.mapTo(HashSet()) { it.key }
                    val genreOpts = genres.orEmpty().map { HomeRowKeys.genre(it) to it }
                        .filter { it.first !in present }.map { (k, n) -> SheetOption(k, n, "Genre · movies and shows") }
                    val all = off + genreOpts
                    openSheet(
                        if (all.isEmpty()) SheetRequest.Info(
                            "Add row", if (genres == null) "Still loading genres from your servers — try again in a moment." else "Every available row is already on Home.",
                            listOf("Tip" to "Switch a row off above to hide it, or hold OK to reorder."),
                        )
                        else SheetRequest.Options(
                            "Add row", "Libraries and genres — the row is added after your last row.",
                            all, emptyList(),
                        ) { key -> vm.addRow(key) },
                    )
                }
            }
            // "Profiles" only when there is more than one ("Who's watching?" is invisible otherwise)
            val items = if (vm.graph.profiles.profiles.value.size > 1) SettingsCatalog.HOME
            else SettingsCatalog.HOME.filter { it.id !in SettingsCatalog.PROFILE_ITEMS }
            catalogItems(SettingsSection.HOME, items, settings, vm, openSheet)
        }
        Column(Modifier.padding(start = 16.dp, top = 2.dp).fillMaxWidth()) {
            Txt("PREVIEW", LumenType.style(10.sp, FontWeight.Bold, Color(0xB3AEB6C4), letterSpacing = 1.4.sp))
            Box(Modifier.padding(top = 8.dp)) { HomePreview(rows, moving) }
            Column(Modifier.padding(top = 14.dp).fillMaxWidth().glassCard(14.dp).padding(14.dp)) {
                Txt(
                    "Press OK to show or hide a row. Hold OK to pick it up, then move it with ▲ ▼ and press OK to place it.",
                    SK.Body.copy(lineHeight = 15.sp), maxLines = 4,
                )
            }
            val m = rows.firstOrNull { it.key == moving }
            if (m != null) {
                Txt("Moving “${m.title}”", LumenType.style(11.5.sp, FontWeight.Bold, LumenColors.Accent), Modifier.padding(top = 16.dp))
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val st = SK.Body.copy(fontSize = 10.5.sp)
                    KeyCap("▲▼"); Txt("move", st, Modifier.padding(start = 5.dp, end = 10.dp))
                    KeyCap("OK"); Txt("place", st, Modifier.padding(start = 5.dp, end = 10.dp))
                    KeyCap("BACK"); Txt("cancel", st, Modifier.padding(start = 5.dp))
                }
            }
        }
    }
}

@Composable
private fun HomeRowLine(
    index: Int,
    row: HomeRowItem,
    moving: Boolean,
    dimmed: Boolean,
    modifier: Modifier,
    onFocus: (Boolean) -> Unit,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    val density = LocalDensity.current
    // the lift (motion §10): scale 1.03, +6 dp, soft shadow — springLift, layer-only
    val lift = animateFloatAsState(if (moving) 1f else 0f, Motion.springLift(), label = "lift")
    val dim = animateFloatAsState(if (dimmed) 0.55f else 1f, tween(160), label = "dim")
    Box(
        modifier
            .graphicsLayer {
                val l = lift.value
                translationX = with(density) { 6.dp.toPx() } * l
                scaleX = 1f + 0.018f * l; scaleY = 1f + 0.018f * l
                alpha = dim.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .drawBehind {
                val l = lift.value
                if (l > 0.01f) drawRoundRect(
                    Color.Black.copy(alpha = 0.5f * l), topLeft = Offset(0f, 4.dp.toPx()), size = size,
                    cornerRadius = CornerRadius(12.dp.toPx()),
                )
            },
    ) {
        GlassRow(minHeight = 31.dp, selected = moving, onFocus = onFocus, onClick = onClick, onLongPress = onLongPress) {
            Txt("$index", LumenType.style(10.5.sp, FontWeight.SemiBold, LumenColors.Muted2), Modifier.width(14.dp))
            GlyphIcon(Glyph.GRIP, if (moving) LumenColors.Text else Color(0x99AEB6C4), Modifier.padding(start = 4.dp).size(14.dp))
            Txt(
                row.title,
                LumenType.style(13.5.sp, FontWeight.SemiBold, if (row.enabled) LumenColors.Text else Color(0x80EEF1F6)),
                Modifier.padding(start = 10.dp),
            )
            if (moving) GlyphIcon(Glyph.UP_DOWN, LumenColors.Accent, Modifier.padding(start = 8.dp).size(13.dp))
            Row(Modifier.weight(1f).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                row.marks.forEach { ServerMark(it, Modifier.padding(end = 4.dp), size = 9.dp) }
                Txt(row.source, LumenType.style(10.5.sp, FontWeight.Medium, LumenColors.Muted2), Modifier.padding(start = 2.dp))
            }
            Toggle(row.enabled)
        }
    }
}

@Composable
private fun AddRowLine(modifier: Modifier, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    Box(
        modifier.drawWithCache {
            val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
            val w = 1.dp.toPx()
            onDrawBehind {
                drawRoundRect(Color(0x33FFFFFF), topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(12.dp.toPx()), style = Stroke(w, pathEffect = dash))
            }
        },
    ) {
        GlassRow(minHeight = 31.dp, onFocus = onFocus, onClick = onClick) {
            GlyphIcon(Glyph.PLUS, LumenColors.Accent, Modifier.padding(start = 26.dp).size(12.dp))
            Txt("Add row", LumenType.style(13.5.sp, FontWeight.SemiBold, LumenColors.Accent), Modifier.padding(start = 10.dp).weight(1f))
            Txt("Library · Genre", LumenType.style(10.5.sp, FontWeight.Medium, LumenColors.Muted2))
        }
    }
}

@Composable
private fun KeyCap(text: String) {
    Box(
        Modifier.height(18.dp).border(1.dp, Color(0x40FFFFFF), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, LumenType.style(9.sp, FontWeight.Bold, LumenColors.Text2)) }
}

/** Mini Home: header bars + the first enabled rows as tile strips (the moving row in accent). */
@Composable
private fun HomePreview(rows: List<HomeRowItem>, moving: String?) {
    val shown = rows.filter { it.enabled }.take(4)
    Column(
        Modifier
            .fillMaxWidth()
            .height(150.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF2A2116), Color(0xFF0E1018), Color(0xFF0A0C12))), RoundedCornerShape(12.dp))
            .border(1.dp, SK.CardBorder, RoundedCornerShape(12.dp))
            .padding(start = 12.dp, top = 12.dp, end = 0.dp),
    ) {
        Box(Modifier.width(70.dp).height(7.dp).background(Color(0xFFDADDE3), RoundedCornerShape(4.dp)))
        Box(Modifier.padding(top = 5.dp).width(46.dp).height(3.dp).background(Color(0x66FFFFFF), RoundedCornerShape(2.dp)))
        shown.forEach { r ->
            val accent = r.key == moving
            Txt(r.title, LumenType.style(5.5.sp, FontWeight.SemiBold, if (accent) LumenColors.Accent else Color(0xCCEEF1F6)), Modifier.padding(top = 6.dp, bottom = 2.dp))
            PreviewTiles(r.landscape, accent)
        }
    }
}

@Composable
private fun PreviewTiles(landscape: Boolean, accent: Boolean) {
    val color = if (accent) Color(0xFF5C7FC4) else Color(0x33FFFFFF)
    Box(
        Modifier.fillMaxWidth().height(if (landscape) 18.dp else 18.dp).drawBehind {
            val h = size.height
            val w = if (landscape) h * 1.75f else h * 0.68f
            val gap = 2.5.dp.toPx()
            var x = 0f
            val cr = CornerRadius(2.dp.toPx())
            while (x < size.width) {
                drawRoundRect(color, topLeft = Offset(x, 0f), size = Size(w, h), cornerRadius = cr)
                x += w + gap
            }
        },
    )
}
