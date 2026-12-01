package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.trimUrl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A subtitle file the player loads next to the video (fetched with the same auth headers). */
data class SidecarSubtitle(
    /** Matches [SubtitleTrack.id]; becomes the player's Format.id ("ext:<id>"). */
    val trackId: String,
    val url: String,
    val mimeType: String,
    val language: String?,
    val label: String?,
    val forced: Boolean,
)

/** What the player opens: a token-free URL + how to read it. */
data class StreamSpec(
    val url: String,
    val method: PlayMethod,
    val isHls: Boolean,
    val sidecars: List<SidecarSubtitle> = emptyList(),
    /**
     * Media time of the stream's position 0. Plex transcodes start at the requested offset,
     * so the player's position must be shifted by this for display / resume.
     */
    val startOffsetMs: Long = 0L,
    /** True when seeking means asking the server for a new stream at the new offset (Plex HLS). */
    val seekByRestart: Boolean = false,
    /** Server transcode session id (Plex `session` / Jellyfin `PlaySessionId`). */
    val sessionId: String? = null,
) {
    init {
        require(!UrlSafety.hasCredentials(url)) { "stream URL must not carry credentials" }
    }
}

/** Guards against credentials ever ending up in a URL. */
object UrlSafety {
    private val TOKEN_PARAMS = setOf("x-plex-token", "api_key", "apikey", "x-emby-token", "token", "accesstoken", "x-mediabrowser-token")

    fun hasCredentials(url: String): Boolean {
        val u = url.toHttpUrlOrNull() ?: return false
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return true
        return u.queryParameterNames.any { it.lowercase() in TOKEN_PARAMS }
    }

    /** Remove any credential query parameter (e.g. Jellyfin `ApiKey` in a TranscodingUrl). */
    fun strip(url: HttpUrl): HttpUrl {
        val b = url.newBuilder()
        url.queryParameterNames.filter { it.lowercase() in TOKEN_PARAMS }.forEach { b.removeAllQueryParameters(it) }
        return b.username("").password("").build()
    }
}

/** Auth headers for media requests to a server (never put in URLs). */
object PlaybackAuth {
    fun headers(session: ServerSession, identity: ClientIdentity, plexSessionId: String? = null): Map<String, String> = when (session) {
        is PlexSession -> buildMap {
            // no "Accept: application/json" here: it would make PMS answer playlists with JSON
            identity.plexHeaders().filterKeys { it != "Accept" }.forEach { (k, v) -> put(k, v) }
            if (plexSessionId != null) put("X-Plex-Session-Identifier", plexSessionId)
            put("X-Plex-Token", session.token)
        }
        is JellyfinSession -> mapOf(
            "X-Emby-Authorization" to identity.jellyfinAuthorization(session.token),
            "X-Emby-Token" to session.token,
        )
    }

    fun kind(session: ServerSession): ServerKind = session.server.kind
}

/**
 * Adds the server's auth headers to requests for THAT server only (same scheme, host and
 * port), so a playlist or redirect pointing elsewhere never receives the token.
 */
class ServerAuthInterceptor(baseUrl: String, private val headers: () -> Map<String, String>) : Interceptor {
    private val base = baseUrl.trimUrl().toHttpUrlOrNull()

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val b = base
        if (b == null || req.url.host != b.host || req.url.port != b.port || req.url.scheme != b.scheme) return chain.proceed(req)
        val nb = req.newBuilder()
        headers().forEach { (k, v) -> if (req.header(k) == null) nb.header(k, v) }
        return chain.proceed(nb.build())
    }
}

/**
 * HARD read-only guard for Plex: refuses (before any I/O) every non-GET/HEAD request to the
 * Plex server and every root `/:/…` action endpoint (timeline, scrobble, progress, rate…).
 * Playback needs nothing else. Installed on every client that talks to a Plex server (the
 * browse client and playback), so no code path can write to the user's Plex, whatever the
 * caller does. [baseUrl] limits it to that server; null guards every host (for a client
 * that only ever talks to Plex servers).
 */
class PlexReadOnlyGuard(baseUrl: String?) : Interceptor {
    private val base = baseUrl?.trimUrl()?.toHttpUrlOrNull()
    private val anyHost = baseUrl == null

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val b = base
        val guarded = anyHost || (b != null && req.url.host == b.host && req.url.port == b.port)
        if (guarded && !isAllowed(req.method, req.url.encodedPath)) {
            throw IOException("Blocked write to read-only Plex server: ${req.method} ${req.url.encodedPath}")
        }
        return chain.proceed(req)
    }

    companion object {
        fun isAllowed(method: String, encodedPath: String): Boolean {
            if (method != "GET" && method != "HEAD") return false
            val p = encodedPath.lowercase()
            if (p.startsWith("/:/") || p.startsWith("/%3a/")) return false
            return true
        }
    }
}

/** OkHttp clients for media: shared pool/dispatcher + cleartext guard, no overall call timeout. */
object StreamHttp {
    fun client(session: ServerSession, identity: ClientIdentity, plexSessionId: () -> String? = { null }, base: OkHttpClient = Http.client): OkHttpClient {
        val b = base.newBuilder()
            .callTimeout(0, TimeUnit.SECONDS) // a media body can stream for hours
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(ServerAuthInterceptor(session.baseUrl) { PlaybackAuth.headers(session, identity, plexSessionId()) })
        if (session is PlexSession) {
            b.addInterceptor(PlexReadOnlyGuard(session.baseUrl))
            b.addNetworkInterceptor(PlexReadOnlyGuard(session.baseUrl)) // also after redirects
        }
        return b.build()
    }
}
