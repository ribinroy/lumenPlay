package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.text.Normalizer
import kotlin.random.Random

/**
 * The rows that are known of a list as long as the server says: only the pages near the view are held. [ask]
 * fetches a page; its answer comes back by [got] or [lost]. Web port: tv/web/src/music/songs.ts; shared cases
 * for this file: spec/cases/music-songs.json.
 */
class SongPages<T : Any>(val size: Int = PAGE, private val keep: Int = KEEP, private val now: () -> Long = System::currentTimeMillis, private val ask: (page: Int) -> Unit) {
    /** Null = nobody answered yet. */
    var total: Int? = null
        private set
    /** No page came at all. */
    var down = false
        private set
    private val pages = HashMap<Int, List<T>>()
    /** Held pages, the one seen last first. */
    private val seen = ArrayList<Int>()
    private val asked = ArrayList<Int>()
    private val failed = HashMap<Int, Long>()
    private var wanted = emptyList<Int>()

    operator fun get(i: Int): T? = pages[i / size]?.getOrNull(i % size)

    /** Rows [from] until [to] are in view: their pages first, then the one below, then the one above. */
    fun want(from: Int, to: Int) {
        val a = (from / size).coerceAtLeast(0)
        val b = ((to - 1) / size).coerceAtLeast(a)
        wanted = ((a..b) + (b + 1) + (a - 1)).filter { it >= 0 }
        for (p in wanted.asReversed()) if (seen.remove(p)) seen.add(0, p)
        pump()
    }

    fun got(page: Int, items: List<T>, total: Int) {
        asked.remove(page)
        failed.remove(page)
        down = false
        this.total = total
        pages[page] = items
        if (page !in seen) seen.add(0, page)
        for (i in seen.indices.reversed()) {
            if (seen.size <= keep) break
            if (seen[i] !in wanted) pages.remove(seen.removeAt(i))
        }
        pump()
    }

    fun lost(page: Int) {
        asked.remove(page)
        failed[page] = now()
        if (total == null && asked.isEmpty()) down = true
        pump()
    }

    /** Something that failed is wanted still. */
    val waits: Boolean get() = wanted.any { it in failed }

    private fun pump() {
        for (p in wanted) {
            if (asked.size >= AT_ONCE) return
            if (p in pages || p in asked || total?.let { p * size >= it } == true) continue
            if (failed[p]?.let { now() - it < AGAIN_MS } == true) continue
            failed.remove(p)
            asked += p
            ask(p)
        }
    }

    companion object {
        const val PAGE = 100
        private const val KEEP = 30
        private const val AT_ONCE = 2
        const val AGAIN_MS = 5_000L
    }
}

/** How a server sorts titles: without a leading article, case and accents; with the article; by character code. */
enum class TitleSort {
    BARE, PLAIN, RAW;

    private fun key(title: String): String {
        if (this == RAW) return title
        val flat = Normalizer.normalize(MusicMerge.plainName(title), Normalizer.Form.NFD).replace(MARKS, "")
        return if (this == BARE) flat.replace(ARTICLE, "") else flat
    }

    /** [title] stands before every name with [letter]. */
    fun beforeLetter(title: String, letter: String): Boolean = key(title).take(1) < if (this == RAW) letter else letter.lowercase()
    fun before(title: String, other: String): Boolean = key(title) < key(other)

    private companion object {
        val MARKS = Regex("[\u0300-\u036f]")
        val ARTICLE = Regex("^(the|a|an) ")
    }
}

/**
 * Random songs of several lists as if they were one: whose turn it is goes by how many songs each has left,
 * and none comes twice before all were there. A song two servers hold ([MusicMerge.songs]) counts as one.
 */
class SongMix {
    private class Part(val key: String, var total: Int? = null, var used: Int = 0) { val pool = ArrayList<Track>() }

    private var parts = emptyList<Part>()
    private val seen = HashSet<Int>()

    /** The lists there are now; what was played of them stays known. */
    fun shelves(keys: List<MusicRef>) { val was = parts; parts = keys.map { k -> val key = key(k); was.firstOrNull { it.key == key } ?: Part(key) } }

    private fun key(r: MusicRef) = "${r.serverKey}:${r.id}"
    private fun id(t: Track) = key(t.refs[0]).hashCode()
    /** Its names and length, for the copies on other servers. */
    private fun names(t: Track, server: String, step: Int = 0) =
        "${MusicMerge.plainName(t.title)}\n${MusicMerge.plainName(t.artist)}\n${MusicMerge.plainName(t.album)}\n${t.durationMs / SAME_MS + step}\n$server".hashCode()
    private fun server(t: Track) = t.refs[0].serverKey
    private fun copyPlayed(t: Track) = parts.map { it.key.substringBeforeLast(':') }.distinct().any { s -> s != server(t) && (-1..1).any { names(t, s, it) in seen } }

    private fun mark(p: Part, t: Track) {
        if (!seen.add(id(t))) return
        if (parts.size > 1) seen += names(t, server(t))
        p.used++
    }
    private fun of(t: Track): Part? { val own = parts.filter { it.key.startsWith(server(t) + ":") }; return own.firstOrNull { t in it.pool } ?: own.firstOrNull() }

    /** Songs list [i] answered with, and how many it has. How many of them are new. */
    fun offer(i: Int, tracks: List<Track>, total: Int): Int {
        val p = parts[i]
        p.total = total
        val there = p.pool.mapTo(HashSet(), ::id)
        var n = 0
        for (t in tracks) {
            if (id(t) in seen || id(t) in there) continue
            if (copyPlayed(t)) { mark(p, t); continue }
            p.pool += t
            there += id(t)
            n++
        }
        return n
    }

    fun isNew(t: Track): Boolean = id(t) !in seen
    val size: Int get() = parts.sumOf { it.total ?: 0 }
    fun left(i: Int): Int = parts[i].run { total?.minus(used)?.coerceAtLeast(0) ?: 0 }
    /** List [i] was read through and has nothing new. */
    fun through(i: Int) { parts[i].run { used = maxOf(used, total ?: 0) } }
    /** The lists that have to be asked before they can have a turn. */
    fun dry(): List<Int> = parts.indices.filter { parts[it].pool.isEmpty() && (parts[it].total == null || left(it) > 0) }

    /** Up to [n] songs; fewer when the list whose turn it is has nothing ready. */
    fun take(n: Int, rnd: () -> Double = { Random.nextDouble() }): List<Track> {
        val out = ArrayList<Track>()
        while (out.size < n) {
            val left = parts.indices.map(::left)
            val sum = left.sum()
            if (sum == 0) break
            var r = rnd() * sum
            var i = 0
            while (i < left.lastIndex && r >= left[i]) r -= left[i++]
            while (left[i] == 0) i--
            val p = parts[i]
            val t = p.pool.removeFirstOrNull() ?: break
            val twice = copyPlayed(t)
            mark(p, t)
            if (!twice) out += t
        }
        return out
    }

    /** These were taken and not played after all. */
    fun back(tracks: List<Track>) {
        for (t in tracks) { val p = of(t) ?: continue; if (!seen.remove(id(t))) continue; seen -= names(t, server(t)); p.used = (p.used - 1).coerceAtLeast(0) }
    }

    /** These were played or are queued: not again in this round. */
    fun known(tracks: List<Track>) { for (t in tracks) of(t)?.let { mark(it, t) } }

    /** All were played: from the beginning, except [queued]. */
    fun again(queued: List<Track>) { seen.clear(); parts.forEach { it.used = 0; it.pool.clear() }; known(queued) }

    /** What was played, to go on after a restart; null = too much to keep. */
    fun save(): String? = if (seen.size > MAX_KEPT) null else buildJsonObject {
        putJsonArray("used") { parts.forEach { p -> addJsonArray { add(p.key); add(p.used) } } }
        put("seen", seen.joinToString(",") { it.toString(36) })
    }.toString()

    fun load(text: String?) {
        runCatching {
            val o = Js.parseObject(text ?: return)
            val used = o.arr("used").orEmpty().map { it as JsonArray }.map { Part((it[0] as JsonPrimitive).content, used = (it[1] as JsonPrimitive).intOrNull ?: 0) }
            val s = o.str("seen").orEmpty().split(',').filter { it.isNotEmpty() }.map { it.toInt(36) }
            parts = used
            seen += s
        } // (not readable: a new round)
    }

    private companion object {
        const val SAME_MS = 2500L
        const val MAX_KEPT = 60_000
    }
}
