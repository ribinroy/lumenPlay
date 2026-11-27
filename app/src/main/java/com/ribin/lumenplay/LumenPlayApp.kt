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
    override fun onCreate() {
        super.onCreate()
        // :core logging only in debuggable builds (never logs tokens either way).
        CoreLog.enabled = BuildConfig.DEBUG
        CoreLog.sink = { tag, msg, err -> Log.w(tag, msg, err) }
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Http.client }
        .build()
}
