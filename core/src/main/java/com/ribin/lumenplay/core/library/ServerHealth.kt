package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.HttpStatusException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException

/**
 * Which configured servers are unreachable right now. An offline server is treated as if it
 * weren't connected: its titles leave every listing (Home, grids, Search, Favorites, More like
 * this) and a title's copy on it leaves the version picker / play target, until it answers again.
 *
 * Not flappy: only a NETWORK failure of the "list libraries" call counts (an HTTP error — 401,
 * 500 … — means it is up), and a slow one (a timeout, a reset) only on the second in a row: a
 * NAS spinning its disks up isn't "offline". A refused connection or an unknown host is
 * definite at once. The next successful call brings it back. Keys are [Server.key].
 * Shared with the web app (spec/cases/server-offline.json `strikes`).
 */
class ServerHealth(
    /** Servers whose sign-in was revoked: they leave the listings like offline ones ([unavailable]). */
    val auth: ServerAuthState = ServerAuthState(),
) {
    private val _offline = MutableStateFlow<Set<String>>(emptySet())
    val offline: StateFlow<Set<String>> = _offline.asStateFlow()

    private val _unavailable = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Offline OR signed-out servers ([ServerAuthState]): what every listing leaves out (Home,
     * grids, Search, Favorites, versions). [offline] alone is only the network state (the header's
     * crossed avatar).
     */
    val unavailable: StateFlow<Set<String>> = _unavailable.asStateFlow()

    /** Signed-out server keys (see [auth]). */
    val signedOut: StateFlow<Set<String>> get() = auth.signedOut

    init { auth.onChange = ::recompute }

    private fun recompute() {
        val now = unavailable(_offline.value, auth.signedOut.value)
        if (now != _unavailable.value) _unavailable.value = now
    }

    /** Offline or signed out (left out of every listing). */
    fun isUnavailable(server: Server): Boolean = key(server) in _unavailable.value

    /** Slow network failures in a row, per server key (cleared by any answer). */
    private val strikes = HashMap<String, Int>()

    fun isOffline(server: Server): Boolean = key(server) in _offline.value

    /** A call to [server] answered: it is reachable. */
    fun reachable(server: Server) {
        synchronized(strikes) { strikes.remove(key(server)) }
        if (key(server) in _offline.value) { _offline.update { it - key(server) }; recompute() }
    }

    /**
     * A call to [server] failed with [error] (null = it timed out). Only a network failure counts:
     * a refused connection / unknown host at once, a timeout or a reset on the second in a row.
     */
    fun failed(server: Server, error: Throwable?) {
        val k = key(server)
        if (!unreachable(error)) { synchronized(strikes) { strikes.remove(k) }; return } // it answered
        val n = synchronized(strikes) { (strikes[k] ?: 0).plus(1).also { strikes[k] = it } }
        if ((definite(error) || n >= STRIKES) && k !in _offline.value) { _offline.update { it + k }; recompute() }
    }

    /** Servers no longer configured never stay "offline". */
    fun retain(servers: Collection<Server>) {
        val keep = servers.mapTo(HashSet(), ::key)
        synchronized(strikes) { strikes.keys.retainAll(keep) }
        if (!keep.containsAll(_offline.value)) { _offline.update { it.filterTo(HashSet()) { k -> k in keep } }; recompute() }
    }

    companion object {
        /** Slow network failures in a row that make a server offline. */
        const val STRIKES = 2

        /** Settings → Servers' check (spec/cases/server-offline.json `timeouts`; web serverOffline.ts). */
        const val CHECK_TIMEOUT_MS = 8_000L
        /** The every-30 s probe of an offline server. */
        const val PROBE_TIMEOUT_MS = 10_000L
        /** How often an offline server is probed. */
        const val PROBE_EVERY_MS = 30_000L
        /** One Home call (the libraries list included). */
        const val HOME_CALL_TIMEOUT_MS = 20_000L

        fun key(server: Server): String = server.key

        /** What the listings leave out: [offline] and [signedOut] servers alike (spec server-auth `unavailable`). */
        fun unavailable(offline: Set<String>, signedOut: Set<String>): Set<String> = when {
            signedOut.isEmpty() -> offline
            offline.isEmpty() -> signedOut
            else -> offline + signedOut
        }

        /** Is [error] a failure that can't be a slow server: refused, unknown host, no route? */
        fun definite(error: Throwable?): Boolean = error != null &&
            generateSequence(error) { it.cause }.take(8).any { it is ConnectException || it is UnknownHostException || it is NoRouteToHostException }

        /** Is [error] (null = timed out) a sign the server can't be reached at all? */
        fun unreachable(error: Throwable?): Boolean = when (error) {
            null, is TimeoutCancellationException -> true
            is HttpStatusException -> false
            is CancellationException -> false
            else -> generateSequence(error) { it.cause }.take(8).any { it is IOException }
        }

        /** [servers] without the [offline] ones. */
        fun online(servers: Collection<Server>, offline: Set<String>): List<Server> =
            if (offline.isEmpty()) servers.toList() else servers.filter { key(it) !in offline }

        /** [versions] without copies on [offline] servers (the same list when none are). */
        fun onlineVersions(versions: List<MediaItem>, offline: Set<String>): List<MediaItem> =
            if (offline.isEmpty() || versions.none { key(it.server) in offline }) versions
            else versions.filter { key(it.server) !in offline }

        /**
         * [title] without its copies on [offline] servers: the next copy becomes the card; null
         * when every copy is offline (the title leaves the listing).
         */
        fun onlineTitle(title: MergedTitle, offline: Set<String>): MergedTitle? {
            val v = onlineVersions(title.versions, offline)
            return when {
                v === title.versions -> title
                v.isEmpty() -> null
                key(title.primary.server) !in offline -> title.copy(versions = v)
                else -> MergedTitle(v.first(), v)
            }
        }

        /** [titles] without copies on [offline] servers (the same list when nothing changes). */
        fun onlineTitles(titles: List<MergedTitle>, offline: Set<String>): List<MergedTitle> {
            if (offline.isEmpty()) return titles
            var changed = false
            val out = titles.mapNotNull { t -> onlineTitle(t, offline).also { if (it !== t) changed = true } }
            return if (changed) out else titles
        }
    }
}
