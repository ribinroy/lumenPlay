package com.ribin.lumenplay.data.demo

import kotlinx.coroutines.runBlocking
import com.ribin.lumenplay.core.store.KidsStore
import com.ribin.lumenplay.core.store.KidsConfig
import com.ribin.lumenplay.core.security.Secrets
import com.ribin.lumenplay.core.kv.InMemoryKeyValueStore
import com.ribin.lumenplay.core.kids.KidsPin
import com.ribin.lumenplay.core.kids.KidsFilter
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeRowsConfig
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.RowSetting
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.store.StoredServers
import com.ribin.lumenplay.data.AppGraph

/**
 * DEBUG-ONLY demo mode, for README screenshots without real titles, artwork, addresses or
 * names. Release builds compile [BuildConfig.DEMO_MODE] = false, so none of this can start.
 *
 *     adb shell am start -S -n com.ribin.lumenplay/.MainActivity --ez demo true \
 *         [--ei demo_skeleton_s 20] [--ei demo_screensaver_s 15] [--es demo_signed_out jellyfin]
 *
 * Swaps in two fictional servers ([DemoCatalog]) with on-device generated artwork
 * ([DemoArt]) for the life of the process. Everything is in memory: the stored sign-ins,
 * Home rows, Home cache and resume memory are neither read for display nor written; nothing
 * goes to the network for the fake servers (Identify / Refresh / Unmatch included: see
 * [DemoMatchService]). Leave with `am force-stop com.ribin.lumenplay`.
 *
 * Extras: `demo_skeleton_s` holds the first Home load that long (skeleton loaders);
 * `demo_screensaver_s` starts the screensaver after that many idle seconds; `demo_rows` = Home's
 * rows, comma-separated keys (the built-in rows not listed are off; the web demo's `?rows=`);
 * `demo_together` = a Watch together group with fictional members is open (Home's banner);
 * `demo_requests` false = no request server connected (on by default: [DemoRequests]);
 * `demo_kids` (an age) starts in the Kids profile, PIN 1234 (`demo_kids_picker`: on "Who's watching?" instead);
 * `demo_signed_out` (plex / jellyfin) shows that server signed out (Home's banner, the header mark, Settings).
 */
object DemoMode {
    @Volatile var active = false
        private set

    /** Idle time before the screensaver (null = the user's setting). */
    @Volatile var screensaverMs: Long? = null
        private set

    /** `demo_together`: a Watch together group is open (Home offers it). */
    @Volatile var openGroup = false
        private set

    private var slowUntil = 0L

    const val EXTRA = "demo"

    /** Called by MainActivity before any UI: starts demo mode if the launch asked for it. */
    fun startIfRequested(graph: AppGraph, intent: Intent?) {
        if (!BuildConfig.DEMO_MODE || active) return
        if (intent?.getBooleanExtra(EXTRA, false) != true) return
        active = true
        intent.getIntExtra("demo_skeleton_s", 0).takeIf { it > 0 }?.let { slowUntil = SystemClock.elapsedRealtime() + it * 1000L }
        intent.getIntExtra("demo_screensaver_s", 0).takeIf { it > 0 }?.let { screensaverMs = it * 1000L }
        openGroup = intent.getBooleanExtra("demo_together", false)
        graph.serverStore.useInMemory(DemoCatalog.servers)
        graph.homeRowsStore.useInMemory(rowsOf(intent.getStringExtra("demo_rows")))
        graph.resume.useInMemory()
        graph.homeCache.enabled = false
        // `--ez demo_requests false`: no request server connected (Settings → Servers → Requests is then empty)
        graph.requests.useDemo(if (intent.getBooleanExtra("demo_requests", true)) DemoRequests() else null)
        // `--es demo_signed_out jellyfin` (or plex): that demo server refuses its sign-in (banner, marks, Settings)
        when (intent.getStringExtra("demo_signed_out")?.lowercase()) {
            "plex" -> graph.serverHealth.auth.force(setOf(DemoCatalog.plexServer.key))
            "jellyfin" -> graph.serverHealth.auth.force(setOf(DemoCatalog.jellyfinServer.key))
        }
        // `--ei demo_kids 12`: Kids set up (PIN 1234) and watching; with `--ez demo_kids_picker true`
        // set up only, "Who's watching?" open. Without it Kids is off and can be set up (in memory).
        val kidsAge = intent.getIntExtra("demo_kids", -1)
        val picker = intent.getBooleanExtra("demo_kids_picker", false)
        val kidsStore = KidsStore(InMemoryKeyValueStore(), DemoSecrets)
        runBlocking {
            if (kidsAge >= 0) {
                kidsStore.save(KidsConfig(KidsFilter(kidsAge), KidsPin.hash("1234", iterations = 1_000)))
                kidsStore.setActive(!picker)
            }
            graph.kids.use(kidsStore)
        }
        if (picker && kidsAge >= 0) graph.profiles.openAtLaunch = true
        graph.snapshot.value = null
        if (BuildConfig.DEV_LOGS) Log.i("LumenDemo", "demo mode on")
    }

    private fun rowsOf(param: String?): HomeRowsConfig {
        val keys = param?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (keys.isEmpty()) return HomeRowsConfig()
        return HomeRowsConfig(keys.map { RowSetting(it, true) } + HomeRowKeys.BUILT_IN.filter { it !in keys }.map { RowSetting(it, false) })
    }

    /** The fake servers' sources (only while [active]). */
    fun sources(servers: StoredServers): List<LibrarySource> =
        servers.configs.map { c -> DemoSource(c.toSession(), servers.usesFavorites(c.kind)) { (slowUntil - SystemClock.elapsedRealtime()).coerceAtLeast(0L) } }

    /** Settings → Servers status for the fake servers: connected, with their library counts. */
    fun libraryCount(kind: ServerKind): Int = DemoCatalog.libraries.getValue(kind).size
}

/** Demo mode keeps nothing on disk: nothing to encrypt. */
private object DemoSecrets : Secrets {
    override fun isEncrypted(value: String) = true
    override fun encrypt(plain: String) = plain
    override fun decrypt(stored: String) = stored
}
