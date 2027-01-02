package com.ribin.lumenplay

import com.ribin.lumenplay.core.player.PlayerLog
import android.app.Application
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import okio.Path.Companion.toOkioPath
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.AppHost
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.data.CrashGuard
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.ui.components.trimTitleLogoCache
import com.ribin.lumenplay.update.Updater
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.time.TimeZones
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.ui.components.DeviceClock
import kotlinx.coroutines.ExperimentalCoroutinesApi

/**
 * Application: gives Coil :core's image client (Http.images), so image loads share the
 * connection pool and go through the same cleartext guard as the API calls, but queue on
 * their own dispatcher (posters never hold up a Home row's call). Image requests
 * must carry server tokens as headers (see core ArtworkUrls → ImageRequest.headers).
 */
class LumenPlayApp : Application(), SingletonImageLoader.Factory, AppHost {
    /** Process-wide singletons (stores, clients, repository, Home cache). */
    override lateinit var graph: AppGraph
        private set

    /** Completes once [graph] exists (a provider call can arrive during [onCreate]). */
    override val graphReady = CompletableDeferred<AppGraph>()

    override val mainActivity = MainActivity::class.java
    override fun noCoverBitmap(px: Int) = com.ribin.lumenplay.ui.music.noCoverBitmap(px)

    override fun onCreate() {
        super.onCreate()
        // first: crashes anywhere after this point leave a scrubbed local report (Settings → About)
        CrashGuard.install(this)
        if (BuildConfig.DEV_LOGS) PlayerLog.sink = object : PlayerLog.Sink {
            override fun i(message: String) { Log.i(PlayerLog.TAG, message) }
            override fun w(message: String, error: Throwable?) { Log.w(PlayerLog.TAG, message, error) }
        }
        Thread({
            CrashGuard.recordExitReasons(this)
            Updater.cleanUpDownloads(this) // an installed (or half-downloaded) update APK leaves the cache
        }, "exit-reasons").apply { priority = Thread.MIN_PRIORITY }.start()
        graph = AppGraph(this)
        graphReady.complete(graph)
        TimeZones.picked = { graph.settings.state.value.display.timeZone }
        DeviceClock.watch(this)
        // :core logging only in dev builds (DEBUG is false: debug builds are non-debuggable
        // for AOT speed, so DEV_LOGS marks them). Never logs tokens either way.
        CoreLog.enabled = BuildConfig.DEBUG || BuildConfig.DEV_LOGS
        CoreLog.sink = { tag, msg, err -> Log.w(tag, msg, err) }
    }

    /** The system wants memory back: drop the decoded title logos (Coil trims its own cache). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        trimTitleLogoCache(level)
    }

    /**
     * Sized for the 2 GB, 4 × Cortex-A35 stick: network waits overlap ([FETCH_PARALLELISM]),
     * but only ONE bitmap decodes at a time, so a screenful of posters arriving together never
     * starves the UI / RenderThread of cores (Coil's default decodes 4 at once). Requests
     * already ask the server for the exact card size. Disk hits regardless of the servers'
     * cache headers: artwork URLs change when the art does (Plex thumb timestamps, Jellyfin
     * image tags), so a cold start reads posters from disk instead of re-transcoding them.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(this)
        .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(FETCH_PARALLELISM))
        .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(1))
        .memoryCache { MemoryCache.Builder().maxSizePercent(this, 0.20).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("image_cache").toOkioPath()).maxSizeBytes(160L * 1024 * 1024).build() }
        // Coil 3 ignores Cache-Control by default (Coil 2 needed respectCacheHeaders(false))
        .components {
            // debug demo mode: generated artwork for the fictional servers (release: none).
            // Before the network fetcher: Coil asks fetchers in the order they were added.
            DemoMode.imageFetcher(this@LumenPlayApp)?.let { add(it) }
            add(OkHttpNetworkFetcherFactory(callFactory = { Http.images }))
        }
        .build()

    private companion object {
        const val FETCH_PARALLELISM = 3
    }
}
