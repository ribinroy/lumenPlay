package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * Fills the [ScreensaverDeck] from the servers: a small random batch per movie / show library
 * ([LibrarySource.randomItems]), the next one shortly before the last runs out. Kept for the
 * session, so the screensaver goes on where it stopped and doesn't repeat itself. Use from one
 * thread (the UI's); the web port is screensaverFeed.ts.
 */
class ScreensaverFeed(
    private val random: () -> Double = { Random.nextDouble() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Listed(val libraries: List<Library>, val at: Long)

    private var tag: Any? = null
    /** The servers that may be shown ([use]). */
    private var open = emptySet<String>()
    private var deck = ScreensaverDeck(random)
    private val listed = HashMap<String, Listed>()
    /** When a server last failed to list its libraries. */
    private val failedAt = HashMap<String, Long>()
    private var refill: Job? = null

    /**
     * Who is watching, on which servers, with which Kids filter: anything else than last time
     * drops every title held. [sources]: the servers that may be shown now; another one's titles go.
     */
    fun use(tag: Any, sources: List<LibrarySource>) {
        if (tag != this.tag) {
            this.tag = tag
            refill?.cancel()
            refill = null
            deck = ScreensaverDeck(random)
            listed.clear()
            failedAt.clear()
        }
        open = sources.map { it.server.key }.toSet()
        if (listed.keys.retainAll(open)) deck.libraries(keys())
    }

    private fun keyOf(l: Library) = "${l.server.key}/${l.id}"
    private fun keys() = listed.values.flatMap { l -> l.libraries.map(::keyOf) }

    /** The servers whose libraries aren't known, or not since a while. */
    private fun unlisted(sources: List<LibrarySource>) = sources.filter { s ->
        if (s.server.key !in open) return@filter false
        val at = listed[s.server.key]?.at
        (at == null || clock() - at >= LIST_TTL_MS) && clock() - (failedAt[s.server.key] ?: -LIST_RETRY_MS) >= LIST_RETRY_MS
    }

    /** Ask for what is running out, in [scope] (one round at a time). */
    fun fill(scope: CoroutineScope, sources: List<LibrarySource>) {
        if (refill?.isActive == true || (unlisted(sources).isEmpty() && deck.needs().isEmpty())) return
        refill = scope.launch { round(sources, deck) }
    }

    /** The round under way, if any, is waited for (at most [timeoutMs]). */
    suspend fun settle(timeoutMs: Long) { withTimeoutOrNull(timeoutMs) { refill?.join() } }

    /** Another [use] meanwhile: [into] is no longer the deck, its answers go nowhere. */
    private suspend fun round(sources: List<LibrarySource>, into: ScreensaverDeck) = coroutineScope {
        unlisted(sources).map { s ->
            async { s to s.libraries().getOrNull() }
        }.awaitAll().forEach { (s, libraries) ->
            if (into !== deck || s.server.key !in open) return@forEach
            if (libraries == null) { failedAt[s.server.key] = clock(); return@forEach }
            val again = listed.containsKey(s.server.key)
            listed[s.server.key] = Listed(libraries.filter { it.kind == LibraryKind.MOVIES || it.kind == LibraryKind.SHOWS }, clock())
            into.libraries(keys())
            if (again) into.refresh()
        }
        val libraries = listed.values.flatMap { it.libraries }.associateBy(::keyOf)
        val slots = Semaphore(PARALLEL)
        into.needs().mapNotNull { key ->
            val lib = libraries[key] ?: return@mapNotNull null
            val source = sources.firstOrNull { it.server.key == lib.server.key } ?: return@mapNotNull null
            async {
                slots.withPermit {
                    val room = into.total(key) - ScreensaverDeck.BATCH
                    val start = if (room > 0) (random() * (room + 1)).toInt().coerceIn(0, room) else 0
                    val page = source.randomItems(lib, ScreensaverDeck.BATCH, start).getOrNull()
                    if (page == null) into.failed(key) else into.add(key, page.items, page.scanned, page.total)
                }
            }
        }.awaitAll()
        Unit
    }

    fun next(): ScreensaverSlide? = deck.next()
    fun noteShown(slide: ScreensaverSlide) = deck.noteShown(slide)

    private companion object {
        /** A server's libraries (and the small ones' titles) are read again after this. */
        const val LIST_TTL_MS = 30 * 60_000L
        const val LIST_RETRY_MS = 60_000L
        /** Batches in flight at once (a light stick). */
        const val PARALLEL = 3
    }
}

/**
 * One run of the screensaver: its slides in order. The first comes at once — from what the
 * [feed] still holds, else from Home's rows ([home]); after that the whole library, with Home's
 * rows only while no server answers.
 */
class ScreensaverSlides(
    private val feed: ScreensaverFeed,
    private val scope: CoroutineScope,
    /** Read before every slide: who is watching ([ScreensaverFeed.use]) and the servers shown now. */
    private val now: suspend () -> Now,
    private val home: (Now) -> List<ScreensaverSlide>,
    private val random: () -> Double = { Random.nextDouble() },
) {
    class Now(val tag: Any, val sources: List<LibrarySource>)
    private class Drawn(val slide: ScreensaverSlide, val tag: Any)

    private var ahead: Drawn? = null
    private var first = true
    private var homeAt = -1

    /** The next slide; null = nothing to show right now. */
    suspend fun next(): ScreensaverSlide? {
        val n = now()
        val a = ahead
        ahead = null
        // (drawn before a switch of profile / servers: not shown)
        if (a != null && a.tag == n.tag && n.sources.any { it.server.key == a.slide.item.server.key }) return a.slide
        return draw(n)
    }

    /** The slide [next] will give (its logo can load early). */
    suspend fun peek(): ScreensaverSlide? {
        ahead?.let { return it.slide }
        val n = now()
        return draw(n)?.also { ahead = Drawn(it, n.tag) }
    }

    private suspend fun draw(n: Now): ScreensaverSlide? {
        feed.use(n.tag, n.sources)
        feed.fill(scope, n.sources)
        feed.next()?.let { first = false; return it }
        if (first) { first = false; homeSlide(n)?.let { return it } }
        feed.settle(SETTLE_MS)
        // (the profile or the servers changed while it waited)
        return if (now().tag == n.tag) feed.next() ?: homeSlide(n) else null
    }

    private fun homeSlide(n: Now): ScreensaverSlide? {
        val list = home(n)
        if (list.isEmpty()) return null
        homeAt = if (homeAt < 0) (random() * list.size).toInt() else homeAt + 1 // somewhere else each time
        return list[homeAt % list.size].also(feed::noteShown)
    }

    private companion object {
        /** The longest a slide waits for the first batch (the one before it is on meanwhile). */
        const val SETTLE_MS = 6_000L
    }
}
