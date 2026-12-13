package com.ribin.lumenplay.ui.player

import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request

/** Player logging: only in builds with `-PDEV_LOGS=true` (tag `LumenPlayer`). */
internal object PlayerLog {
    const val TAG = "LumenPlayer"

    /** On in DEV_LOGS builds; JVM unit tests switch it off (android.util.Log isn't available there). */
    @JvmField var enabled: Boolean = BuildConfig.DEV_LOGS

    inline fun i(message: () -> String) {
        if (enabled) Log.i(TAG, message())
    }

    inline fun w(error: Throwable? = null, message: () -> String) {
        if (enabled) Log.w(TAG, message(), error)
    }
}

/** The player's stream HTTP helpers (headers on stream requests, ending a Plex transcode). */
internal object PlayerHttp {
    /**
     * Adds [headers] (read per request: they change per stream) to requests that go to the
     * server at [baseUrl]; every other host gets the request untouched. Application
     * interceptor: a redirect to another host is handled by :core's `TokenRedirectGuard`
     * (network interceptor on the shared client the player's client derives from).
     */
    fun headersFor(baseUrl: () -> String?, headers: () -> Map<String, String>) = Interceptor { chain ->
        val req = chain.request()
        val base = baseUrl()?.toHttpUrlOrNull()
        val h = headers()
        if (h.isEmpty() || base == null || req.url.host != base.host || req.url.port != base.port) chain.proceed(req)
        else chain.proceed(req.newBuilder().apply { h.forEach { (k, v) -> header(k, v) } }.build())
    }

    /** Plex: end the server transcode [sessionId] (GET /video/:/transcode/universal/stop). */
    fun stopPlexTranscode(client: OkHttpClient, s: ServerSession, sessionId: String) {
        if (s.server.kind != ServerKind.PLEX) return
        val url = s.baseUrl.toHttpUrlOrNull()?.newBuilder()?.addPathSegments("video/:/transcode/universal/stop")
            ?.addQueryParameter("session", sessionId)?.build() ?: return
        // (process scope: also sent from onCleared, when viewModelScope is already cancelled)
        PlayerBackground.scope.launch {
            runCatching { client.newCall(Request.Builder().url(url).get().build()).execute().close() }
        }
    }
}
