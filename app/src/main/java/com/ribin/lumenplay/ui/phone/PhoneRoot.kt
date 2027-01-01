package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.nav.LiveTvOnly
import com.ribin.lumenplay.ui.nav.LockKidsSettings
import com.ribin.lumenplay.ui.components.rememberFavoritesUi
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.components.navTabs
import com.ribin.lumenplay.ui.components.LocalNavTabs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ribin.lumenplay.DevFlags
import com.ribin.lumenplay.cast.CastHub
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.core.prefs.SettingsSection
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.nav.AppNavEffects
import com.ribin.lumenplay.ui.nav.AppRootHost
import com.ribin.lumenplay.ui.nav.NavArgs
import com.ribin.lumenplay.ui.nav.rememberAppNavActions
import com.ribin.lumenplay.ui.nav.rememberStartRoute
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.nav.openDetailsPage
import com.ribin.lumenplay.ui.nav.openPersonPage
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.LocalHeaderTabs
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import com.ribin.lumenplay.ui.player.VideoSurface
import com.ribin.lumenplay.ui.requests.RequestsGate
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.together.TogetherHostEffects
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * The phone / tablet app root (FormFactor.PHONE): the same graph, view models and routes as
 * the TV's LumenPlayRoot (incl. "Who's watching?"), without the 960×540 canvas, D-pad focus or
 * screensaver. Sign-in → Home → Details → Player.
 */
@Composable
fun PhoneRoot(graph: AppGraph) {
    val switchFocus = remember { FocusRequester() }
    AppRootHost(graph, switchFocus) { root ->
        val videoHost = root.videoHost
        Box(Modifier.fillMaxSize().background(if (videoHost.active) Color.Black else LumenColors.Bg)) {
            VideoSurface(videoHost)
            val s = root.servers
            if (root.ready && s != null) {
                // a new profile gets a fresh navigation graph; at launch Home waits behind the picker
                if (!root.launchGate) androidx.compose.runtime.key(root.activeProfile) {
                    PhoneNav(graph, configured = !s.isEmpty, serverKeys = s.sessions.map { Routes.serverKey(it.server) }.toSet())
                }
                if (root.pickerOpen && !s.isEmpty) PhoneWhoIsWatching(graph.profiles, root.ownerServers)
                // a play link from another app: "Play <title>?" first
                PhonePlayLinkAsk(graph)
            }
        }
    }
}

@Composable
private fun PhoneNav(graph: AppGraph, configured: Boolean, serverKeys: Set<String>) {
    val nav = rememberNavController()
    val start = rememberStartRoute(configured, DevFlags.forceOnboarding)
    // every server signed out → back to sign-in; lumenplay:// links (LumenTV's cards), as on the TV
    AppNavEffects(nav, configured, serverKeys)
    // bottom tabs (web phone mode): Movies / Shows / Search / Settings sit one level above Home
    val actions = rememberAppNavActions(nav, settingsTab = true)
    val openDetails = actions.openDetails
    // connected to a Cast device: Play / Resume cast the title instead of opening the player
    val cast by CastHub.state.collectAsState()
    val castingNow = cast.connected
    val play: (MediaItem, Long) -> Unit = remember(actions, castingNow) {
        if (castingNow) { m, pos -> if (m.type == MediaType.CHANNEL) actions.play(m, pos) else if (CastHub.castable(m)) CastHub.cast(m, pos) else actions.play(m, pos) } else actions.play
    }
    val openTab = actions.openTab
    val openFromHeader = actions.openFromHeader
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    LockKidsSettings(graph, inSettings = route == null || route == Routes.SETTINGS || route == SETTINGS_SECTION)
    val tab = when (route) {
        Routes.HOME -> NavTab.HOME
        Routes.MOVIES -> NavTab.MOVIES
        Routes.SHOWS -> NavTab.SHOWS
        Routes.LIVE -> NavTab.LIVE
        Routes.FAVORITES -> NavTab.FAVORITES
        Routes.SEARCH -> NavTab.SEARCH
        Routes.SETTINGS, SETTINGS_SECTION -> NavTab.SETTINGS
        else -> null
    }
    val root = rememberBackdrop()
    val reselect = remember { MutableSharedFlow<NavTab>(extraBufferCapacity = 1) }
    val barScroll = remember { TabBarScroll() }
    // a new page always shows the bar
    LaunchedEffect(route) { barScroll.hidden = false }
    // an open bottom sheet (card menu, Sort, Identify…) has the whole bottom edge
    val openSheets = remember { mutableIntStateOf(0) }
    val hide by animateFloatAsState(
        if (barScroll.hidden || openSheets.intValue > 0) 1f else 0f,
        spring(dampingRatio = 0.9f, stiffness = 420f), label = "barHide",
    )
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(Modifier.fillMaxSize()) {
    val favoritesActive by graph.favorites.active.collectAsState()
    val favoritesUi = rememberFavoritesUi(graph.favorites)
    val liveActive by graph.liveTv.active.collectAsState()
    CompositionLocalProvider(
        LocalNavTabs provides navTabs(favoritesActive, liveActive),
        LocalFavorites provides favoritesUi,
        LocalHeaderTabs provides openFromHeader,
        LocalTabBarSpace provides if (tab != null) TAB_BAR_H + navInset else 0.dp,
        LocalTabReselect provides reselect,
        LocalOpenSheets provides openSheets,
    ) {
    Box(Modifier.fillMaxSize().backdropSource(root).nestedScroll(barScroll.connection)) {
    NavHost(
        nav, startDestination = start,
        enterTransition = { fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { it / 12 } },
        exitTransition = { fadeOut(tween(150)) },
        popEnterTransition = { fadeIn(tween(Motion.T_UI)) },
        popExitTransition = { fadeOut(tween(Motion.T_FADE)) + slideOutHorizontally(tween(Motion.T_UI, easing = Motion.EaseIn)) { it / 12 } },
    ) {
        composable(Routes.ONBOARDING) {
            PhoneSignIn(onDone = actions.onboardingDone)
        }
        composable(Routes.HOME, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneHome(viewModel(), onOpen = openDetails, onPlay = play, onOpenServers = { nav.navigate("psettings/${SettingsSection.SERVERS.id}") { launchSingleTop = true } })
        }
        listOf(Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES).forEach { r ->
            composable(
                r,
                arguments = NavArgs.browseKind(r),
                enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) },
            ) { PhoneBrowse(viewModel(), onOpen = openDetails, onPlay = play) }
        }
        composable(Routes.LIVE, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            LiveTvOnly(graph, nav) { PhoneLiveTv(viewModel(), onWatch = actions.watchLive) }
        }
        composable(Routes.LIVE_PLAYER, arguments = NavArgs.details, enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) }) {
            LiveTvOnly(graph, nav) { PhoneLivePlayer(viewModel(), onExit = actions.exitPlayer, onHome = actions.playerHome) }
        }
        composable(Routes.SEARCH, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, exitTransition = { fadeOut(tween(150)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneSearch(viewModel(), onOpen = openDetails, onPlay = play, onOpenPerson = { nav.openPersonPage(it) })
        }
        composable(Routes.SETTINGS, enterTransition = { fadeIn(tween(Motion.T_DIM)) }, popEnterTransition = { fadeIn(tween(Motion.T_DIM)) }) {
            PhoneKidsGate(graph, onExit = { nav.popBackStack() }) {
                PhoneSettingsList(onSection = { s -> nav.navigate("psettings/${s.id}") { launchSingleTop = true } })
            }
        }
        composable(SETTINGS_SECTION, arguments = listOf(navArgument("section") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("section")
            val section = SettingsSection.entries.firstOrNull { it.id == id } ?: SettingsSection.SERVERS
            PhoneKidsGate(graph, onExit = { nav.popBackStack() }) {
                PhoneSettingsSection(viewModel(), section, onAddServer = { nav.navigate(Routes.ONBOARDING) { launchSingleTop = true } }, onOpenRequests = actions.openRequests)
            }
        }
        composable(
            Routes.DETAILS,
            arguments = NavArgs.details,
        ) {
            // "More like this" / a cast member: a new page on top (no launchSingleTop: it would reuse
            // this entry); a page already in the stack is popped back to instead, the run is capped (ChainNav)
            PhoneDetails(viewModel(), onBack = { nav.popBackStack() }, onPlay = play, onOpen = { t ->
                TitleIndex.put(t)
                nav.openDetailsPage(t)
            }, onOpenPerson = { nav.openPersonPage(it) })
        }
        composable(
            Routes.PERSON,
            arguments = NavArgs.person,
        ) {
            PhonePerson(viewModel(), onOpen = { nav.openDetailsPage(it) }, onPlay = play)
        }
        composable(
            Routes.COLLECTION,
            arguments = NavArgs.collection,
        ) {
            PhoneCollection(viewModel(), onOpen = openDetails, onPlay = play)
        }
        composable(Routes.REQUEST_TITLE, arguments = NavArgs.requestTitle) {
            RequestsGate(graph) { PhoneRequestTitle(viewModel(), onOpenOwned = { TitleIndex.put(it); nav.openDetailsPage(it) }, onOpenRequests = actions.openRequests) }
        }
        composable(Routes.REQUESTS) { RequestsGate(graph) { PhoneRequests(viewModel(), onOpen = openDetails) } }
        composable(
            Routes.PLAYER,
            arguments = NavArgs.player,
            enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
        ) { entry ->
            val exit = actions.exitPlayer
            if (DemoMode.active) {
                // demo mode has no media: the chrome over the title's art (screenshots)
                DemoPhonePlayer(
                    entry.arguments?.getString(Routes.ARG_SERVER).orEmpty(), entry.arguments?.getString(Routes.ARG_ID).orEmpty(), exit,
                    together = entry.arguments?.getBoolean(Routes.ARG_TOGETHER) == true,
                )
            } else PhonePlayer(viewModel(), onExit = exit)
        }
    }
    }
    }
    TogetherHostEffects(nav, touch = true)
    // "Casting to …" above the tab bar (not over the player: it has its own Cast button)
    if (route != Routes.PLAYER && route != Routes.LIVE_PLAYER) CastMiniController(cast, bottom = (if (tab != null) TAB_BAR_H + 8.dp else 12.dp) + navInset)
    if (route != Routes.PLAYER && route != Routes.LIVE_PLAYER) CastSheet(cast)
    AnimatedVisibility(
        tab != null, Modifier.align(Alignment.BottomCenter),
        enter = fadeIn(tween(Motion.T_FADE)), exit = fadeOut(tween(Motion.T_FAST)),
    ) {
        CompositionLocalProvider(LocalNavTabs provides navTabs(favoritesActive, liveActive)) {
            TabBar(
                tab, root,
                onTab = { t -> if (t == tab) { barScroll.hidden = false; reselect.tryEmit(t) } else openTab(t) },
                modifier = Modifier.graphicsLayer { translationY = size.height * hide },
            )
        }
    }
    }
}

/** A Settings section page on phones (the TV shows sections side by side instead). */
private const val SETTINGS_SECTION = "psettings/{section}"
