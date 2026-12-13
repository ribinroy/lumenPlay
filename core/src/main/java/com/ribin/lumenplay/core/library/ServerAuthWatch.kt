package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.TokenRedirectGuard
import com.ribin.lumenplay.core.net.trimUrl
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Application interceptor on core's shared OkHttp client ([com.ribin.lumenplay.core.net.Http]):
 * every answer a configured server gives to a token-carrying request is classified
 * ([ServerAuthState.classify]) and told to [state] — so a revoked sign-in is noticed whichever
 * call meets it first (Home's rows, Details, Search …), not only the libraries call.
 * The app registers its servers ([setServers]); requests to other hosts (plex.tv, images
 * elsewhere) are never looked at.
 */
object ServerAuthWatch : Interceptor {
    /** One configured server: its key, kind and address (host, port, path prefix). */
    class Entry(val key: String, val kind: ServerKind, val base: HttpUrl, val tokenTag: Int)

    @Volatile var state: ServerAuthState? = null
    @Volatile private var entries: List<Entry> = emptyList()

    /**
     * Every configured server as (key, kind, base URL, token); replaces the previous set. A server
     * whose token changed since the last call (signed in again) counts as signed in.
     */
    fun setServers(servers: Collection<Target>, into: ServerAuthState) {
        state = into
        val old = entries.associateBy { it.key }
        val next = servers.mapNotNull { s ->
            val base = s.baseUrl.trimUrl().toHttpUrlOrNull() ?: return@mapNotNull null
            Entry(s.key, s.kind, base, s.token.hashCode())
        }
        next.forEach { e -> old[e.key]?.let { o -> if (o.tokenTag != e.tokenTag) into.signedIn(e.key) } }
        into.retain(next.map { it.key })
        entries = next
    }

    /** One server for [setServers]. */
    data class Target(val key: String, val kind: ServerKind, val baseUrl: String, val token: String)

    /** The configured server [url] goes to, and the path relative to its address; null = none. */
    internal fun match(url: HttpUrl): Pair<Entry, String>? {
        for (e in entries) {
            if (!e.base.host.equals(url.host, ignoreCase = true) || e.base.port != url.port) continue
            val prefix = e.base.encodedPath.trimEnd('/')
            val path = url.encodedPath
            if (prefix.isNotEmpty() && !(path == prefix || path.startsWith("$prefix/"))) continue
            return e to path.removePrefix(prefix).ifEmpty { "/" }
        }
        return null
    }

    /** Does [r] carry a server token (header or query)? Sign-in calls don't. */
    internal fun carriesToken(r: Request): Boolean =
        r.header("X-Plex-Token") != null || r.url.queryParameter("X-Plex-Token") != null ||
            r.header("X-Emby-Token") != null || r.header("X-MediaBrowser-Token") != null ||
            r.header("X-Emby-Authorization")?.let { TOKEN.containsMatchIn(it) } == true ||
            // Jellyfin's standard header (the only one read with legacy authorization off)
            r.header("Authorization")?.let { TokenRedirectGuard.isJellyfinAuthorization(it) && TOKEN.containsMatchIn(it) } == true ||
            r.url.queryParameter("api_key") != null || r.url.queryParameter("ApiKey") != null

    private val TOKEN = Regex("(^|[\\s,])Token=", RegexOption.IGNORE_CASE)

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val res = chain.proceed(req)
        val st = state ?: return res
        if (entries.isEmpty() || !carriesToken(req)) return res
        val (e, path) = match(req.url) ?: return res
        st.observe(e.key, ServerAuthState.classify(e.kind, req.method, path, res.code))
        return res
    }

    /** Tests. */
    fun reset() { state = null; entries = emptyList() }
}
