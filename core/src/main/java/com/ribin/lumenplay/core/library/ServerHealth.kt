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
import java.util.concurrent.CancellationException

/**
 * Which configured servers are unreachable right now. An offline server is treated as if it
 * weren't connected: its titles leave every listing (Home, grids, Search, Favorites, More like
 * this) and a title's copy on it leaves the version picker / play target, until it answers again.
 *
 * Not flappy: only a NETWORK failure (no route, refused, DNS, timeout) of the "list libraries"
 * call makes a server offline: an HTTP error (401, 500 …) means it is up. The next successful
 * call brings it back. Keys are "kind:id" (see [key]).
 */
class ServerHealth {
    private val _offline = MutableStateFlow<Set<String>>(emptySet())
    val offline: StateFlow<Set<String>> = _offline.asStateFlow()

    fun isOffline(server: Server): Boolean = key(server) in _offline.value

    /** A call to [server] answered: it is reachable. */
    fun reachable(server: Server) {
        if (key(server) in _offline.value) _offline.update { it - key(server) }
    }

    /** A call to [server] failed with [error] (null = it timed out). Only a network failure counts. */
    fun failed(server: Server, error: Throwable?) {
        if (unreachable(error) && key(server) !in _offline.value) _offline.update { it + key(server) }
    }

    /** Servers no longer configured never stay "offline". */
    fun retain(servers: Collection<Server>) {
        val keep = servers.mapTo(HashSet(), ::key)
        if (!keep.containsAll(_offline.value)) _offline.update { it.filterTo(HashSet()) { k -> k in keep } }
    }

    companion object {
        fun key(server: Server): String = "${server.kind}:${server.id}"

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
