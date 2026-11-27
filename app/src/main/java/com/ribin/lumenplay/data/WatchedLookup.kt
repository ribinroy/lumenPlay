package com.ribin.lumenplay.data

import android.content.Context
import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/**
 * "Watched on any server counts as watched": Continue Watching / Up Next only carry the copy
 * that is in progress (or next) on ONE server, so whether the same title is already watched
 * on the other server needs a lookup there ([LibrarySource.findSame] — GETs only, Plex is
 * never written to). Only those candidates are looked up, a few at a time, and the answers
 * are cached (in memory + a small file, per servers / profile) so the next Home load and a
 * cold start apply them at once. [found] = other-server copies by the looked-up item's key.
 */
class WatchedLookup(context: Context) {
    private val file = File(context.applicationContext.filesDir, "watched_elsewhere.bin")
    private val lock = Mutex()
    private var loaded = false
    /** "<scope>|<item key>|<server>" → when it was looked up + what was found (lean copies). */
    private val cache = LinkedHashMap<String, Entry>()
    private var scope: String? = null
    private val _found = MutableStateFlow<Map<String, List<MediaItem>>>(emptyMap())
    val found: StateFlow<Map<String, List<MediaItem>>> = _found.asStateFlow()

    private class Entry(val atMs: Long, val found: List<MediaItem>) : Serializable {
        companion object { private const val serialVersionUID = 1L }
    }

    /** Switch to [scopeTag] (servers + profile): publishes what is cached for it (from disk on first use). */
    suspend fun use(scopeTag: String) = lock.withLock {
        ensureLoaded()
        if (scope != scopeTag) { scope = scopeTag; publish() }
    }

    /**
     * Look up the other servers' copies of [titles] (only titles missing a server, with
     * something to search by), at most [PARALLEL] at a time; fresh cache entries are reused.
     * Publishes once when done.
     */
    suspend fun lookUp(scopeTag: String, titles: List<MergedTitle>, sources: List<LibrarySource>) {
        use(scopeTag)
        val now = System.currentTimeMillis()
        val jobs = titles.flatMap { t ->
            val item = t.primary
            sources.filter { s -> t.versions.none { it.server == s.server } && searchable(item, s.server.kind) }
                .map { s -> Triple(key(scopeTag, item.key, s), item, s) }
        }.distinctBy { it.first }
        val todo = lock.withLock { jobs.filter { (k) -> cache[k]?.let { now - it.atMs > TTL_MS } ?: true } }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "${titles.size} candidates, ${jobs.size} lookups, ${todo.size} to do")
        if (todo.isEmpty()) return
        val gate = Semaphore(PARALLEL)
        val results = coroutineScope {
            todo.map { (k, item, s) ->
                async {
                    gate.withPermit {
                        val r = withTimeoutOrNull(CALL_TIMEOUT_MS) { s.findSame(item) }
                        // a failure is not cached (retried on the next load)
                        r?.getOrNull()?.let { k to Entry(System.currentTimeMillis(), it.filter { f -> f.key != item.key }.map(::lean)) }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "looked up ${todo.size}: " + results.joinToString { (k, e) ->
            k.substringAfter('|') + "=" + e.found.joinToString("/") { "${it.server.kind}${if (it.played) ":played" else ""}" }
        })
        lock.withLock {
            results.forEach { (k, e) -> cache.remove(k); cache[k] = e }
            while (cache.size > CAPACITY) cache.remove(cache.keys.first())
            if (scope == scopeTag) publish()
        }
        save()
    }

    private fun publish() {
        val prefix = "$scope|"
        val out = HashMap<String, MutableList<MediaItem>>()
        cache.forEach { (k, e) ->
            if (!k.startsWith(prefix) || e.found.isEmpty()) return@forEach
            val itemKey = k.removePrefix(prefix).substringBeforeLast('|')
            out.getOrPut(itemKey) { ArrayList() } += e.found
        }
        _found.value = out
    }

    private fun searchable(item: MediaItem, on: ServerKind): Boolean = when (item.type) {
        // Jellyfin searches by provider id; Plex by title (confirmed by ids / title + year)
        MediaType.MOVIE, MediaType.SERIES -> !item.ids.isEmpty || (on == ServerKind.PLEX && item.year != null)
        MediaType.EPISODE -> if (on == ServerKind.JELLYFIN) !item.ids.isEmpty
            else item.seriesTitle != null && item.seasonNumber != null && item.episodeNumber != null
        else -> false
    }

    private fun key(scopeTag: String, itemKey: String, s: LibrarySource) = "$scopeTag|$itemKey|${s.server.kind}:${s.server.id}"

    private fun lean(i: MediaItem) = i.copy(people = emptyList(), versions = emptyList(), overview = null, genres = emptyList())

    @Suppress("UNCHECKED_CAST")
    private suspend fun ensureLoaded() {
        if (loaded) return
        val disk = withContext(Dispatchers.IO) {
            runCatching {
                if (!file.exists()) return@runCatching null
                ObjectInputStream(file.inputStream().buffered()).use { input ->
                    if (input.readInt() != FORMAT) null else input.readObject() as? Map<String, Entry>
                }
            }.getOrNull()
        }
        disk?.forEach { (k, e) -> cache.putIfAbsent(k, e) }
        loaded = true
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "cache: ${disk?.size ?: 0} from disk")
    }

    private suspend fun save() {
        val copy = lock.withLock { LinkedHashMap(cache) }
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(file.parentFile, file.name + ".tmp")
                ObjectOutputStream(tmp.outputStream().buffered()).use { out -> out.writeInt(FORMAT); out.writeObject(copy) }
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            }
        }
    }

    private companion object {
        const val TAG = "LumenWatched"
        const val FORMAT = 1
        const val PARALLEL = 3
        const val CALL_TIMEOUT_MS = 10_000L
        /** A copy's watched state may change on the other server: look again after this. */
        const val TTL_MS = 10 * 60_000L
        const val CAPACITY = 400
    }
}
