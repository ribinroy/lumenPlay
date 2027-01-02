package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.library.LetterJump
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random

/** A list of songs with its server. [label]: what the switch between them calls it. */
data class NamedShelf(val source: MusicSource, val ref: MusicRef, val title: String, val label: String)

/**
 * Keeps an endless queue ([Feed]) filled: the long list of songs goes on behind the song chosen from it, and
 * Shuffle all goes on with random ones. Only some songs ahead are ever queued. It only reads from the servers.
 * Main thread only. Web port: tv/web/src/music/feed.ts.
 */
class SongFeed(
    private val scope: CoroutineScope,
    private val player: MusicPlayer,
    private val sources: () -> List<MusicSource>,
    /** The copy of a server someone prefers ("Same title on both servers"); null = no preference. */
    private val preferred: () -> ((MusicRef) -> Boolean)?,
    private val memory: QueueMemory,
    private val behind: CoroutineContext = Dispatchers.Default,
    private val rnd: () -> Double = { Random.nextDouble() },
) {
    enum class Started { OK, NONE, FAILED, LATE }
    data class Shelves(val list: List<NamedShelf>, val failed: Boolean)
    private class Got(val tracks: List<Track>, val feed: Feed, val place: Int)

    private var mix: SongMix? = null
    private val walked = HashMap<MusicRef, Int>()
    /** Pages read on end without anything new. */
    private val empty = HashMap<MusicRef, Int>()
    private var filling = false
    private var more = false
    private var wait: Job? = null
    /** The list ended here. */
    private var ended: Feed? = null
    private var asked = 0
    private var counted: Pair<List<MusicRef>, MusicRef>? = null
    private val saves = Channel<String?>(Channel.CONFLATED)

    init {
        scope.launch { for (text in saves) withContext(behind) { runSuspendCatching { memory.write(QueueMemory.Part.MIX, text) } } }
        scope.launch { combine(player.queue, player.state) { _, _ -> }.collect { kick() } }
    }

    private fun library(r: MusicRef): SongLibrary? = sources().firstOrNull { it.server.key == r.serverKey }?.library
    private suspend fun read(s: NamedShelf, order: SongOrder?, start: Int, size: Int) = s.source.library!!.songs(s.ref, order, start, size)

    /** Every list of songs there is. A server that fails is left out. */
    suspend fun shelves(): Shelves {
        val from = sources().filter { it.library != null }
        val parts = coroutineScope { from.map { s -> async { runSuspendCatching { s.library!!.shelves() }.getOrNull() } }.awaitAll() }
        return Shelves(from.flatMapIndexed { i, s ->
            val kind = s.server.kind.name.lowercase().replaceFirstChar(Char::uppercase)
            val name = s.server.name.ifBlank { kind }
            val own = if (from.any { it !== s && it.server.name == s.server.name }) "$name ($kind)" else name
            parts[i].orEmpty().map { NamedShelf(s, it.ref, it.title, if (it.title.isEmpty()) own else if (from.size > 1) "$own · ${it.title}" else it.title) }
        }, parts.any { it == null })
    }

    /** The one to show first: the preferred server's, else the one with the most songs. */
    suspend fun best(list: List<NamedShelf>): NamedShelf? {
        val want = preferred()
        val from = (if (want == null) list else list.filter { want(it.ref) }).ifEmpty { list }
        if (from.size < 2) return from.firstOrNull()
        val by = from.map { it.ref }
        if (counted?.first != by) {
            val n = coroutineScope { from.map { s -> async { runSuspendCatching { read(s, SongOrder.TITLE, 0, 1).total }.getOrDefault(-1) } }.awaitAll() }
            counted = by to from[n.indices.maxBy { n[it] }].ref
        }
        return from.firstOrNull { it.ref == counted?.second }
    }

    /** [tracks] of the list, the first standing at [place]; the one at [start] plays, and the list goes on behind them. */
    fun playList(shelf: MusicRef, order: SongOrder, tracks: List<Track>, start: Int, place: Int) {
        asked++
        player.playFed(player.queue.value.loadFed(tracks, start, Feed(false, shelf, order, place + tracks.size), place))
    }

    /** Random songs of everything. [Started.LATE]: something else was started meanwhile. */
    suspend fun shuffleAll(): Started {
        val mine = ++asked
        val before = player.queue.value.entries.map { it.id }
        val from = sources().map { it.server.key }
        fun gone() = mine != asked || player.queue.value.entries.map { it.id } != before || sources().map { it.server.key } != from
        val all = shelves()
        if (gone()) return Started.LATE
        if (all.list.isEmpty()) return if (all.failed) Started.FAILED else Started.NONE
        val m = SongMix()
        m.shelves(all.list.map { it.ref })
        var failed = all.failed
        // starts with what answered: the others get a moment more, and come in later
        val answers = Channel<Boolean>(Channel.UNLIMITED)
        all.list.forEachIndexed { i, s ->
            scope.launch {
                val a = runSuspendCatching { read(s, null, 0, ASK) }.getOrNull()
                if (a == null) failed = true
                answers.trySend(a != null && mine == asked && m.offer(i, a.items, a.total) > 0)
            }
        }
        var open = all.list.size
        while (open > 0) { open--; if (answers.receive()) break }
        if (open > 0) {
            val late = scope.launch { delay(OTHERS_MS); answers.close() }
            while (open > 0 && answers.receiveCatching().isSuccess) open--
            late.cancel()
        }
        if (gone()) return Started.LATE
        val tracks = m.take(FULL, rnd)
        if (tracks.isEmpty()) return if (failed) Started.FAILED else Started.NONE
        mix = m
        walked.clear()
        empty.clear()
        player.playFed(player.queue.value.loadFed(tracks, 0, Feed(true)))
        keep()
        return Started.OK
    }

    private fun keep() { mix?.let { saves.trySend(it.save()) } }

    private fun kick() {
        val q = player.queue.value
        val f = q.feed ?: return
        if (wait?.isActive == true) return
        if (!f.stale && (q.entries.lastIndex - q.at >= LOW || !player.on || (ended === f && q.repeat != Repeat.ALL))) return
        if (filling) { more = true; return }
        filling = true
        scope.launch { fill(f) }
    }

    private suspend fun fill(f: Feed) {
        val q = player.queue.value
        // what the switch of shuffle takes out again was not played
        if (f.stale && !f.mix) mix?.let { m -> m.back(q.entries.drop(q.at + 1).filter { it.fed == -1 }.map { it.track }); keep() }
        val got = runSuspendCatching { if (f.mix) random(f) else list(f) }.getOrNull()
        filling = false
        when {
            player.queue.value.feed !== f -> { if (got != null && f.mix) mix?.back(got.tracks); more = true } // another queue, or switched again
            got == null -> { wait = scope.launch { delay(AGAIN_MS); wait = null; kick() }; return }
            got.tracks.isEmpty() && !f.stale -> ended = f
            else -> {
                if (f.mix) keep()
                val next = player.queue.value.topUp(got.tracks, got.feed, got.place)
                ended = if (got.tracks.isEmpty()) next.feed else null
                player.refill(next)
            }
        }
        if (more) { more = false; kick() }
    }

    private suspend fun list(f: Feed): Got {
        var feed = if (f.next < 0 || f.shelf == null) placeOf(player.track ?: error("gone")).let { (shelf, next) -> f.copy(shelf = shelf, order = SongOrder.TITLE, next = next) } else f
        val lib = library(feed.shelf!!) ?: error("gone")
        var page = lib.songs(feed.shelf, feed.order, feed.next, FULL)
        if (page.items.isEmpty() && feed.next > 0 && player.queue.value.repeat == Repeat.ALL) { feed = feed.copy(next = 0); page = lib.songs(feed.shelf!!, feed.order, 0, FULL) }
        return Got(page.items, feed.copy(next = feed.next + page.items.size), feed.next)
    }

    /** Behind [t] in its server's A–Z; near it, when it isn't where its name says. */
    private suspend fun placeOf(t: Track): Pair<MusicRef, Int> {
        var near: Pair<MusicRef, Int>? = null
        for (s in shelves().list.filter { s -> t.refs.any { it.serverKey == s.ref.serverKey } }) {
            val how = s.source.library!!.sorts()
            val at = LetterJump.startOf({ a, n -> read(s, SongOrder.TITLE, a, n).let { it.items to it.total } }) { x: Track -> how.before(x.title, t.title) }
            val from = (at - 50).coerceAtLeast(0)
            val i = read(s, SongOrder.TITLE, from, 300).items.indexOfFirst { it.refs[0] in t.refs }
            if (i >= 0) return s.ref to from + i + 1
            if (near == null) near = s.ref to at
        }
        return near ?: error("gone")
    }

    private suspend fun random(f: Feed): Got {
        val q = player.queue.value
        val all = shelves().list
        if (all.isEmpty()) error("gone")
        val m = mix ?: SongMix().also { it.load(runSuspendCatching { withContext(behind) { memory.read(QueueMemory.Part.MIX) } }.getOrNull()); mix = it }
        val queued = q.entries.filterIndexed { i, e -> i <= q.at || !f.stale || e.fed == null }.map { it.track }
        m.shelves(all.map { it.ref })
        m.known(queued)
        val want = (FULL - if (f.stale) 0 else q.entries.lastIndex - q.at).coerceAtLeast(1)
        val tracks = ArrayList<Track>()
        var failed = false
        var round = false
        for (turn in 0 until TURNS) {
            tracks += m.take(want - tracks.size, rnd)
            if (tracks.size >= want) break
            val dry = m.dry()
            if (dry.isEmpty()) {
                if (round) break // fewer songs than are queued ahead
                round = true
                m.again(queued.takeLast(minOf(NOT_AGAIN, m.size / 2)) + tracks)
                continue
            }
            val ok = coroutineScope { dry.map { i -> async { runSuspendCatching { refill(m, i, all[i]) }.isSuccess } }.awaitAll() }
            failed = ok.any { !it }
            if (ok.none { it }) break
        }
        if (tracks.isEmpty() && failed) error("away")
        return Got(tracks, f, -1)
    }

    private suspend fun refill(m: SongMix, i: Int, s: NamedShelf) {
        val a = read(s, null, 0, ASK)
        val fresh = m.offer(i, a.items, a.total)
        if (fresh >= 10 || fresh >= m.left(i)) return
        // most was played: random answers bring little new, so the list is read on for what is left
        val pages = ((a.total + WALK - 1) / WALK).coerceAtLeast(1)
        val first = walked[s.ref] ?: (rnd() * pages).toInt()
        val found = ArrayList<Track>()
        var n = 0
        while (n < minOf(pages, WALK_PAGES) && found.size < ASK * 2) { found += read(s, SongOrder.TITLE, (first + n) % pages * WALK, WALK).items.filter(m::isNew); n++ }
        walked[s.ref] = (first + n) % pages
        val got = m.offer(i, PlayQueue.mixed(found, rnd), a.total)
        empty[s.ref] = if (got + fresh > 0) 0 else (empty[s.ref] ?: 0) + n
        if (empty.getValue(s.ref) >= pages) { m.through(i); empty[s.ref] = 0 }
    }

    private companion object {
        /** Fewer songs than this ahead: more are asked for, up to [FULL]. */
        const val LOW = 10
        const val FULL = 30
        const val ASK = 50
        const val AGAIN_MS = 20_000L
        /** Shuffle all starts with the servers that answered, this long after the first. */
        const val OTHERS_MS = 1_500L
        const val WALK = 200
        const val WALK_PAGES = 10
        const val TURNS = 12
        /** Of what was queued, this many don't come again at once in a new round. */
        const val NOT_AGAIN = 30
    }
}
