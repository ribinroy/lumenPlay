package com.ribin.lumenplay.core.net

import com.ribin.lumenplay.core.library.ServerAuthWatch
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp stack for the whole app (API calls AND image loading via Coil). One
 * connection pool keeps socket count low on a ~2 GB stick; images queue on their own
 * dispatcher ([images]) so a screenful of posters never holds up a Home row's API call.
 * Adapted from LumenTV's MediaRepository.kt `Http`.
 */
object Http {
    /** Max JSON body we are willing to read (S5c). */
    const val MAX_JSON_BYTES: Long = 2L * 1024 * 1024

    /**
     * API calls in flight to one server at once (OkHttp's default is 5). A Home row fans out
     * into one call per library, and its 20 s budget counts the time queued here.
     */
    const val API_MAX_REQUESTS_PER_HOST = 12

    /** Image downloads in flight to one server at once (Coil): OkHttp's default. */
    const val IMAGE_MAX_REQUESTS_PER_HOST = 5

    /**
     * Default client: 8s connect/read timeouts, 15s overall per call. The cleartext guard
     * runs as an application interceptor (fail before connecting) AND a network
     * interceptor (also catches https -> http redirects). [TokenRedirectGuard] (network)
     * keeps server tokens off redirect hops to other hosts; [JellyfinAuthRedirect] (network, after
     * it) puts Jellyfin's `Authorization` back on allowed hops where OkHttp dropped it. [ServerAuthWatch] (application) notices a
     * revoked sign-in (401s) on whichever call meets it. Every client in the app derives
     * from this one (API, stream / ExoPlayer, Coil images), so they all get both.
     */
    val client: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = API_MAX_REQUESTS_PER_HOST })
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .addInterceptor(CleartextGuard)
        .addInterceptor(ServerAuthWatch)
        .addNetworkInterceptor(CleartextGuard)
        .addNetworkInterceptor(TokenRedirectGuard)
        .addNetworkInterceptor(JellyfinAuthRedirect)
        .build()

    /** Short-timeout probe for reachability checks; shares the pool + dispatcher. */
    val probe: OkHttpClient = client.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    /**
     * Coil's client: [client] (same pool, timeouts, cleartext + token-redirect guards) with its
     * OWN dispatcher, so poster downloads queue apart from the API calls — a slow server busy
     * sending art no longer makes Home's row calls wait (and time out) behind it.
     */
    val images: OkHttpClient by lazy {
        client.newBuilder()
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = IMAGE_MAX_REQUESTS_PER_HOST })
            .build()
    }
}

/**
 * S4: plain http:// is only allowed to LAN / private hosts (the user's Plex/Jellyfin
 * box). Anything public must be https, so tokens can't leak over the internet.
 */
object CleartextGuard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!url.isHttps && !isPrivateHost(url.host)) {
            throw IOException("Blocked cleartext HTTP to public host ${url.host}")
        }
        return chain.proceed(chain.request())
    }
}

/** True for LAN/loopback/link-local addresses and local-only hostnames. */
fun isPrivateHost(rawHost: String): Boolean {
    val host = rawHost.lowercase().trim().removePrefix("[").removeSuffix("]")
    if (host.isEmpty()) return false
    if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") ||
        host.endsWith(".home.arpa")) return true
    val v4 = host.split('.')
    if (v4.size == 4 && v4.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
        val a = v4[0].toInt(); val b = v4[1].toInt()
        return a == 10 || a == 127 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }
    if (host.contains(':')) { // IPv6 literal
        return host == "::1" || host.startsWith("fc") || host.startsWith("fd") ||
            host.startsWith("fe8") || host.startsWith("fe9") || host.startsWith("fea") || host.startsWith("feb")
    }
    // a bare hostname with no dots (e.g. "nas") only resolves on the LAN
    return !host.contains('.')
}

/**
 * True when [rawHost] is on the user's LAN for *playback decisions* (quality caps, Plex
 * `location=lan`): every [isPrivateHost] host plus Plex's TLS hostnames for private addresses.
 *
 * Plex discovery stores `https://<dashed-ip>.<hash>.plex.direct:32400` (we ask plex.tv for
 * `includeHttps=1`), which is a public DNS name that resolves to the LAN IP encoded in its
 * first label. Treating it as remote put every at-home stream under the remote quality caps.
 * Deliberately NOT used by [CleartextGuard]: that one gates plain http, and a DNS name is only
 * as private as the resolver says — https to plex.direct never needs the exemption anyway.
 */
fun isLanHost(rawHost: String): Boolean {
    if (isPrivateHost(rawHost)) return true
    val ip = plexDirectAddress(rawHost) ?: return false
    return isPrivateHost(ip)
}

/**
 * The IP literal a `*.plex.direct` host encodes ("192-168-0-5.<hash>.plex.direct" → "192.168.0.5";
 * IPv6 uses dashes for colons), or null when [rawHost] isn't one.
 */
internal fun plexDirectAddress(rawHost: String): String? {
    val host = rawHost.lowercase().trim().trimEnd('.')
    if (!host.endsWith(PLEX_DIRECT_SUFFIX)) return null
    val labels = host.removeSuffix(PLEX_DIRECT_SUFFIX).split('.')
    // exactly "<address>.<hash>": anything else is not a Plex-issued name
    if (labels.size != 2 || labels.any { it.isEmpty() }) return null
    val dashed = labels[0]
    val parts = dashed.split('-')
    return if (parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
        parts.joinToString(".")
    } else if (dashed.all { it.isDigit() || it in 'a'..'f' || it == '-' } && dashed.contains("-")) {
        dashed.replace('-', ':')
    } else null
}

private const val PLEX_DIRECT_SUFFIX = ".plex.direct"

/** Read a (JSON) response body, refusing anything over [max] bytes (S5c). */
fun Response.limitedBody(max: Long = Http.MAX_JSON_BYTES): String {
    val src = body?.source() ?: return ""
    if (src.request(max + 1)) throw IOException("Response too large")
    return src.buffer.readUtf8()
}

/** Normalise a base URL: strip surrounding whitespace and any trailing slash. */
fun String.trimUrl(): String = trim().trimEnd('/')

/** This base URL + [path] (segments, "a/b") + [extra] (query parameters, …); throws on a malformed base. */
fun String.apiUrl(path: String, extra: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
    trimUrl().toHttpUrl().newBuilder().addPathSegments(path).apply(extra).build()
