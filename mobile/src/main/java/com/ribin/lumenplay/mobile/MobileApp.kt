package com.ribin.lumenplay.mobile

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.Dispatchers

/**
 * Application: owns the [MobileGraph] and gives Coil :core's shared OkHttp client, so artwork
 * shares the connection pool and the cleartext guard with the API calls (tokens ride in
 * headers, see core ArtworkUrls).
 */
class MobileApp : Application(), ImageLoaderFactory {
    lateinit var graph: MobileGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = MobileGraph(this)
        CoreLog.enabled = BuildConfig.DEV_LOGS
        CoreLog.sink = { tag, msg, err -> Log.w(tag, msg, err) }
    }

    /** Phones decode faster than the TV stick, but stay modest: 2 decodes, a fifth of the heap. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Http.client }
        .fetcherDispatcher(Dispatchers.IO.limitedParallelism(4))
        .decoderDispatcher(Dispatchers.IO.limitedParallelism(2))
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.20).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("image_cache")).maxSizeBytes(120L * 1024 * 1024).build() }
        // artwork URLs change when the art does (Plex thumb timestamps, Jellyfin image tags)
        .respectCacheHeaders(false)
        .crossfade(true)
        .build()
}
