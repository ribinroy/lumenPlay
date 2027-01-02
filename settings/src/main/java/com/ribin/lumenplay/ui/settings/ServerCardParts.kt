package com.ribin.lumenplay.ui.settings

import com.ribin.lumenplay.core.jellyfin.QuickConnectApproval
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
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
import com.ribin.lumenplay.core.store.RecentServers
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.net.isLanHost
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.connect.ServerChoice
import com.ribin.lumenplay.ui.settings.connect.WaitingLine
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A server card before the stored servers are read: header, user row, info lines, buttons. */
@Composable
internal fun ColumnScope.ServerCardSkeleton() {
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

/**
 * True while the card shows a sign-in step (nothing connected, or changing server): the card then
 * wraps its content instead of filling the fixed connected-card height, so a short step has no
 * empty gap. [CardGap] is the flexible gap of those steps.
 */
internal val LocalCompactCard = compositionLocalOf { false }

/** A sign-in step's gap before its bottom row: pushes it to the card's bottom, or [min] in a compact card. */
@Composable
internal fun ColumnScope.CardGap(min: Dp = 14.dp) {
    if (LocalCompactCard.current) VSpace(min) else Spacer(Modifier.weight(1f))
}

@Composable
internal fun ServerCard(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().glassCard().padding(16.dp), content = content)
}

@Composable
internal fun CardHeader(kind: ServerKind, sub: String, status: String, st: Status) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MarkTile(kind, 30.dp)
        Column(Modifier.padding(start = 11.dp).weight(1f)) {
            Txt(kind.label(), LumenType.style(15.sp, FontWeight.ExtraBold, LumenColors.Text))
            Txt(sub, SK.Summary.copy(fontSize = 10.5.sp), Modifier.padding(top = 1.dp))
        }
        StatusPill(status, st)
    }
}

internal fun healthStatus(h: ServerHealth?): Pair<String, Status> = when {
    h?.signedOut == true -> SignedOutText.STATUS to Status.WAIT
    h == null || h.checking -> "Checking" to Status.WAIT
    h.reachable -> "Connected" to Status.OK
    else -> "Offline" to Status.ERROR
}

internal fun address(url: String): String {
    val u = url.toHttpUrlOrNull() ?: return url
    return "${u.host}:${u.port} · ${if (isLanHost(u.host)) "LAN" else "Remote"}"
}

// ------------------------------------------------------------------------------ shared bodies

@Composable
internal fun ColumnScope.ConnectedBody(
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
    /** Jellyfin: "Sign in a device" (approve another device's Quick Connect code); null = no button. */
    onSignInDevice: (() -> Unit)? = null,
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
        if (!signedOut && onSignInDevice != null) PillButton(QuickConnectApproval.ACTION, onFocus = onFocus, onClick = onSignInDevice)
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
internal fun RadioRow(c: ServerChoice, selected: Boolean, modifier: Modifier, onFocus: (Boolean) -> Unit, onClick: () -> Unit) {
    GlassRow(modifier, selected = selected, radius = 10.dp, minHeight = 32.dp, onFocus = onFocus, onClick = onClick) {
        Box(
            Modifier.size(13.dp).border(1.5.dp, if (selected) LumenColors.Accent else Color(0x66AEB6C4), CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected) Box(Modifier.size(6.dp).background(LumenColors.Accent, CircleShape)) }
        Txt(c.name, SK.Title.copy(fontSize = 12.5.sp), Modifier.padding(start = 10.dp).weight(1f), maxLines = 1)
        if (c.recent) Txt(RecentServers.TAG, LumenType.style(9.5.sp, FontWeight.Bold, LumenColors.Accent), Modifier.padding(end = 8.dp))
        Txt(c.address, LumenType.style(10.sp, FontWeight.SemiBold, LumenColors.Muted2), maxLines = 1)
    }
}

@Composable
internal fun Instructions(pre: String, bold: String, post: String, center: Boolean = true) {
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
internal fun ColumnScope.ErrorBody(message: String, entryMod: Modifier, onFocus: (Boolean) -> Unit, retry: () -> Unit, cancel: (() -> Unit)?) {
    Txt(message, SK.Body.copy(color = SK.Danger), maxLines = 3)
    CardGap()
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PillButton("Try again", entryMod, onFocus = onFocus, onClick = retry)
        if (cancel != null) PillButton("Cancel", onFocus = onFocus, onClick = cancel)
    }
}

@Composable
internal fun ColumnScope.LoadingBody(entryMod: Modifier, onFocus: (Boolean) -> Unit, cancel: () -> Unit) {
    WaitingLine(null, text = "Contacting plex.tv…")
    CardGap()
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
internal fun SettingsViewModel.visibility(kind: ServerKind): ServerVisibility {
    val s = servers.collectAsState().value
    val shown = s?.isVisible(kind) != false
    val canHide = s?.canHide(kind) == true
    return remember(shown, canHide) { ServerVisibility(shown, canHide) { setServerVisible(kind, it) } }
}
