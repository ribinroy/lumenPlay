package com.ribin.lumenplay.data

import com.ribin.lumenplay.edition
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.kids.TitleGuard
import com.ribin.lumenplay.core.kids.KidsLibrarySource
import com.ribin.lumenplay.core.kids.KidsManager
import com.ribin.lumenplay.core.platform.AndroidStores
import android.content.Context
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.HomeRepository
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.ScreensaverFeed
import com.ribin.lumenplay.core.library.ScreensaverSlides
import com.ribin.lumenplay.core.library.NextUpOptions
import com.ribin.lumenplay.core.library.librarySourceFor
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.ui.player.TitleResolver
import com.ribin.lumenplay.ui.player.engine.DeviceCapsProbe
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexDiscover
import com.ribin.lumenplay.core.prefs.SettingsStore
import com.ribin.lumenplay.core.profiles.Profile
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.RecentServer
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.core.playback.LanguagePick
import com.ribin.lumenplay.core.playback.SubtitleChoice
import com.ribin.lumenplay.data.demo.DemoMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.ribin.lumenplay.core.library.ServerAuthState
import com.ribin.lumenplay.core.library.ServerAuthWatch
import com.ribin.lumenplay.core.library.ServerHealth
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.TokenHosts
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * Process-wide singletons (a tiny manual DI graph). Everything here is cheap to create;
 * clients share :core's single OkHttp client.
 */
class AppGraph(context: Context) {
    private val app = context.applicationContext

    /** The application context (debug-only helpers such as DevSeed read files with it). */
    val appContext: Context get() = app

    val serverStore = AndroidStores.servers(app)

    /** The active "Who's watching?" profile (scopes Home rows + resume memory); see [profiles]. */
    val profileId = MutableStateFlow(Profile.OWNER)
    val homeRowsStore = AndroidStores.homeRows(app, profileId)
    /**
     * Servers found unreachable ([ServerHealth.offline]) or signed out ([ServerHealth.signedOut]:
     * the server refuses our sign-in): their titles leave every listing ([ServerHealth.unavailable])
     * until they answer / are signed in again.
     */
    val serverHealth = ServerHealth()

    /**
     * Home's "Sign in" on the signed-out banner: Settings opens on Servers with this server's tab
     * selected and its sign-in flow started (consumed by SettingsViewModel).
     */
    val signInRequest = MutableStateFlow<ServerKind?>(null)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The Kids profile: its setup, PIN and the filter every source and the player ask (see [allSources], [playback]). */
    val kids = KidsManager(AndroidStores.kids(app))

    /** The connected request server (Seerr / Jellyseerr / Overseerr), if any; none while Kids is watching. */
    val requests = RequestsHub(
        AndroidStores.requests(app, profileId) { id -> if (id == Profile.KIDS) kids.config?.baseId ?: Profile.OWNER else id }, appScope, kids.state,
    )
    val homeRepository = HomeRepository(health = serverHealth, requests = requests)
    val homeCache = HomeCache(app)

    /** All user preferences (one DataStore, optimistic writes); Settings edits it. */
    val settingsStore = AndroidStores.settings(app)

    /** Local resume memory written by LumenPlay's player (the servers get progress reports only with sync on). */
    val resume = ResumeStore(app, appScope)

    /** Profiles across the servers + switching ("Who's watching?"). */
    val profiles = ProfileManager(app, this, appScope)

    init {
        // read before anything can be shown: sources wait for it ([KidsManager.awaitGate])
        appScope.launch { kids.load() }
        // while a server is offline: ask it every [PROBE_MS] whether it is back (Home's own
        // reloads find out too); back → its titles return to every listing
        appScope.launch {
            serverHealth.offline.collectLatest { off ->
                if (off.isEmpty() || DemoMode.active) return@collectLatest
                while (true) {
                    delay(ServerHealth.PROBE_EVERY_MS)
                    val servers = runSuspendCatching { serverStore.read() }.getOrNull() ?: continue
                    serverHealth.retain(servers.sessions.map { it.server })
                    runSuspendCatching { allSources(servers) }.getOrDefault(emptyList())
                        .filter { serverHealth.isOffline(it.server) }
                        .forEach { src ->
                            val r = withTimeoutOrNull(ServerHealth.PROBE_TIMEOUT_MS) { src.libraries() }
                            if (r?.getOrNull() != null) serverHealth.reachable(src.server)
                            else serverHealth.failed(src.server, r?.exceptionOrNull())
                        }
                }
            }
        }
        // while a server is signed out nothing polls it (Home leaves it out): one libraries call
        // every few minutes tells whether it accepts us again (ServerAuthWatch hears the answer;
        // Settings → Servers' check does the same when Settings opens)
        appScope.launch {
            serverHealth.signedOut.collectLatest { out ->
                if (out.isEmpty() || DemoMode.active) return@collectLatest
                while (true) {
                    delay(ServerAuthState.RECHECK_EVERY_MS)
                    val servers = runSuspendCatching { serverStore.read() }.getOrNull() ?: continue
                    runSuspendCatching { allSources(servers) }.getOrDefault(emptyList())
                        .filter { serverHealth.auth.isSignedOut(it.server) }
                        .forEach { src -> withTimeoutOrNull(ServerAuthState.RECHECK_TIMEOUT_MS) { src.libraries() } }
                }
            }
        }
        // every configured server (address + token) for ServerAuthWatch: their 401s / 2xx tell
        // whether the sign-in still holds; a new token (signed in again) clears "signed out"
        appScope.launch {
            runSuspendCatching {
                serverStore.servers.collect { s ->
                    if (DemoMode.active) return@collect
                    ServerAuthWatch.setServers(s.sessions.map { ServerAuthWatch.Target(it.server.key, it.server.kind, it.baseUrl, it.token) }, serverHealth.auth)
                }
            }
        }
        // the configured servers' addresses, per server: a redirect keeps a token only to a host
        // of its own server (Plex: also plex.direct / plex.tv); any other host gets the request
        // without it (see core TokenHosts / TokenRedirectGuard)
        appScope.launch {
            runSuspendCatching { serverStore.signedInOwner.collect { s -> TokenHosts.setServers(s.configs.map { it.kind to it.baseUrl }) } }
        }
        // what plays well here, for a card's Play (VersionChoices.cardCopy)
        appScope.launch {
            combine(serverStore.signedInOwner, settingsStore.state) { s, set -> s to set }.collectLatest { (servers, set) ->
                runSuspendCatching {
                    val caps = DeviceCapsProbe.get(app)
                    val rules = servers.sessions.associate { it.server to TitleResolver.fits(it, set, caps) }
                    versionChoices.cardFits = { e -> rules[e.server]?.invoke(e) ?: true }
                }
            }
        }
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
    val versionChoices: VersionChoices by lazy {
        VersionChoices(app) { PlayableFiles.preferred(it, settingsStore.state.value.servers.preferredSource, !serverHealth.isOffline(it.server)) }
    }

    /** Which file of an episode plays (next episode, the player's list). */
    val episodeFiles: EpisodeFiles by lazy { EpisodeFiles(this) }

    /** Details theme songs (one lazily-created audio player for the whole app). */
    val themeMusic: ThemeMusic by lazy { ThemeMusic(app, this) }

    /** The screensaver's titles: the whole library, in random order (UI thread). */
    val screensaverFeed: ScreensaverFeed by lazy { ScreensaverFeed() }

    /**
     * What a screensaver run may show now: who is watching on which servers, and those servers'
     * sources. Waits for the Kids setup; the sources are Kids' filtered ones while it is on.
     */
    suspend fun screensaverNow(): ScreensaverSlides.Now {
        val servers = serverStore.read()
        val gate = kids.awaitGate()
        return ScreensaverSlides.Now(listOf(servers.homeCacheTag, servers.configs, gate?.filter), sources(servers))
    }

    /** Screensaver weather (IP location + Open-Meteo; cached). */
    val weather: WeatherSource by lazy { WeatherSource(app) }

    /** The last 5 Jellyfin / Emby servers connected to (offered again in the connect flow). */
    val recentServers = AndroidStores.recentServers(app)

    /** [recentServers]' list, newest first (read at start: a few hundred bytes; empty until then). */
    val recentServerList: StateFlow<List<RecentServer>> =
        recentServers.recents.stateIn(appScope, SharingStarted.Eagerly, emptyList())

    /** The subtitle picked for each title (restored when it opens again). */
    val subtitleChoices = AndroidStores.subtitleChoices(app).also { s ->
        // subtitle search goes through the servers now: an OpenSubtitles key / sign-in an older version kept is deleted
        appScope.launch { s.forgetOpenSubtitlesAccount() }
    }

    /** Save a subtitle pick for [itemKey]'s [sourceId] (outlives the player screen). */
    fun rememberSubtitle(itemKey: String, sourceId: String?, choice: SubtitleChoice) {
        appScope.launch { runSuspendCatching { subtitleChoices.remember(itemKey, sourceId, choice) } }
    }

    /** The audio / subtitle language picked per show and movie, per profile. */
    val showLanguages = AndroidStores.showLanguages(app, profileId)

    /** The user picked an audio track while watching [item]: its show's (or this movie's) language from now on. */
    fun rememberAudioLanguage(item: MediaItem, pick: LanguagePick) {
        appScope.launch { runSuspendCatching { showLanguages.rememberAudio(item, pick) } }
    }

    /** As [rememberAudioLanguage], for a subtitle (or subtitles off). */
    fun rememberSubtitleLanguage(item: MediaItem, pick: LanguagePick) {
        appScope.launch { runSuspendCatching { showLanguages.rememberSubtitle(item, pick) } }
    }

    /** Subtitle files earlier versions downloaded to this device (still offered for their titles). */
    val savedSubtitles: SavedSubtitles by lazy { SavedSubtitles(app) }

    /** Watch together (Jellyfin SyncPlay): the group this app is in, the open ones it can offer. */
    val together: com.ribin.lumenplay.together.AppTogether by lazy { com.ribin.lumenplay.together.AppTogether(this) }

    /** Same store (the player reads playback / audio / subtitle prefs through this name). */
    val settings: SettingsStore get() = settingsStore

    /** Player: stream resolution for every server (lookups only; progress goes through the reporters). */
    suspend fun playback(): PlaybackRepository =
        playback ?: PlaybackRepository(identity(), plexClient(), guard = ::titleGuard).also { playback = it } // stateless: a rare double init is harmless
    @Volatile private var playback: PlaybackRepository? = null

    /** Kids' last word on what may play, cast or follow (null = Kids is off). */
    private suspend fun titleGuard(): TitleGuard? {
        val gate = kids.awaitGate() ?: return null
        return object : TitleGuard {
            override suspend fun allowed(session: ServerSession, items: List<MediaItem>): List<MediaItem> {
                // (the plain source: a blocked show must still tell its rating)
                val source = plainSources(serverStore.read(), kids = true).firstOrNull { it.server == session.server }
                return gate.allowed(items) { id -> source?.details(id)?.getOrNull() }
            }
        }
    }

    /** Card menu "Mark as watched / unwatched" (every server that has the title) + the change feed screens patch from. */
    val watched = WatchedWrites(this)

    /** Favorites (♡) across the participating servers: the book every screen reads + the toggle. */
    val favorites: Favorites by lazy { Favorites(this) }

    /** Live TV (Jellyfin / Emby): the channels, the guide and the one tuner. */
    val liveTv: LiveTv by lazy { LiveTv(this) }

    /** Music (Plex / Jellyfin / Emby music libraries): the sources, the queue and the one player. Main thread. */
    private val musicMade = lazy { com.ribin.lumenplay.music.musicOf(this) }
    val music: com.ribin.lumenplay.music.Music by musicMade
    /** Null until a screen that has music was there: for keys and the app's comings and goings, which must not start it. */
    val musicIfMade: com.ribin.lumenplay.music.Music? get() = if (musicMade.isInitialized()) musicMade.value else null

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
        identity ?: ClientIdentity(deviceId = serverStore.deviceId(), version = BuildConfig.VERSION_NAME, product = edition.name, deviceName = edition.device)
            .also { identity = it }
    }

    suspend fun plexClient(): PlexClient = clients().first
    suspend fun jellyfinClient(): JellyfinClient = clients().second

    private suspend fun clients(): Pair<PlexClient, JellyfinClient> = clients ?: run {
        val id = identity()
        (PlexClient(id) to JellyfinClient(id)).also { clients = it }
    }

    /**
     * One read-only browse source per configured server that is reachable and signed in: an
     * offline or signed-out server (see [serverHealth]) is left out, as if it weren't connected.
     * [allSources] keeps both (the recovery probe / re-check, Settings' checks); [homeSources]
     * keeps the offline ones only.
     */
    suspend fun sources(servers: StoredServers): List<LibrarySource> {
        val all = allSources(servers)
        val hidden = serverHealth.unavailable.value
        return if (hidden.isEmpty()) all else all.filter { it.server.key !in hidden }
    }

    /**
     * Home's load: offline servers too (that load is how one is found offline / back), but not
     * signed-out ones — nothing polls a server that refuses us (the re-check above does).
     */
    suspend fun homeSources(servers: StoredServers): List<LibrarySource> {
        val all = allSources(servers)
        val out = serverHealth.signedOut.value
        return if (out.isEmpty()) all else all.filter { it.server.key !in out }
    }

    /** One read-only browse source per configured server, reachable or not. */
    suspend fun allSources(servers: StoredServers): List<LibrarySource> {
        // Kids: every source is wrapped, so no screen ever holds an unfiltered one
        val gate = kids.awaitGate()
        val all = plainSources(servers, gate != null)
        return if (gate == null) all else all.map { KidsLibrarySource(it, gate) }
    }

    private suspend fun plainSources(servers: StoredServers, kids: Boolean): List<LibrarySource> {
        if (DemoMode.active) return DemoMode.sources(servers)
        val watching = if (kids) KIDS_WATCHING else LibrarySource.WATCHING_FETCH
        val (plex, jf) = clients()
        val home = settingsStore.state.value.home
        val nextUp = NextUpOptions(home.nextUpMaxDays, home.nextUpRewatching)
        val discover = discover ?: PlexDiscover(identity()).also { discover = it }
        return servers.configs.map { c ->
            when (c) {
                // Watchlist (plex.tv: the Watchlist row + Plex favorites) uses the account token
                is PlexConfig ->
                    librarySourceFor(c.toSession(), servers.capabilitiesOf(c), plex, jf, plexDiscover = discover, plexAccountToken = c.plexTvToken, watchingFetch = watching)
                else -> librarySourceFor(c.toSession(), servers.capabilitiesOf(c), plex, jf, nextUp, watchingFetch = watching)
            }
        }
    }

    private companion object {
        /** Kids: what is in progress on a shared account is mostly not for kids; ask for more. */
        const val KIDS_WATCHING = 100
    }
}
