package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.Edition
import com.ribin.lumenplay.edition
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.ui.kids.KidsPinTouch
import com.ribin.lumenplay.core.kids.KidsCopy
import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ribin.lumenplay.R
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.Licences
import com.ribin.lumenplay.ui.settings.SITE_URL
import com.ribin.lumenplay.ui.settings.SheetField
import com.ribin.lumenplay.ui.settings.SheetRequest
import com.ribin.lumenplay.ui.settings.SettingsViewModel
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.settings.aboutRows
import com.ribin.lumenplay.ui.settings.browserIntent
import com.ribin.lumenplay.ui.settings.crashReportsSheet
import com.ribin.lumenplay.ui.settings.crashReportsSummary
import com.ribin.lumenplay.ui.settings.diagnostics
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.update.Updater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The parts of the TV Settings the phone pages were missing, on the TV's own logic: About
 * (Check for updates through the in-app Updater, device, licences, Diagnostics → crash log,
 * the maker credit), the catalogue's action rows (Diagnostics, resets with a second-tap
 * confirm) and a touch host for the TV's SheetRequests.
 */

/** A glass settings row (the phone's catalogue row): title + summary, then [trailing]. */
@Composable
internal fun SettingsRow(
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
    titleColor: Color = LumenColors.Text,
    summaryColor: Color = LumenColors.Muted,
    enabled: Boolean = true,
    onClick: (() -> Unit)?,
    below: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Column(
        modifier.padding(top = 10.dp).fillMaxWidth()
            .then(if (onClick != null) Modifier.press(0.985f, enabled = enabled, onClick = onClick) else Modifier)
            .defaultMinSize(minHeight = TvScale.dp(44f))
            .glass(TvScale.dp(14f), base = LumenColors.Glass)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Txt(title, PT.Button.copy(color = titleColor, fontWeight = FontWeight.SemiBold), maxLines = 4)
                summary?.let { Txt(it, PT.Small.copy(color = summaryColor), Modifier.padding(top = 3.dp), maxLines = 8) }
            }
            trailing()
        }
        below?.invoke()
    }
}

/** A small status badge ("Cleared", "Confirm") — the TV's Badge. */
@Composable
internal fun StatusBadge(text: String, color: Color) {
    val shape = RoundedCornerShape(TvScale.dp(10f))
    Box(
        Modifier.height(TvScale.dp(30f)).background(color.copy(alpha = 0.12f), shape).border(1.dp, color.copy(alpha = 0.45f), shape).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, PT.Button.copy(color = color, fontWeight = FontWeight.Bold)) }
}

// ── About ─────────────────────────────────────────────────────────────────────────────

/** Settings → About on phones: the TV's rows, in the TV's order. */
@Composable
internal fun PhoneAbout(openSheet: (SheetRequest) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var crashes by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { crashes = crashReportsSummary(ctx) }
    val rows = remember { aboutRows() }
    Column {
        PhoneUpdateRow()
        rows.forEach { (id, title, sub) ->
            val onClick: (() -> Unit)? = when (id) {
                "licences" -> ({ openSheet(SheetRequest.Licences) })
                "diagnostics" -> ({
                    scope.launch {
                        openSheet(crashReportsSheet(ctx, scope) { next -> openSheet(next); scope.launch { crashes = crashReportsSummary(ctx) } })
                    }
                })
                else -> null
            }
            SettingsRow(title, if (id == "diagnostics") crashes ?: sub else sub, onClick = onClick) {
                when (id) {
                    "licences" -> ValuePill("View")
                    "diagnostics" -> ValuePill("Open")
                }
            }
        }
        // the maker credit (TV: with a QR code — a phone opens the site itself)
        Row(
            Modifier.padding(top = 10.dp).fillMaxWidth()
                .press(0.985f) { browserIntent(ctx, SITE_URL)?.let { runCatching { ctx.startActivity(it) } } }
                .defaultMinSize(minHeight = 64.dp).glass(TvScale.dp(14f), base = LumenColors.Glass)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(painterResource(R.drawable.lumen_logo), contentDescription = null, modifier = Modifier.size(30.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Txt("Built with love", PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold))
                Txt("ribinroy.com", PT.Small.copy(color = LumenColors.Muted), Modifier.padding(top = 3.dp))
            }
            GlyphIcon(Glyph.EXTERNAL, LumenColors.Muted, size = 18.dp)
        }
    }
}

/**
 * "Check for updates" (the TV's UpdateRow): checks the public releases, downloads with a
 * progress bar and hands the APK to the system installer — Updater's rules (https asset, a
 * higher versionCode, the installed app's signing key). Without "Install unknown apps" the
 * tap opens that system page; coming back with it allowed carries on by itself.
 */
@Composable
internal fun PhoneUpdateRow() {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val state by Updater.state.collectAsState()
    // one quiet check a day when About is opened (as on the TV)
    LaunchedEffect(Unit) { Updater.autoCheck(ctx) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            val s = Updater.state.value
            if (e == Lifecycle.Event.ON_RESUME && s is Updater.State.NeedsPermission && ctx.packageManager.canRequestPackageInstalls()) {
                Updater.launchDownloadAndInstall(ctx, s.release)
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val busy = state is Updater.State.Checking || state.busy
    val available = state is Updater.State.Available || state is Updater.State.NeedsPermission
    SettingsRow(
        "Check for updates", Updater.describe(state),
        titleColor = LumenColors.Text,
        summaryColor = when {
            available -> LumenColors.Accent
            state is Updater.State.Failed -> LumenColors.Danger
            else -> LumenColors.Muted
        },
        onClick = { if (!busy) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); Updater.launchPrimaryAction(ctx) } },
        below = (state as? Updater.State.Downloading)?.let { d -> { DownloadBar(d.progress) } },
    ) {
        if (busy) Spinner(Modifier.padding(end = 10.dp), size = 18.dp)
        if (available) StatusBadge("Install", LumenColors.Accent) else ValuePill("v${Updater.currentVersion}", chevron = false)
    }
}

@Composable
internal fun DownloadBar(progress: Float) {
    Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(4.dp).background(Color(0x26FFFFFF), RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(LumenColors.Accent, RoundedCornerShape(2.dp)))
    }
}

// ── Catalogue actions ─────────────────────────────────────────────────────────────────

/** A catalogue action row with the TV's behaviour (sheets, notes, a second tap to confirm). */
@Composable
internal fun PhoneActionRow(item: SettingItem.Action, vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var note by remember { mutableStateOf<String?>(null) }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(note, armed) { if (note != null || armed) { delay(3000); note = null; armed = false } }
    val danger = item.destructive
    SettingsRow(
        item.title,
        if (armed) "Tap again to confirm" else item.summary,
        titleColor = if (danger) LumenColors.Danger else LumenColors.Text,
        summaryColor = if (armed) LumenColors.Danger else LumenColors.Muted,
        onClick = click@{
            if (item.id in PhoneSettingsRules.CONFIRM && !armed) { armed = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress); return@click }
            armed = false
            when (item.id) {
                SettingsCatalog.ACTION_CLEAR_IMAGE_CACHE -> { vm.clearImageCache(); note = "Cleared" }
                SettingsCatalog.ACTION_CLEAR_HOME_CACHE -> { vm.clearHomeCache(); note = "Cleared" }
                SettingsCatalog.ACTION_RESET_HOME_ROWS -> { vm.resetRows(); note = "Reset" }
                SettingsCatalog.ACTION_RESET_SETTINGS -> { vm.resetSettings(); note = "Reset" }
                SettingsCatalog.ACTION_DIAGNOSTICS -> scope.launch {
                    openSheet(SheetRequest.Info("Diagnostics", "This device and your servers, as ${edition.name} sees them.", edition.settings.diagnostics(diagnostics(ctx, vm))))
                }
            }
        },
    ) {
        when {
            note != null -> StatusBadge(note!!, LumenColors.On)
            armed -> StatusBadge("Confirm", LumenColors.Danger)
            item.id == SettingsCatalog.ACTION_DIAGNOSTICS -> ValuePill("Open")
            else -> ValuePill("Run", chevron = false)
        }
    }
}

// ── The TV's sheet requests on touch ──────────────────────────────────────────────────

/**
 * Shows the TV's [SheetRequest]s (options, info, text fields) as phone bottom sheets. An
 * option tap closes the sheet, then runs its pick (which may open the next one — the crash
 * log's report pages).
 */
@Composable
internal fun PhoneRequestSheet(req: SheetRequest?, onClose: (SheetRequest?) -> Unit) {
    val closeOne = onClose
    var last by remember { mutableStateOf(req) }
    if (req != null) last = req
    val r = last
    @Suppress("NAME_SHADOWING") val onClose: () -> Unit = { closeOne(r) }
    val latest by rememberUpdatedState(req)
    val graph = (LocalContext.current.applicationContext as LumenPlayApp).graph
    val title = when (r) {
        is SheetRequest.Options -> r.title
        is SheetRequest.Info -> r.title
        is SheetRequest.Fields -> r.title
        is SheetRequest.Address -> r.title
        is SheetRequest.ApproveQuickConnect -> QuickConnectApproval.TITLE
        SheetRequest.Licences -> "Open-source licences"
        // the weather row is TV-only (PhoneSettingsRules.HIDDEN_ITEMS): never asked for here
        SheetRequest.WeatherLocation, null -> ""
        is SheetRequest.KidsPin -> KidsCopy.NAME
    }
    PhoneSheet(req != null, title, onClose) {
        when (r) {
            is SheetRequest.Options -> {
                r.subtitle?.let { Txt(it, PT.Body, Modifier.padding(bottom = 6.dp), maxLines = 4) }
                r.options.forEach { o ->
                    SheetOption(o.label, detail = o.sub, selected = o.id in r.selected) { onClose(); r.onPick(o.id) }
                }
            }
            is SheetRequest.Info -> {
                r.subtitle?.let { Txt(it, PT.Body, Modifier.padding(bottom = 6.dp), maxLines = 4) }
                Column(Modifier.padding(top = 6.dp).fillMaxWidth().glass(12.dp, base = LumenColors.Glass).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    r.lines.forEach { (k, v) ->
                        Row(Modifier.padding(vertical = 5.dp)) {
                            if (k.isNotEmpty()) Txt(k, PT.Small.copy(color = LumenColors.Muted), Modifier.width(104.dp).padding(end = 10.dp), maxLines = 2)
                            Txt(v, PT.Small.copy(color = LumenColors.Text2), Modifier.weight(1f), maxLines = 12)
                        }
                    }
                }
                PillBtn("Close", Modifier.padding(top = 16.dp).fillMaxWidth(), onClick = onClose)
            }
            is SheetRequest.Fields -> FieldsBody(r, onClose)
            is SheetRequest.Address -> FieldsBody(
                SheetRequest.Fields(r.title, r.hint, listOf(SheetField("Address", "http://192.168.1.10:8096")), "Connect") { v -> r.onSubmit(v[0]) },
                onClose,
            )
            is SheetRequest.ApproveQuickConnect -> ApproveQuickConnectBody(r, onClose)
            SheetRequest.Licences -> PhoneLicences(onClose)
            is SheetRequest.KidsPin -> if (Edition.KIDS && req != null) key(r) { KidsPinTouch(graph, r.choose, onCancel = onClose) { r.onPin(it); if (r === latest) onClose() } }
            SheetRequest.WeatherLocation, null -> Unit
        }
    }
}

/** The TV's licences sheet as a phone page: the components in one glass card, then the texts. */
@Composable
private fun PhoneLicences(onClose: () -> Unit) {
    val context = LocalContext.current
    val components = remember { Licences.shipped(edition.leftOut) }
    val texts by produceState(emptyList<Pair<Licences.Text, List<String>>>()) { value = Licences.load(context, components) }
    Txt("${edition.name} is built on these projects. Their licences follow the list.", PT.Body, Modifier.padding(bottom = 6.dp), maxLines = 4)
    Column(Modifier.padding(top = 6.dp).fillMaxWidth().glass(12.dp, base = LumenColors.Glass).padding(horizontal = 14.dp, vertical = 8.dp)) {
        components.forEach { c ->
            Column(Modifier.padding(vertical = 6.dp)) {
                Txt(c.name, PT.Small.copy(color = LumenColors.Text), maxLines = 2)
                Txt(Licences.summary(c), PT.Small.copy(color = LumenColors.Muted), Modifier.padding(top = 2.dp), maxLines = 4)
            }
        }
    }
    texts.forEach { (t, paras) ->
        Txt(t.title.uppercase(), PT.Label, Modifier.padding(start = 6.dp, top = 18.dp, bottom = 6.dp))
        paras.forEach { Txt(it, PT.Small.copy(color = LumenColors.Text2), Modifier.padding(horizontal = 6.dp, vertical = 4.dp), maxLines = Int.MAX_VALUE) }
    }
    PillBtn("Close", Modifier.padding(top = 16.dp).fillMaxWidth(), onClick = onClose)
}

/** "Sign in another device" on touch: the code field, Cancel | Approve, then "Device signed in". */
@Composable
private fun ApproveQuickConnectBody(r: SheetRequest.ApproveQuickConnect, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var code by remember(r) { mutableStateOf("") }
    var busy by remember(r) { mutableStateOf(false) }
    var error by remember(r) { mutableStateOf<String?>(null) }
    var done by remember(r) { mutableStateOf(false) }
    if (done) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(LumenColors.On, CircleShape), contentAlignment = Alignment.Center) {
                Txt("✓", PT.Button.copy(color = LumenColors.OnLight, fontWeight = FontWeight.ExtraBold))
            }
            Column(Modifier.padding(start = 14.dp)) {
                Txt(QuickConnectApproval.DONE_TITLE, PT.Button.copy(color = LumenColors.Text))
                Txt(QuickConnectApproval.DONE_TEXT, PT.Small.copy(color = LumenColors.Muted), maxLines = 3)
            }
        }
        PillBtn("Done", Modifier.padding(top = 22.dp).fillMaxWidth(), primary = true, onClick = onClose)
        return
    }
    val submit: () -> Unit = {
        if (!busy) {
            busy = true; error = null
            scope.launch {
                val res = r.approve(code)
                busy = false
                if (res.approved) done = true else error = QuickConnectApproval.message(res.outcome, res.status, edition.name)
            }
        }
    }
    Txt(QuickConnectApproval.hint(r.user), PT.Body, maxLines = 5)
    PhoneField(
        QuickConnectApproval.FIELD, code, { code = it.take(16); error = null }, QuickConnectApproval.PLACEHOLDER,
        keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
        ime = androidx.compose.ui.text.input.ImeAction.Done, onIme = submit,
    )
    SheetError(error)
    SheetActions(QuickConnectApproval.SUBMIT, busy, busyLabel = QuickConnectApproval.BUSY, onCancel = onClose, onPrimary = submit)
}

@Composable
private fun FieldsBody(r: SheetRequest.Fields, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val values = remember(r) { mutableStateListOf(*r.fields.map { it.initial }.toTypedArray()) }
    var busy by remember(r) { mutableStateOf(false) }
    var error by remember(r) { mutableStateOf<String?>(null) }
    val submit: () -> Unit = {
        if (!busy) {
            busy = true; error = null
            scope.launch {
                val e = r.onSubmit(values.toList())
                busy = false
                if (e == null) onClose() else error = e
            }
        }
    }
    Txt(r.hint, PT.Body, maxLines = 5)
    r.fields.forEachIndexed { i, f ->
        PhoneField(
            f.label, values[i], { values[i] = it }, f.placeholder, secret = f.secret,
            ime = if (i == r.fields.lastIndex) androidx.compose.ui.text.input.ImeAction.Done else androidx.compose.ui.text.input.ImeAction.Next,
            onIme = { if (i == r.fields.lastIndex) submit() },
        )
    }
    SheetError(error)
    SheetActions(r.submitLabel, busy, busyLabel = "Checking…", onCancel = onClose, onPrimary = submit)
}
