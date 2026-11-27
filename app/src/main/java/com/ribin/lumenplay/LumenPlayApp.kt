package com.ribin.lumenplay

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.util.CoreLog

/**
 * Application: gives Coil the shared :core OkHttp client, so image loads share the
 * connection pool and go through the same cleartext guard as the API calls. Image requests
 * must carry server tokens as headers (see core ArtworkUrls → ImageRequest.headers).
 */
class LumenPlayApp : Application(), ImageLoaderFactory {
    /** Process-wide singletons (stores, clients, repository, Home cache). */
    lateinit var graph: com.ribin.lumenplay.data.AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        // first: crashes anywhere after this point leave a scrubbed local report (Settings → About)
        com.ribin.lumenplay.data.CrashGuard.install(this)
        Thread({ com.ribin.lumenplay.data.CrashGuard.recordExitReasons(this) }, "exit-reasons").apply { priority = Thread.MIN_PRIORITY }.start()
        graph = com.ribin.lumenplay.data.AppGraph(this)
        // :core logging only in dev builds (DEBUG is false: debug builds are non-debuggable
        // for AOT speed, so DEV_LOGS marks them). Never logs tokens either way.
        CoreLog.enabled = BuildConfig.DEBUG || BuildConfig.DEV_LOGS
        CoreLog.sink = { tag, msg, err -> Log.w(tag, msg, err) }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Http.client }
        .build()
}
