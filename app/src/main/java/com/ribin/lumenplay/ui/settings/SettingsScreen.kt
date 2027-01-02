package com.ribin.lumenplay.ui.settings

import com.ribin.lumenplay.ui.kids.KidsSection
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * Settings (mock/settings*.png): left nav (Servers · Home screen · Playback · Audio ·
 * Subtitles · Display · Sound · Advanced · About) + content pane.
 *
 * Focus model: moving through the nav switches the pane instantly (coalesced 60 ms while a
 * key is held); Right / OK enters the pane at the row last focused there; Left / Back from
 * the pane return to the selected nav item; Back on the nav leaves Settings. Sheets
 * (pickers, address entry, diagnostics) trap focus and close with Back.
 */
@Composable
fun SettingsScreen(onExit: () -> Unit, onOpenRequests: () -> Unit = {}) {
    val vm: SettingsViewModel = viewModel()
    val sections = remember { SettingsSection.entries.toList() }
    var selected by remember { mutableStateOf(vm.section) }
    var shown by remember { mutableStateOf(vm.section) }
    var contentFocused by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<SheetRequest?>(null) }
    val navReq = remember { sections.associateWith { FocusRequester() } }

    LaunchedEffect(selected) {
        vm.section = selected
        if (shown != selected) { delay(60); shown = selected }
    }
    LaunchedEffect(Unit) {
        runCatching { navReq.getValue(selected).requestFocus() }
        // opened from Home's signed-out banner: focus goes into the server's card (its sign-in runs)
        if (vm.focusCardOnOpen) {
            vm.focusCardOnOpen = false
            delay(450) // (the card's sign-in flow fades in)
            vm.focusContent(selected)
        }
    }

    // a closed sheet hands focus back to the row that opened it
    var hadSheet by remember { mutableStateOf(false) }
    LaunchedEffect(sheet) {
        if (sheet != null) hadSheet = true
        else if (hadSheet) { hadSheet = false; withFrameNanos { }; vm.focusContent(selected) }
    }

    BackHandler(enabled = contentFocused && sheet == null) { runCatching { navReq.getValue(selected).requestFocus() } }
    BackHandler(enabled = !contentFocused && sheet == null) { onExit() }

    // remembered: a new drawWithCache lambda on every recomposition (each nav move) would
    // re-bake and re-upload the background bitmap
    val background = remember { Modifier.fillMaxSize().settingsBackground() }
    Box(background) {
        HeaderLogo()
        SettingsNav(
            sections = sections,
            selected = selected,
            navReq = navReq,
            onFocus = { selected = it },
            onRight = { shown == selected && vm.focusContent(selected) },
        )
        ContentPane(
            shown = shown,
            selected = selected,
            vm = vm,
            navReq = navReq,
            onFocusChange = { contentFocused = it },
            openSheet = { sheet = it },
            onOpenRequests = onOpenRequests,
        )
        // a pick may open the next sheet (server list → address / forget): only the sheet closing clears it
        sheet?.let { req -> key(req) { SheetHost(req, vm) { if (sheet === req) sheet = null } } }
    }
}

/**
 * `.sbg`: deep vertical gradient + a pre-blurred blue glow top-left. Both are baked ONCE into
 * a quarter-resolution bitmap and drawn scaled (bilinear): one textured pass per frame instead
 * of two full-screen gradient passes — the stick's GPU is fill-bound. Soft gradients upscale
 * invisibly.
 */
private fun Modifier.settingsBackground() = this.drawWithCache {
    val w = (size.width / 4f).toInt().coerceAtLeast(1)
    val h = (size.height / 4f).toInt().coerceAtLeast(1)
    val bmp = ImageBitmap(w, h)
    val q = 0.25f
    CanvasDrawScope().draw(
        this, layoutDirection, androidx.compose.ui.graphics.Canvas(bmp), Size(w.toFloat(), h.toFloat()),
    ) {
        drawRect(Brush.verticalGradient(0f to Color(0xFF0B0F18), 0.55f to Color(0xFF070A11), 1f to Color(0xFF04060B)))
        drawRect(
            Brush.radialGradient(
                0f to Color(0x472F6FB0), 0.35f to Color(0x2E2F6FB0), 0.65f to Color(0x122F6FB0), 1f to Color.Transparent,
                center = Offset(160.dp.toPx() * q, 60.dp.toPx() * q), radius = 380.dp.toPx() * q,
            ),
        )
    }
    onDrawBehind {
        drawImage(
            bmp, dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            filterQuality = FilterQuality.Low,
        )
    }
}

// ------------------------------------------------------------------------------ nav

private val NAV_TOP = 142.dp
private val NAV_PITCH = 36.dp

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SettingsNav(
    sections: List<SettingsSection>,
    selected: SettingsSection,
    navReq: Map<SettingsSection, FocusRequester>,
    onFocus: (SettingsSection) -> Unit,
    onRight: () -> Boolean,
) {
    val density = LocalDensity.current
    val idx = sections.indexOf(selected)
    // 3 dp accent bar slides between items with springLift (motion §10); layer-only
    val barY = animateFloatAsState(with(density) { (NAV_TOP + NAV_PITCH * idx + 8.dp).toPx() }, Motion.springLift(), label = "bar")
    Box(Modifier.fillMaxHeight().width(232.dp)) {
        Txt("Settings", LumenType.style(26.sp, FontWeight.ExtraBold, LumenColors.Text, letterSpacing = (-0.3).sp), Modifier.offset(36.dp, 78.dp))
        Txt("LumenPlay preferences", SK.Lead, Modifier.offset(36.dp, 112.dp))
        Box(
            Modifier.offset(24.dp, 0.dp).size(3.dp, 16.dp)
                .graphicsLayer { translationY = barY.value }
                .drawBehind { drawRoundRect(LumenColors.Accent, cornerRadius = CornerRadius(2.dp.toPx())) },
        )
        Column(
            Modifier
                .offset(36.dp, NAV_TOP)
                .width(184.dp)
                .focusProperties { enter = { navReq.getValue(selected) } }
                .focusGroup(),
        ) {
            sections.forEach { s ->
                NavItem(s, s == selected, navReq.getValue(s), onFocus = { onFocus(s) }, onRight = onRight)
            }
        }
        Txt("LumenPlay ${BuildConfig.VERSION_NAME}", LumenType.style(10.sp, FontWeight.SemiBold, Color(0x998A93A6)), Modifier.offset(36.dp, 503.dp))
    }
}

@Composable
private fun NavItem(section: SettingsSection, selected: Boolean, req: FocusRequester, onFocus: () -> Unit, onRight: () -> Boolean) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val fx = rememberFocusFx(focused)
    val sel = animateFloatAsState(if (selected) 1f else 0f, tween(Motion.T_FAST), label = "navSel")
    val fg = if (selected || focused) LumenColors.Text else Color(0x8CEEF1F6)
    Row(
        Modifier
            .padding(bottom = 4.dp)
            .focusRequester(req)
            .onFocusChanged { val f = it.isFocused; if (f && !focused) { sound.play(); onFocus() }; focused = f }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    ev.action != KeyEvent.ACTION_DOWN -> isSelectKey(ev.keyCode)
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || isSelectKey(ev.keyCode) -> { onRight(); true }
                    else -> false
                }
            }
            .focusable()
            .fillMaxWidth()
            .height(32.dp)
            .graphicsLayer { val s = fx.scale.value; scaleX = s; scaleY = s }
            .drawBehind {
                val r = fx.ring.value
                val cr = CornerRadius(10.dp.toPx())
                val s = sel.value
                if (s + r <= 0.001f) return@drawBehind // unselected, unfocused: nothing to draw
                drawRoundRect(Color.White.copy(alpha = 0.07f * s + 0.05f * r), cornerRadius = cr)
                val w = (1f + r).dp.toPx()
                val bc = lerp(Color.White.copy(alpha = 0.06f * s), LumenColors.Accent, r)
                drawRoundRect(bc, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = CornerRadius(cr.x - w / 2), style = Stroke(w))
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(15.dp).graphicsLayer { alpha = 0.85f; compositingStrategy = CompositingStrategy.ModulateAlpha }) { drawSectionIcon(section, fg) }
        Txt(section.title, LumenType.style(13.sp, FontWeight.SemiBold, fg), Modifier.padding(start = 10.dp))
    }
}

/** Minimal stroke icons for the nav (drawn, no assets). */
private fun DrawScope.drawSectionIcon(s: SettingsSection, c: Color) {
    val u = size.width / 16f
    val st = Stroke(1.4f * u, cap = StrokeCap.Round)
    fun rr(x: Float, y: Float, w: Float, h: Float, r: Float = 2f) =
        drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u), style = st)
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), 1.4f * u, StrokeCap.Round)
    fun speaker(x: Float) = drawPath(
        Path().apply { moveTo(x * u, 6f * u); lineTo((x + 3f) * u, 6f * u); lineTo((x + 6.5f) * u, 3f * u); lineTo((x + 6.5f) * u, 13f * u); lineTo((x + 3f) * u, 10f * u); lineTo(x * u, 10f * u); close() },
        c, style = st,
    )
    when (s) {
        SettingsSection.SERVERS -> {
            rr(2f, 2.5f, 12f, 4.5f); rr(2f, 9f, 12f, 4.5f)
            drawCircle(c, 0.8f * u, Offset(4.5f * u, 4.75f * u)); drawCircle(c, 0.8f * u, Offset(4.5f * u, 11.25f * u))
        }
        SettingsSection.HOME -> { rr(2f, 2f, 12f, 3f, 1f); rr(2f, 6.5f, 12f, 3f, 1f); rr(2f, 11f, 12f, 3f, 1f) }
        // a face
        SettingsSection.KIDS -> {
            drawCircle(c, 6.5f * u, Offset(8f * u, 8f * u), style = st)
            drawCircle(c, 0.9f * u, Offset(5.8f * u, 6.6f * u)); drawCircle(c, 0.9f * u, Offset(10.2f * u, 6.6f * u))
            drawArc(c, 25f, 130f, false, Offset(4.8f * u, 4.8f * u), Size(6.4f * u, 6.4f * u), style = st)
        }
        SettingsSection.PLAYBACK -> {
            rr(1.5f, 2.5f, 13f, 11f)
            drawPath(Path().apply { moveTo(6.5f * u, 5.5f * u); lineTo(6.5f * u, 10.5f * u); lineTo(10.5f * u, 8f * u); close() }, c)
        }
        SettingsSection.AUDIO -> { speaker(1.5f); line(11.5f, 5.5f, 11.5f, 10.5f); line(14f, 4f, 14f, 12f) }
        SettingsSection.SUBTITLES -> { rr(1.5f, 2.5f, 13f, 11f); line(4f, 8.5f, 9f, 8.5f); line(4f, 11f, 12f, 11f) }
        SettingsSection.DISPLAY -> { rr(1.5f, 2f, 13f, 9f); line(5f, 14f, 11f, 14f) }
        SettingsSection.SOUND -> {
            speaker(1.5f)
            drawArc(c, -50f, 100f, false, Offset(7f * u, 5f * u), Size(6f * u, 6f * u), style = st)
            drawArc(c, -50f, 100f, false, Offset(6.5f * u, 2.5f * u), Size(9f * u, 11f * u), style = st)
        }
        SettingsSection.ADVANCED -> {
            for ((y, x) in listOf(4f to 5f, 8f to 10.5f, 12f to 7f)) {
                line(2f, y, 14f, y)
                drawCircle(Color(0xFF0B0F18), 1.9f * u, Offset(x * u, y * u))
                drawCircle(c, 1.9f * u, Offset(x * u, y * u), style = st)
            }
        }
        SettingsSection.ABOUT -> {
            drawCircle(c, 6.5f * u, Offset(8f * u, 8f * u), style = st)
            line(8f, 7.3f, 8f, 11.5f)
            drawCircle(c, 0.9f * u, Offset(8f * u, 4.9f * u))
        }
    }
}

// ------------------------------------------------------------------------------ content

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ContentPane(
    shown: SettingsSection,
    selected: SettingsSection,
    vm: SettingsViewModel,
    navReq: Map<SettingsSection, FocusRequester>,
    onFocusChange: (Boolean) -> Unit,
    openSheet: (SheetRequest) -> Unit,
    onOpenRequests: () -> Unit,
) {
    val lightweight = LocalLightweight.current
    val order = remember { SettingsSection.entries.toList() }
    Box(
        Modifier
            .padding(start = 252.dp, end = 40.dp, top = 72.dp)
            .fillMaxSize()
            .onFocusChanged { onFocusChange(it.hasFocus) }
            .focusProperties {
                exit = { dir ->
                    when (dir) {
                        FocusDirection.Left -> navReq.getValue(selected)
                        FocusDirection.Right, FocusDirection.Up, FocusDirection.Down -> FocusRequester.Cancel
                        else -> FocusRequester.Default
                    }
                }
            }
            .focusGroup(),
    ) {
        // Every visited pane stays composed; switching is a layer-only cross-fade + 12 dp slide
        // (motion §10), so a pane never re-composes / re-measures / re-loads when you come back.
        // Unvisited panes are pre-composed one per idle moment after Settings opens, so even
        // the first visit is instant. Inactive panes are invisible (alpha 0 → skipped by the
        // renderer) and unfocusable.
        val visited = remember { mutableStateListOf(shown) }
        var dir by remember { mutableIntStateOf(1) }
        var last by remember { mutableStateOf(shown) }
        if (last != shown) {
            dir = if (order.indexOf(shown) > order.indexOf(last)) 1 else -1
            last = shown
            if (shown !in visited) visited += shown
        }
        LaunchedEffect(Unit) {
            delay(500)
            for (s in order) {
                if (s in visited) continue
                while (NavInput.isUserMove(350)) delay(120)
                visited += s
                delay(160)
            }
        }
        visited.forEach { section ->
            key(section) {
                Pane(active = section == shown, dir = dir, lightweight = lightweight) {
                    Column(Modifier.fillMaxSize()) {
                        Txt(section.title, SK.H2)
                        Txt(section.subtitle, SK.Lead, Modifier.padding(top = 3.dp))
                        Box(Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp)) {
                            when (section) {
                                SettingsSection.SERVERS -> ServersSection(vm, openSheet, onOpenRequests)
                                SettingsSection.HOME -> HomeRowsSection(vm, openSheet)
                                SettingsSection.KIDS -> KidsSection(vm, openSheet)
                                SettingsSection.ABOUT -> AboutSection(vm, openSheet)
                                else -> PrefsSection(section, vm, openSheet)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Whether the pane a composable lives in is the visible one (inactive panes can't take focus). */
val LocalPaneActive = compositionLocalOf { true }

@Composable
private fun Pane(active: Boolean, dir: Int, lightweight: Boolean, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val vis = animateFloatAsState(
        if (active) 1f else 0f,
        if (lightweight) tween(if (active) 90 else 70) else if (active) tween(Motion.T_DIM, easing = Motion.EaseOut) else tween(Motion.T_FAST),
        label = "pane",
    )
    val slide = with(density) { 12.dp.toPx() }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val v = vis.value
            alpha = v
            compositingStrategy = CompositingStrategy.ModulateAlpha
            // incoming slides in from the travel direction, outgoing leaves the other way
            translationY = if (lightweight) 0f else if (active) slide * dir * (1f - v) else -slide * dir * (1f - v)
        },
    ) {
        CompositionLocalProvider(LocalPaneActive provides active, content = content)
    }
}
