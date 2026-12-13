package com.ribin.lumenplay.ui.settings

import com.ribin.lumenplay.core.favorites.FavoritesPlan
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import com.ribin.lumenplay.core.library.label
import androidx.compose.foundation.layout.width
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.ui.components.SignedOutText
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.SkeletonCircle
import com.ribin.lumenplay.ui.components.SkeletonLine
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.isLanHost
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.core.store.EmbyConfig
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.connect.CodeState
import com.ribin.lumenplay.ui.settings.connect.CodeTiles
import com.ribin.lumenplay.ui.settings.connect.Discovery
import com.ribin.lumenplay.ui.settings.connect.EmbyConnect
import com.ribin.lumenplay.ui.settings.connect.JellyfinPassword
import com.ribin.lumenplay.ui.settings.connect.ServerChoice
import com.ribin.lumenplay.ui.settings.connect.SuccessMark
import com.ribin.lumenplay.ui.settings.connect.TilesSmall
import com.ribin.lumenplay.ui.settings.connect.WaitingLine
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.ribin.lumenplay.ui.theme.Motion

private const val KEY_PLEX = "card.plex"
private const val KEY_JF = "card.jellyfin"
private const val KEY_EMBY = "card.emby"

/** Server tabs, in this order. */
private val SERVER_TABS = listOf(ServerKind.PLEX, ServerKind.JELLYFIN, ServerKind.EMBY)

fun tabKey(kind: ServerKind) = "tab.${kind.name.lowercase()}"

/**
 * One server tab: mark · name · status dot, its signed-in user (or "Not connected") below.
 * Focus selects it (the card below switches); focused = white fill, selected = lit outline.
 */
@Composable
private fun ServerTab(kind: ServerKind, selected: Boolean, status: Status, sub: String, modifier: Modifier, onFocus: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "tabFill")
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, Motion.springPress(), label = "tabScale")
    val shape = RoundedCornerShape(14.dp)
    val fg = lerp(LumenColors.Text, LumenColors.OnLight, fill)
    val rim = if (selected) Color(0x66FFFFFF) else Color(0x14FFFFFF)
    Row(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .height(52.dp)
            .background(lerp(if (selected) Color(0x24FFFFFF) else LumenColors.Card, Color.White, fill), shape)
            .border(1.dp, lerp(rim, Color.White, fill), shape)
            .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; if (it.isFocused) onFocus() } }
            .focusable()
            .padding(start = 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MarkTile(kind, 28.dp)
        Column(Modifier.padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(kind.label(), LumenType.style(13.5.sp, FontWeight.ExtraBold, fg))
                Box(Modifier.padding(start = 7.dp).size(7.dp).background(status.color, CircleShape))
            }
            Txt(sub, LumenType.style(10.5.sp, FontWeight.Medium, fg.copy(alpha = 0.7f)), Modifier.padding(top = 1.dp).widthIn(max = 120.dp))
        }
    }
}

/**
 * Settings → Servers (mock/settings.png + settings-connected.png): a card per server with
 * the signed-in user, status, address, libraries and access (progress sync), plus
 * the shared quick-connect flow for a server that isn't connected yet. Below: sync and
 * connection preferences.
 */
@Composable
fun ServersSection(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    val servers by vm.servers.collectAsState()
    val health by vm.health.collectAsState()
    val settings = vm.settings.collectAsState()
    val plexState by vm.plexConnect.state.collectAsState()
    val jfState by vm.jellyfinConnect.state.collectAsState()
    val discovery by vm.jellyfinConnect.discovery.collectAsState()
    val s = servers
    var changingJf by remember { mutableStateOf(false) }

    // Only while this pane is the visible one (panes stay composed in the background):
    // check the servers, start the sign-in flow of a server that isn't connected yet (mock:
    // "Waiting"), and stop polling when the user leaves the pane.
    val active = LocalPaneActive.current
    LaunchedEffect(active) {
        if (active) vm.checkServers()
        else { vm.plexConnect.cancel(); vm.jellyfinConnect.cancel(); changingJf = false }
    }
    // Servers are tabs: a sign-in flow runs only while its own tab is shown (no plex.tv polling or
    // LAN discovery for a server the user isn't looking at); leaving the tab stops it.
    val tab = vm.serversTab
    LaunchedEffect(active, s?.plex == null, tab) {
        if (active && tab == ServerKind.PLEX && s != null && s.plex == null && vm.plexConnect.state.value == CodeState.Idle) vm.plexConnect.start()
        if (tab != ServerKind.PLEX && vm.plexConnect.state.value !is CodeState.Success) vm.plexConnect.cancel()
    }
    LaunchedEffect(active, s?.jellyfin == null, tab) {
        if (active && tab == ServerKind.JELLYFIN && s != null && s.jellyfin == null) vm.jellyfinConnect.discover()
        if (tab != ServerKind.JELLYFIN && vm.jellyfinConnect.state.value !is CodeState.Success) { vm.jellyfinConnect.cancel(); changingJf = false }
    }
    // Home's signed-out banner → "Sign in": this server's sign-in starts right away
    LaunchedEffect(active, vm.signInNow, s != null) {
        val k = vm.signInNow ?: return@LaunchedEffect
        if (!active || s == null) return@LaunchedEffect
        vm.signInNow = null
        vm.serversTab = k
        when (k) {
            ServerKind.PLEX -> vm.plexConnect.start()
            ServerKind.JELLYFIN -> { changingJf = true; vm.jellyfinConnect.discover() }
            ServerKind.EMBY -> openSheet(embyConnectSheet(s.emby, vm))
        }
    }
    DisposableEffect(Unit) { onDispose { vm.plexConnect.cancel(); vm.jellyfinConnect.cancel() } }
    // After the success animation, show the connected card.
    LaunchedEffect(plexState) { if (plexState is CodeState.Success) { delay(2600); vm.plexConnect.cancel(); vm.checkServers() } }
    LaunchedEffect(jfState) { if (jfState is CodeState.Success) { delay(2600); vm.jellyfinConnect.cancel(); changingJf = false; vm.checkServers() } }

    val listState = remember { vm.listState(SettingsSection.SERVERS) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 56.dp),
    ) {
        // one tab per server; the selected server's card fills the width below
        item(key = "tabs") {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SERVER_TABS.forEach { kind ->
                    val connected = s?.config(kind) != null
                    val st = when {
                        s == null -> Status.WAIT
                        !connected -> Status.OFF
                        else -> healthStatus(health[kind]).second
                    }
                    ServerTab(
                        kind, selected = tab == kind, status = st,
                        sub = when {
                            !connected -> "Not connected"
                            health[kind]?.signedOut == true -> SignedOutText.TAB
                            else -> s?.config(kind)?.displayUser?.name ?: "Connected"
                        },
                        modifier = Modifier.focusKey(vm, SettingsSection.SERVERS, tabKey(kind)),
                        onFocus = { vm.serversTab = kind; vm.lastFocusedKey[SettingsSection.SERVERS] = tabKey(kind) },
                    )
                }
            }
        }
        item(key = "card") {
            // fixed so the tabs never jump; fits a connected card (+ Show in LumenPlay + Use favorites)
            Box(Modifier.fillMaxWidth().height(440.dp)) {
                // stored servers not read yet: the card's skeleton (never a flash of "sign in")
                if (s == null) { ServerCard(Modifier) { ServerCardSkeleton() }; return@Box }
                when (tab) {
                    ServerKind.PLEX -> ServerCard(Modifier) {
                        val entry = Modifier.focusKey(vm, SettingsSection.SERVERS, KEY_PLEX)
                        PlexCard(s.plex, health[ServerKind.PLEX], plexState, settings.value.servers.reportProgress, vm, entry, { if (it) vm.lastFocusedKey[SettingsSection.SERVERS] = KEY_PLEX }, openSheet)
                    }
                    ServerKind.JELLYFIN -> ServerCard(Modifier) {
                        JellyfinCard(
                            s.jellyfin, health[ServerKind.JELLYFIN], jfState, discovery, changingJf,
                            reportProgress = settings.value.servers.reportProgress,
                            vm = vm, entryMod = Modifier.focusKey(vm, SettingsSection.SERVERS, KEY_JF),
                            onFocus = { if (it) vm.lastFocusedKey[SettingsSection.SERVERS] = KEY_JF }, openSheet = openSheet,
                            onChange = { changingJf = true; vm.jellyfinConnect.discover() },
                            onCancelChange = { changingJf = false; vm.jellyfinConnect.cancel() },
                        )
                    }
                    ServerKind.EMBY -> ServerCard(Modifier) {
                        EmbyCard(s.emby, health[ServerKind.EMBY], settings.value.servers.reportProgress, vm, openSheet)
                    }
                }
            }
        }
        item(key = "note") {
            Row(Modifier.padding(start = 2.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                LockIcon(LumenColors.Muted2, Modifier.size(9.dp))
                Txt("Sign-in tokens are encrypted on this device and only sent to your own servers and plex.tv.", SK.Summary, Modifier.padding(start = 8.dp))
            }
        }
        catalogItems(SettingsSection.SERVERS, SettingsCatalog.SERVERS, settings, vm, openSheet)
    }
}

/**
 * Emby: signed out = one row with "Connect" (address + user name + password in a sheet — Emby
 * has no link code / Quick Connect); signed in = the same card body as the other servers.
 */
@Composable
private fun ColumnScope.EmbyCard(config: EmbyConfig?, health: ServerHealth?, reportProgress: Boolean, vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
    val entry = Modifier.focusKey(vm, SettingsSection.SERVERS, KEY_EMBY)
    val onFocus: (Boolean) -> Unit = { if (it) vm.lastFocusedKey[SettingsSection.SERVERS] = KEY_EMBY }
    val connect: () -> Unit = { openSheet(embyConnectSheet(config, vm)) }
    if (config == null) {
        CardHeader(ServerKind.EMBY, "Sign in with your Emby user", "Not connected", Status.OFF)
        VSpace(18.dp)
        Txt("Have an Emby server too? Its library joins the same Home, next to Plex and Jellyfin.", SK.Body.copy(color = LumenColors.Text2), maxLines = 2)
        VSpace(6.dp)
        Txt("Emby has no link code: you sign in once with its address, user name and password. The password is used to get a sign-in token and is never stored.", SK.Summary.copy(lineHeight = 15.sp), maxLines = 3)
        // right under the text (not pinned to the card's bottom: no empty gap, never below the fold)
        VSpace(18.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("Connect Emby", entry, primary = true, onFocus = onFocus, onClick = connect)
        }
        return
    }
    run {
        val (statusText, status) = healthStatus(health)
        CardHeader(ServerKind.EMBY, "User sign-in", statusText, status)
        VSpace(14.dp)
        Column(Modifier.weight(1f).fillMaxWidth()) {
            ConnectedBody(
                kind = ServerKind.EMBY, user = config.displayUser, server = config.toSession().server,
                signedVia = "Emby user", serverName = config.serverName, url = config.baseUrl, health = health,
                access = {
                    if (reportProgress) Badge("Progress syncs", LumenColors.On)
                    else Badge("Sync off", LumenColors.Muted)
                },
                note = if (reportProgress) "Playback progress and watched state sync back to Emby as you watch."
                else "Progress sync is off — Emby keeps its own resume points.",
                visibility = vm.visibility(ServerKind.EMBY),
                    favorites = vm.favoritesSwitch(ServerKind.EMBY),
                entryMod = entry, onFocus = onFocus,
                onChange = connect,
                onSignOut = { vm.signOut(ServerKind.EMBY) },
            )
        }
    }
}

/** Emby's sign-in sheet (address, user name, password), prefilled from [config]. */
private fun embyConnectSheet(config: EmbyConfig?, vm: SettingsViewModel) = SheetRequest.Fields(
    EmbyConnect.TITLE,
    EmbyConnect.HINT,
    EmbyConnect.fields(config?.baseUrl.orEmpty(), config?.userName.orEmpty()),
    "Connect",
) { v -> vm.connectEmby(v[0], v[1], v[2]) }

/** A server card before the stored servers are read: header, user row, info lines, buttons. */
@Composable
private fun ColumnScope.ServerCardSkeleton() {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SkeletonBlock(Modifier.size(30.dp), radius = 8.dp)
        Column(Modifier.padding(start = 11.dp).weight(1f)) {
            SkeletonLine(64.dp, 11.dp, 20.dp)
            SkeletonLine(90.dp, 7.dp, 14.dp, Modifier.padding(top = 1.dp))
        }
        SkeletonBlock(Modifier.width(70.dp).height(20.dp), radius = 10.dp)
    }
    VSpace(14.dp)
    // user row (GlassRow, 50 dp): avatar + name / "Signed in" bars
    Row(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        SkeletonCircle(32.dp)
        Column(Modifier.padding(start = 11.dp)) {
            SkeletonLine(110.dp, 10.dp, 19.dp)
            SkeletonLine(80.dp, 7.dp, 14.dp, Modifier.padding(top = 1.dp))
        }
    }
    VSpace(14.dp)
    repeat(4) { i ->
        Column {
            Row(Modifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
                SkeletonBlock(Modifier.width(listOf(44, 52, 56, 42)[i].dp).height(8.dp), radius = 4.dp)
                Spacer(Modifier.weight(1f))
                SkeletonBlock(Modifier.width(listOf(120, 140, 64, 76)[i].dp).height(8.dp), radius = 4.dp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(LumenColors.Card))
        }
    }
    Spacer(Modifier.weight(1f))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SkeletonBlock(Modifier.width(118.dp).height(30.dp), radius = 15.dp)
        SkeletonBlock(Modifier.width(80.dp).height(30.dp), radius = 15.dp)
    }
}

@Composable
private fun ServerCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().glassCard().padding(16.dp), content = content)
}

@Composable
private fun CardHeader(kind: ServerKind, sub: String, status: String, st: Status) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MarkTile(kind, 30.dp)
        Column(Modifier.padding(start = 11.dp).weight(1f)) {
            Txt(kind.label(), LumenType.style(15.sp, FontWeight.ExtraBold, LumenColors.Text))
            Txt(sub, SK.Summary.copy(fontSize = 10.5.sp), Modifier.padding(top = 1.dp))
        }
        StatusPill(status, st)
    }
}

private fun healthStatus(h: ServerHealth?): Pair<String, Status> = when {
    h?.signedOut == true -> SignedOutText.STATUS to Status.WAIT
    h == null || h.checking -> "Checking" to Status.WAIT
    h.reachable -> "Connected" to Status.OK
    else -> "Offline" to Status.ERROR
}

private fun address(url: String): String {
    val u = url.toHttpUrlOrNull() ?: return url
    return "${u.host}:${u.port} · ${if (isLanHost(u.host)) "LAN" else "Remote"}"
}

// ------------------------------------------------------------------------------ Plex

@Composable
private fun ColumnScope.PlexCard(
    config: PlexConfig?,
    health: ServerHealth?,
    state: CodeState,
    reportProgress: Boolean,
    vm: SettingsViewModel,
    entryMod: Modifier,
    onFocus: (Boolean) -> Unit,
    openSheet: (SheetRequest) -> Unit,
) {
    val connected = config != null && state == CodeState.Idle
    val (statusText, status) = when {
        state is CodeState.Success -> "Connected" to Status.OK
        config != null && state != CodeState.Idle -> "Changing" to Status.WAIT
        connected -> healthStatus(health)
        state is CodeState.Error -> "Not connected" to Status.OFF
        else -> "Waiting" to Status.WAIT
    }
    CardHeader(ServerKind.PLEX, if (connected || config != null) "plex.tv" else "Sign in with a link code", statusText, status)
    VSpace(14.dp)
    AnimatedContent(
        targetState = if (connected) "connected" else state::class.simpleName.orEmpty(),
        transitionSpec = { fadeIn(tween(Motion.T_DIM)) togetherWith fadeOut(tween(Motion.T_FAST)) },
        modifier = Modifier.weight(1f),
        label = "plexCard",
    ) { mode ->
        Column(Modifier.fillMaxSize()) {
            when {
                mode == "connected" && config != null -> ConnectedBody(
                    kind = ServerKind.PLEX, user = config.user, server = config.toSession().server,
                    signedVia = "plex.tv", serverName = config.serverName, url = config.baseUrl, health = health,
                    access = {
                        if (reportProgress) Badge("Progress syncs", LumenColors.On)
                        else Badge("Sync off", LumenColors.Muted)
                    },
                    note = if (reportProgress) "Playback progress and watched state sync back to Plex as you watch."
                    else "Progress sync is off — Plex keeps its own resume points.",
                    visibility = vm.visibility(ServerKind.PLEX),
                    favorites = vm.favoritesSwitch(ServerKind.PLEX),
                    entryMod = entryMod, onFocus = onFocus,
                    onChange = { vm.plexConnect.changeServer() },
                    onSignOut = { vm.signOut(ServerKind.PLEX) },
                    onSignInAgain = { vm.plexConnect.start() },
                )
                else -> PlexFlow(state, config != null, vm, entryMod, onFocus)
            }
        }
    }
}

@Composable
private fun ColumnScope.PlexFlow(state: CodeState, changing: Boolean, vm: SettingsViewModel, entryMod: Modifier, onFocus: (Boolean) -> Unit) {
    when (state) {
        is CodeState.Code -> {
            StepLabel(1, "Go to plex.tv/link")
            VSpace(14.dp)
            CodeTiles(state.code, TilesSmall.copy(w = 40.dp, h = 52.dp, font = 28.sp), Modifier.align(Alignment.CenterHorizontally))
            VSpace(14.dp)
            Instructions("On your phone or computer go to ", "plex.tv/link", " and enter this code.")
            Spacer(Modifier.weight(1f))
            WaitingLine(state.expiresAtMs)
            VSpace(12.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("New code", entryMod, onFocus = onFocus) { vm.plexConnect.start() }
                if (changing) PillButton("Cancel", onFocus = onFocus) { vm.plexConnect.cancel() }
            }
        }
        is CodeState.PickServer -> {
            StepLabel(2, "Choose your server")
            VSpace(8.dp)
            state.servers.take(4).forEachIndexed { i, c ->
                RadioRow(c, selected = false, modifier = (if (i == 0) entryMod else Modifier).padding(bottom = 6.dp), onFocus = onFocus) { vm.plexConnect.pick(c) }
            }
            Spacer(Modifier.weight(1f))
            PillButton("Cancel", onFocus = onFocus) { vm.plexConnect.cancel() }
        }
        is CodeState.Success -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            SuccessMark(state, ServerKind.PLEX, 64.dp)
        }
        is CodeState.Error -> ErrorBody(state.message, entryMod, onFocus, retry = { if (changing) vm.plexConnect.changeServer() else vm.plexConnect.start() }, cancel = if (changing) ({ vm.plexConnect.cancel() }) else null)
        CodeState.Loading -> LoadingBody(entryMod, onFocus) { vm.plexConnect.cancel() }
        CodeState.Idle -> {
            Txt("Sign in with a short code at plex.tv/link — no typing on the TV.", SK.Body, maxLines = 3)
            Spacer(Modifier.weight(1f))
            PillButton("Get a code", entryMod, onFocus = onFocus) { vm.plexConnect.start() }
        }
    }
}

// ------------------------------------------------------------------------------ Jellyfin

@Composable
private fun ColumnScope.JellyfinCard(
    config: JellyfinConfig?,
    health: ServerHealth?,
    state: CodeState,
    discovery: Discovery,
    changing: Boolean,
    reportProgress: Boolean,
    vm: SettingsViewModel,
    entryMod: Modifier,
    onFocus: (Boolean) -> Unit,
    openSheet: (SheetRequest) -> Unit,
    onChange: () -> Unit,
    onCancelChange: () -> Unit,
) {
    val connected = config != null && !changing && state !is CodeState.Success
    val (statusText, status) = when {
        state is CodeState.Success -> "Connected" to Status.OK
        connected -> healthStatus(health)
        state is CodeState.Error -> "Not connected" to Status.OFF
        else -> "Waiting" to Status.WAIT
    }
    CardHeader(ServerKind.JELLYFIN, "Quick Connect", statusText, status)
    VSpace(14.dp)
    AnimatedContent(
        targetState = if (connected) "connected" else if (state is CodeState.Success) "success" else "flow",
        transitionSpec = { fadeIn(tween(Motion.T_DIM)) togetherWith fadeOut(tween(Motion.T_FAST)) },
        modifier = Modifier.weight(1f),
        label = "jfCard",
    ) { mode ->
        Column(Modifier.fillMaxSize()) {
            when (mode) {
                "connected" -> if (config != null) ConnectedBody(
                    kind = ServerKind.JELLYFIN, user = config.user, server = config.toSession().server,
                    signedVia = "Quick Connect", serverName = config.serverName, url = config.baseUrl, health = health,
                    access = {
                        if (reportProgress) Badge("Progress syncs", LumenColors.On)
                        else Badge("Sync off", LumenColors.Muted)
                    },
                    note = if (reportProgress) "Playback progress and watched state sync back to Jellyfin as you watch."
                    else "Progress sync is off — Jellyfin keeps its own resume points. Turn it on below.",
                    visibility = vm.visibility(ServerKind.JELLYFIN),
                    favorites = vm.favoritesSwitch(ServerKind.JELLYFIN),
                    entryMod = entryMod, onFocus = onFocus,
                    onChange = onChange,
                    onSignOut = { vm.signOut(ServerKind.JELLYFIN) },
                )
                "success" -> if (state is CodeState.Success) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SuccessMark(state, ServerKind.JELLYFIN, 64.dp)
                }
                else -> JellyfinFlow(state, discovery, vm, entryMod, onFocus, openSheet, if (config != null) onCancelChange else null)
            }
        }
    }
}

@Composable
private fun ColumnScope.JellyfinFlow(
    state: CodeState,
    discovery: Discovery,
    vm: SettingsViewModel,
    entryMod: Modifier,
    onFocus: (Boolean) -> Unit,
    openSheet: (SheetRequest) -> Unit,
    onCancel: (() -> Unit)?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepLabel(1, if (discovery.searching) "Server · searching your network" else if (discovery.servers.isEmpty()) "Server · none found" else "Server · found on your network")
        if (discovery.searching) { HSpace(8.dp); Spinner(size = 10.dp) }
    }
    VSpace(8.dp)
    val shown = discovery.servers.take(if (state is CodeState.Code || state is CodeState.Loading) 2 else 3)
    shown.forEachIndexed { i, c ->
        RadioRow(c, c.url == discovery.selected, (if (i == 0) entryMod else Modifier).padding(bottom = 6.dp), onFocus) { vm.jellyfinConnect.select(c.url) }
    }
    GlassRow(
        modifier = if (shown.isEmpty()) entryMod else Modifier,
        radius = 10.dp, minHeight = 32.dp, onFocus = onFocus,
        onClick = {
            openSheet(SheetRequest.Address("Jellyfin server address", "Type the address of your Jellyfin server, e.g. 192.168.0.20:8096 or https://jellyfin.example.com.") { raw ->
                vm.jellyfinConnect.addManual(raw)
            })
        },
    ) {
        GlyphIcon(Glyph.PLUS, LumenColors.Accent, Modifier.size(12.dp))
        Txt("Enter address manually", SK.Title.copy(fontSize = 12.5.sp), Modifier.padding(start = 10.dp))
    }
    VSpace(14.dp)
    StepLabel(2, "Quick Connect code")
    VSpace(10.dp)
    when (state) {
        is CodeState.Code -> {
            CodeTiles(state.code, TilesSmall)
            VSpace(10.dp)
            Instructions("On your phone open ", "Jellyfin → Settings → Quick Connect", " and enter this code.", center = false)
            Spacer(Modifier.weight(1f))
            WaitingLine(state.expiresAtMs)
        }
        is CodeState.Error -> {
            Txt(state.message, SK.Body.copy(color = SK.Danger), maxLines = 3)
            Spacer(Modifier.weight(1f))
        }
        CodeState.Loading -> { WaitingLine(null, text = "Getting a code…"); Spacer(Modifier.weight(1f)) }
        else -> {
            Txt(if (discovery.selected == null) "Pick a server above, or enter its address." else "Select the server to get a code.", SK.Body)
            Spacer(Modifier.weight(1f))
        }
    }
    // one action row: retry, the user name + password alternative (for the selected server), cancel
    val retry = state is CodeState.Error && state.retry && discovery.selected != null
    val password = discovery.selected != null
    if (retry || password || onCancel != null) {
        VSpace(10.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (retry) PillButton("Try again", onFocus = onFocus) { vm.jellyfinConnect.start() }
            if (password) PillButton(JellyfinPassword.BUTTON, onFocus = onFocus) {
                openSheet(
                    SheetRequest.Fields(JellyfinPassword.TITLE, JellyfinPassword.HINT, JellyfinPassword.fields(), JellyfinPassword.SUBMIT) { v ->
                        vm.jellyfinConnect.signInWithPassword(v[0], v[1])
                    },
                )
            }
            if (onCancel != null) PillButton("Cancel", onFocus = onFocus) { onCancel() }
        }
    }
}

// ------------------------------------------------------------------------------ shared bodies

@Composable
private fun ColumnScope.ConnectedBody(
    kind: ServerKind,
    user: SignedInUser?,
    server: Server,
    signedVia: String,
    serverName: String,
    url: String,
    health: ServerHealth?,
    access: @Composable () -> Unit,
    note: String,
    visibility: ServerVisibility,
    favorites: ServerFavoritesSwitch,
    entryMod: Modifier,
    onFocus: (Boolean) -> Unit,
    onChange: () -> Unit,
    onSignOut: () -> Unit,
    /** Signed out (the server refuses our sign-in): the first button signs in again instead of "Change server". */
    onSignInAgain: () -> Unit = onChange,
) {
    val signedOut = health?.signedOut == true
    // the info lines between the user row and the toggle aren't focusable: Down goes
    // straight to this card's toggle, then its buttons (never across to the other card)
    val buttons = remember { FocusRequester() }
    val show = remember { FocusRequester() }
    val fav = remember { FocusRequester() }
    GlassRow(entryMod.focusProperties { down = show }, radius = 12.dp, minHeight = 50.dp, onFocus = onFocus, onClick = {}) {
        Avatar(server, kind, user, 32.dp)
        Column(Modifier.padding(start = 11.dp).weight(1f)) {
            Txt(user?.name ?: serverName, LumenType.style(14.sp, FontWeight.SemiBold, LumenColors.Text))
            Txt("${if (signedOut) "Signed out" else "Signed in"} · $signedVia", SK.Summary, Modifier.padding(top = 1.dp))
        }
    }
    VSpace(14.dp)
    InfoLine("Server", serverName.ifBlank { "—" })
    InfoLine("Address", address(url))
    InfoLine("Libraries", when {
        health == null || health.checking -> null // skeleton bar while checking
        health.libraries != null -> "${health.libraries} ${if (health.libraries == 1) "library" else "libraries"}"
        else -> "Unavailable"
    })
    Row(Modifier.fillMaxWidth().height(27.dp), verticalAlignment = Alignment.CenterVertically) {
        Txt("Access", SK.Body.copy(color = LumenColors.Muted2), Modifier.weight(1f))
        access()
    }
    VSpace(10.dp)
    // "Show in LumenPlay": hidden = still signed in, but nothing is loaded from it or shown
    val canToggle = !visibility.shown || visibility.canHide
    GlassRow(
        Modifier.focusRequester(show).focusProperties { down = fav },
        enabled = canToggle, radius = 12.dp, onFocus = onFocus,
        onClick = { visibility.set(!visibility.shown) },
    ) {
        RowText(
            "Show in LumenPlay",
            when {
                !visibility.shown -> "Hidden · still signed in, nothing is loaded."
                !visibility.canHide -> "Your only shown server."
                else -> "On Home, in Movies, Shows and Search."
            },
            enabled = canToggle,
        )
        HSpace(14.dp)
        Toggle(visibility.shown, canToggle)
    }
    VSpace(8.dp)
    // "Use favorites": this server's favorites (Plex: its Watchlist) are read + written by the ♡
    GlassRow(
        Modifier.focusRequester(fav).focusProperties { up = show; down = buttons },
        radius = 12.dp, onFocus = onFocus,
        onClick = { favorites.set(!favorites.on) },
    ) {
        RowText("Use favorites", FavoritesPlan.switchSummary(kind, favorites.on))
        HSpace(14.dp)
        Toggle(favorites.on, true)
    }
    VSpace(10.dp)
    Txt(note, SK.Summary.copy(lineHeight = 14.sp), maxLines = 3)
    Spacer(Modifier.weight(1f))
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) { if (confirm) { delay(3000); confirm = false } }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (signedOut) PillButton(SignedOutText.SIGN_IN_AGAIN, Modifier.focusRequester(buttons).focusProperties { up = FocusRequester.Default }, primary = true, onFocus = onFocus, onClick = onSignInAgain)
        else PillButton("Change server", Modifier.focusRequester(buttons).focusProperties { up = FocusRequester.Default }, onFocus = onFocus, onClick = onChange)
        PillButton(if (confirm) "Press again to sign out" else "Sign out", onFocus = { onFocus(it); if (!it) confirm = false }) {
            if (confirm) onSignOut() else confirm = true
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String?) {
    Column {
        Row(Modifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt(label, SK.Body.copy(color = LumenColors.Muted2), Modifier.weight(1f))
            if (value == null) SkeletonBlock(Modifier.width(64.dp).height(8.dp), radius = 4.dp)
            else Txt(value, LumenType.style(11.5.sp, FontWeight.SemiBold, LumenColors.Text2))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(LumenColors.Card))
    }
}

@Composable
private fun RadioRow(c: ServerChoice, selected: Boolean, modifier: Modifier, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    GlassRow(modifier, selected = selected, radius = 10.dp, minHeight = 32.dp, onFocus = onFocus, onClick = onClick) {
        Box(
            Modifier.size(13.dp).border(1.5.dp, if (selected) LumenColors.Accent else Color(0x66AEB6C4), CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected) Box(Modifier.size(6.dp).background(LumenColors.Accent, CircleShape)) }
        Txt(c.name, SK.Title.copy(fontSize = 12.5.sp), Modifier.padding(start = 10.dp).weight(1f))
        Txt(c.address, LumenType.style(10.sp, FontWeight.SemiBold, LumenColors.Muted2))
    }
}

@Composable
private fun Instructions(pre: String, bold: String, post: String, center: Boolean = true) {
    val text = buildAnnotatedString {
        append(pre)
        pushStyle(SpanStyle(color = LumenColors.Text, fontWeight = FontWeight.Bold))
        append(bold)
        pop()
        append(post)
    }
    BasicText(
        text,
        style = SK.Body.copy(textAlign = if (center) TextAlign.Center else TextAlign.Start),
        modifier = Modifier.fillMaxWidth(),
        maxLines = 3,
    )
}

@Composable
private fun ColumnScope.ErrorBody(message: String, entryMod: Modifier, onFocus: (Boolean) -> Unit, retry: () -> Unit, cancel: (() -> Unit)?) {
    Txt(message, SK.Body.copy(color = SK.Danger), maxLines = 3)
    Spacer(Modifier.weight(1f))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Try again", entryMod, onFocus = onFocus, onClick = retry)
        if (cancel != null) PillButton("Cancel", onFocus = onFocus, onClick = cancel)
    }
}

@Composable
private fun ColumnScope.LoadingBody(entryMod: Modifier, onFocus: (Boolean) -> Unit, cancel: () -> Unit) {
    WaitingLine(null, text = "Contacting plex.tv…")
    Spacer(Modifier.weight(1f))
    PillButton("Cancel", entryMod, onFocus = onFocus, onClick = cancel)
}

/** A signed-in server's "Use favorites" switch for its card. */
class ServerFavoritesSwitch(val on: Boolean, val set: (Boolean) -> Unit)

/** [kind]'s "Use favorites" (default on). */
@Composable
internal fun SettingsViewModel.favoritesSwitch(kind: ServerKind): ServerFavoritesSwitch {
    val on = servers.collectAsState().value?.usesFavorites(kind) != false
    return remember(on) { ServerFavoritesSwitch(on) { setServerFavorites(kind, it) } }
}

/** A signed-in server's "Show in LumenPlay" state for its card. */
class ServerVisibility(val shown: Boolean, val canHide: Boolean, val set: (Boolean) -> Unit)

/** [kind]'s "Show in LumenPlay": hiding needs another signed-in server that stays visible. */
@Composable
private fun SettingsViewModel.visibility(kind: ServerKind): ServerVisibility {
    val s = servers.collectAsState().value
    val shown = s?.isVisible(kind) != false
    val canHide = s?.canHide(kind) == true
    return remember(shown, canHide) { ServerVisibility(shown, canHide) { setServerVisible(kind, it) } }
}
