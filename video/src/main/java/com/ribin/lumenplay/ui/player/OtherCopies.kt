package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.player.PlayerLog
import com.ribin.lumenplay.core.library.ServerHealth
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.PlaybackItem
import com.ribin.lumenplay.core.playback.PlaybackRepository
import com.ribin.lumenplay.core.playback.ServerFallback
import com.ribin.lumenplay.core.playback.StreamHttp
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.nav.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import com.ribin.lumenplay.core.net.runSuspendCatching

/**
 * The same title on the other server — found through Home's merge, the title index, then a
 * provider-id search — for the cross-server fallback and for borrowing seek previews.
 * Read-only GETs only.
 */
class OtherCopies(private val graph: AppGraph) {
    /** The same title on a server not in [triedServers]; [current] is the copy that failed (null = not loaded). */
    suspend fun fallback(s: ServerSession, id: String, current: MediaItem?, triedServers: Set<String>): MediaItem? {
        val key = "${Routes.serverKey(s.server)}:$id"
        val known = graph.snapshot.value?.find(key) ?: TitleIndex.find(key)
        val cur = current ?: known?.versions?.firstOrNull { it.key == key } ?: return null
        val sources = graph.sources(graph.serverStore.read())
        val versions = withContext(Dispatchers.IO) { graph.homeRepository.versionsOf(cur, known, sources) }
        // never fall back to a copy on an offline server
        return ServerFallback.pick(cur, ServerHealth.onlineVersions(versions, graph.serverHealth.unavailable.value), triedServers)
    }

    /**
     * The copy being played has no seek previews (e.g. a Jellyfin library without trickplay):
     * borrow them from another server's copy whose running time matches (within 1 %, at
     * least 3 s), so the frames line up. Null when there is none, or when [stillCurrent]
     * says the player moved on meanwhile.
     */
    suspend fun previews(s: ServerSession, r: PlaybackRepository, loaded: PlaybackItem, duration: Long, stillCurrent: () -> Boolean): Thumbnails? {
        val cur = loaded.item
        val key = "${Routes.serverKey(s.server)}:${cur.id}"
        val known = graph.snapshot.value?.find(key) ?: TitleIndex.find(key)
        val servers = graph.serverStore.read()
        val sources = graph.sources(servers)
        val versions = runSuspendCatching { withContext(Dispatchers.IO) { graph.homeRepository.versionsOf(cur, known, sources) } }.getOrNull().orEmpty()
            .let { ServerHealth.onlineVersions(it, graph.serverHealth.unavailable.value) }
        for (v in versions) {
            if (v.server == s.server) continue
            val s2 = servers.sessions.firstOrNull { it.server == v.server } ?: continue
            val other = withContext(Dispatchers.IO) { r.load(s2, v.id) }.getOrNull() ?: continue
            val src2 = other.sources.firstOrNull { it.trickplay != null } ?: continue
            val d2 = src2.durationMs ?: other.item.durationMs ?: continue
            if (duration > 0 && abs(d2 - duration) > maxOf(3_000L, duration / 100)) {
                PlayerLog.i { "seek previews: ${s2.server.kind} copy runs ${d2}ms vs ${duration}ms — not borrowed" }
                continue
            }
            val t = Thumbnails.create(StreamHttp.client(s2, graph.identity()), s2.baseUrl, src2.trickplay, emptyList()) ?: continue
            if (!stillCurrent()) { t.close(); return null } // moved on meanwhile
            PlayerLog.i { "seek previews: borrowed from the ${s2.server.kind} copy" }
            return t
        }
        return null
    }
}
