package com.ribin.lumenplay.ui.nav

import androidx.activity.compose.LocalActivity
import com.ribin.lumenplay.core.library.ServerMarks
import com.ribin.lumenplay.ui.components.LocalOfflineServers
import com.ribin.lumenplay.ui.components.LocalSignedOutServers
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.SilentNavSound
import com.ribin.lumenplay.ui.components.rememberFavoritesUi
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.ui.components.navTabs
import com.ribin.lumenplay.ui.components.LocalNavTabs
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import com.ribin.lumenplay.DevFlags
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.ui.collection.CollectionScreen
import com.ribin.lumenplay.ui.person.PersonScreen
import com.ribin.lumenplay.ui.person.PersonViewModel
import com.ribin.lumenplay.ui.collection.CollectionViewModel
import com.ribin.lumenplay.ui.components.HeaderStatus
import com.ribin.lumenplay.ui.components.LocalHeaderTabs
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.link.DeepLinks
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.DevSeed
import com.ribin.lumenplay.data.UiFlags
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.DesignCanvas
import com.ribin.lumenplay.ui.components.HeaderUser
import com.ribin.lumenplay.ui.components.LaunchIntro
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.LocalProfileSwitch
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.browse.BrowseScreen
import com.ribin.lumenplay.ui.browse.BrowseViewModel
import com.ribin.lumenplay.ui.components.ProfileSwitch
import com.ribin.lumenplay.ui.components.ProvideSkeletonClock
import com.ribin.lumenplay.ui.profiles.WhoIsWatching
import com.ribin.lumenplay.ui.search.SearchScreen
import com.ribin.lumenplay.ui.search.SearchViewModel
import com.ribin.lumenplay.ui.search.VoiceSearch
import com.ribin.lumenplay.ui.screensaver.ScreensaverHost
import androidx.compose.ui.draw.drawWithContent
import com.ribin.lumenplay.ui.components.rememberNavSound
import com.ribin.lumenplay.ui.details.DetailsScreen
import com.ribin.lumenplay.ui.details.DetailsViewModel
import com.ribin.lumenplay.ui.home.HomeScreen
import com.ribin.lumenplay.ui.home.HomeViewModel
import com.ribin.lumenplay.ui.onboarding.OnboardingScreen
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.player.DemoTvPlayer
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.ui.player.PlayerScreen
import com.ribin.lumenplay.ui.player.VideoHostState
import com.ribin.lumenplay.ui.player.VideoSurface
import com.ribin.lumenplay.ui.theme.LumenColors
import androidx.compose.ui.graphics.Color
import com.ribin.lumenplay.ui.settings.SettingsScreen
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.components.requestWhenAttached

/**
 * App root: provides the design canvas, artwork resolver (sessions → header-token image
 * requests), nav chime and lightweight flag, then the navigation graph. Starts at
 * Onboarding when no server is configured (after the debug-only dev seed had its chance).
 */
@Composable
fun LumenPlayRoot(graph: AppGraph) {
    var seeded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { DevSeed.seedIfNeeded(graph); seeded = true }
    val servers by graph.serverStore.servers.collectAsState(initial = null)
    // image auth only (no fetching): Settings still shows a hidden server's signed-in user
    val signedIn by graph.serverStore.signedInServers.collectAsState(initial = null)
    val settings by graph.settingsStore.state.collectAsState()
    val settingsLoaded by graph.settingsStore.isLoaded.collectAsState()
    val lightweight by UiFlags.lightweight.collectAsState()
    val soundOn by UiFlags.navSoundEnabled.collectAsState()
    val volume by UiFlags.navSoundVolume.collectAsState()
    val sound = rememberNavSound(soundOn, volume)
    val resolver = remember(signedIn) {
        ArtworkResolver(signedIn?.sessions.orEmpty().associateBy { ArtworkResolver.keyOf(it.server) })
    }

    val videoHost = remember { VideoHostState() }

    // cold-start intro (not for lumenplay:// links from LumenTV, not after a config change)
    var introShowing by rememberSaveable { mutableStateOf(DeepLinks.pending.value == null) }
    var introSkip by remember { mutableStateOf(false) }

    // "Who's watching?": restore / gate once servers + settings are known
    val profilesReady by graph.profiles.ready.collectAsState()
    val pickerOpen by graph.profiles.pickerOpen.collectAsState()
    val launchGate by graph.profiles.launchGate.collectAsState()
    val profileList by graph.profiles.profiles.collectAsState()
    val activeProfile by graph.profileId.collectAsState()
    val ownerServers by graph.serverStore.ownerServers.collectAsState(initial = null)
    LaunchedEffect(seeded, settingsLoaded, servers != null) {
        if (seeded && settingsLoaded && servers != null) graph.profiles.start(settings.home.profileOnLaunch)
    }
    val switchFocus = remember { FocusRequester() }
    val profileSwitch = remember(profileList.size > 1) {
        if (profileList.size > 1) ProfileSwitch(switchFocus) { graph.profiles.openPicker() } else null
    }
    // closing the picker without switching: focus goes back to the header avatar
    var pickerWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(pickerOpen) {
        if (pickerOpen) { pickerWasOpen = true; return@LaunchedEffect }
        if (!pickerWasOpen) return@LaunchedEffect
        pickerWasOpen = false
        switchFocus.requestWhenAttached(frames = 6)
    }

    // per-title server marks only with 2+ servers connected (one: every title is evidently from it);
    // an offline or signed-out server doesn't count (its titles are gone from every listing)
    val offlineServers by graph.serverHealth.offline.collectAsState()
    val unavailable by graph.serverHealth.unavailable.collectAsState()
    val signedOutKeys by graph.serverHealth.signedOut.collectAsState()
    val serverMarks = ServerMarks.visible(
        servers?.configs?.filter { it.toSession().server.key !in unavailable }?.map { it.kind }.orEmpty(),
    )
    // signed-out servers (they refuse our sign-in): header avatar mark + Home's "sign in again"
    val signedOut = remember(servers, signedOutKeys) {
        if (signedOutKeys.isEmpty()) emptyList() else servers?.sessions?.map { it.server }?.filter { it.key in signedOutKeys }.orEmpty()
    }
    CompositionLocalProvider(
        LocalServerMarks provides serverMarks,
        LocalOfflineServers provides offlineServers,
        LocalSignedOutServers provides signedOut,
        LocalArtwork provides resolver,
        LocalNavSound provides sound,
        LocalLightweight provides lightweight,
        LocalAppSettings provides settings,
        LocalVideoHost provides videoHost,
        LocalProfileSwitch provides profileSwitch,
    ) { ProvideSkeletonClock {
        Box(Modifier.fillMaxSize().onPreviewKeyEvent { if (introShowing) { introSkip = true; true } else false }) {
            // full-screen video layer under the (then transparent) design canvas
            VideoSurface(videoHost)
            DesignCanvas(background = if (videoHost.active) Color.Transparent else LumenColors.Bg) {
                val s = servers
                // brief: DataStore + seed + settings (black, like the window) — never a flash of
                // the wrong lightweight / sound state
                if (!seeded || s == null || !settingsLoaded || !profilesReady) return@DesignCanvas
                // a new profile gets a fresh navigation graph (its own Home, rows, focus memory);
                // at launch Home waits behind the picker (not even loaded) until someone is picked
                if (!launchGate) Box(
                    // while the picker is open nothing behind it takes keys
                    Modifier.fillMaxSize().onPreviewKeyEvent { pickerOpen },
                ) {
                    key(activeProfile) {
                        AppNav(
                            startAtOnboarding = s.isEmpty || DevFlags.forceOnboarding,
                            configured = !s.isEmpty,
                            videoActive = videoHost.active,
                            serverKeys = s.sessions.map { Routes.serverKey(it.server) }.toSet(),
                            headerUsers = s.users.map { (server, user) -> HeaderUser(server, user) },
                        )
                    }
                }
                if (pickerOpen && !s.isEmpty) WhoIsWatching(graph.profiles, ownerServers)
                // a play link from another app: "Play <title>?" first
                PlayLinkAsk(graph)
            }
            if (introShowing) LaunchIntro(
                ready = seeded && servers != null && settingsLoaded && profilesReady,
                skip = introSkip,
                onDone = { introShowing = false },
            )
        }
    } }
}

@Composable
private fun AppNav(
    startAtOnboarding: Boolean,
    configured: Boolean,
    videoActive: Boolean,
    serverKeys: Set<String>,
    headerUsers: List<HeaderUser>,
) {
    val nav = rememberNavController()
    val activity = LocalActivity.current
    val start = remember { if (startAtOnboarding) Routes.ONBOARDING else Routes.HOME }
    val slidePx = with(LocalDensity.current) { 24.dp.roundToPx() }

    // servers added / removed while running → hop between Onboarding and Home
    LaunchedEffect(configured) {
        val current = nav.currentDestination?.route ?: return@LaunchedEffect
        // (signing in on Onboarding shows its success state; it leaves via onDone)
        if (!configured && current != Routes.ONBOARDING) {
            nav.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } }
        }
    }

    // lumenplay:// links (LumenTV's cards): already strictly parsed; act only for a configured
    // server. The target becomes the ONLY entry, so Back returns straight to LumenTV.
    ConsumeDeepLinks(nav, serverKeys)

    val openDetails: (MediaItem) -> Unit = {
        val route = if (it.type == MediaType.COLLECTION) Routes.collection(it) else Routes.details(it)
        nav.navigate(route) { launchSingleTop = true }
    }
    val play: (MediaItem, Long) -> Unit = { item, pos -> nav.navigate(Routes.player(item, pos)) { launchSingleTop = true } }
    // Top-nav tabs: Movies / Shows / Search sit one level above Home (Back returns Home);
    // switching tabs saves the one being left and restores the one opened (focus memory).
    val openTab: (NavTab) -> Unit = { tab ->
        fun tabRoute(route: String) = nav.navigate(route) {
            popUpTo(Routes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        when (tab) {
            NavTab.HOME -> nav.popBackStack(Routes.HOME, inclusive = false)
            NavTab.MOVIES -> tabRoute(Routes.MOVIES)
            NavTab.SHOWS -> tabRoute(Routes.SHOWS)
            NavTab.FAVORITES -> tabRoute(Routes.FAVORITES)
            NavTab.SEARCH -> tabRoute(Routes.SEARCH)
            NavTab.SETTINGS -> nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
        }
    }

    // a pushed page's header icons (Details, Person, Collection): Search / Settings open on top
    // of the page, so Back returns to it (the nav's tab switch pops to Home first)
    val openFromHeader: (NavTab) -> Unit = { tab ->
        when (tab) {
            NavTab.SEARCH -> nav.navigate(Routes.SEARCH) { launchSingleTop = true }
            else -> openTab(tab)
        }
    }

    // remote mic / search key: allowed everywhere but playback and onboarding; a recognised
    // query (or a device without a recogniser) opens the Search tab
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    LaunchedEffect(route) { VoiceSearch.keyEnabled = route != null && route != Routes.PLAYER && route != Routes.ONBOARDING }
    LaunchedEffect(Unit) { VoiceSearch.openRequests.collect { openTab(NavTab.SEARCH) } }

    // ambient screensaver: only on the browsing screens, never with video up
    val screensaverOk = !videoActive && (route == Routes.HOME || route == Routes.MOVIES || route == Routes.SHOWS || route == Routes.FAVORITES)
    // the Favorites nav item shows while some server takes part in favorites
    val favorites = (LocalContext.current.applicationContext as LumenPlayApp).graph.favorites
    val favoritesActive by favorites.active.collectAsState()
    val favoritesUi = rememberFavoritesUi(favorites)
    var covered by remember { mutableStateOf(false) }

    CompositionLocalProvider(LocalNavTabs provides navTabs(favoritesActive), LocalFavorites provides favoritesUi, LocalHeaderTabs provides openFromHeader) {
    Box(Modifier.fillMaxSize()) {
        // fully hidden under the screensaver: skip drawing the screens underneath
        Box(Modifier.fillMaxSize().drawWithContent { if (!covered) drawContent() }) {
        NavHost(
            navController = nav,
            startDestination = start,
            // defaults: cross-fade (§7 "Top nav tab" / generic); per-route overrides below
            enterTransition = { fadeIn(tween(Motion.T_UI)) },
            exitTransition = { fadeOut(tween(150)) },
            popEnterTransition = { fadeIn(tween(160)) },
            popExitTransition = { fadeOut(tween(184)) },
        ) {
            composable(Routes.ONBOARDING) {
                OnboardingScreen(onDone = { nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } } })
            }
            composable(
                Routes.HOME,
                // Home fades out 150 ms under Details / Player; back fades it in (0.8×)
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                val vm: HomeViewModel = viewModel()
                HomeScreen(
                    vm = vm,
                    onOpenDetails = { openDetails(it.primary) },
                    onPlay = play,
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    onOpenTab = openTab,
                )
            }
            listOf(Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES).forEach { route ->
                composable(
                    route,
                    arguments = listOf(navArgument(Routes.ARG_KIND) { type = NavType.StringType; defaultValue = route }),
                    // tab content cross-fades 180 ms (§7); under Details it fades out like Home
                    enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                    exitTransition = { fadeOut(tween(150)) },
                    popEnterTransition = { fadeIn(tween(184)) },
                ) {
                    val vm: BrowseViewModel = viewModel()
                    BrowseScreen(vm, onOpenDetails = { openDetails(it.primary) }, onPlay = play, onOpenTab = openTab)
                }
            }
            composable(
                Routes.SEARCH,
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                val vm: SearchViewModel = viewModel()
                SearchScreen(vm, onOpenDetails = { openDetails(it.primary) }, onOpenTab = openTab, onPlay = play,
                    onOpenPersonPage = { ref -> nav.openPersonPage(ref) })
            }
            composable(
                Routes.DETAILS,
                arguments = listOf(
                    navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                    navArgument(Routes.ARG_ID) { type = NavType.StringType },
                ),
                // Details animates its own backdrop/text entry; the container just fades
                enterTransition = { fadeIn(tween(1)) },
                exitTransition = { fadeOut(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
                popExitTransition = { fadeOut(tween(184)) },
            ) {
                val vm: DetailsViewModel = viewModel()
                // "More like this" / a cast member: a new page on top (not launchSingleTop — that
                // would reuse this entry with the new arguments), so Back returns to this title; a
                // page already in the stack is popped back to instead, the run is capped (ChainNav)
                DetailsScreen(vm, onPlay = play, onOpen = { t ->
                    TitleIndex.put(t)
                    nav.openDetailsPage(t)
                }, onOpenPerson = { ref -> nav.openPersonPage(ref) })
            }
            composable(
                Routes.PERSON,
                arguments = listOf(
                    navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                    navArgument(Routes.ARG_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_NAME) { type = NavType.StringType; defaultValue = "" },
                    navArgument(Routes.ARG_ROLE) { type = NavType.StringType; defaultValue = "" },
                ),
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                val vm: PersonViewModel = viewModel()
                PersonScreen(vm, onOpenDetails = { nav.openDetailsPage(it) })
            }
            composable(
                Routes.COLLECTION,
                arguments = listOf(
                    navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                    navArgument(Routes.ARG_ID) { type = NavType.StringType },
                ),
                enterTransition = { fadeIn(tween(Motion.T_DIM)) },
                exitTransition = { fadeOut(tween(150)) },
                popEnterTransition = { fadeIn(tween(184)) },
            ) {
                val vm: CollectionViewModel = viewModel()
                CollectionScreen(vm, onOpenDetails = { openDetails(it.primary) })
            }
            composable(
                Routes.SETTINGS,
                // Settings enters from the right: cross-fade 200 ms + 24 dp slide
                enterTransition = { fadeIn(tween(Motion.T_UI)) + slideInHorizontally(tween(Motion.T_UI)) { slidePx } },
                popExitTransition = { fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { slidePx } },
            ) { SettingsScreen(onExit = { nav.popBackStack() }) }
            composable(
                Routes.PLAYER,
                arguments = listOf(
                    navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
                    navArgument(Routes.ARG_ID) { type = NavType.StringType },
                    navArgument(Routes.ARG_POS) { type = NavType.LongType; defaultValue = 0L },
                    navArgument(Routes.ARG_TRAILER) { type = NavType.BoolType; defaultValue = false },
                ),
                // Details → Player: everything fades to black 180 ms (easeIn); no zoom
                enterTransition = { fadeIn(tween(Motion.T_DIM, easing = Motion.EaseIn)) },
            ) { entry ->
              // the player is silent: no nav chime while moving between the controls over the film
              CompositionLocalProvider(LocalNavSound provides SilentNavSound) {
                // debug demo mode has no media: the OSD + episode shelf over the title's art
                if (DemoMode.active) {
                    DemoTvPlayer(
                        entry.arguments?.getString(Routes.ARG_SERVER).orEmpty(), entry.arguments?.getString(Routes.ARG_ID).orEmpty(),
                        onExit = { if (nav.previousBackStackEntry == null) activity?.finish() else nav.popBackStack() },
                    )
                } else {
                // a deep-linked player is the only entry: leaving it returns to LumenTV
                PlayerScreen(
                    viewModel(),
                    onExit = { if (nav.previousBackStackEntry == null) activity?.finish() else nav.popBackStack() },
                    // sleep timer: straight back to Home (the device then idles normally)
                    onHome = {
                        if (!nav.popBackStack(Routes.HOME, inclusive = false)) {
                            if (nav.previousBackStackEntry == null) activity?.finish() else nav.popBackStack()
                        }
                    },
                )
                }
              }
            }
        }
        }
        // The status header (avatars · clock · Wi-Fi) is drawn ONCE here, above the pages, so a
        // page change never re-creates it (it used to cross-fade out and back in with every
        // screen, the new clock blank until the transition ended). Shown on the browsing
        // screens; it fades out for Settings and the player.
        val headerOn = route in HEADER_ROUTES
        val headerA by animateFloatAsState(if (headerOn) 1f else 0f, tween(if (headerOn) 180 else 150), label = "appHeader")
        if (headerA > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = headerA }.drawWithContent { if (!covered) drawContent() }) {
            HeaderStatus(headerUsers)
        }
        ScreensaverHost(enabled = screensaverOk, onCovered = { covered = it })
    }
    }
}

/** Screens that show the app-wide status header (not Settings, not the player). */
private val HEADER_ROUTES = setOf(
    Routes.HOME, Routes.MOVIES, Routes.SHOWS, Routes.FAVORITES, Routes.SEARCH, Routes.DETAILS, Routes.COLLECTION, Routes.PERSON, Routes.ONBOARDING,
)
