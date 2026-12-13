package com.ribin.lumenplay.core.net

import com.ribin.lumenplay.core.model.ServerKind
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.util.Collections
import java.util.WeakHashMap

/**
 * Which hosts may receive a server / account token, beyond the host a request was sent to.
 *
 * The app registers every configured server ([setServers]), each with its own hosts: a token
 * only follows a redirect to a host of a server of its own family, never to another server's.
 *  - Jellyfin / Emby: only to the hosts of the server the request was sent to (the origin).
 *  - Plex: to the configured Plex server's hosts, Plex's own `*.plex.direct` server names (a LAN
 *    `http://192.168.x.x:32400` is commonly redirected to
 *    `https://192-168-x-x.<hash>.plex.direct:32400`) and plex.tv's account hosts — from the Plex
 *    server itself or from a Plex-run host, not from another server's address.
 */
object TokenHosts {
    /** One configured server: whose tokens it takes and the hosts it answers on. */
    private class Scope(val family: TokenFamily, val hosts: Set<String>)

    @Volatile private var scopes: List<Scope> = emptyList()

    /** Every configured server ([ServerKind] + base URL); replaces the previous set. */
    fun setServers(servers: Collection<Pair<ServerKind, String>>) {
        scopes = servers.mapNotNull { (kind, url) ->
            val host = url.trimUrl().toHttpUrlOrNull()?.host?.lowercase()?.trimEnd('.') ?: return@mapNotNull null
            Scope(familyOf(kind), setOf(host))
        }
    }

    /**
     * True when a request first sent to [originHost] may carry a token of [family] to [host]
     * (a redirect hop). The origin host itself is always allowed: the app chose to send it there.
     */
    fun allows(family: TokenFamily, host: String, originHost: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        val o = originHost.lowercase().trimEnd('.')
        if (h == o) return true
        return when (family) {
            TokenFamily.JELLYFIN -> scopes.any { it.family == family && h in it.hosts && o in it.hosts }
            TokenFamily.PLEX -> isPlexHost(h) ||
                scopes.any { it.family == family && h in it.hosts && (o in it.hosts || isPlexHost(o)) }
        }
    }

    /** Plex-run hosts: `<address>.<hash>.plex.direct` server names, plex.tv and its subdomains. */
    internal fun isPlexHost(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return plexDirectAddress(h) != null || h == "plex.tv" || h.endsWith(".plex.tv")
    }

    private fun familyOf(kind: ServerKind): TokenFamily = when (kind) {
        ServerKind.PLEX -> TokenFamily.PLEX
        ServerKind.JELLYFIN, ServerKind.EMBY -> TokenFamily.JELLYFIN
    }
}

/** Whose token a header / query parameter carries (decides which extra hosts may get it); Emby uses JELLYFIN. */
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

/**
 * Network interceptor that puts Jellyfin's `Authorization: MediaBrowser …, Token="…"` back on a
 * redirect hop where OkHttp dropped it.
 *
 * OkHttp removes `Authorization` from a followed redirect whenever scheme, host or port change
 * (`http://jf:8096` → `https://jf:8920`, a reverse proxy's http → https), but keeps every other
 * header. Jellyfin with legacy authorization off reads ONLY `Authorization`, so that hop was
 * anonymous (401) although `X-Emby-Authorization` / `X-Emby-Token` still rode along.
 *
 * Per call, the first hop's Jellyfin `Authorization` is remembered (Emby requests never carry
 * one, so they are never touched). On a later hop of the same call without `Authorization` it is
 * re-added only when ALL hold: the hop still carries the same token in `X-Emby-Authorization` /
 * `X-Emby-Token` (i.e. [TokenRedirectGuard], which runs before this, let it through), the hop's
 * host is allowed for Jellyfin tokens by [TokenHosts.allows], and the hop isn't cleartext to a
 * public host. Must be added AFTER [CleartextGuard] and [TokenRedirectGuard].
 */
object JellyfinAuthRedirect : Interceptor {
    private val seen: MutableMap<Call, String> = Collections.synchronizedMap(WeakHashMap())
    private val TOKEN = Regex("""Token="([^"]+)"""")

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val call = chain.call()
        val auth = req.header("Authorization")
        if (auth != null) {
            if (TokenRedirectGuard.isJellyfinAuthorization(auth) && tokenOf(auth) != null) seen.putIfAbsent(call, auth)
            return chain.proceed(req)
        }
        val remembered = seen[call] ?: return chain.proceed(req)
        val hopToken = req.header("X-Emby-Authorization")?.let(::tokenOf) ?: req.header("X-Emby-Token")
        val url = req.url
        val ok = hopToken != null && hopToken == tokenOf(remembered) &&
            TokenHosts.allows(TokenFamily.JELLYFIN, url.host, call.request().url.host) &&
            (url.isHttps || isPrivateHost(url.host))
        return chain.proceed(if (ok) req.newBuilder().header("Authorization", remembered).build() else req)
    }

    private fun tokenOf(value: String): String? = TOKEN.find(value)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
}
