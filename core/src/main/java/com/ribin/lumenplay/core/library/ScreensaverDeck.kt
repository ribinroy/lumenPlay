package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import kotlin.math.floor
import kotlin.random.Random

/**
 * Which title the screensaver shows next, out of the whole library, without ever holding it: each
 * movie / show library keeps a small pool of titles its server picked at random ([add]), and
 * [next] picks a library in proportion to how many titles it can show, then one from its pool —
 * so every title has the same chance, whichever library or server it is in. A title that was
 * shown waits until three quarters of its library has been on, and a third of everything (at most
 * [MAX_SHOWN] titles are remembered); the same title on another server or in another library
 * ([TitleIdentity]) waits with it. When all there is was on, the ones shown longest ago come again.
 * Titles without a backdrop are skipped.
 *
 * Pure and bound to the web port (screensaverDeck.ts) by spec/cases/screensaver.json. Not
 * thread-safe: [ScreensaverFeed] uses it from one thread.
 */
class ScreensaverDeck(private val random: () -> Double = { Random.nextDouble() }) {

    private class Lib {
        /** Titles that can be shown: exact for a [whole] library, else estimated from what came back. */
        var size = 0
        var total = 0
        var scanned = 0L
        var usable = 0L
        /** One answer held all of it: nothing more to ask for, the pool is kept. */
        var whole = false
        var pool: MutableList<ScreensaverSlide> = mutableListOf()
        /** The last batch had nothing that wasn't on already. */
        var dry = false
        var ask = true
        var askAt = 0
    }

    private class Shown(val lib: String, val item: MediaItem, val keys: List<String>, val at: Int)

    private val libs = LinkedHashMap<String, Lib>()
    private val shown = ArrayDeque<Shown>()
    private val shownBy = HashMap<String, MutableList<Shown>>()
    private var turns = 0

    /** The libraries to draw from: new ones start empty, the others' pools go. */
    fun libraries(keys: Collection<String>) {
        libs.keys.retainAll(keys.toSet())
        keys.forEach { libs.getOrPut(it) { Lib() } }
    }

    /** Titles the server says [library] has (0 = not asked yet). */
    fun total(library: String): Int = libs[library]?.total ?: 0

    /** The libraries to ask for another random batch now. */
    fun needs(): List<String> = libs.filter { (_, l) ->
        l.ask || !l.whole && turns >= l.askAt && l.pool.count { !isShown(it.item) } <= LOW
    }.keys.toList()

    /** Ask every library again (new titles may have come). */
    fun refresh() = libs.values.forEach { it.ask = true }

    /**
     * A random batch of [library]: [items] are what may be shown of the [scanned] titles the
     * server sent, of [total] in the library (Kids: the filter took some out).
     */
    fun add(library: String, items: List<MediaItem>, scanned: Int, total: Int) {
        val l = libs[library] ?: return
        val slides = items.distinctBy { it.key }.mapNotNull { ScreensaverPlaylist.slideOf(MergedTitle(light(it))) }
        l.ask = false
        l.total = total
        l.whole = scanned >= total
        if (l.whole) {
            l.size = slides.size
            l.pool = slides.toMutableList()
            return
        }
        l.scanned += scanned
        l.usable += slides.size
        l.size = if (l.scanned == 0L) 0 else floor(total.toDouble() * l.usable / l.scanned + 0.5).toInt()
        // hardly anything new in a full batch: nearly all was on (other libraries have the same
        // titles), so the ones shown longest ago may come again before the pools run dry
        if (slides.size >= BATCH / 2 && slides.count { !isShown(it.item) } <= 1) repeat((shown.size + 7) / 8) { forget(0) }
        l.pool.removeAll { isShown(it.item) }
        val held = l.pool.mapTo(HashSet()) { it.key }
        val fresh = slides.filter { it.key !in held && !isShown(it.item) }.take((MAX_POOL - l.pool.size).coerceAtLeast(0))
        l.pool += fresh
        l.dry = slides.isNotEmpty() && l.pool.isEmpty()
        // (nothing new although titles are left: bad luck, asked again soon)
        l.askAt = turns + if (fresh.isEmpty() && shown.count { it.lib == library } >= l.size) RETRY_TURNS else ASK_TURNS
    }

    /** [library] didn't answer: asked again a few slides later. */
    fun failed(library: String) {
        val l = libs[library] ?: return
        l.ask = false
        l.whole = false
        l.dry = false
        l.askAt = turns + RETRY_TURNS
    }

    /** The next slide; null = nothing at hand (not asked yet, or no server answers). */
    fun next(): ScreensaverSlide? {
        turns++
        draw()?.let { return it }
        // everything there is was on (copies of one title in several libraries count for each):
        // the titles shown longest ago may come again
        val some = libs.values.filter { it.size > 0 }
        if (some.isEmpty() || !some.all { it.whole || it.dry }) return null
        while (shown.isNotEmpty()) {
            repeat((shown.size + 3) / 4) { forget(0) }
            some.forEach { it.askAt = turns }
            draw()?.let { return it }
            if (some.any { !it.whole }) break // the next batch has them
        }
        return null
    }

    private fun draw(): ScreensaverSlide? {
        val open = libs.mapNotNull { (key, l) ->
            l.pool.filter { !isShown(it.item) }.takeIf { it.isNotEmpty() }?.let { Triple(key, l, it) }
        }
        if (open.isEmpty()) return null
        var at = random() * open.sumOf { weight(it.second) }
        val (key, lib, slides) = open.firstOrNull { o -> at -= weight(o.second); at < 0 } ?: open.last()
        val slide = slides[(random() * slides.size).toInt().coerceIn(slides.indices)]
        if (!lib.whole) lib.pool.remove(slide)
        remember(key, slide.item)
        return slide
    }

    private fun weight(l: Lib) = l.size.coerceAtLeast(1)

    /** A slide that came from elsewhere (Home's rows) was on: not again soon. */
    fun noteShown(slide: ScreensaverSlide) {
        val i = slide.item
        // an episode's slide is its show's
        remember("", if (i.type == MediaType.EPISODE && i.seriesId != null)
            i.copy(id = i.seriesId, type = MediaType.SERIES, title = i.seriesTitle.orEmpty(), year = null, ids = ExternalIds()) else i)
    }

    private fun remember(lib: String, item: MediaItem) {
        val s = Shown(lib, item, keysOf(item), turns)
        shown += s
        s.keys.forEach { shownBy.getOrPut(it) { mutableListOf() } += s }
        // a title may come again once most of its library was on since, and a good part of everything
        // (a small library's few titles would else come close together now and then)
        val before = turns - libs.values.sumOf { it.size } / ALL_SHARE
        (libs.keys + "").forEach { key ->
            var over = shown.count { it.lib == key } - if (key.isEmpty()) HOME_SHOWN else libs.getValue(key).size * SHOWN_SHARE_NUM / SHOWN_SHARE_DEN
            var i = 0
            while (over > 0 && i < shown.size && shown[i].at <= before) if (shown[i].lib == key) { forget(i); over-- } else i++
        }
        while (shown.size > MAX_SHOWN) forget(0)
    }

    private fun forget(index: Int) {
        val s = shown.removeAt(index)
        s.keys.forEach { k -> shownBy[k]?.let { l -> l.remove(s); if (l.isEmpty()) shownBy.remove(k) } }
    }

    private fun isShown(item: MediaItem): Boolean =
        keysOf(item).any { k -> shownBy[k]?.any { TitleIdentity.sameWithinServer(it.item, item) } == true }

    private fun keysOf(i: MediaItem): List<String> = listOfNotNull(i.key, TitleIdentity.titleYearKey(i)) + TitleIdentity.idKeys(i)

    /** What a slide needs: pools and the memory of shown titles stay small. */
    private fun light(i: MediaItem) = i.copy(overview = null, genres = emptyList(), versions = emptyList(), people = emptyList(), poster = null)

    companion object {
        /** Titles asked of a library at a time. */
        const val BATCH = 24
        /** A pool this small is topped up (over a minute ahead, also when a batch brings little new). */
        const val LOW = 8
        /** The most titles a pool holds (Kids asks for more per batch; a [Lib.whole] library is one batch). */
        const val MAX_POOL = 60
        /** Share of a library that is on before one of its titles may come again: 3/4. */
        const val SHOWN_SHARE_NUM = 3
        const val SHOWN_SHARE_DEN = 4
        /** And the slides since: a third of all titles. */
        const val ALL_SHARE = 3
        /** Titles remembered from Home's rows. */
        const val HOME_SHOWN = 30
        /** Titles remembered as shown, all libraries together. */
        const val MAX_SHOWN = 1_500
        /** Slides between two asks of one library; after no answer, or when nothing new is left. */
        const val ASK_TURNS = 3
        const val RETRY_TURNS = 20
    }
}
