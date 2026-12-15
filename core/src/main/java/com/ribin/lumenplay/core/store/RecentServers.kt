package com.ribin.lumenplay.core.store

import com.ribin.lumenplay.core.kv.KeyValueStore
import com.ribin.lumenplay.core.kv.stringKey
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A Jellyfin / Emby server the user connected to: its address, name, id and kind — never a
 * token, user name or password. Shown in the connect flow's server list ("Recent").
 */
data class RecentServer(val kind: ServerKind, val url: String, val name: String, val id: String? = null) {
    /** "192.168.0.20:8096" / "jellyfin.example.com" — the address without its scheme. */
    val address: String get() = url.substringAfter("://")
}

/**
 * The last [MAX] servers connected to, newest first (shared spec case `recent-servers.json`;
 * tv/web recentServers.ts). Plex is never kept: its servers come from the plex.tv account.
 *
 * One server = same kind and the same server id (when both know one) or the same address
 * (scheme + host compared case-insensitively, a trailing slash ignored). Remembering one again
 * moves it to the top with the newer address / name; the oldest drops past [MAX]. Pure.
 */
object RecentServers {
    const val MAX = 5

    /** The list's texts (Android TV / phone, web). */
    const val TAG = "Recent"
    const val FORGET = "Forget a recent server…"
    const val FORGET_TITLE = "Forget a recent server"
    const val FORGET_HINT = "It's only taken off this list — nothing changes on the server."

    /** [list] with [server] first (replacing the same server) and at most [MAX] entries. */
    fun add(list: List<RecentServer>, server: RecentServer): List<RecentServer> {
        if (server.kind == ServerKind.PLEX || server.url.isBlank()) return list.take(MAX)
        val clean = server.copy(url = server.url.trim().trimEnd('/'), name = server.name.trim(), id = server.id?.trim()?.ifBlank { null })
        return (listOf(clean) + list.filterNot { same(it, clean) }).take(MAX)
    }

    /** [list] without [kind]'s server at [url]. */
    fun remove(list: List<RecentServer>, kind: ServerKind, url: String): List<RecentServer> =
        list.filterNot { it.kind == kind && key(it.url) == key(url) }

    /** The same server: same kind, and the same id (both known) or the same address. */
    fun same(a: RecentServer, b: RecentServer): Boolean =
        a.kind == b.kind && ((a.id != null && a.id == b.id) || key(a.url) == key(b.url))

    /** An address for comparing: trimmed, no trailing slash, scheme + host lower-cased. */
    fun key(url: String): String {
        val t = url.trim().trimEnd('/')
        val i = t.indexOf("://")
        if (i < 0) return t.lowercase()
        val hostEnd = t.indexOf('/', i + 3).let { if (it < 0) t.length else it }
        return t.substring(0, hostEnd).lowercase() + t.substring(hostEnd)
    }

    fun encode(list: List<RecentServer>): String = buildJsonArray {
        list.forEach { s ->
            add(buildJsonObject {
                put("kind", s.kind.name.lowercase())
                put("url", s.url)
                put("name", s.name)
                s.id?.let { put("id", it) }
            })
        }
    }.toString()

    /** Never throws: unreadable text = none; Plex / unknown kinds and entries without an address are skipped. */
    fun decode(text: String?): List<RecentServer> {
        if (text.isNullOrBlank()) return emptyList()
        val arr = runCatching { Js.parseArray(text) }.getOrNull() ?: return emptyList()
        return arr.objects().mapNotNull { o ->
            val kind = when (o.str("kind")) { "jellyfin" -> ServerKind.JELLYFIN; "emby" -> ServerKind.EMBY; else -> null } ?: return@mapNotNull null
            val url = o.str("url")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RecentServer(kind, url, o.str("name").orEmpty(), o.str("id")?.ifBlank { null })
        }.take(MAX)
    }
}

/**
 * [RecentServers] on a device: the "lumenplay_recent_servers" DataStore (plain JSON, nothing
 * secret). Kept when a server is signed out of, so "Change server" can offer it again.
 */
class RecentServersStore(private val store: KeyValueStore) {
    val recents: Flow<List<RecentServer>> = store.data.map { RecentServers.decode(it[LIST]) }.flowOn(Dispatchers.IO)

    suspend fun list(): List<RecentServer> = runSuspendCatching { recents.first() }.getOrDefault(emptyList())

    suspend fun remember(server: RecentServer) {
        runSuspendCatching { store.edit { it[LIST] = RecentServers.encode(RecentServers.add(RecentServers.decode(it[LIST]), server)) } }
    }

    suspend fun forget(kind: ServerKind, url: String) {
        runSuspendCatching { store.edit { it[LIST] = RecentServers.encode(RecentServers.remove(RecentServers.decode(it[LIST]), kind, url)) } }
    }

    private companion object {
        val LIST = stringKey("recent")
    }
}
