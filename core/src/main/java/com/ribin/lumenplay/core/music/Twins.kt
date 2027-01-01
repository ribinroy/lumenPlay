package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The other server's copies. A list comes from one server, so what plays starts at once; the same album
 * on the others is looked up behind it, and its songs' copies there are noted in [copies]: then they
 * have a heart, and the preferred server can play them. Only what surely is the same is joined
 * ([MusicMerge.same], [MusicMerge.pairOf]). Web port: tv/web/src/music/twins.ts.
 *
 * One thread only (the app's main one).
 */
class Twins(private val scope: CoroutineScope, private val sources: () -> List<MusicSource>, private val clock: () -> Long = System::currentTimeMillis) {
    /** By a copy's key: the copies on other servers found for it. */
    private val _copies = MutableStateFlow<Map<String, List<MusicRef>>>(emptyMap())
    val copies: StateFlow<Map<String, List<MusicRef>>> = _copies.asStateFlow()

    /** Albums known to be on several servers, by each copy. */
    private val known = HashMap<String, List<MusicRef>>()
    /** By an album: its songs on the other servers. */
    private val done = HashMap<String, List<List<Track>>>()
    private val waiting = HashMap<String, MutableList<Track>>()
    private val failed = HashMap<String, Long>()
    private val line = ArrayDeque<MusicRef>()
    private var jobs = HashSet<Job>()

    /** All of [refs]' copies, the found ones behind. */
    fun all(refs: List<MusicRef>): List<MusicRef> = with(_copies.value, refs)

    /** Other servers, other users: all of it anew. */
    fun forget() {
        jobs.forEach { it.cancel() }
        jobs = HashSet()
        known.clear(); done.clear(); waiting.clear(); failed.clear(); line.clear()
        _copies.value = emptyMap()
    }

    /** [m] is on several servers, as the lists already found. */
    fun know(m: MusicItem) { if (m is Album && m.refs.size > 1) m.refs.forEach { known[it.key] = m.refs } }

    /** [t] gets its other copies, now if they are known, else when they are. [first]: before all that wait. */
    fun want(t: Track?, first: Boolean = false) {
        val from = t?.albumRef ?: return
        val have = all(t.refs)
        if (sources().all { s -> have.any { it.serverKey == s.server.key } }) return
        done[from.key]?.let { lists -> match(listOf(t), lists); return }
        if (failed[from.key]?.let { clock() - it < AGAIN_MS } == true) return
        val wait = waiting[from.key]
        if (wait == null) { waiting[from.key] = mutableListOf(t); if (first) line.addFirst(from) else line.addLast(from) }
        else {
            if (wait.none { it.refs == t.refs }) wait += t
            if (first && line.remove(from)) line.addFirst(from)
        }
        pump()
    }

    private fun match(tracks: List<Track>, lists: List<List<Track>>) {
        val add = HashMap<String, List<MusicRef>>()
        for (t in tracks) for (l in lists) {
            val x = MusicMerge.pairOf(t, l) ?: continue
            join(t.refs, x.refs, add)
        }
        if (add.isNotEmpty()) _copies.value += add
    }

    private fun join(mine: List<MusicRef>, theirs: List<MusicRef>, into: HashMap<String, List<MusicRef>>) {
        val have = with(_copies.value + into, mine)
        val fresh = theirs.filter { r -> have.none { it.serverKey == r.serverKey } }
        if (fresh.isNotEmpty()) mine.forEach { r -> into[r.key] = (into[r.key] ?: _copies.value[r.key]).orEmpty() + fresh }
    }

    private fun pump() {
        while (jobs.size < AT_ONCE && line.isNotEmpty()) {
            val ref = line.removeFirst()
            lateinit var job: Job
            job = scope.launch(start = CoroutineStart.LAZY) {
                runSuspendCatching { songsOf(ref) }.onSuccess { lists ->
                    if (done.size >= KEEP) done.clear()
                    done[ref.key] = lists
                    match(waiting[ref.key].orEmpty(), lists)
                }.onFailure { failed[ref.key] = clock() }
                waiting.remove(ref.key)
                jobs.remove(job)
                pump()
            }
            jobs += job
            job.start()
        }
    }

    private fun source(r: MusicRef) = sources().firstOrNull { it.server.key == r.serverKey }

    private suspend fun songsOf(ref: MusicRef): List<List<Track>> {
        val refs = known[ref.key] ?: (source(ref)?.find(MusicType.ALBUM, ref) as? Album)?.let { it.refs + elsewhere(it) }.orEmpty()
        return coroutineScope { refs.filter { it.serverKey != ref.serverKey }.map { r -> async { source(r)?.albumTracks(r).orEmpty() } }.awaitAll() }
    }

    /** [m]'s copies on the servers it isn't from: one that is the same, and no second. */
    private suspend fun elsewhere(m: MusicItem): List<MusicRef> = coroutineScope {
        sources().filter { s -> m.refs.none { it.serverKey == s.server.key } }.map { s ->
            async {
                val hits = s.search(m.title, 20).let { if (m is Album) it.albums else it.artists }
                hits.filter { MusicMerge.same(m, it) }.singleOrNull()?.refs.orEmpty()
            }
        }.awaitAll().flatten()
    }

    /** [m] (an album or artist opened by itself) gets its copies on the other servers. */
    suspend fun find(m: MusicItem) {
        if (m is Playlist) return
        val more = runSuspendCatching { elsewhere(m) }.getOrNull().orEmpty()
        if (more.isEmpty()) return
        val add = HashMap<String, List<MusicRef>>()
        join(m.refs, more, add)
        if (add.isNotEmpty()) _copies.value += add
        if (m is Album) know(m.copy(refs = all(m.refs)))
    }

    companion object {
        private const val AT_ONCE = 2
        private const val AGAIN_MS = 30_000L
        /** Albums' song lists kept at most. */
        private const val KEEP = 60

        fun with(copies: Map<String, List<MusicRef>>, refs: List<MusicRef>): List<MusicRef> {
            if (copies.isEmpty()) return refs
            val more = refs.flatMap { copies[it.key].orEmpty() }.distinct().filter { r -> refs.none { it.serverKey == r.serverKey } }
            return if (more.isEmpty()) refs else refs + more
        }
    }
}
