package com.ribin.lumenplay.ui.settings

import com.ribin.lumenplay.core.store.RecentServers
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.Server
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.ServerKind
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
import com.ribin.lumenplay.ui.settings.connect.SuccessMark
import com.ribin.lumenplay.ui.settings.connect.TilesSmall
import com.ribin.lumenplay.ui.settings.connect.WaitingLine
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion

/**
 * Emby: signed out = one row with "Connect" (address + user name + password in a sheet — Emby
 * has no link code / Quick Connect); signed in = the same card body as the other servers.
 */
@Composable
internal fun ColumnScope.EmbyCard(config: EmbyConfig?, health: ServerHealth?, reportProgress: Boolean, vm: SettingsViewModel, openSheet: (SheetRequest) -> Unit) {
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

/** Emby's sign-in sheet (address, user name, password), prefilled from [config] or the newest recent Emby server. */
internal fun embyConnectSheet(config: EmbyConfig?, vm: SettingsViewModel) = SheetRequest.Fields(
    EmbyConnect.TITLE,
    EmbyConnect.HINT,
    EmbyConnect.fields(config?.baseUrl ?: EmbyConnect.lastAddress(vm.graph), config?.userName.orEmpty()),
    "Connect",
) { v -> vm.connectEmby(v[0], v[1], v[2]) }


// ------------------------------------------------------------------------------ Plex

@Composable
internal fun ColumnScope.PlexCard(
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
        modifier = if (LocalCompactCard.current) Modifier else Modifier.weight(1f),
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
            CardGap()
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
            CardGap()
            PillButton("Cancel", onFocus = onFocus) { vm.plexConnect.cancel() }
        }
        is CodeState.Success -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            SuccessMark(state, ServerKind.PLEX, 64.dp)
        }
        is CodeState.Error -> ErrorBody(state.message, entryMod, onFocus, retry = { if (changing) vm.plexConnect.changeServer() else vm.plexConnect.start() }, cancel = if (changing) ({ vm.plexConnect.cancel() }) else null)
        CodeState.Loading -> LoadingBody(entryMod, onFocus) { vm.plexConnect.cancel() }
        CodeState.Idle -> {
            Txt("Sign in with a short code at plex.tv/link — no typing on the TV.", SK.Body, maxLines = 3)
            CardGap()
            PillButton("Get a code", entryMod, onFocus = onFocus) { vm.plexConnect.start() }
        }
    }
}

// ------------------------------------------------------------------------------ Jellyfin

@Composable
internal fun ColumnScope.JellyfinCard(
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
        modifier = if (LocalCompactCard.current) Modifier else Modifier.weight(1f),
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
                    onSignInDevice = { openSheet(SheetRequest.ApproveQuickConnect(config.user?.name) { vm.approveQuickConnect(it) }) },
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
    val anyRecent = discovery.servers.any { it.recent }
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepLabel(1, when {
            discovery.searching -> "Server · searching your network"
            discovery.servers.isEmpty() -> "Server · none found"
            anyRecent -> "Server · recent and on your network"
            else -> "Server · found on your network"
        })
        if (discovery.searching) { HSpace(8.dp); Spinner(size = 10.dp) }
    }
    VSpace(8.dp)
    val shown = discovery.servers.take(if (state is CodeState.Code || state is CodeState.Loading) 2 else 3)
    shown.forEachIndexed { i, c ->
        RadioRow(c, c.url == discovery.selected, (if (i == 0) entryMod else Modifier).padding(bottom = 6.dp), onFocus) { vm.jellyfinConnect.select(c.url) }
    }
    val address = SheetRequest.Address("Jellyfin server address", "Type the address of your Jellyfin server, e.g. 192.168.0.20:8096 or https://jellyfin.example.com.") { raw ->
        vm.jellyfinConnect.addManual(raw)
    }
    // more servers than fit, or recent ones (forgettable): every server + the address in one sheet
    val more = discovery.servers.size > shown.size || anyRecent
    GlassRow(
        modifier = if (shown.isEmpty()) entryMod else Modifier,
        radius = 10.dp, minHeight = 32.dp, onFocus = onFocus,
        onClick = { openSheet(if (more) jellyfinServersSheet(discovery, vm, address, openSheet) else address) },
    ) {
        GlyphIcon(Glyph.PLUS, LumenColors.Accent, Modifier.size(12.dp))
        Txt(if (more) "All servers · enter an address" else "Enter address manually", SK.Title.copy(fontSize = 12.5.sp), Modifier.padding(start = 10.dp))
    }
    VSpace(14.dp)
    StepLabel(2, "Quick Connect code")
    VSpace(10.dp)
    when (state) {
        is CodeState.Code -> {
            CodeTiles(state.code, TilesSmall)
            VSpace(10.dp)
            Instructions("On your phone open ", "Jellyfin → Settings → Quick Connect", " (or LumenPlay → Settings → Servers → Sign in a device) and enter this code.", center = false)
            CardGap()
            WaitingLine(state.expiresAtMs)
        }
        is CodeState.Error -> {
            Txt(state.message, SK.Body.copy(color = SK.Danger), maxLines = 3)
            CardGap()
        }
        CodeState.Loading -> { WaitingLine(null, text = "Getting a code…"); CardGap() }
        else -> {
            Txt(if (discovery.selected == null) "Pick a server above, or enter its address." else "Select the server to get a code.", SK.Body)
            CardGap()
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

/**
 * "All servers": recent ones (tagged) and the ones on the network, then "Enter address
 * manually" and — with recent ones — "Forget a recent server…" (a second list; picking one takes
 * it off the recent servers).
 */
private fun jellyfinServersSheet(discovery: Discovery, vm: SettingsViewModel, address: SheetRequest, openSheet: (SheetRequest) -> Unit): SheetRequest {
    val recent = discovery.servers.filter { it.recent }
    val options = discovery.servers.map { SheetOption(it.url, it.name, if (it.recent) "${it.address} · ${RecentServers.TAG}" else it.address) } +
        SheetOption(MANUAL, "Enter address manually") +
        listOfNotNull(if (recent.isNotEmpty()) SheetOption(FORGET, RecentServers.FORGET) else null)
    return SheetRequest.Options("Jellyfin server", "Recent servers and the ones answering on your network.", options, listOfNotNull(discovery.selected)) { id ->
        when (id) {
            MANUAL -> openSheet(address)
            FORGET -> openSheet(
                SheetRequest.Options(RecentServers.FORGET_TITLE, RecentServers.FORGET_HINT, recent.map { SheetOption(it.url, it.name, it.address) }, emptyList()) { url ->
                    vm.jellyfinConnect.forgetRecent(url)
                },
            )
            else -> vm.jellyfinConnect.select(id)
        }
    }
}

private const val MANUAL = "manual"
private const val FORGET = "forget"
