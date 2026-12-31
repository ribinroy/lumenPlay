package com.ribin.lumenplay.ui.together

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.watch.TogetherState
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.together.AppTogether
import com.ribin.lumenplay.ui.components.HomeBanner
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.rememberNotice
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.phone.PhoneNotice
import com.ribin.lumenplay.ui.phone.PhoneSheet
import com.ribin.lumenplay.ui.phone.SheetOption
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.SideSheet

@Composable
fun rememberTogether(): AppTogether {
    val ctx = LocalContext.current
    return remember(ctx) { (ctx.applicationContext as LumenPlayApp).graph.together }
}

/**
 * Watch together's app-wide part (both layouts, over the pages): opens the player when the group
 * has a title, looks the open groups up while Home or Details is in front, leaves the group with
 * the app, and says what happens while no player is up.
 */
@Composable
fun BoxScope.TogetherHostEffects(nav: NavHostController, touch: Boolean) {
    val t = rememberTogether()
    var notice by rememberNotice()
    LaunchedEffect(t, nav) {
        t.opens.collect { o -> nav.navigate(Routes.player(o.item, o.startMs) + if (o.start) "&${Routes.ARG_TOGETHER}=true" else "") { launchSingleTop = true } }
    }
    LaunchedEffect(t) { t.notices.collect { notice = it } }
    val owner = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(owner, t) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) t.background() else if (e == Lifecycle.Event.ON_START) t.foreground()
        }
        owner.addObserver(obs)
        onDispose { owner.removeObserver(obs) }
    }
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    val offers = route == Routes.HOME || route == Routes.DETAILS
    LaunchedEffect(t, offers, owner) {
        if (offers) owner.repeatOnLifecycle(Lifecycle.State.STARTED) { t.hub.follow() }
    }
    if (route != Routes.PLAYER) if (touch) PhoneNotice(notice) else Notice(notice)
}

/** What the Home banner's button does: join the one group, show the list of several, or leave. */
fun bannerAction(t: AppTogether, s: TogetherState, showList: () -> Unit) = when {
    s.active -> t.hub.leave(WatchTogether.LEFT)
    s.groups.size > 1 -> showList()
    else -> s.groups.firstOrNull()?.let(t.hub::join) ?: Unit
}

/** Home: "a group is open" (the signed-out banner's place and look; that one has priority). */
@Composable
fun TogetherBanner(
    s: TogetherState,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    buttonModifier: Modifier = Modifier,
    touch: Boolean = false,
    onUp: (() -> Boolean)? = null,
    onDown: (() -> Boolean)? = null,
) {
    val b = TogetherRules.banner(s) ?: return
    HomeBanner(b.title, b.body, b.button, mark = null, modifier, buttonModifier, touch, onUp, onDown, onAction)
}

/** Start a group / join one of the open ones: the Settings side sheet (TV), a bottom sheet (phone). */
@Composable
fun BoxScope.TogetherSheet(open: Boolean, options: List<TogetherRow>, touch: Boolean, onClose: () -> Unit) {
    if (touch) {
        PhoneSheet(open, WatchTogether.TITLE, onClose) {
            options.forEach { o -> SheetOption(o.label, o.tag, selected = false) { onClose(); o.pick?.invoke() } }
        }
        return
    }
    if (!open) return
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenAttached() }
    SideSheet(WatchTogether.TITLE, null, onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o ->
                GlassRow(if (i == 0) Modifier.focusRequester(first) else Modifier, onClick = { onClose(); o.pick?.invoke() }) {
                    Txt(o.label, SK.Title, Modifier.weight(1f), maxLines = 1)
                    o.tag?.let { Txt(it, SK.Value) }
                }
            }
        }
    }
}

/** The options of Details' button and of Home's list. */
fun joinRows(t: AppTogether, s: TogetherState, serverId: String? = null): List<TogetherRow> =
    s.groups.filter { serverId == null || it.serverId == serverId }
        .map { g -> TogetherRow(TogetherRules.joinLabel(g), WatchTogether.watching(g.info.people.size)) { t.hub.join(g) } }
