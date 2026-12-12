package com.ribin.lumenplay.data

import android.content.Context
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.HomeRepository
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.NextUpOptions
import com.ribin.lumenplay.core.library.librarySourceFor
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexDiscover
import com.ribin.lumenplay.core.prefs.SettingsStore
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.store.HomeRowsStore
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.ServerStore
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.core.store.SubtitleAccountStore
import com.ribin.lumenplay.core.store.SubtitleChoiceStore
import com.ribin.lumenplay.core.playback.SubtitleChoice
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide singletons (a tiny manual DI graph). Everything here is cheap to create;
 * clients share :core's single OkHttp client.
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext

    val serverStore = ServerStore(app)

    /** The active "Who's watching?" profile (scopes Home rows + resume memory); see [profiles]. */
    val profileId = MutableStateFlow(Profile.OWNER)
    val homeRowsStore = HomeRowsStore(app, profileId)
    val homeRepository = HomeRepository()
    val homeCache = HomeCache(app)

    /** All user preferences (one DataStore, optimistic writes); Settings edits it. */
    val settingsStore = SettingsStore(app)

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Local resume memory written by LumenPlay's player (Plex is never written to). */
    val resume = ResumeStore(app, appScope)

    /** Profiles across the servers + switching ("Who's watching?"). */
    val profiles = ProfileManager(app, this, appScope)

    init {
        // Settings → the app-wide UI flags (lightweight mode, nav chime), applied live.
        appScope.launch {
            settingsStore.state.collect { s ->
                UiFlags.lightweight.value = s.display.lightweightMode
                UiFlags.navSoundEnabled.value = s.sound.navSound
                UiFlags.navSoundVolume.value = s.sound.volume.gain
            }
        }
    }

    /** Other servers' copies of Continue Watching / Up Next titles ("watched on any server"). */
    val watchedLookup: WatchedLookup by lazy { WatchedLookup(app) }

    /** Details: the version picked per title. */
    val versionChoices: VersionChoices by lazy { VersionChoices(app) }

    /** Details theme songs (one lazily-created audio player for the whole app). */
    val themeMusic: ThemeMusic by lazy { ThemeMusic(app, this) }

    /** Screensaver weather (IP location + Open-Meteo; cached). */
    val weather: WeatherSource by lazy { WeatherSource(app) }

    /** OpenSubtitles.com key + optional sign-in (encrypted) and the player's on-demand search. */
    val subtitleAccounts = SubtitleAccountStore(app)
    /** The subtitle picked for each title (restored when it opens again). */
    val subtitleChoices = SubtitleChoiceStore(app)

    /** Save a subtitle pick for [itemKey]'s [sourceId] (outlives the player screen). */
    fun rememberSubtitle(itemKey: String, sourceId: String?, choice: SubtitleChoice) {
        appScope.launch { runCatching { subtitleChoices.remember(itemKey, sourceId, choice) } }
    }
    val onlineSubtitles: OnlineSubtitles by lazy { OnlineSubtitles(app, subtitleAccounts) }

    /** Same store (the player reads playback / audio / subtitle prefs through this name). */
    val settings: SettingsStore get() = settingsStore

    /** Player: stream resolution for both servers (GET-only for Plex). */
    suspend fun playback(): PlaybackRepository =
        playback ?: PlaybackRepository(identity(), plexClient()).also { playback = it } // stateless: a rare double init is harmless
    @Volatile private var playback: PlaybackRepository? = null

    /** Card menu "Mark as watched / unwatched" (every server that has the title) + the change feed screens patch from. */
    val watched = WatchedWrites(this)

    /** Favorites (♡) across the participating servers: the book every screen reads + the toggle. */
    val favorites: Favorites by lazy { Favorites(this) }

    /** Identify / Refresh / Unmatch on the servers + the change feed Home / Details reload from. */
    val matchFixes = MatchFixes(this)

    /** Delete (admins only) on the servers + the feed screens drop deleted copies from. */
    val mediaDeletes = MediaDeletes(this)

    /** Latest Home result (cache or network) — Details reads its merged versions from here. */
    val snapshot = MutableStateFlow<HomeSnapshot?>(null)

    private val identityLock = Mutex()
    @Volatile private var identity: ClientIdentity? = null
    @Volatile private var clients: Pair<PlexClient, JellyfinClient>? = null
    @Volatile private var discover: PlexDiscover? = null

    suspend fun identity(): ClientIdentity = identity ?: identityLock.withLock {
        identity ?: ClientIdentity(deviceId = serverStore.deviceId(), version = BuildConfig.VERSION_NAME)
            .also { identity = it }
    }

    suspend fun plexClient(): PlexClient = clients().first
    suspend fun jellyfinClient(): JellyfinClient = clients().second

    private suspend fun clients(): Pair<PlexClient, JellyfinClient> = clients ?: run {
        val id = identity()
        (PlexClient(id) to JellyfinClient(id)).also { clients = it }
    }

    /** One read-only browse source per configured server. */
    suspend fun sources(servers: StoredServers): List<LibrarySource> {
        if (DemoMode.active) return DemoMode.sources(servers)
        val (plex, jf) = clients()
        val home = settingsStore.state.value.home
        val nextUp = NextUpOptions(home.nextUpMaxDays, home.nextUpRewatching)
        val discover = discover ?: PlexDiscover(identity()).also { discover = it }
        return servers.configs.map { c ->
            when (c) {
                // Watchlist (plex.tv: the Watchlist row + Plex favorites) uses the account token
                is PlexConfig ->
                    librarySourceFor(c.toSession(), servers.capabilitiesOf(c), plex, jf, plexDiscover = discover, plexAccountToken = c.plexTvToken)
                else -> librarySourceFor(c.toSession(), servers.capabilitiesOf(c), plex, jf, nextUp)
            }
        }
    }
}
