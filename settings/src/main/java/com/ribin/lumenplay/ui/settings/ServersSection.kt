package com.ribin.lumenplay.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.graphics.lerp
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.ui.components.SignedOutText
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.prefs.SettingsCatalog
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.connect.CodeState
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.delay
import com.ribin.lumenplay.ui.theme.Motion


/** The card's index in the pane's list (after the tabs). */
private const val CARD_ITEM = 1

private const val KEY_PLEX = "card.plex"
private const val KEY_JF = "card.jellyfin"
internal const val KEY_EMBY = "card.emby"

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

/** Requests: the Seerr / Jellyseerr / Overseerr server, or "Not connected". */
@Composable
private fun RequestsRow(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit, onOpenRequests: () -> Unit) {
    val c by vm.graph.requests.stored.collectAsState()
    val out by vm.graph.requests.signedOut.collectAsState()
    val connect = remember(openSheet, onOpenRequests) { RequestsConnect(vm.graph, openSheet, onOpenRequests, vm::disconnectRequests) }
    GlassRow(
        Modifier.focusKey(vm, SettingsSection.SERVERS, KEY_REQUESTS), minHeight = 46.dp,
        onFocus = { if (it) vm.lastFocusedKey[SettingsSection.SERVERS] = KEY_REQUESTS }, onClick = connect::open,
    ) {
        RowText(RequestsConnect.TITLE, c?.let(RequestsConnect::connectedLine) ?: RequestsConnect.ROW_HINT)
        ValuePill(if (c == null) "Connect" else if (out) RequestsConnect.SIGNED_OUT else "Connected", dim = c == null)
    }
}

private const val KEY_REQUESTS = "requests"

/**
 * Settings → Servers (mock/settings.png + settings-connected.png): a card per server with
 * the signed-in user, status, address, libraries and access (progress sync), plus
 * the shared quick-connect flow for a server that isn't connected yet. Below: sync and
 * connection preferences.
 */
@Composable
fun ServersSection(vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit, onOpenRequests: () -> Unit = {}) {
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

    // A connected server's card keeps the fixed height its body is laid out for; a sign-in step
    // (nothing connected, or changing server) wraps its content: no tall, mostly empty card.
    val compact = s != null && when (tab) {
        ServerKind.PLEX -> !(s.plex != null && plexState == CodeState.Idle)
        ServerKind.JELLYFIN -> !(s.jellyfin != null && !changingJf && jfState !is CodeState.Success)
        ServerKind.EMBY -> s.emby == null
    }
    // The card swaps its content (Change server, Cancel, Sign out, the next sign-in step): the
    // focused button goes away and TV focus would fall back to the tabs. If focus was in the card,
    // put it on the new content's first control (its entry: KEY_PLEX / KEY_JF / KEY_EMBY).
    val cardFocused = remember { booleanArrayOf(false) }
    val cardMode = listOf(
        tab, compact, s?.config(tab) != null, changingJf, health[tab]?.signedOut == true,
        plexState::class, jfState::class, discovery.servers.isEmpty(),
    )
    val listState = remember { vm.listState(SettingsSection.SERVERS) }
    val focusWasInCard = cardFocused[0]
    LaunchedEffect(cardMode) {
        if (!focusWasInCard || !active) return@LaunchedEffect
        val key = when (tab) { ServerKind.PLEX -> KEY_PLEX; ServerKind.JELLYFIN -> KEY_JF; ServerKind.EMBY -> KEY_EMBY }
        // once the new content is composed: its first control, and the card's top in view (the
        // whole step, e.g. Change server's server list, not only the buttons at its bottom)
        withFrameNanos { }
        withFrameNanos { }
        vm.requestFocus(SettingsSection.SERVERS, key)
        listState.animateScrollToItem(CARD_ITEM)
        // until the old content has faded out (it can still hold focus, then drop it)
        val until = System.nanoTime() + 500_000_000L
        while (System.nanoTime() < until) {
            withFrameNanos { }
            if (!cardFocused[0]) vm.requestFocus(SettingsSection.SERVERS, key)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 2.dp, bottom = settingsFoot()),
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
            // connected: fixed, fits a connected card (+ Show in LumenPlay + Use favorites); a
            // sign-in step wraps its content (the rows below move up, animated)
            Box(
                Modifier.fillMaxWidth()
                    .onFocusChanged { cardFocused[0] = it.hasFocus }
                    .animateContentSize(tween(Motion.T_DIM))
                    .then(if (compact) Modifier else Modifier.height(440.dp)),
            ) { CompositionLocalProvider(LocalCompactCard provides compact) {
                // stored servers not read yet: the card's skeleton (never a flash of "sign in")
                if (s == null) ServerCard(Modifier) { ServerCardSkeleton() } else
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
            } }
        }
        item(key = "note") {
            Row(Modifier.padding(start = 2.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                LockIcon(LumenColors.Muted2, Modifier.size(9.dp))
                Txt("Sign-in tokens are encrypted on this device and only sent to your own servers and plex.tv.", SK.Summary, Modifier.padding(start = 8.dp))
            }
        }
        item(key = "requests") { RequestsRow(vm, openSheet, onOpenRequests) }
        catalogItems(SettingsSection.SERVERS, SettingsCatalog.SERVERS, settings, vm, openSheet)
    }
}
