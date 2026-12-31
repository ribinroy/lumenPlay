package com.ribin.lumenplay.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import com.ribin.lumenplay.ui.components.HeaderModal
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.launch

/** One option of a picker sheet. */
data class SheetOption(val id: String, val label: String, val sub: String? = null)

/**
 * Right-side sheet over a 60 % scrim (motion §10 "Add row sheet": slides in from the right
 * 230 ms). Focus is trapped inside; Back (or [onClose]) dismisses. The panel slide is a
 * layer translation; the scrim is one alpha layer.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun BoxScope.SideSheet(
    title: String,
    subtitle: String?,
    onClose: () -> Unit,
    width: Dp = 330.dp,
    /** false = no dimming scrim (a sheet that previews its choice in the pane beside it). */
    scrim: Boolean = true,
    content: @Composable () -> Unit,
) {
    val lightweight = LocalLightweight.current
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(if (lightweight) 120 else 230, easing = Motion.EaseOut)) }
    BackHandler(onBack = onClose)
    val density = LocalDensity.current
    if (scrim) HeaderModal()
    if (scrim) Box(Modifier.fillMaxSize().graphicsLayer { alpha = enter.value; compositingStrategy = CompositingStrategy.ModulateAlpha }.background(Color(0x99000000)))
    Column(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .width(width)
            .graphicsLayer {
                alpha = enter.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
                translationX = with(density) { 40.dp.toPx() } * (1f - enter.value)
            }
            .background(Brush.horizontalGradient(listOf(Color(0xF20E121B), Color(0xFA0A0D14))))
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .padding(start = 24.dp, end = 28.dp, top = 54.dp, bottom = 24.dp),
    ) {
        Txt(title, SK.H2.copy(fontSize = 17.sp))
        if (subtitle != null) Txt(subtitle, SK.Lead, Modifier.padding(top = 3.dp), maxLines = 3)
        VSpace(14.dp)
        content()
    }
}

/**
 * Single- or multi-select option list. Single: OK picks + closes. Multi ([multi]): OK
 * toggles; selected entries show their priority number; Back closes.
 */
@Composable
fun BoxScope.OptionSheet(
    title: String,
    subtitle: String?,
    options: List<SheetOption>,
    selected: List<String>,
    multi: Boolean = false,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
    /** Previewing picker: the focused option is reported (null when the sheet closes). */
    onHighlight: ((String?) -> Unit)? = null,
    width: Dp = 330.dp,
) {
    if (onHighlight != null) {
        val h by rememberUpdatedState(onHighlight)
        DisposableEffect(Unit) { onDispose { h(null) } }
    }
    SideSheet(title, subtitle, onClose, width = width, scrim = onHighlight == null) {
        val first = remember { FocusRequester() }
        val startIndex = remember { options.indexOfFirst { it.id in selected }.coerceAtLeast(0) }
        val list = rememberLazyListState(initialFirstVisibleItemIndex = (startIndex - 3).coerceAtLeast(0))
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        LazyColumn(
            state = list,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp),
        ) {
            itemsIndexed(options, key = { _, o -> o.id }) { i, o ->
                val rank = selected.indexOf(o.id)
                GlassRow(
                    modifier = if (i == startIndex) Modifier.focusRequester(first) else Modifier,
                    selected = rank >= 0,
                    minHeight = 36.dp,
                    onFocus = { f -> if (f) onHighlight?.invoke(o.id) },
                    onClick = { onPick(o.id); if (!multi) onClose() },
                ) {
                    RowText(o.label, o.sub)
                    if (rank >= 0) {
                        Box(Modifier.size(18.dp).background(LumenColors.Accent, CircleShape), contentAlignment = Alignment.Center) {
                            if (multi && selected.size > 1) Txt("${rank + 1}", LumenType.style(9.5.sp, FontWeight.ExtraBold, LumenColors.OnLight))
                            else GlyphIcon(Glyph.CHECK, LumenColors.OnLight, Modifier.size(11.dp))
                        }
                    }
                }
            }
        }
    }
}

/**
 * A text entry sheet (manual server address). The TV keyboard opens on focus. Cancel · Connect,
 * Cancel first as in every confirm; Down from the field lands on Connect.
 */
@Composable
fun BoxScope.AddressSheet(
    title: String,
    hint: String,
    onSubmit: suspend (String) -> String?,
    onClose: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val field = remember { FocusRequester() }
    val connect = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    val submit: () -> Unit = {
        if (!busy) {
            busy = true; error = null
            scope.launch {
                val e = onSubmit(text)
                busy = false
                if (e == null) onClose() else error = e
            }
        }
    }
    SideSheet(title, hint, onClose, width = 360.dp) {
        val shape = RoundedCornerShape(10.dp)
        BasicTextField(
            value = text,
            onValueChange = { text = it.take(200) },
            singleLine = true,
            textStyle = LumenType.style(14.sp, FontWeight.SemiBold, LumenColors.Text),
            cursorBrush = SolidColor(LumenColors.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrect = false),
            keyboardActions = KeyboardActions(onGo = { submit() }, onDone = { submit() }),
            modifier = Modifier
                .focusRequester(field)
                .focusProperties { down = connect }
                .fillMaxWidth()
                .height(40.dp)
                .background(Color(0x14FFFFFF), shape)
                .padding(horizontal = 12.dp, vertical = 11.dp),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) Txt("192.168.0.20:8096", LumenType.style(14.sp, FontWeight.Medium, Color(0x668A93A6)))
                    inner()
                }
            },
        )
        VSpace(12.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Cancel", onClick = onClose)
            PillButton(if (busy) "Checking…" else "Connect", Modifier.focusRequester(connect), primary = true, onClick = submit)
        }
        if (error != null) Txt(error!!, SK.Body.copy(color = SK.Danger), Modifier.padding(top = 12.dp), maxLines = 3)
    }
}

/**
 * "Sign in another device": the Quick Connect code another device shows (Jellyfin web, a TV app,
 * another LumenPlay), approved as the signed-in Jellyfin user. Laid out like [AddressSheet]: the
 * TV keyboard (digits) opens on the field, Down lands on Approve, Cancel · Approve. Once approved
 * the sheet shows "Device signed in" with Done focused.
 */
@Composable
fun BoxScope.QuickConnectApproveSheet(
    user: String?,
    approve: suspend (String) -> QuickConnectApproval.Result,
    onClose: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val field = remember { FocusRequester() }
    val submitBtn = remember { FocusRequester() }
    val doneBtn = remember { FocusRequester() }
    LaunchedEffect(done) { runCatching { if (done) doneBtn.requestFocus() else field.requestFocus() } }
    val submit: () -> Unit = {
        if (!busy) {
            busy = true; error = null
            scope.launch {
                val r = approve(text)
                busy = false
                if (r.approved) done = true else error = r.message
            }
        }
    }
    val hint = QuickConnectApproval.hint(user)
    SideSheet(QuickConnectApproval.TITLE, if (done) null else hint, onClose, width = 360.dp) {
        if (done) {
            VSpace(18.dp)
            Box(Modifier.size(44.dp).background(LumenColors.On, CircleShape), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.CHECK, LumenColors.OnLight, Modifier.size(22.dp))
            }
            VSpace(14.dp)
            Txt(QuickConnectApproval.DONE_TITLE, SK.H2.copy(fontSize = 16.sp))
            Txt(QuickConnectApproval.DONE_TEXT, SK.Body, Modifier.padding(top = 4.dp), maxLines = 3)
            VSpace(18.dp)
            PillButton("Done", Modifier.focusRequester(doneBtn), primary = true, onClick = onClose)
            return@SideSheet
        }
        val shape = RoundedCornerShape(10.dp)
        Txt(QuickConnectApproval.FIELD.uppercase(), LumenType.Label, Modifier.padding(start = 2.dp, bottom = 6.dp))
        BasicTextField(
            value = text,
            onValueChange = { text = it.take(16); error = null },
            singleLine = true,
            textStyle = LumenType.style(20.sp, FontWeight.Bold, LumenColors.Text).copy(letterSpacing = 4.sp),
            cursorBrush = SolidColor(LumenColors.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go, autoCorrect = false),
            keyboardActions = KeyboardActions(onGo = { submit() }, onDone = { submit() }),
            modifier = Modifier
                .focusRequester(field)
                .focusProperties { down = submitBtn }
                .fillMaxWidth()
                .height(48.dp)
                .background(Color(0x14FFFFFF), shape)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            decorationBox = { inner ->
                Box {
                    if (text.isEmpty()) Txt(QuickConnectApproval.PLACEHOLDER, LumenType.style(20.sp, FontWeight.Medium, Color(0x668A93A6)).copy(letterSpacing = 4.sp))
                    inner()
                }
            },
        )
        VSpace(12.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Cancel", onClick = onClose)
            PillButton(if (busy) QuickConnectApproval.BUSY else QuickConnectApproval.SUBMIT, Modifier.focusRequester(submitBtn), primary = true, onClick = submit)
            if (busy) Spinner(size = 12.dp)
        }
        if (error != null) Txt(error!!, SK.Body.copy(color = SK.Danger), Modifier.padding(top = 12.dp), maxLines = 3)
    }
}

/** One field of a [FieldsSheet]. */
data class SheetField(val label: String, val placeholder: String, val initial: String = "", val secret: Boolean = false)

/**
 * A few labelled text fields + a submit button (Emby sign-in). The
 * TV keyboard opens on the focused field; its Next / Done keys move on and submit. [onSubmit]
 * returns null when done (the sheet closes) or an error to show.
 *
 * Laid out to stay usable with the keyboard up (it covers the lower half, centred — Gboard TV —
 * or full width): the hint sits under the buttons instead of above the fields, errors show under
 * the title, and the buttons are right-aligned (primary last) so they stay clear of a centred
 * keyboard even where it reaches up to them.
 */
@Composable
fun BoxScope.FieldsSheet(
    title: String,
    hint: String,
    fields: List<SheetField>,
    submitLabel: String,
    onSubmit: suspend (List<String>) -> String?,
    onClose: () -> Unit,
) {
    val values = remember { mutableStateListOf(*fields.map { it.initial }.toTypedArray()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val requesters = remember { fields.map { FocusRequester() } }
    val send = remember { FocusRequester() } // no fields (a confirm): the buttons have focus
    LaunchedEffect(Unit) { runCatching { (requesters.firstOrNull() ?: send).requestFocus() } }
    val submit: () -> Unit = {
        if (!busy) {
            busy = true; error = null
            scope.launch {
                val e = onSubmit(values.toList())
                busy = false
                if (e == null) onClose() else error = e
            }
        }
    }
    SideSheet(title, null, onClose, width = 380.dp) {
        val shape = RoundedCornerShape(10.dp)
        if (error != null) Txt(error!!, SK.Body.copy(color = SK.Danger), Modifier.padding(bottom = 10.dp), maxLines = 2)
        fields.forEachIndexed { i, f ->
            Txt(f.label.uppercase(), LumenType.Label, Modifier.padding(start = 2.dp, bottom = 6.dp, top = if (i == 0) 0.dp else 12.dp))
            val last = i == fields.lastIndex
            BasicTextField(
                value = values[i],
                onValueChange = { values[i] = it.take(200) },
                singleLine = true,
                textStyle = LumenType.style(14.sp, FontWeight.SemiBold, LumenColors.Text),
                cursorBrush = SolidColor(LumenColors.Accent),
                visualTransformation = if (f.secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (f.secret) KeyboardType.Password else KeyboardType.Ascii,
                    imeAction = if (last) ImeAction.Done else ImeAction.Next,
                    autoCorrect = false,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { runCatching { requesters[i + 1].requestFocus() } },
                    onDone = { submit() },
                ),
                modifier = Modifier
                    .focusRequester(requesters[i])
                    .fillMaxWidth()
                    .height(40.dp)
                    .background(Color(0x14FFFFFF), shape)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                decorationBox = { inner ->
                    Box {
                        if (values[i].isEmpty()) Txt(f.placeholder, LumenType.style(14.sp, FontWeight.Medium, Color(0x668A93A6)))
                        inner()
                    }
                },
            )
        }
        VSpace(14.dp)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            PillButton("Cancel", onClick = onClose)
            PillButton(if (busy) "Checking…" else submitLabel, Modifier.focusRequester(send), primary = true, onClick = submit)
        }
        Txt(hint, SK.Summary, Modifier.padding(top = 14.dp), maxLines = 4)
    }
}

/** Read-only text pages (Diagnostics, licences): label/value lines in a scrolling list. */
@Composable
fun BoxScope.InfoSheet(title: String, subtitle: String?, lines: List<Pair<String, String>>, onClose: () -> Unit) {
    SideSheet(title, subtitle, onClose, width = 420.dp) {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(4.dp)) {
            itemsIndexed(lines, key = { i, _ -> i }) { i, (k, v) ->
                GlassRow(modifier = if (i == 0) Modifier.focusRequester(first) else Modifier, minHeight = 30.dp, onClick = {}) {
                    Txt(k, SK.Summary, Modifier.width(120.dp))
                    Txt(v, SK.Title.copy(fontSize = 11.5.sp), Modifier.weight(1f), maxLines = 3)
                }
            }
        }
    }
}
