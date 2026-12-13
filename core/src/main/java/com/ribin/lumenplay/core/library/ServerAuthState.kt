package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Which configured servers no longer accept our sign-in ("signed out"): the token was revoked
 * (a Jellyfin device removed, a Plex token signed out everywhere …), so the server answers every
 * authenticated call with 401. Separate from offline ([ServerHealth]): the server is up, it just
 * no longer knows us. While signed out a server is treated like an offline one — its titles
 * leave every listing ([ServerHealth.unavailable]), its cached cards go, background calls to it
 * stop (one light re-check every [RECHECK_EVERY_MS], and Settings → Servers' check) — and Home,
 * the header avatar and Settings → Servers say "sign in again".
 *
 * Not flappy: only a 401 on a library / browse / details GET counts ([classify]): two in a row,
 * or one on the libraries / user call. 403 (a permission: admin-only actions), sign-in
 * endpoints, images and streams never do. A later 2xx on a counted call, or signing in to the
 * server again ([signedIn]), brings it back. Answers are fed in by [ServerAuthWatch] (every
 * OkHttp call); keys are [Server.key]. Shared with the web app (spec/cases/server-auth.json).
 */
class ServerAuthState {
    /** What one answer says about the sign-in ([classify]). */
    enum class Signal { OK, UNAUTHORIZED, DECISIVE, IGNORE }

    private val _signedOut = MutableStateFlow<Set<String>>(emptySet())
    val signedOut: StateFlow<Set<String>> = _signedOut.asStateFlow()

    /** Told after every change of [signedOut] ([ServerHealth] recomputes what the listings leave out). */
    @Volatile internal var onChange: (() -> Unit)? = null

    /** 401s in a row, per server key (cleared by a 2xx or a new sign-in). */
    private val strikes = HashMap<String, Int>()

    fun isSignedOut(server: Server): Boolean = server.key in _signedOut.value
    fun isSignedOut(key: String): Boolean = key in _signedOut.value

    /** The server [key] answered a counted call with [signal]. */
    fun observe(key: String, signal: Signal) {
        when (signal) {
            Signal.IGNORE -> Unit
            Signal.OK -> {
                synchronized(strikes) { strikes.remove(key) }
                if (key in _signedOut.value) { _signedOut.update { it - key }; onChange?.invoke() }
            }
            Signal.UNAUTHORIZED, Signal.DECISIVE -> {
                val n = synchronized(strikes) { (strikes[key] ?: 0).plus(1).also { strikes[key] = it } }
                if ((signal == Signal.DECISIVE || n >= STRIKES) && key !in _signedOut.value) { _signedOut.update { it + key }; onChange?.invoke() }
            }
        }
    }

    /** Signed in to the server [key] again (a new token): it counts as signed in, with no strikes. */
    fun signedIn(key: String) {
        synchronized(strikes) { strikes.remove(key) }
        if (key in _signedOut.value) { _signedOut.update { it - key }; onChange?.invoke() }
    }

    /** Servers no longer configured never stay "signed out". */
    fun retain(keys: Collection<String>) {
        val keep = keys.toHashSet()
        synchronized(strikes) { strikes.keys.retainAll(keep) }
        if (!keep.containsAll(_signedOut.value)) { _signedOut.update { it.filterTo(HashSet()) { k -> k in keep } }; onChange?.invoke() }
    }

    /** Demo mode / tests: mark [keys] signed out. */
    fun force(keys: Set<String>) { _signedOut.value = keys; onChange?.invoke() }

    companion object {
        /** 401s in a row (outside the libraries / user call) that sign a server out. */
        const val STRIKES = 2
        /** While signed out: how often one libraries call checks whether it is back. */
        const val RECHECK_EVERY_MS = 300_000L
        /** That call's timeout. */
        const val RECHECK_TIMEOUT_MS = 10_000L

        private val PLEX_IGNORED = setOf("matches", "match", "unmatch", "refresh", "analyze", "subtitles", "thumb", "art", "banner", "clearlogo", "theme", "file", "parts", "prefs")
        private val JELLYFIN_IGNORED = setOf("images", "remotesearch", "remotesubtitles", "subtitles", "refresh", "download", "authenticatebyname", "authenticatewithquickconnect", "public", "playbackinfo")
        private val JELLYFIN_ROOTS = setOf("users", "items", "shows", "persons", "genres", "movies", "mediasegments", "useritems", "userviews", "search")

        /**
         * What an answer [status] to [method] [path] on a [kind] server says about the sign-in.
         * [path] is relative to the server's address (no query), e.g. "/library/sections".
         * Pure; spec/cases/server-auth.json `classify`.
         */
        fun classify(kind: ServerKind, method: String, path: String, status: Int): Signal {
            if (!method.equals("GET", ignoreCase = true)) return Signal.IGNORE
            val p = "/" + path.trim('/')
            val segs = p.lowercase().split('/').filter { it.isNotEmpty() }
            val counted: Boolean
            val decisive: Boolean
            if (kind == ServerKind.PLEX) {
                counted = (segs.firstOrNull() == "library" || segs.firstOrNull() == "hubs" || p == "/myplex/account") && segs.none { it in PLEX_IGNORED }
                decisive = p == "/library/sections" || p == "/myplex/account"
            } else {
                counted = segs.firstOrNull() in JELLYFIN_ROOTS && segs.none { it in JELLYFIN_IGNORED }
                decisive = segs == listOf("userviews") ||
                    (segs.size == 2 && segs[0] == "users") ||
                    (segs.size == 3 && segs[0] == "users" && segs[2] == "views")
            }
            if (!counted) return Signal.IGNORE
            return when {
                status in 200..299 -> Signal.OK
                status == 401 -> if (decisive) Signal.DECISIVE else Signal.UNAUTHORIZED
                else -> Signal.IGNORE
            }
        }
    }
}
