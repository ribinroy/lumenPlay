package com.ribin.lumenplay.mobile

import android.content.Context
import android.os.Build
import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.library.HomeRepository
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.NextUpOptions
import com.ribin.lumenplay.core.library.librarySourceFor
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.plex.PlexClient
import com.ribin.lumenplay.core.plex.PlexDiscover
import com.ribin.lumenplay.core.prefs.SettingsStore
import com.ribin.lumenplay.core.store.HomeRowsStore
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.ServerStore
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.mobile.data.ResumeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide singletons for the phone / tablet app (a tiny manual DI graph, the mobile twin
 * of the TV app's AppGraph). Everything is :core: the same stores, clients, Home repository
 * and playback repository the TV app uses — only the screens differ.
 *
 * Storage is this app's own (separate package): signing in on the phone doesn't touch the TV.
 */
class MobileGraph(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val serverStore = ServerStore(app)
    /** "Who's watching?" profiles are a later slice: always the owner's rows for now. */
    val homeRowsStore = HomeRowsStore(app)
    val homeRepository = HomeRepository()
    val settings = SettingsStore(app)

    /** Local resume memory written by this player (Plex is never written to). */
    val resume = ResumeStore(app, scope)

    /** Latest Home result: Details and the player read merged versions from it. */
    val snapshot = MutableStateFlow<HomeSnapshot?>(null)

    private val lock = Mutex()
    @Volatile private var identity: ClientIdentity? = null
    @Volatile private var clients: Pair<PlexClient, JellyfinClient>? = null
    @Volatile private var discover: PlexDiscover? = null
    @Volatile private var playback: PlaybackRepository? = null

    /** How the servers list this device ("LumenPlay · Pixel 8"). */
    suspend fun identity(): ClientIdentity = identity ?: lock.withLock {
        identity ?: ClientIdentity(
            deviceId = serverStore.deviceId(),
            version = BuildConfig.VERSION_NAME,
            deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android",
        ).also { identity = it }
    }

    suspend fun plexClient(): PlexClient = clients().first
    suspend fun jellyfinClient(): JellyfinClient = clients().second

    private suspend fun clients(): Pair<PlexClient, JellyfinClient> = clients ?: run {
        val id = identity()
        (PlexClient(id) to JellyfinClient(id)).also { clients = it }
    }

    /** Stream resolution for every server kind (GET-only for Plex). */
    suspend fun playback(): PlaybackRepository =
        playback ?: PlaybackRepository(identity(), plexClient()).also { playback = it }

    /** One read-only browse source per configured server (same wiring as the TV app). */
    suspend fun sources(servers: StoredServers): List<LibrarySource> {
        val (plex, jf) = clients()
        val home = settings.state.value.home
        val nextUp = NextUpOptions(home.nextUpMaxDays, home.nextUpRewatching)
        val d = discover ?: PlexDiscover(identity()).also { discover = it }
        return servers.configs.map { c ->
            when (c) {
                is PlexConfig -> librarySourceFor(c.toSession(), c.capabilities, plex, jf, plexDiscover = d, plexAccountToken = c.plexTvToken)
                else -> librarySourceFor(c.toSession(), c.capabilities, plex, jf, nextUp)
            }
        }
    }

    /** The browse source for [server] (null when it isn't configured any more). */
    suspend fun source(server: Server): LibrarySource? {
        val s = serverStore.read()
        val cfg = s.configs.firstOrNull { it.toSession().server == server } ?: return null
        return sources(StoredServers(listOf(cfg))).firstOrNull()
    }

    companion object {
        /** "<KIND>:<serverId>" — how routes address a server (same as the TV app). */
        fun serverKey(server: Server) = "${server.kind}:${server.id}"
    }
}
