package com.ribin.lumenplay.ui.phone

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

/**
 * The web phone mode's bottom sheet (`.sheet-panel`): a scrim, then a dark glass panel that
 * rises from the bottom (220 ms ease-out), above the keyboard. A tap on the scrim or Back
 * closes it.
 */
@Composable
fun PhoneSheet(visible: Boolean, title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    if (visible) BackHandler(onBack = onDismiss)
    // the tab bar slides away while a sheet is open
    val openSheets = LocalOpenSheets.current
    if (visible && openSheets != null) DisposableEffect(openSheets) {
        openSheets.intValue++
        onDispose { openSheets.intValue-- }
    }
    AnimatedVisibility(visible, enter = fadeIn(tween(Motion.T_DIM)), exit = fadeOut(tween(Motion.T_FADE))) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
    }
    // drag down to dismiss: the content's own scrolling hands the pull at its top to the sheet
    val drag = remember { Animatable(0f) }
    var panelH by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val dismissNow by rememberUpdatedState(onDismiss)
    val flingClose = with(LocalDensity.current) { SheetDragMath.DISMISS_VELOCITY_DP.dp.toPx() }
    LaunchedEffect(visible) { if (visible) drag.snapTo(0f) }
    // a finger is down: a field scrolled into view as the keyboard opens must not pull the sheet away
    val finger = remember { mutableStateOf(false) }
    val dragConn = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < 0f && drag.value > 0f) {
                    val before = drag.value
                    val after = SheetDragMath.offset(before, available.y)
                    scope.launch { drag.snapTo(after) }
                    return Offset(0f, after - before)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && finger.value && available.y > 0f) {
                    scope.launch { drag.snapTo(SheetDragMath.offset(drag.value, available.y)) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (drag.value <= 0f) return Velocity.Zero
                if (SheetDragMath.dismisses(drag.value, panelH.toFloat(), available.y, flingClose)) dismissNow()
                else drag.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 600f))
                return available
            }
        }
    }
    // the window is edge-to-edge: a tall sheet stops 24 dp below the status bar (web: .sheet-panel's
    // max-height, 100% - safe-area-inset-top - 24px), so its rounded top and title stay clear of it
    Box(
        Modifier.fillMaxSize().imePadding()
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top))
            .padding(top = 24.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible,
            enter = slideInVertically(tween(240, easing = Motion.EaseOut)) { it / 3 } + fadeIn(tween(Motion.T_UI)),
            exit = slideOutVertically(tween(Motion.T_DIM, easing = Motion.EaseIn)) { it / 3 } + fadeOut(tween(Motion.T_FADE)),
        ) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .clickable(remember { MutableInteractionSource() }, null) { }
                    .onSizeChanged { panelH = it.height }
                    .graphicsLayer { translationY = drag.value }
                    // frosted glass over the page (Android 12+); opaque where blur isn't available
                    .backdropBlur(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), 56.dp, LocalScreenBackdrop.current)
                    .background(
                        if (blurSupported && LocalScreenBackdrop.current != null) Brush.verticalGradient(listOf(Color(0xD60E121B), Color(0xE80A0D14)))
                        else Brush.verticalGradient(listOf(Color(0xFF0E121B), Color(0xFF0A0D14))),
                        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    )
                    .border(1.5.dp, LumenColors.Fill, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .pointerInput(Unit) {
                        awaitPointerEventScope { while (true) finger.value = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } }
                    }
                    .nestedScroll(dragConn)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 18.dp),
            ) {
                Txt(title, PT.PaneTitle.copy(fontSize = 22.sp), Modifier.padding(bottom = 10.dp), maxLines = 2)
                content()
            }
        }
    }
}

/** `.sheet-field`: caps label, then a 56 dp glass field with an accent ring while typing. */
@Composable
fun PhoneField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    secret: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    ime: ImeAction = ImeAction.Next,
    onIme: () -> Unit = {},
) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    Txt(label.uppercase(), PT.Label, Modifier.padding(start = 6.dp, top = 14.dp, bottom = 8.dp))
    val shape = RoundedCornerShape(16.dp)
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        interactionSource = src,
        textStyle = LumenType.style(17.sp, FontWeight.SemiBold, LumenColors.Text),
        cursorBrush = SolidColor(LumenColors.Accent),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard, imeAction = ime),
        keyboardActions = KeyboardActions(onAny = { onIme() }),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().height(56.dp).background(LumenColors.Fill, shape)
                    .border(2.dp, if (focused) LumenColors.Accent.copy(alpha = 0.65f) else Color.Transparent, shape)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Txt(placeholder, LumenType.style(17.sp, FontWeight.Medium, Color(0x668A93A6)))
                inner()
            }
        },
    )
}

/** Cancel | primary action row at the bottom of a sheet. */
@Composable
fun SheetActions(primary: String, busy: Boolean, onCancel: () -> Unit, busyLabel: String = "Connecting…", onPrimary: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        PillBtn("Cancel", Modifier.weight(1f), onClick = onCancel)
        PillBtn(if (busy) busyLabel else primary, Modifier.weight(1f), primary = true, enabled = !busy, onClick = onPrimary)
    }
}

/** A sheet's error line (red) and its hint line. */
@Composable
fun SheetError(text: String?) {
    var shown by remember { mutableStateOf(text) }
    LaunchedEffect(text) { shown = text }
    shown?.let { Txt(it, PT.Body.copy(color = LumenColors.Danger), Modifier.padding(top = 14.dp, start = 4.dp), maxLines = 3) }
}

/** An option in a sheet (the TV OptionSheet row): label (+ detail), a check on the chosen one. */
@Composable
fun SheetOption(title: String, detail: String? = null, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 8.dp).fillMaxWidth().press(0.98f, onClick = onClick).height(TvScale.dp(42f))
            .glass(12.dp, base = if (selected) Color(0x1A8FB9FF) else LumenColors.Glass).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, PT.Button.copy(color = LumenColors.Text, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold))
            detail?.let { Txt(it, PT.Small) }
        }
        if (selected) GlyphIcon(Glyph.CHECK, LumenColors.Accent, size = 18.dp)
    }
}
