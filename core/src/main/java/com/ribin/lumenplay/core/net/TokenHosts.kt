package com.ribin.lumenplay.core.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Which hosts may receive a server / account token, beyond the host a request was sent to.
 *
 * The app sets [setServerUrls] to every configured server address; Plex tokens may also go
 * to Plex's own `*.plex.direct` server names (a LAN `http://192.168.x.x:32400` is commonly
 * redirected to `https://192-168-x-x.<hash>.plex.direct:32400`) and to plex.tv's account hosts.
 */
object TokenHosts {
    @Volatile private var serverHosts: Set<String> = emptySet()

    /** Every configured server address (base URLs); replaces the previous set. */
    fun setServerUrls(urls: Collection<String>) {
        serverHosts = urls.mapNotNullTo(HashSet()) { it.trimUrl().toHttpUrlOrNull()?.host?.lowercase() }
    }

    /**
     * True when a request first sent to [originHost] may carry a token of [family] to [host]
     * (a redirect hop). The origin host itself is always allowed: the app chose to send it there.
     */
    fun allows(family: TokenFamily, host: String, originHost: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        if (h == originHost.lowercase().trimEnd('.')) return true
        if (h in serverHosts) return true
        return family == TokenFamily.PLEX && isPlexHost(h)
    }

    /** Plex-run hosts: `<address>.<hash>.plex.direct` server names, plex.tv and its subdomains. */
    internal fun isPlexHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return plexDirectAddress(h) != null || h == "plex.tv" || h.endsWith(".plex.tv")
    }
}

/** Whose token a header / query parameter carries (decides which extra hosts may get it). */
enum class TokenFamily { PLEX, JELLYFIN }

/**
 * Network interceptor that keeps server tokens off hosts that aren't the user's servers.
 *
 * OkHttp follows redirects itself and copies the request's headers onto the next hop; when the
 * host changes it drops only `Authorization`. Our tokens travel in `X-Plex-Token`,
 * `X-Emby-Token`, `X-Emby-Authorization` and Jellyfin's `Authorization: MediaBrowser …` (added by the API clients, the stream clients'
 * application interceptors and image requests), so a redirect to another host would carry them
 * along. As a NETWORK interceptor this sees every hop: on a hop whose host [TokenHosts.allows]
 * doesn't cover, those headers — and any token query parameter a redirect `Location` echoed —
 * are removed; the request itself still goes out. Hops to the original host are never changed.
 */
object TokenRedirectGuard : Interceptor {
    private val HEADERS = mapOf(
        "X-Plex-Token" to TokenFamily.PLEX,
        "X-Emby-Token" to TokenFamily.JELLYFIN,
        "X-Emby-Authorization" to TokenFamily.JELLYFIN,
        "X-MediaBrowser-Token" to TokenFamily.JELLYFIN,
    )

    /** Token query parameters (lower case). Generic names like "token" are left alone: other sites sign URLs with them. */
    private val QUERY = mapOf(
        "x-plex-token" to TokenFamily.PLEX,
        "x-emby-token" to TokenFamily.JELLYFIN,
        "x-mediabrowser-token" to TokenFamily.JELLYFIN,
        "api_key" to TokenFamily.JELLYFIN,
        "apikey" to TokenFamily.JELLYFIN,
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val origin = chain.call().request().url.host
        if (req.url.host.equals(origin, ignoreCase = true)) return chain.proceed(req)
        val host = req.url.host
        var b: okhttp3.Request.Builder? = null
        HEADERS.forEach { (name, family) ->
            if (req.header(name) != null && !TokenHosts.allows(family, host, origin)) {
                (b ?: req.newBuilder().also { b = it }).removeHeader(name)
            }
        }
        // Jellyfin's `Authorization: MediaBrowser …, Token="…"`. OkHttp already drops
        // Authorization when a redirect changes host, but not on every hop this guard sees;
        // other Authorization schemes (e.g. the updater's GitHub API) aren't server tokens.
        if (isJellyfinAuthorization(req.header("Authorization")) && !TokenHosts.allows(TokenFamily.JELLYFIN, host, origin)) {
            (b ?: req.newBuilder().also { b = it }).removeHeader("Authorization")
        }
        val url = strippedUrl(req.url, origin)
        if (url != null) (b ?: req.newBuilder().also { b = it }).url(url)
        return chain.proceed(b?.build() ?: req)
    }

    /** True for a Jellyfin / Emby `MediaBrowser` / `Emby` scheme Authorization value. */
    internal fun isJellyfinAuthorization(value: String?): Boolean {
        val scheme = value?.trimStart()?.substringBefore(' ') ?: return false
        return scheme.equals("MediaBrowser", ignoreCase = true) || scheme.equals("Emby", ignoreCase = true)
    }

    private fun strippedUrl(url: HttpUrl, origin: String): HttpUrl? {
        val drop = url.queryParameterNames.filter { n ->
            val family = QUERY[n.lowercase()] ?: return@filter false
            !TokenHosts.allows(family, url.host, origin)
        }
        if (drop.isEmpty()) return null
        return url.newBuilder().apply { drop.forEach { removeAllQueryParameters(it) } }.build()
    }
}
