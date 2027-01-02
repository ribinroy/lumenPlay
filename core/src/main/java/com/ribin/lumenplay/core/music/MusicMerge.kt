package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.util.sortedByOnce
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.text.Normalizer
import kotlin.math.abs

/**
 * Both servers' music as one list: an album is shown once only when its name and its artist are the
 * same on both and nothing they both say (year, number of songs) speaks against it; an artist when
 * the name is the same. Anything else stays two entries: never a guess. Playlists are never merged.
 * Web port: tv/web/src/music/merge.ts; shared cases: spec/cases/music-merge.json.
 */
object MusicMerge {
    private const val SAME_MS = 2500L
    private val SINGLE = Regex("[\u2018\u2019\u02bc`]")
    private val DOUBLE = Regex("[\u201c\u201d]")
    private val DASH = Regex("[\u2010-\u2015]")
    private val SPACE = Regex("[\\s\u00a0\ufeff]+")
    private val LEADING = Regex("^[\\s'\"(\\[{.\\-#*!?]+")
    private val ARTICLE = Regex("^(the|a|an) ")

    /** A name for comparing: case, the accents' encoding, quote / dash styles and spacing don't matter; words do. */
    fun plainName(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase()
        .replace(SINGLE, "'").replace(DOUBLE, "\"").replace(DASH, "-").replace(SPACE, " ").trim()

    private val BRACKETS = Regex(" *[(\\[][^()\\[\\]]*[)\\]]")

    /**
     * Is a song that names [album] on the album its server filed it under ([filed])? Only then is that album's
     * cover the song's. No name, or the server's "[Unknown Album]", is no album. One of the two may say more in
     * brackets ("Arrival" / "Arrival (Deluxe)").
     */
    fun onAlbum(album: String, filed: String): Boolean {
        val a = plainName(album)
        val b = plainName(filed)
        if (a.isEmpty() || b.isEmpty() || a == UNKNOWN_ALBUM) return false
        return a == b || a == b.replace(BRACKETS, "").trim() || b == a.replace(BRACKETS, "").trim()
    }
    private const val UNKNOWN_ALBUM = "[unknown album]"

    /** What a list is sorted by: the name without a leading article, as the servers sort. */
    fun sortName(s: String): String = plainName(s).replace(LEADING, "").replace(ARTICLE, "")

    private fun together(a: List<MusicRef>, b: List<MusicRef>) = a.any { x -> b.any { it.kind == x.kind && it.serverId == x.serverId } }

    /** The same album / artist on two servers? */
    fun same(a: MusicItem, b: MusicItem): Boolean {
        if (together(a.refs, b.refs)) return false // two copies on one server are two things there
        val name = plainName(a.title)
        if (name.isEmpty() || name != plainName(b.title)) return false
        if (a is Artist && b is Artist) return true
        if (a !is Album || b !is Album) return false
        val artist = plainName(a.artist)
        if (artist.isEmpty() || artist != plainName(b.artist)) return false
        if (differ(a.year, b.year)) return false
        return !differ(a.tracks, b.tracks)
    }

    private fun differ(a: Int?, b: Int?) = a != null && b != null && a != 0 && b != 0 && a != b

    @Suppress("UNCHECKED_CAST")
    private fun <T : MusicItem> joined(a: T, b: T): T = when (a) {
        is Album -> a.copy(refs = a.refs + b.refs, pic = a.pic ?: b.pic)
        is Artist -> a.copy(refs = a.refs + b.refs, pic = a.pic ?: b.pic)
        else -> a
    } as T

    /** [add] into [into] (order kept): a match gains the other server's copy, the rest are appended. */
    fun <T : MusicItem> into(into: List<T>, add: List<T>): List<T> {
        val out = ArrayList(into)
        val byName = HashMap<String, MutableList<Int>>()
        out.forEachIndexed { i, x -> byName.getOrPut(plainName(x.title)) { ArrayList(1) } += i }
        for (x in add) {
            val near = byName.getOrPut(plainName(x.title)) { ArrayList(1) }
            val hit = near.firstOrNull { same(out[it], x) }
            if (hit != null) out[hit] = joined(out[hit], x) else { near += out.size; out += x }
        }
        return out
    }

    /** A song both servers hold (title, artist, album and length agree) is one entry with two copies. */
    fun songs(add: List<Track>): List<Track> {
        val out = ArrayList<Track>(add.size)
        val by = HashMap<String, MutableList<Int>>()
        for (t in add) {
            val near = by.getOrPut("${plainName(t.title)}\n${plainName(t.artist)}\n${plainName(t.album)}") { ArrayList(1) }
            val hit = near.firstOrNull { abs(out[it].durationMs - t.durationMs) < SAME_MS && !together(out[it].refs, t.refs) }
            if (hit != null) out[hit] = out[hit].let { it.copy(refs = it.refs + t.refs, media = it.media ?: t.media, pic = it.pic ?: t.pic) }
            else { near += out.size; out += t }
        }
        return out
    }

    /**
     * [t]'s copy among the other server's songs of the same album: place, title and length agree, and
     * only one does.
     */
    fun pairOf(t: Track, other: List<Track>): Track? = other.filter { x ->
        plainName(x.title) == plainName(t.title) && x.durationMs > 0 && t.durationMs > 0 && abs(x.durationMs - t.durationMs) < SAME_MS &&
            ((x.index ?: 0) == 0 || (t.index ?: 0) == 0 || (x.index == t.index && (x.disc ?: 1) == (t.disc ?: 1)))
    }.singleOrNull()

    /** The servers' lists taken in turns: each one's best stay near the front. */
    fun <T> inTurns(parts: List<List<T>>): List<T> = (0 until (parts.maxOfOrNull { it.size } ?: 0)).flatMap { i -> parts.mapNotNull { it.getOrNull(i) } }

    /** What "Same title on both servers" prefers comes first; [first] null = as they came. */
    fun ranked(refs: List<MusicRef>, first: ((MusicRef) -> Boolean)?): List<MusicRef> = if (first == null) refs else refs.sortedByDescending(first)
}

/**
 * A long A–Z list read page by page from several servers at once. Only what every server has reached
 * is shown, so a later page never lands above what is already on screen.
 */
class MergedList<T : MusicItem>(private val sources: List<suspend (start: Int, size: Int) -> MusicPage<T>>, private val size: Int = 100) {
    var items: List<T> = emptyList()
        private set
    private var waiting: List<List<T>> = sources.map { emptyList() }
    private var next: List<Int?> = sources.map { 0 }

    /** A server failed to answer: its part is missing. */
    var failed = false
        private set
    /** As many as the servers say they have (two copies count twice). */
    var total = 0
        private set
    val done: Boolean get() = next.all { it == null } && waiting.all { it.isEmpty() }

    /** Read on: one more page from each server that has nothing left waiting. One call at a time. */
    suspend fun more() {
        if (done) return
        val got = coroutineScope {
            sources.mapIndexed { i, read ->
                val at = next[i]
                if (at == null || waiting[i].isNotEmpty()) null
                else async { runSuspendCatching { read(at, size) } }
            }.map { it?.await() }
        }
        val now = waiting.toMutableList()
        val then = next.toMutableList()
        got.forEachIndexed { i, r ->
            if (r == null) return@forEachIndexed
            val at = next[i] ?: 0
            val p = r.getOrNull()
            if (p == null) { then[i] = null; failed = true; return@forEachIndexed }
            if (at == 0) total += p.total ?: 0
            now[i] = p.items.sortedByOnce { MusicMerge.sortName(it.title) }
            then[i] = p.next?.takeIf { it > at }
        }
        next = then
        waiting = now
        take()
    }

    private fun take() {
        // a server with more to come and nothing read: where its names start isn't known yet
        if (waiting.indices.any { next[it] != null && waiting[it].isEmpty() }) return
        // the nearest "last name read" of the servers with more to come
        val upTo = waiting.indices.filter { next[it] != null }.minOfOrNull { MusicMerge.sortName(waiting[it].last().title) }
        val ready = waiting.map { w -> if (upTo == null) w else w.filter { MusicMerge.sortName(it.title) <= upTo } }
        waiting = waiting.mapIndexed { i, w -> w.drop(ready[i].size) }
        // (the list so far may hold a copy that waited for this one)
        items = MusicMerge.into(items, ready.flatten().sortedByOnce { MusicMerge.sortName(it.title) })
    }
}
