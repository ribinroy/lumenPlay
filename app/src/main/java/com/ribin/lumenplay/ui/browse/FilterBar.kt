package com.ribin.lumenplay.ui.browse

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.key
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import com.ribin.lumenplay.core.library.LetterJump
import com.ribin.lumenplay.core.library.LibraryFilters
import kotlin.math.abs
import com.ribin.lumenplay.ui.components.LocalServerMarks
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.ButtonIcon
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.drawIcon
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.components.requestWhenAttached

/**
 * A filter / sort pill (§8 "pills"): glass at rest, accent-tinted when [selected]; focus →
 * fill to white + near-black text in 110 ms and 1.06× with springPress. OK fires on key-up
 * (press dips to 0.96). [mark] prefixes the server's mark (library chips); [value] renders
 * "Label  Value ▾" for pickers.
 */
@Composable
fun FilterChip(
    label: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    mark: ServerKind? = null,
    value: String? = null,
    onFocused: () -> Unit = {},
    onClick: () -> Unit,
) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(focused, pressed) {
        if (pressed) scale.animateTo(0.96f, tween(Motion.T_PRESS)) else scale.animateTo(if (focused) 1.06f else 1f, Motion.springPress())
    }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "chipFill")
    val fg by animateColorAsState(
        when {
            focused -> LumenColors.OnLight
            selected -> Color.White
            else -> Color(0xC7EEF1F6)
        },
        tween(110), label = "chipFg",
    )
    val shape = RoundedCornerShape(99.dp)
    val restBg = if (selected) Color(0x268FB9FF) else LumenColors.Card
    val restBorder = if (selected) Color(0x8C8FB9FF) else LumenColors.Border
    Row(
        modifier
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .onFocusChanged { val f = it.isFocused; if (f && !focused) { sound.play(); onFocused() }; focused = f; if (!f) pressed = false }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick) { p -> pressed = p } }
            .focusable()
            .height(22.dp)
            .background(lerp(restBg, Color.White.copy(alpha = 0.94f), fill), shape)
            .border(1.dp, lerp(restBorder, Color.Transparent, fill), shape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (mark != null && LocalServerMarks.current) ServerMark(mark, size = 9.dp)
        val base = LumenType.style(10.5.sp, FontWeight.SemiBold, fg, letterSpacing = 0.1.sp)
        if (value == null) Txt(label, base)
        else {
            Txt(label, base.copy(color = fg.copy(alpha = fg.alpha * 0.62f)))
            Txt(value, base.copy(fontWeight = FontWeight.Bold))
            Caret(fg, Modifier.padding(start = 1.dp).size(7.dp))
        }
    }
}

/** Small down chevron for picker chips. */
@Composable
internal fun Caret(color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawPath(
            Path().apply { moveTo(w * 0.12f, h * 0.34f); lineTo(w * 0.5f, h * 0.72f); lineTo(w * 0.88f, h * 0.34f) },
            color, style = Stroke(w * 0.17f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private val ROW_H = 34.dp
private const val MAX_VISIBLE = 8

/**
 * Picker sheet (Sort / Genre) in the long-press menu's glass style: dim scrim, focus trapped
 * inside, the current option checked and focused on open. Long lists scroll by translation
 * (springRow) so the focused row stays in view — no layout per frame.
 */
@Composable
fun BoxScope.OptionSheet(
    title: String,
    options: List<String>,
    selected: Int,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val requesters = remember(options) { List(options.size) { FocusRequester() } }
    var focusedIdx by remember { mutableIntStateOf(selected.coerceIn(0, (options.size - 1).coerceAtLeast(0))) }
    val density = LocalDensity.current
    val rowPx = with(density) { ROW_H.toPx() }
    val visible = minOf(options.size, MAX_VISIBLE)
    fun scrollFor(i: Int) = ((i - visible / 2).coerceIn(0, (options.size - visible).coerceAtLeast(0))) * rowPx
    val scroll = remember { Animatable(scrollFor(focusedIdx)) }
    LaunchedEffect(focusedIdx) { scroll.animateTo(scrollFor(focusedIdx), Motion.springRow()) }
    LaunchedEffect(Unit) {
        requesters[focusedIdx].requestWhenAttached()
    }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(Motion.T_DIM)) }
    BackHandler(onBack = onDismiss)

    Box(Modifier.matchParentSize().graphicsLayer { alpha = appear.value }.background(Color(0xB805070D)))
    Column(
        Modifier
            .align(Alignment.Center)
            .width(280.dp)
            .graphicsLayer {
                alpha = appear.value
                val s = 0.96f + 0.04f * appear.value
                scaleX = s; scaleY = s
            }
            .background(Brush.verticalGradient(listOf(Color(0xFF1A2130), Color(0xFF11161F))), RoundedCornerShape(18.dp))
            .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Txt(title, LumenType.style(15.sp, FontWeight.ExtraBold, Color.White), Modifier.padding(start = 8.dp, bottom = 10.dp))
        Box(Modifier.fillMaxWidth().height(ROW_H * visible).clip(RoundedCornerShape(11.dp))) {
            Column(Modifier.graphicsLayer { translationY = -scroll.value }) {
                options.forEachIndexed { i, opt ->
                    OptionRow(
                        text = opt,
                        checked = i == selected,
                        modifier = Modifier.focusRequester(requesters[i]),
                        onFocused = { focusedIdx = i },
                        onKey = { code ->
                            when (code) {
                                KeyEvent.KEYCODE_DPAD_UP -> { if (i > 0) runCatching { requesters[i - 1].requestFocus() }; true }
                                KeyEvent.KEYCODE_DPAD_DOWN -> { if (i < options.lastIndex) runCatching { requesters[i + 1].requestFocus() }; true }
                                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                                else -> false
                            }
                        },
                        onClick = { onPick(i) },
                    )
                }
            }
        }
    }
}

/**
 * Groups of option chips in the picker sheet's glass panel: the Filter sheet (many choices, taken
 * over on Done / Back) and the letters of "Jump to" (one press closes it: no [onDone]). Focus is
 * trapped inside; Up / Down go to the nearest chip of the next line.
 */
@Composable
fun BoxScope.ChipSheet(
    title: String,
    sections: List<LibraryFilters.Companion.Section>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    note: String? = null,
    onClear: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null,
) {
    val requesters = remember { HashMap<String, FocusRequester>() }
    val places = remember { HashMap<String, Rect>() }
    var focusedId by remember { mutableStateOf("") }
    val ids = sections.flatMap { s -> s.options.map { it.id } } + listOfNotNull(CLEAR.takeIf { onClear != null }, DONE.takeIf { onDone != null })
    val start = remember { sections.flatMap { it.options }.firstOrNull { it.on }?.id ?: ids.first() }
    LaunchedEffect(Unit) { requesters[start]?.requestWhenAttached() }
    // the pressed chip can leave (Clear itself): the focus stays in the sheet
    LaunchedEffect(ids) { if (focusedId.isNotEmpty() && focusedId !in ids) requesters[if (onDone != null) DONE else start]?.requestWhenAttached() }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(Motion.T_DIM)) }
    BackHandler(onBack = onDismiss)

    fun move(code: Int) {
        val at = places[focusedId] ?: return
        val down = code == KeyEvent.KEYCODE_DPAD_DOWN
        val right = code == KeyEvent.KEYCODE_DPAD_RIGHT
        val sideways = right || code == KeyEvent.KEYCODE_DPAD_LEFT
        val to = ids.filter { it != focusedId }.mapNotNull { id -> places[id]?.let { id to it } }.mapNotNull { (id, r) ->
            val dx = r.center.x - at.center.x
            val dy = r.center.y - at.center.y
            val sameLine = abs(dy) < at.height / 2
            when {
                sideways -> if (sameLine && (dx > 0) == right) id to abs(dx) else null
                !sameLine && (dy > 0) == down -> id to abs(dy) * 100 + abs(dx)
                else -> null
            }
        }.minByOrNull { it.second }?.first ?: return
        runCatching { requesters[to]?.requestFocus() }
    }

    @Composable
    fun Chip(id: String, label: String, on: Boolean, onClick: () -> Unit) = FilterChip(
        label,
        Modifier.focusRequester(remember(id) { requesters.getOrPut(id) { FocusRequester() } }).onPlaced { places[id] = it.boundsInRoot() },
        selected = on, onFocused = { focusedId = id }, onClick = onClick,
    )

    Box(Modifier.matchParentSize().graphicsLayer { alpha = appear.value }.background(Color(0xB805070D)))
    Column(
        Modifier
            .align(Alignment.Center)
            .width(710.dp)
            .graphicsLayer {
                alpha = appear.value
                val s = 0.96f + 0.04f * appear.value
                scaleX = s; scaleY = s
            }
            .background(Brush.verticalGradient(listOf(Color(0xFF1A2130), Color(0xFF11161F))), RoundedCornerShape(18.dp))
            .border(1.dp, Color(0x24FFFFFF), RoundedCornerShape(18.dp))
            .onPreviewKeyEvent { e ->
                when (val code = e.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (e.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) move(code)
                        true
                    }
                    else -> false
                }
            }
            .padding(horizontal = 22.dp, vertical = 18.dp),
    ) {
        Txt(title, LumenType.style(15.sp, FontWeight.ExtraBold, Color.White), Modifier.padding(bottom = 10.dp))
        val muted = LumenType.style(10.5.sp, FontWeight.SemiBold, LumenColors.Muted)
        sections.forEach { s ->
            Row(Modifier.padding(vertical = 3.5.dp)) {
                if (s.title.isNotEmpty()) Box(Modifier.width(84.dp).height(22.dp), contentAlignment = Alignment.CenterStart) { Txt(s.title, muted) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    s.options.forEach { o -> key(o.id) { Chip(o.id, o.label, o.on) { onPick(o.id) } } }
                }
            }
        }
        note?.let { Txt(it, muted, Modifier.padding(start = 84.dp, top = 5.dp), maxLines = 2) }
        if (onDone != null) Row(Modifier.align(Alignment.End).padding(top = 9.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (onClear != null) Chip(CLEAR, "Clear", false, onClear)
            Chip(DONE, "Done", true, onDone)
        }
    }
}

private const val CLEAR = "#clear"
private const val DONE = "#done"

/** The letters of "Jump to"; "" = from the start. */
fun letterSections(letter: String?): List<LibraryFilters.Companion.Section> = listOf(
    LibraryFilters.Companion.Section("", listOf(LibraryFilters.Companion.Option("", "Start", letter == null)) + LetterJump.LETTERS.map { LibraryFilters.Companion.Option(it, it, it == letter) }),
)

/** This year, for the Filter sheet's decades. */
fun thisYear(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

@Composable
private fun OptionRow(text: String, checked: Boolean, modifier: Modifier, onFocused: () -> Unit, onKey: (Int) -> Boolean, onClick: () -> Unit) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "optRow")
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(ROW_H)
            .onFocusChanged { val f = it.isFocused; if (f && !focused) { sound.play(); onFocused() }; focused = f }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isSelectKey(ev.keyCode) -> keys.handle(ev, onClick)
                    ev.action != KeyEvent.ACTION_DOWN -> false
                    else -> onKey(ev.keyCode)
                }
            }
            .focusable()
            .background(Color.White.copy(alpha = 0.92f * bg), shape)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val fg = if (focused) LumenColors.OnLight else Color(0xFFE6EAF2)
        Txt(text, LumenType.style(13.sp, if (checked) FontWeight.Bold else FontWeight.SemiBold, fg), Modifier.padding(end = 22.dp))
        if (checked) {
            Box(
                Modifier.align(Alignment.CenterEnd).offset(x = 2.dp).size(14.dp)
                    .background(if (focused) LumenColors.OnLight else LumenColors.Accent, RoundedCornerShape(99.dp)),
                contentAlignment = Alignment.Center,
            ) { Canvas(Modifier.size(8.dp)) { drawIcon(ButtonIcon.CHECK, if (focused) Color.White else LumenColors.OnLight) } }
        }
    }
}
