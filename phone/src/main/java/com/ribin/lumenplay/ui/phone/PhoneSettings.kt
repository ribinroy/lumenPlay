package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.Edition
import com.ribin.lumenplay.edition
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.ui.kids.KidsPinTouch
import com.ribin.lumenplay.ui.kids.PhoneKidsRows
import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.BoolPref
import com.ribin.lumenplay.core.prefs.Choice
import com.ribin.lumenplay.core.prefs.ChoicePref
import com.ribin.lumenplay.core.prefs.IntPref
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.prefs.LanguagesPref
import com.ribin.lumenplay.core.prefs.Pref
import com.ribin.lumenplay.core.prefs.SettingItem
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.core.prefs.ZonePref
import com.ribin.lumenplay.core.time.TimeZones
import com.ribin.lumenplay.ui.settings.settingValue
import com.ribin.lumenplay.ui.settings.zoneIds
import com.ribin.lumenplay.ui.settings.zoneOptions
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import com.ribin.lumenplay.ui.settings.rememberMemoryClassMb
import com.ribin.lumenplay.ui.settings.settingSummary
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.Avatar
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.ServerHealth
import com.ribin.lumenplay.ui.components.SignedOutText
import com.ribin.lumenplay.ui.settings.RequestsConnect
import com.ribin.lumenplay.ui.settings.SettingsViewModel
import com.ribin.lumenplay.ui.settings.SheetRequest
import com.ribin.lumenplay.ui.settings.Toggle
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import kotlinx.coroutines.delay

/*
 * Settings on phones: the TV's SettingsViewModel and SettingsCatalog (every section, every
 * preference, the server cards, the Home-row editor) as the web phone mode lays them out — a
 * list of sections, each opening its own page — in the TV look: glass rows, the TV toggle,
 * value pills that open option sheets. Changes apply at once, as on the TV.
 */

/** The section list (web `Settings` page). */
@Composable
fun PhoneSettingsList(onSection: (SettingsSection) -> Unit) {
    Page(title = "Settings", subtitle = "${edition.name} preferences") {
        items(edition.settings.sections()) { s ->
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth().press(0.98f) { onSection(s) }.height(TvScale.dp(44f))
                    .glass(TvScale.dp(14f), base = LumenColors.Card).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(22.dp)) { sectionIcon(s, LumenTokens.Colors.Chip) }
                Txt(s.title, PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold), Modifier.padding(start = 16.dp).weight(1f))
                GlyphIcon(Glyph.CHEVRON, LumenColors.Muted, size = 18.dp)
            }
        }
        item(key = "version") { Txt("${edition.name} ${BuildConfig.VERSION_NAME}", PT.Small, Modifier.padding(start = 6.dp, top = 20.dp)) }
    }
}

/** Settings in Kids: the PIN page first (asked again each time Settings opens or the app comes back). */
@Composable
fun PhoneKidsGate(graph: AppGraph, onExit: () -> Unit, content: @Composable () -> Unit) {
    val state by graph.kids.state.collectAsState()
    val open by graph.kids.settingsOpen.collectAsState()
    if (state?.active != true || open) content()
    else Page(title = "Settings", subtitle = "Kids is watching") {
        item(key = "pin") { Box(Modifier.padding(top = 24.dp)) { KidsPinTouch(graph, choose = false, onCancel = onExit) { graph.kids.openSettings() } } }
    }
}

/** One section's page. Servers and Home get their editors above the catalogue rows. */
@Composable
fun PhoneSettingsSection(vm: SettingsViewModel, section: SettingsSection, onAddServer: () -> Unit, onOpenRequests: () -> Unit = {}) {
    val settings by vm.settings.collectAsState()
    var sheet by remember { mutableStateOf<Pref<*>?>(null) }
    var request by remember { mutableStateOf<SheetRequest?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(2600); notice = null } }
    LaunchedEffect(section) { if (section == SettingsSection.SERVERS) vm.checkServers() }
    // "Profiles" only when there is more than one ("Who's watching?" is invisible otherwise, as on the TV)
    val profiles by vm.graph.profiles.profiles.collectAsState()
    val multi = profiles.size > 1
    val items = remember(section, multi) { edition.settings.items(section, multi) }
    Box(Modifier.fillMaxSize()) {
        Page(title = section.title, subtitle = edition.settings.subtitle(section)) {
            when (section) {
                SettingsSection.SERVERS -> item(key = "servers") { Servers(vm, onAddServer, openSheet = { request = it }); if (Edition.REQUESTS) PhoneRequestsRow(vm, { request = it }, onOpenRequests) }
                SettingsSection.HOME -> item(key = "rows") { HomeRows(vm) }
                SettingsSection.KIDS -> if (Edition.KIDS) item(key = "kids") { PhoneKidsRows(vm, openSheet = { request = it }) }
                SettingsSection.ABOUT -> item(key = "about") { PhoneAbout(openSheet = { request = it }) }
                else -> Unit
            }
            items(items, key = { it.id }) { it ->
                if (it is SettingItem.Action) PhoneActionRow(it, vm, openSheet = { r -> request = r })
                else Item(it, settings, onPick = { p -> sheet = p }, onToggle = { p, v -> vm.set(p, v) })
            }
            // under "Profiles": who is watching now; a tap opens the picker
            if (section == edition.settings.profilesIn && multi) item(key = "switchProfile") {
                val who = vm.graph.profiles.active?.name ?: profiles.firstOrNull()?.name.orEmpty()
                Row(
                    Modifier.padding(top = 10.dp).fillMaxWidth().press(0.985f) { vm.graph.profiles.openPicker() }
                        .defaultMinSize(minHeight = TvScale.dp(44f)).glass(TvScale.dp(14f), base = LumenColors.Glass)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Txt(edition.words.profiles, PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold))
                        Txt("Switch to another person's profile.", PT.Small.copy(color = LumenColors.Muted), Modifier.padding(top = 3.dp), maxLines = 4)
                    }
                    ValuePill(who)
                }
            }
        }
        OptionsSheet(sheet, settings, onDismiss = { sheet = null }) { p, v -> @Suppress("UNCHECKED_CAST") vm.set(p as Pref<Any?>, v) }
        // (a submit may have opened the next sheet: only the one that closes is cleared)
        PhoneRequestSheet(request, onClose = { from -> if (request === from) request = null })
        Notice(notice, Modifier.align(Alignment.BottomCenter))
    }
}

/** A settings page: the title block under the top band, then [content] as a list. */
@Composable
private fun Page(title: String, subtitle: String, content: LazyListScope.() -> Unit) {
    val dims = rememberDims()
    val list = rememberLazyListState()
    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = dims.gutter, end = dims.gutter, bottom = 24.dp + LocalTabBarSpace.current)) {
                    item(key = "title") {
                        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H - 8.dp, bottom = 10.dp)) {
                            Txt(title, PT.H1)
                            Txt(subtitle, PT.HeroMeta, Modifier.padding(top = 4.dp), maxLines = 2)
                        }
                    }
                    content()
                }
            }
            TopBar(emptyList(), list::scrolled)
        }
    }
}

@Composable
private fun Item(item: SettingItem, s: AppSettings, onPick: (Pref<*>) -> Unit, onToggle: (BoolPref, Boolean) -> Unit) {
    val toggleTick = rememberToggleTick()
    when (item) {
        is SettingItem.Header -> Txt(item.title.uppercase(), PT.Label.copy(color = LumenColors.Accent), Modifier.padding(start = 6.dp, top = 22.dp, bottom = 2.dp))
        is SettingItem.Setting -> {
            val enabled = item.enabledWhen?.invoke(s) ?: true
            val p = item.pref
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth()
                    .press(0.985f, enabled = enabled) { if (p is BoolPref) { toggleTick(); onToggle(p, !p.get(s)) } else onPick(p) }
                    .defaultMinSize(minHeight = TvScale.dp(44f))
                    .glass(TvScale.dp(14f), base = LumenColors.Glass)
                    .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Txt(item.title, PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold), maxLines = 4)
                    settingSummary(item, s, rememberMemoryClassMb())?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(top = 3.dp), maxLines = 8) }
                    // "Automatic · Buenos Aires · 12:16 PM" gets a line of its own
                    if (p is ZonePref) Box(Modifier.padding(top = 10.dp)) { ValuePill(settingValue(p, s), maxWidth = 300.dp) }
                }
                if (p is BoolPref) BigToggle(p.get(s), enabled) else if (p !is ZonePref) ValuePill(settingValue(p, s))
            }
        }
        is SettingItem.Action -> Unit // PhoneActionRow
        is SettingItem.Locked -> Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().defaultMinSize(minHeight = TvScale.dp(44f)).glass(TvScale.dp(14f), base = LumenColors.Glass)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Txt(item.title, PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold), maxLines = 4)
                item.summary?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(top = 3.dp), maxLines = 8) }
            }
            LockBadge(item.value)
        }
    }
}

/** The TV toggle at phone scale. */
@Composable
internal fun BigToggle(on: Boolean, enabled: Boolean) {
    Box(Modifier.size(55.dp, 28.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }) { Toggle(on, enabled) }
    }
}

/** "Original ›" — the current value; tapping the row opens the options. */
@Composable
internal fun ValuePill(text: String, chevron: Boolean = true, maxWidth: Dp = 116.dp) {
    val shape = RoundedCornerShape(TvScale.dp(10f))
    Row(
        Modifier.widthIn(max = maxWidth).height(TvScale.dp(30f)).background(LumenColors.Card, shape).border(1.dp, LumenColors.Border, shape).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(text, PT.Button.copy(color = LumenColors.Accent, fontWeight = FontWeight.SemiBold), Modifier.weight(1f, fill = false).padding(end = if (chevron) 6.dp else 0.dp))
        if (chevron) GlyphIcon(Glyph.CHEVRON, LumenColors.Accent, size = 13.dp, stroke = 2.dp)
    }
}

@Composable
private fun LockBadge(text: String) {
    val shape = RoundedCornerShape(8.dp)
    Row(Modifier.height(30.dp).border(1.dp, Color(0x59AEB6C4), shape).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(13.dp)) {
            val u = size.width / 24f
            drawRoundRect(LumenColors.Muted, Offset(5f * u, 11f * u), Size(14f * u, 10f * u), CornerRadius(2f * u), style = Stroke(2.2f * u))
            drawArc(LumenColors.Muted, 180f, 180f, false, Offset(8f * u, 4f * u), Size(8f * u, 12f * u), style = Stroke(2.2f * u))
        }
        Txt(text, PT.Small.copy(color = LumenColors.Text2), Modifier.padding(start = 6.dp))
    }
}

/** The option sheet for a choice / number / language preference. */
@Composable
private fun OptionsSheet(pref: Pref<*>?, s: AppSettings, onDismiss: () -> Unit, onSet: (Pref<*>, Any?) -> Unit) {
    var last by remember { mutableStateOf(pref) }
    if (pref != null) last = pref
    val p = last
    PhoneSheet(pref != null, p?.let { titleOf(it) } ?: "", onDismiss) {
        when (p) {
            is ChoicePref<*> -> p.values.forEach { v ->
                SheetOption((v as Choice).label, selected = p.get(s) == v) { onSet(p, v); onDismiss() }
            }
            is IntPref -> p.choices.forEach { v -> SheetOption(p.format(v), selected = p.get(s) == v) { onSet(p, v); onDismiss() } }
            is LanguagesPref -> {
                val chosen = p.get(s)
                SheetOption("Device language", selected = chosen.isEmpty()) { onSet(p, emptyList<String>()) }
                Languages.ALL.forEach { l ->
                    val on = l.code in chosen
                    SheetOption(l.name, detail = if (on) "#${chosen.indexOf(l.code) + 1} in order" else null, selected = on) {
                        onSet(p, if (on) chosen - l.code else chosen + l.code)
                    }
                }
            }
            is ZonePref -> ZoneChoices(p, s) { onSet(p, it); onDismiss() }
            else -> Unit
        }
    }
}

/** Time zone: Automatic and the main cities; typing searches every zone the phone knows. */
@Composable
private fun ZoneChoices(pref: ZonePref, s: AppSettings, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    val now = remember { System.currentTimeMillis() }
    var query by remember { mutableStateOf("") }
    val searching = query.trim().length >= TimeZones.MIN_CHARS
    val rows = remember(query, s) {
        zoneOptions(ctx, s, if (searching) TimeZones.search(query, java.util.TimeZone.getAvailableIDs().asList()) else zoneIds(pref.get(s), now), now)
    }
    PhoneField(TimeZones.SEARCH_LABEL, query, { query = it.take(60) }, TimeZones.SEARCH_PLACEHOLDER, ime = ImeAction.Search)
    // as tall with one result as with the whole list: the field and the results stay above the keyboard
    Column(Modifier.fillMaxWidth().defaultMinSize(minHeight = (LocalConfiguration.current.screenHeightDp * 0.7f).dp)) {
        if (rows.isEmpty()) Txt(TimeZones.NO_MATCH, PT.Body, Modifier.padding(start = 6.dp, top = 14.dp))
        rows.forEach { o -> SheetOption(o.label, detail = o.sub, selected = o.id == pref.get(s)) { onPick(o.id) } }
    }
}

private fun titleOf(p: Pref<*>): String =
    SettingsSection.entries.flatMap { edition.settings.items(it, multiProfile = true) }.filterIsInstance<SettingItem.Setting>().firstOrNull { it.pref.key == p.key }?.title ?: ""

// ── Servers ────────────────────────────────────────────────────────────────────────────

/** The TV server tabs + the selected server's card (web phone mode layout). */
@Composable
private fun Servers(vm: SettingsViewModel, onAddServer: () -> Unit, openSheet: (SheetRequest) -> Unit) {
    val toggleTick = rememberToggleTick()
    val stored by vm.servers.collectAsState()
    val health by vm.health.collectAsState()
    val kind = vm.serversTab
    Column(Modifier.padding(top = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ServerKind.entries.forEach { k ->
                val cfg = stored?.config(k)
                val on = k == kind
                val shape = RoundedCornerShape(TvScale.dp(14f))
                Column(
                    Modifier.weight(1f).press(0.97f) { vm.serversTab = k }
                        .glass(TvScale.dp(14f), base = if (on) LumenColors.CardFocus else LumenColors.Glass)
                        .border(if (on) 2.dp else 0.dp, if (on) Color(0x80FFFFFF) else Color.Transparent, shape)
                        .padding(12.dp),
                ) {
                    MarkTile(k, size = 32.dp)
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Txt(k.label(), PT.Button.copy(color = LumenColors.Text))
                        Box(Modifier.padding(start = 6.dp).size(8.dp).background(dotColor(cfg != null, health[k]), CircleShape))
                    }
                    Txt(if (cfg != null && health[k]?.signedOut == true) SignedOutText.TAB else cfg?.displayUser?.name ?: "Not connected", PT.Small.copy(color = LumenColors.Muted))
                }
            }
        }
        val cfg = stored?.config(kind)
        Column(Modifier.padding(top = 12.dp).fillMaxWidth().glass(TvScale.dp(18f), tintOf(kind), strength = 0.12f).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarkTile(kind, size = 40.dp)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Txt(kind.label(), PT.PaneTitle)
                    Txt(cfg?.serverName?.ifBlank { null } ?: if (kind == ServerKind.PLEX) "plex.tv" else "Not set up", PT.PaneSub)
                }
                if (cfg != null) {
                    val h = health[kind]
                    val (t, c) = when {
                        h?.signedOut == true -> SignedOutText.STATUS to LumenColors.Wait
                        h == null || h.checking -> "Checking" to LumenColors.Wait
                        h.reachable -> "Connected" to LumenColors.On
                        else -> "Unreachable" to LumenColors.Danger
                    }
                    PhoneStatusPill(t, c)
                }
            }
            if (cfg == null) {
                Txt(edition.words.notConnected, PT.Body, Modifier.padding(top = 12.dp), maxLines = 2)
                PillBtn("Connect ${kind.label()}", Modifier.padding(top = 12.dp), primary = true, onClick = onAddServer)
            } else {
                Row(Modifier.padding(top = 12.dp).fillMaxWidth().glass(12.dp, base = LumenColors.Glass).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(stored?.sessions?.firstOrNull { it.server.kind == kind }?.server, kind, cfg.displayUser, 36.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Txt(cfg.displayUser.name, PT.Button.copy(color = LumenColors.Text))
                        Txt(if (health[kind]?.signedOut == true) "Signed out" else "Signed in", PT.Small.copy(color = LumenColors.Muted))
                    }
                }
                InfoLine("Address", cfg.baseUrl.removePrefix("http://").removePrefix("https://"))
                health[kind]?.libraries?.let { InfoLine("Libraries", if (it == 1) "1 library" else "$it libraries") }
                InfoLine("Access", if (cfg.capabilities.canWrite) "Progress syncs" else "Sync off")
                val visible = stored?.isVisible(kind) != false
                val canHide = stored?.canHide(kind) == true
                Row(
                    Modifier.padding(top = 10.dp).fillMaxWidth().press(0.98f, enabled = !visible || canHide) { toggleTick(); vm.setServerVisible(kind, !visible) }
                        .glass(12.dp, base = LumenColors.Glass).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Txt("Show in ${edition.name}", PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold))
                        Txt(edition.words.shownIn, PT.Small.copy(color = LumenColors.Muted))
                    }
                    BigToggle(visible, !visible || canHide)
                }
                // "Use favorites": this server's favorites (Plex: its Watchlist) for the ♡
                val favOn = stored?.usesFavorites(kind) != false
                if (edition.settings.favorites(kind)) Row(
                    Modifier.padding(top = 10.dp).fillMaxWidth().press(0.98f) { toggleTick(); vm.setServerFavorites(kind, !favOn) }
                        .glass(12.dp, base = LumenColors.Glass).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Txt("Use favorites", PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold))
                        Txt(edition.settings.favoritesSummary(kind, favOn), PT.Small.copy(color = LumenColors.Muted))
                    }
                    BigToggle(favOn, true)
                }
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // signed out (the server refuses our sign-in): sign in again, as when adding it
                    if (health[kind]?.signedOut == true) PillBtn(SignedOutText.SIGN_IN_AGAIN, primary = true, onClick = onAddServer)
                    // Jellyfin: approve another device's Quick Connect code as this user
                    if (kind == ServerKind.JELLYFIN && health[kind]?.signedOut != true) {
                        PillBtn(QuickConnectApproval.ACTION) {
                            openSheet(SheetRequest.ApproveQuickConnect(cfg.displayUser.name) { vm.approveQuickConnect(it) })
                        }
                    }
                    PillBtn("Sign out", accent = true, onClick = { vm.signOut(kind) })
                }
            }
        }
    }
}

/** Requests (TV: ServersSection's row). */
@Composable
private fun PhoneRequestsRow(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit, onOpenRequests: () -> Unit) {
    val c by vm.graph.requests.stored.collectAsState()
    val out by vm.graph.requests.signedOut.collectAsState()
    val connect = remember(vm) { RequestsConnect(vm.graph, openSheet, onOpenRequests, vm::disconnectRequests) }
    SettingsRow(RequestsConnect.TITLE, c?.let(RequestsConnect::connectedLine) ?: RequestsConnect.ROW_HINT, onClick = connect::open) {
        ValuePill(if (c == null) "Connect" else if (out) RequestsConnect.SIGNED_OUT else "Connected")
    }
}

private fun dotColor(configured: Boolean, h: ServerHealth?) = when {
    !configured -> LumenColors.Muted2
    h.signedOutOrFalse() -> LumenColors.Wait
    h == null || h.checking -> LumenColors.Wait
    h.reachable -> LumenColors.On
    else -> LumenColors.Danger
}

private fun ServerHealth?.signedOutOrFalse() = this?.signedOut == true

@Composable
private fun InfoLine(label: String, value: String) {
    Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(label, PT.Body)
        Txt(value, PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold), Modifier.weight(1f).padding(start = 12.dp), maxLines = 1)
    }
}

// ── Home rows ─────────────────────────────────────────────────────────────────────────

/** The TV Home-row editor for touch: a toggle per row, up / down to reorder. */
@Composable
private fun HomeRows(vm: SettingsViewModel) {
    val toggleTick = rememberToggleTick()
    val rows by vm.homeRows.collectAsState()
    Column(Modifier.padding(top = 6.dp)) {
        Txt("ROWS", PT.Label.copy(color = LumenColors.Accent), Modifier.padding(start = 6.dp, top = 12.dp))
        rows.forEachIndexed { i, r ->
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().glass(TvScale.dp(14f), base = LumenColors.Glass).padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.press(0.95f) { toggleTick(); vm.toggleRow(r.key) }) { BigToggle(r.enabled, true) }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Txt(r.title, PT.Button.copy(color = if (r.enabled) LumenColors.Text else LumenColors.Muted, fontWeight = FontWeight.SemiBold))
                    Txt(r.source, PT.Small)
                }
                MoveBtn(up = true, enabled = i > 0) { if (vm.moveRow(r.key, -1)) vm.endMove(null, true) }
                MoveBtn(up = false, enabled = i < rows.size - 1) { if (vm.moveRow(r.key, 1)) vm.endMove(null, true) }
            }
        }
        PillBtn("Reset rows", Modifier.padding(top = 12.dp), onClick = vm::resetRows)
    }
}

@Composable
private fun MoveBtn(up: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.press(0.9f, enabled = enabled, onClick = onClick).size(40.dp).graphicsLayer { alpha = if (enabled) 1f else 0.3f }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(16.dp)) {
            val u = size.width / 24f
            val st = Stroke(2.4f * u * 1.2f, cap = StrokeCap.Round)
            val y0 = if (up) 15f else 9f
            val y1 = if (up) 9f else 15f
            drawLine(LumenTokens.Colors.Chip, Offset(6f * u, y0 * u), Offset(12f * u, y1 * u), st.width, StrokeCap.Round)
            drawLine(LumenTokens.Colors.Chip, Offset(12f * u, y1 * u), Offset(18f * u, y0 * u), st.width, StrokeCap.Round)
        }
    }
}

@Composable
private fun Notice(text: String?, modifier: Modifier) {
    AnimatedVisibility(text != null, modifier) {
        Box(
            Modifier.padding(bottom = 20.dp + LocalTabBarSpace.current)
                .background(Color(0xE60B0E15), RoundedCornerShape(22.dp)).border(1.dp, LumenColors.Border, RoundedCornerShape(22.dp))
                .padding(horizontal = 18.dp, vertical = 11.dp),
        ) { Txt(text ?: "", PT.Waiting) }
    }
}

/** Section icons (web phone mode's settings list), drawn as 2 px line glyphs. */
private fun DrawScope.sectionIcon(s: SettingsSection, c: Color) {
    val u = size.width / 24f
    val st = Stroke(1.9f * u, cap = StrokeCap.Round)
    fun rr(x: Float, y: Float, w: Float, h: Float, r: Float) = drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u), style = st)
    fun ln(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(c, Offset(x0 * u, y0 * u), Offset(x1 * u, y1 * u), st.width, StrokeCap.Round)
    when (s) {
        SettingsSection.SERVERS -> { rr(3f, 4f, 18f, 7f, 2.5f); rr(3f, 13f, 18f, 7f, 2.5f); drawCircle(c, 1.2f * u, Offset(7f * u, 7.5f * u)); drawCircle(c, 1.2f * u, Offset(7f * u, 16.5f * u)) }
        SettingsSection.HOME -> { rr(3f, 3.5f, 18f, 5f, 2f); rr(3f, 9.5f, 18f, 5f, 2f); rr(3f, 15.5f, 18f, 5f, 2f) }
        SettingsSection.KIDS -> {
            drawCircle(c, 9f * u, Offset(12f * u, 12f * u), style = st)
            drawCircle(c, 1.3f * u, Offset(9f * u, 10f * u)); drawCircle(c, 1.3f * u, Offset(15f * u, 10f * u))
            drawArc(c, 25f, 130f, false, Offset(7.5f * u, 7.5f * u), Size(9f * u, 9f * u), style = st)
        }
        SettingsSection.PLAYBACK -> { rr(3f, 4f, 18f, 16f, 3f); drawPath(Path().apply { moveTo(10f * u, 8.5f * u); lineTo(15.5f * u, 12f * u); lineTo(10f * u, 15.5f * u); close() }, c) }
        SettingsSection.AUDIO, SettingsSection.SOUND -> {
            drawPath(Path().apply { moveTo(4f * u, 9.5f * u); lineTo(8f * u, 9.5f * u); lineTo(12.5f * u, 5.5f * u); lineTo(12.5f * u, 18.5f * u); lineTo(8f * u, 14.5f * u); lineTo(4f * u, 14.5f * u); close() }, c, style = st)
            ln(16f, 9.5f, 16f, 14.5f); ln(19f, 7.5f, 19f, 16.5f)
        }
        SettingsSection.SUBTITLES -> { rr(3f, 4.5f, 18f, 15f, 3f); ln(7f, 14f, 12f, 14f); ln(14f, 14f, 17f, 14f) }
        SettingsSection.DISPLAY -> { rr(3f, 4f, 18f, 12.5f, 2.5f); ln(9f, 20f, 15f, 20f) }
        SettingsSection.ADVANCED -> { ln(4f, 7f, 20f, 7f); ln(4f, 12f, 20f, 12f); ln(4f, 17f, 20f, 17f); drawCircle(c, 2f * u, Offset(9f * u, 7f * u)); drawCircle(c, 2f * u, Offset(15f * u, 12f * u)); drawCircle(c, 2f * u, Offset(10f * u, 17f * u)) }
        SettingsSection.ABOUT -> { drawCircle(c, 9f * u, Offset(12f * u, 12f * u), style = st); ln(12f, 11f, 12f, 16.5f); drawCircle(c, 1.2f * u, Offset(12f * u, 7.8f * u)) }
    }
}
