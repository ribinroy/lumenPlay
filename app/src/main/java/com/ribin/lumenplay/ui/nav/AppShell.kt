package com.ribin.lumenplay.ui.nav

import com.ribin.lumenplay.edition
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.activity.compose.LocalActivity
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.ServerMarks
import com.ribin.lumenplay.core.livetv.LiveChannel
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.data.DevSeed
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.components.ArtworkResolver
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalOfflineServers
import com.ribin.lumenplay.ui.components.LocalProfileSwitch
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.LocalSignedOutServers
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.NoNavSoundOverMusic
import com.ribin.lumenplay.ui.components.ProfileSwitch
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.ui.player.VideoHostState
import com.ribin.lumenplay.ui.theme.LocalAppSettings

/**
 * Shared by the TV root (LumenPlayRoot) and the phone root (PhoneRoot): the app state both
 * wait for before drawing the navigation (dev seed, servers, settings, "Who's watching?").
 */
@Stable
class AppRoot(
    val graph: AppGraph,
    val servers: StoredServers?,
    val settings: AppSettings,
    /** Dev seed done, servers + settings loaded, profiles restored: the navigation may draw. */
    val ready: Boolean,
    val pickerOpen: Boolean,
    /** At launch Home waits behind the picker (not even loaded) until someone is picked. */
    val launchGate: Boolean,
    /** A new profile gets a fresh navigation graph (its own Home, rows, focus memory). */
    val activeProfile: Any?,
    val ownerServers: StoredServers?,
    val videoHost: VideoHostState,
)

/**
 * The app root both layouts share: seeds (debug), collects servers / settings / profiles,
 * starts "Who's watching?" once everything is known, and provides the app-wide locals
 * (server marks, offline / signed-out servers, artwork auth, settings, video host, profile
 * switch) plus the layout's own [extraLocals] around [content].
 * [switchFocus]: the header avatar the profile switch focuses (TV; phones have no focus).
 */
@Composable
fun AppRootHost(
    graph: AppGraph,
    switchFocus: FocusRequester,
    extraLocals: Array<ProvidedValue<*>> = emptyArray(),
    content: @Composable (AppRoot) -> Unit,
) {
    var seeded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { DevSeed.seedIfNeeded(graph); seeded = true }
    val servers by graph.serverStore.servers.collectAsState(initial = null)
    // image auth only (no fetching): Settings still shows a hidden server's signed-in user
    val signedIn by graph.serverStore.signedInServers.collectAsState(initial = null)
    val settings by graph.settingsStore.state.collectAsState()
    val settingsLoaded by graph.settingsStore.isLoaded.collectAsState()
    val resolver = remember(signedIn) {
        ArtworkResolver(signedIn?.sessions.orEmpty().associateBy { ArtworkResolver.keyOf(it.server) })
    }
    val videoHost = remember { VideoHostState() }

    // "Who's watching?": restore / gate once servers + settings are known
    val profilesReady by graph.profiles.ready.collectAsState()
    val pickerOpen by graph.profiles.pickerOpen.collectAsState()
    val launchGate by graph.profiles.launchGate.collectAsState()
    val profileList by graph.profiles.profiles.collectAsState()
    val activeProfile by graph.profileId.collectAsState()
    // Kids: another filter means other screens; the PIN for Settings doesn't outlast the app's time on screen
    val kidsEpoch by graph.kids.epoch.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { graph.kids.lockSettings() }
    val ownerServers by graph.serverStore.ownerServers.collectAsState(initial = null)
    LaunchedEffect(seeded, settingsLoaded, servers != null) {
        if (seeded && settingsLoaded && servers != null) graph.profiles.start(settings.home.profileOnLaunch)
    }
    // the header avatars open the picker (only with more than one profile)
    val profileSwitch = remember(profileList.size > 1) {
        if (profileList.size > 1) ProfileSwitch(switchFocus) { graph.profiles.openPicker() } else null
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
    val root = AppRoot(
        graph, servers, settings,
        ready = seeded && servers != null && settingsLoaded && profilesReady,
        pickerOpen = pickerOpen, launchGate = launchGate, activeProfile = "$activeProfile#$kidsEpoch",
        ownerServers = ownerServers, videoHost = videoHost,
    )
    CompositionLocalProvider(
        LocalServerMarks provides serverMarks,
        LocalOfflineServers provides offlineServers,
        LocalSignedOutServers provides signedOut,
        LocalArtwork provides resolver,
        LocalAppSettings provides settings,
        LocalVideoHost provides videoHost,
        LocalProfileSwitch provides profileSwitch,
        *extraLocals,
    ) {
        if (root.ready) NoNavSoundOverMusic(graph.music.player)
        content(root)
    }
}

/**
 * The navigation actions both layouts share. [settingsTab]: Settings is a bottom tab (phone:
 * it saves / restores like Movies or Shows) rather than a page pushed on top (TV).
 */
@Stable
class AppNavActions(private val nav: NavHostController, private val activity: Activity?, private val settingsTab: Boolean) {
    /** A card: its Details page (a collection's own page). */
    val openDetails: (MediaItem) -> Unit = {
        val route = when {
            it.fromRequests -> { TitleIndex.put(MergedTitle(it)); Routes.requestTitle(it) }
            it.type == MediaType.COLLECTION -> Routes.collection(it)
            // a channel (Home's "On now") has no page: it is watched
            it.type == MediaType.CHANNEL -> Routes.livePlayer(it.server, it.id)
            else -> Routes.details(it)
        }
        nav.navigate(route) { launchSingleTop = true }
    }

    /** "My requests" (Settings → Servers → Requests, a request title's page). */
    val openRequests: () -> Unit = { nav.navigate(Routes.REQUESTS) { launchSingleTop = true } }

    val play: (MediaItem, Long) -> Unit = { item, pos ->
        nav.navigate(if (item.type == MediaType.CHANNEL) Routes.livePlayer(item.server, item.id) else Routes.player(item, pos)) { launchSingleTop = true }
    }

    val watchLive: (LiveChannel) -> Unit = { nav.navigate(Routes.livePlayer(it.server, it.id)) { launchSingleTop = true } }

    /**
     * Movies / Shows / Favorites / Search sit one level above Home (Back returns Home);
     * switching tabs saves the one being left and restores the one opened (focus memory).
     */
    val openTab: (NavTab) -> Unit = { tab ->
        fun tabRoute(route: String): Any = if (route == edition.home) nav.popBackStack(route, inclusive = false) else nav.navigate(route) {
            popUpTo(edition.home) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        when (tab) {
            NavTab.HOME -> tabRoute(Routes.HOME)
            NavTab.MOVIES -> tabRoute(Routes.MOVIES)
            NavTab.SHOWS -> tabRoute(Routes.SHOWS)
            NavTab.LIVE -> tabRoute(Routes.LIVE)
            NavTab.MUSIC -> tabRoute(Routes.MUSIC)
            NavTab.FAVORITES -> tabRoute(Routes.FAVORITES)
            NavTab.SEARCH -> tabRoute(Routes.SEARCH)
            NavTab.SETTINGS -> if (settingsTab) tabRoute(Routes.SETTINGS) else nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
        }
    }

    /**
     * A pushed page's header icons (Details, Person, Collection): Search / Settings open on top
     * of the page, so Back returns to it (a tab switch pops to Home first).
     */
    val openFromHeader: (NavTab) -> Unit = { tab ->
        when (tab) {
            NavTab.SEARCH -> nav.navigate(Routes.SEARCH) { launchSingleTop = true }
            NavTab.SETTINGS -> nav.navigate(Routes.SETTINGS) { launchSingleTop = true }
            else -> openTab(tab)
        }
    }

    /**
     * The menu on a page opened from Music (an album): it is the tab's own, so the page and what led to it are left.
     * Music comes back as it was; another tab stands in its place. Search and Settings open on top: Back is the page
     * again. (Web: openFromPage in tv/web/src/screens/tabs.ts)
     */
    val openFromMusic: (NavTab) -> Unit = { tab ->
        if (tab == NavTab.SEARCH || tab == NavTab.SETTINGS) openFromHeader(tab)
        else if (tab != NavTab.MUSIC || !nav.popBackStack(Routes.MUSIC, inclusive = false)) {
            while (nav.currentDestination?.route in MUSIC_PAGES && nav.previousBackStackEntry != null) nav.popBackStack()
            openTab(tab)
        }
    }

    /** Leave the player: a deep-linked player is the only entry, leaving it returns to the caller (LumenTV). */
    val exitPlayer: () -> Unit = { if (nav.previousBackStackEntry == null) activity?.finish() else nav.popBackStack() }

    /** The sleep timer ran out: straight back to Home (the device then idles normally). */
    val playerHome: () -> Unit = {
        if (!nav.popBackStack(Routes.HOME, inclusive = false)) exitPlayer()
    }

    /** Onboarding done: Home replaces it. */
    val onboardingDone: () -> Unit = { nav.navigate(edition.home) { popUpTo(Routes.ONBOARDING) { inclusive = true } } }
}

/** What opens on top of the Music tab. */
private val MUSIC_PAGES = setOf(Routes.MUSIC_ITEM, Routes.MUSIC_FOLDER, Routes.MUSIC_PLAYING)

@Composable
fun rememberAppNavActions(nav: NavHostController, settingsTab: Boolean): AppNavActions {
    val activity = LocalActivity.current
    return remember(nav, activity, settingsTab) { AppNavActions(nav, activity, settingsTab) }
}

/** Where the navigation starts: Onboarding with no server (or forced in test builds), else Home. */
@Composable
fun rememberStartRoute(configured: Boolean, forceOnboarding: Boolean): String =
    remember { if (!configured || forceOnboarding) Routes.ONBOARDING else edition.home }

/**
 * The navigation effects both layouts share: every server removed / signed out → back to
 * Onboarding; lumenplay:// links (LumenTV's cards), strictly parsed and acted on only for a
 * configured server — the target becomes the ONLY entry, so Back returns straight to LumenTV.
 */
@Composable
fun AppNavEffects(nav: NavHostController, configured: Boolean, serverKeys: Set<String>) {
    LaunchedEffect(configured) {
        val current = nav.currentDestination?.route ?: return@LaunchedEffect
        // (signing in on Onboarding shows its success state; it leaves via onDone)
        if (!configured && current != Routes.ONBOARDING) {
            nav.navigate(Routes.ONBOARDING) { popUpTo(0) { inclusive = true } }
        }
    }
    ConsumeDeepLinks(nav, serverKeys)
}

/**
 * A Live TV page only exists while there is Live TV ([com.ribin.lumenplay.data.LiveTv.allowed]):
 * in Kids whatever led here — a restored back stack, a stale card — ends on Home, and [content]
 * (its ViewModel, the tuner) is never made.
 */
@Composable
fun LiveTvOnly(graph: AppGraph, nav: NavHostController, content: @Composable () -> Unit) {
    val kids by graph.kids.state.collectAsState()
    val allowed by graph.liveTv.allowed.collectAsState()
    if (allowed) content()
    else LaunchedEffect(kids != null) {
        // (not read from disk yet: nothing shows, and nobody is sent away)
        if (kids != null && !nav.popBackStack(Routes.HOME, inclusive = false)) nav.navigate(Routes.HOME) { popUpTo(0) { inclusive = true } }
    }
}

/**
 * The music pages only exist where music is allowed ([com.ribin.lumenplay.music.Music.allowed]), as
 * [LiveTvOnly]: in Kids whatever led here ends on Home, and [content] is never made.
 */
@Composable
fun MusicOnly(graph: AppGraph, nav: NavHostController, content: @Composable () -> Unit) {
    val kids by graph.kids.state.collectAsState()
    val allowed by graph.music.allowed.collectAsState()
    if (allowed) content()
    else LaunchedEffect(kids != null) {
        if (kids != null && !nav.popBackStack(edition.home, inclusive = false)) nav.navigate(edition.home) { popUpTo(0) { inclusive = true } }
    }
}

/** The Kids PIN given for Settings counts until Settings is left ([inSettings]). */
@Composable
fun LockKidsSettings(graph: AppGraph, inSettings: Boolean) {
    LaunchedEffect(inSettings) { if (!inSettings) graph.kids.lockSettings() }
}

/** Route arguments, shared by both layouts' nav graphs. */
object NavArgs {
    val details: List<NamedNavArgument> = listOf(
        navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
        navArgument(Routes.ARG_ID) { type = NavType.StringType },
    )
    val collection: List<NamedNavArgument> = details
    val requestTitle: List<NamedNavArgument> = listOf(navArgument(Routes.ARG_ID) { type = NavType.StringType })
    val musicItem: List<NamedNavArgument> = details + navArgument(Routes.ARG_KIND) { type = NavType.StringType }
    val musicFolder: List<NamedNavArgument> = listOf(Routes.ARG_SERVER, Routes.ARG_TRAIL).map { navArgument(it) { type = NavType.StringType } }
    val person: List<NamedNavArgument> = listOf(
        navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
        navArgument(Routes.ARG_ID) { type = NavType.StringType },
        navArgument(Routes.ARG_NAME) { type = NavType.StringType; defaultValue = "" },
        navArgument(Routes.ARG_ROLE) { type = NavType.StringType; defaultValue = "" },
    )
    val player: List<NamedNavArgument> = listOf(
        navArgument(Routes.ARG_SERVER) { type = NavType.StringType },
        navArgument(Routes.ARG_ID) { type = NavType.StringType },
        navArgument(Routes.ARG_POS) { type = NavType.LongType; defaultValue = 0L },
        navArgument(Routes.ARG_TRAILER) { type = NavType.BoolType; defaultValue = false },
        navArgument(Routes.ARG_TOGETHER) { type = NavType.BoolType; defaultValue = false },
        navArgument(Routes.ARG_FILE) { type = NavType.StringType; nullable = true; defaultValue = null },
    )

    /** A browse tab's kind (Movies / Shows / Favorites) from its own route. */
    fun browseKind(route: String): List<NamedNavArgument> =
        listOf(navArgument(Routes.ARG_KIND) { type = NavType.StringType; defaultValue = route })
}
