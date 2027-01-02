package com.ribin.lumenplay.ui.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ribin.lumenplay.DevFlags
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.music.Music
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.LocalHeaderTabs
import com.ribin.lumenplay.ui.components.LocalNavTabs
import com.ribin.lumenplay.ui.components.LocalSignedOutServers
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.music.LocalMusicUi
import com.ribin.lumenplay.ui.music.MusicHost
import com.ribin.lumenplay.ui.music.MusicTabScreen
import com.ribin.lumenplay.ui.music.MusicTabViewModel
import com.ribin.lumenplay.ui.music.MusicView
import com.ribin.lumenplay.ui.music.rememberMusicUi
import com.ribin.lumenplay.ui.nav.AppNavEffects
import com.ribin.lumenplay.ui.nav.AppRootHost
import com.ribin.lumenplay.ui.nav.NO_BAR
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.nav.page
import com.ribin.lumenplay.ui.nav.rememberAppNavActions
import com.ribin.lumenplay.ui.nav.rememberStartRoute
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.update.UpdateCard
import com.ribin.lumenplay.ui.update.UpdateCardState
import kotlinx.coroutines.flow.MutableSharedFlow

/*
 * LumenMusic: the music player alone (Edition.kt). It is LumenPlay's phone app with other tabs: the
 * sign-in, the Music pages, Now playing, the bar and Settings are the same code. Only what frames them is here.
 */

/** Its tabs. Favorites only where a server keeps favorites for music (Plex has none), as in LumenPlay. */
internal fun musicAppTabs(favorites: Boolean): List<NavTab> =
    listOfNotNull(NavTab.MUSIC, NavTab.FAVORITES.takeIf { favorites }, NavTab.SEARCH, NavTab.SETTINGS)

/** The tab that [route] belongs to: an album's or a folder's is the one it was opened from ([below]: is that page under it?). */
internal fun musicAppTab(route: String?, below: (String) -> Boolean = { false }): NavTab? = when (route) {
    Routes.MUSIC -> NavTab.MUSIC
    Routes.MUSIC_ITEM, Routes.MUSIC_FOLDER -> listOf(Routes.SEARCH, Routes.FAVORITES, Routes.SETTINGS).firstOrNull(below)?.let { musicAppTab(it) } ?: NavTab.MUSIC
    Routes.FAVORITES -> NavTab.FAVORITES
    Routes.SEARCH -> NavTab.SEARCH
    Routes.SETTINGS, SETTINGS_SECTION -> NavTab.SETTINGS
    else -> null
}

private fun tabRoute(t: NavTab): String = when (t) {
    NavTab.FAVORITES -> Routes.FAVORITES
    NavTab.SEARCH -> Routes.SEARCH
    NavTab.SETTINGS -> Routes.SETTINGS
    else -> Routes.MUSIC
}

@Composable
fun MusicAppRoot(graph: AppGraph) {
    val switchFocus = remember { FocusRequester() }
    AppRootHost(graph, switchFocus, extraLocals = arrayOf(LocalLightweight provides stillPhone())) { root ->
        Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
            val s = root.servers
            if (root.ready && s != null) {
                // as PhoneRoot: someone else's music is a fresh start, and nothing shows behind the launch's question
                if (!root.launchGate) key(root.activeProfile) { MusicNav(graph, s) }
                if (root.pickerOpen && !s.isEmpty) PhoneWhoIsWatching(graph.profiles, root.ownerServers)
            }
        }
    }
}

@Composable
private fun MusicNav(graph: AppGraph, servers: StoredServers) {
    val nav = rememberNavController()
    val music = graph.music
    val start = rememberStartRoute(configured = !servers.isEmpty, DevFlags.forceOnboarding)
    AppNavEffects(nav, configured = !servers.isEmpty, servers.sessions.map { Routes.serverKey(it.server) }.toSet())
    val actions = rememberAppNavActions(nav, settingsTab = true)
    val openTab = actions.openTab
    val openServers = { nav.navigate("psettings/${SettingsSection.SERVERS.id}") { launchSingleTop = true } }
    val users = servers.users.map { (server, user) -> HeaderUser(server, user) }
    val entry = nav.currentBackStackEntryAsState().value
    val route = entry?.destination?.route
    val ui = rememberMusicUi(music, phone = true, nav)
    val seen = seenRoute(ui, nav, route)
    val tab = remember(entry, seen) { musicAppTab(seen) { r -> runCatching { nav.getBackStackEntry(r) }.isSuccess } }

    val look by music.look.collectAsState()
    val offering by music.epoch.collectAsState()
    val hearts = remember(servers, offering) {
        val on = servers.favoriteServers.map { it.key }
        music.sources.any { it.server.key in on && it.hearts != null }
    }
    // the favorites' tab went away under the page
    LaunchedEffect(hearts, look, route) { if (route == Routes.FAVORITES && !hearts && look != Music.Look.READING) openTab(NavTab.MUSIC) }
    val tabs = musicAppTabs(hearts)

    val backdrop = rememberBackdrop()
    val reselect = remember { MutableSharedFlow<NavTab>(extraBufferCapacity = 1) }
    val barScroll = remember { TabBarScroll() }
    LaunchedEffect(seen) { barScroll.hidden = false }
    val openSheets = remember { mutableIntStateOf(0) }
    val hide by animateFloatAsState(
        if (barScroll.hidden || openSheets.intValue > 0) 1f else 0f,
        spring(dampingRatio = 0.9f, stiffness = 420f), label = "barHide",
    )
    val sheet by animateFloatAsState(if (openSheets.intValue > 0) 1f else 0f, tween(Motion.T_DIM), label = "musicAway")
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val update = remember { UpdateCardState() }
    val barRoom = if (ui.bar.shown) 66.dp else 0.dp
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalNavTabs provides tabs,
            LocalMusicUi provides ui,
            LocalMusicBarSpace provides barRoom,
            LocalHeaderTabs provides actions.openFromHeader,
            LocalTabBarSpace provides if (tab != null) TAB_BAR_H + navInset + barRoom else 0.dp,
            LocalTabReselect provides reselect,
            LocalOpenSheets provides openSheets,
        ) {
            // (the mini player lies between the page and the tab bar: PhoneBar)
            Box(Modifier.zIndex(-2f).fillMaxSize().backdropSource(backdrop).nestedScroll(barScroll.connection)) {
                val fade = fadeIn(tween(Motion.T_DIM))
                NavHost(
                    nav, startDestination = start,
                    enterTransition = { fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { it / 12 } },
                    exitTransition = { fadeOut(tween(150)) },
                    popEnterTransition = { fadeIn(tween(Motion.T_UI)) },
                    popExitTransition = { fadeOut(tween(Motion.T_FADE)) + slideOutHorizontally(tween(Motion.T_UI, easing = Motion.EaseIn)) { it / 12 } },
                ) {
                    page(Routes.ONBOARDING) { PhoneSignIn(onDone = actions.onboardingDone) }
                    page(Routes.MUSIC, enterTransition = { fade }, exitTransition = { fadeOut(tween(150)) }) {
                        if (look == Music.Look.NONE || look == Music.Look.AWAY) NoMusicPage(music, look, servers, users, openServers)
                        else MusicTabScreen(viewModel(), ui, users, openTab, without = if (hearts) MusicView.FAVORITES else null)
                    }
                    page(
                        Routes.FAVORITES,
                        // the Music page's own model, opened on its favorites
                        arguments = listOf(navArgument(MusicTabViewModel.VIEW) { type = NavType.StringType; defaultValue = MusicView.FAVORITES.name }),
                        enterTransition = { fade }, exitTransition = { fadeOut(tween(150)) },
                    ) { MusicTabScreen(viewModel(), ui, users, openTab, only = MusicView.FAVORITES) }
                    page(Routes.SEARCH, enterTransition = { fade }, exitTransition = { fadeOut(tween(150)) }) { MusicSearchScreen(viewModel(), ui, users) }
                    musicPages(graph, nav, ui)
                    page(Routes.SETTINGS, enterTransition = { fade }) {
                        PhoneSettingsList(onSection = { s -> nav.navigate("psettings/${s.id}") { launchSingleTop = true } })
                    }
                    page(SETTINGS_SECTION, arguments = listOf(navArgument("section") { type = NavType.StringType })) { e ->
                        val id = e.arguments?.getString("section")
                        PhoneSettingsSection(
                            viewModel(), MusicSettingsRules.sections().firstOrNull { it.id == id } ?: SettingsSection.SERVERS,
                            onAddServer = { nav.navigate(Routes.ONBOARDING) { launchSingleTop = true } },
                        )
                    }
                }
            }
            AnimatedVisibility(
                tab != null, Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(tween(Motion.T_FADE)), exit = fadeOut(tween(Motion.T_FAST)),
            ) {
                TabBar(
                    tab, backdrop,
                    onTab = { t ->
                        when {
                            t != tab -> openTab(t)
                            // from an album back to its tab's own page
                            seen == Routes.MUSIC_ITEM || seen == Routes.MUSIC_FOLDER -> nav.popBackStack(tabRoute(t), inclusive = false)
                            else -> { barScroll.hidden = false; reselect.tryEmit(t) }
                        }
                    },
                    modifier = Modifier.graphicsLayer { translationY = size.height * maxOf(hide, ui.bar.tabsAway) },
                )
            }
            UpdateCard(update, graph, route, phone = true, away = openSheets.intValue > 0)
            MusicHost(ui, barOk = seen != null && seen !in NO_BAR, page = entry?.id, bottom = navInset + (if (tab != null) TAB_BAR_H * (1f - hide) else 2.dp), away = sheet)
        }
    }
}

/** What the Music page says when there is nothing to show, and what to do about it. */
internal class NoMusic(val title: String, val text: String, val again: String, val servers: String) {
    companion object {
        /** [names]: the connected servers; [signedOut]: the ones of them that no longer accept the sign-in. */
        fun of(look: Music.Look, names: List<String>, signedOut: List<String>): NoMusic {
            val all = names.joinToString(" and ").ifEmpty { "your server" }
            return when {
                look == Music.Look.AWAY && signedOut.isNotEmpty() -> NoMusic("Sign in again", "${signedOut.joinToString(" and ")} no longer accepts your sign-in.", "Try again", "Open Servers")
                look == Music.Look.AWAY -> NoMusic("Can't reach $all", "Is the server on, and this phone on its network? It is tried again by itself.", "Try again", "Servers")
                else -> NoMusic("No music library", "There is no music library you can see on $all. Add one on the server, or connect a server that has music.", "Look again", "Add a server")
            }
        }
    }
}

@Composable
private fun NoMusicPage(music: Music, look: Music.Look, servers: StoredServers, users: List<HeaderUser>, onServers: () -> Unit) {
    fun name(s: Server) = s.name.ifBlank { "your server" }
    val w = NoMusic.of(look, servers.sessions.map { name(it.server) }, LocalSignedOutServers.current.map(::name))
    // back from adding a library on the server: look by itself
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { music.lookAgain() }
    val amb = rememberBackdrop()
    val screen = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides screen) {
            Box(Modifier.fillMaxSize().backdropSource(screen), contentAlignment = Alignment.Center) {
                PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                Column(Modifier.padding(horizontal = 32.dp).widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Txt(w.title, PT.H2.copy(textAlign = TextAlign.Center), maxLines = 3)
                    Txt(w.text, PT.Lead.copy(textAlign = TextAlign.Center), Modifier.padding(top = 10.dp), maxLines = 6)
                    Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillBtn(w.again, primary = true, onClick = music::lookAgain)
                        PillBtn(w.servers, onClick = onServers)
                    }
                }
            }
            TopBar(users)
        }
    }
}
