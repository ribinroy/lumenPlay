package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeRowKeys
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.WatchlistEntry
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerSession
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap

/** A title the Kids profile doesn't show was asked for (Details, the player, casting). */
class KidsBlockedException : Exception(KidsCopy.BLOCKED)

/**
 * The Kids filter with what it has learned while Kids is on: shows' ratings (episodes and
 * seasons without their own inherit them) and the trailers of allowed titles (a trailer is its
 * own unrated item on the servers). One per activation; every source and the player share it.
 */
class KidsGate(val filter: KidsFilter) {
    private val showRatings = ConcurrentHashMap<String, String>()
    private val trailers: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Collection key → has at least one allowed title. */
    internal val collections = ConcurrentHashMap<String, Boolean>()

    /**
     * [items] that may be shown, an inherited rating written into the item (so caches, the
     * resume memory and the last-line checks need no lookup). [show]: a show of the same
     * server by id; null = couldn't be read → the episode counts as unrated.
     */
    suspend fun allowed(items: List<MediaItem>, show: suspend (String) -> MediaItem?): List<MediaItem> {
        if (items.isEmpty()) return items
        learn(items.filter { KidsFilter.inherits(it) }.mapNotNull { i -> i.seriesId?.let { showKey(i, it) to it } }, show)
        return items.mapNotNull { i -> inherit(i).takeIf(::allows)?.let(::clean) }
    }

    /**
     * Show cards folded from a new episode / season carry THAT rating: replaced by the show's
     * own, read from the server (unknown when it can't be).
     */
    suspend fun withShowRatings(items: List<MediaItem>, show: suspend (String) -> MediaItem?): List<MediaItem> {
        learn(items.filter { it.type == MediaType.SERIES }.map { showKey(it, it.id) to it.id }, show)
        return items.map { if (it.type == MediaType.SERIES) it.copy(contentRating = showRatings[showKey(it, it.id)]) else it }
    }

    private suspend fun learn(shows: List<Pair<String, String>>, show: suspend (String) -> MediaItem?) {
        val unknown = shows.distinctBy { it.first }.filter { !showRatings.containsKey(it.first) }
        if (unknown.isEmpty()) return
        coroutineScope {
            val slots = Semaphore(PARALLEL)
            unknown.map { (key, id) ->
                async { slots.withPermit { show(id)?.let { showRatings[key] = it.contentRating.orEmpty() } } }
            }.awaitAll()
        }
    }

    suspend fun allowed(item: MediaItem, show: suspend (String) -> MediaItem?): MediaItem? = allowed(listOf(item), show).firstOrNull()

    /** The last-line check without any lookup: by the rating [item] carries (or its known show's), or a vouched trailer. */
    fun allows(item: MediaItem): Boolean = when {
        // a channel shows whatever comes next: no Live TV in Kids ([KidsManager.liveTv])
        item.type == MediaType.CHANNEL -> false
        item.fromRequests -> false // whatever its rating: Kids has no requests
        item.key in trailers -> true
        // a collection has no say of its own: KidsLibrarySource looks inside; here a known rating still counts
        item.type == MediaType.COLLECTION -> collections[item.key] == true && (KidsRating.minAge(item.contentRating) ?: 0) <= filter.maxAge
        else -> filter.allows(inherit(item))
    }

    /** A merged title with only the copies that may be shown; null = none. */
    fun title(t: MergedTitle): MergedTitle? {
        val v = t.versions.filter(::allows)
        return if (v.isEmpty()) null else if (v.size == t.versions.size && allows(t.primary)) t
        else t.copy(primary = t.primary.takeIf(::allows) ?: v.first(), versions = v)
    }

    /** Home rows from somewhere other than a source: the saved Home, the local resume memory. [pending] rows stay (skeletons). */
    fun home(s: HomeSnapshot, pending: Set<String> = emptySet()): HomeSnapshot = s.copy(
        // (a request row goes even while it loads: no skeleton of it either)
        rows = s.rows.filter { !HomeRowKeys.isRequests(it.key) }.mapNotNull { r ->
            if (r.kind == HomeRowKind.ON_NOW) return@mapNotNull null
            val items = r.items.mapNotNull(::title)
            if (items.isEmpty() && r.key !in pending) null else if (items == r.items) r else r.copy(items = items)
        },
    )

    fun allowsEntry(e: WatchlistEntry) = filter.allows(e.item)

    fun vouchTrailer(of: MediaItem, id: String) { trailers += "${of.server.kind}:${of.server.id}:$id" }

    private fun inherit(i: MediaItem): MediaItem {
        if (!KidsFilter.inherits(i)) return i
        val rating = i.seriesId?.let { showRatings[showKey(i, it)] }
        return if (rating.isNullOrBlank()) i else i.copy(contentRating = rating)
    }

    /** YouTube trailers open outside the filter (YouTube suggests more): not offered in Kids. */
    private fun clean(i: MediaItem) = if (i.remoteTrailerYoutubeIds.isEmpty()) i else i.copy(remoteTrailerYoutubeIds = emptyList())

    private fun showKey(i: MediaItem, id: String) = "${i.server.kind}:${i.server.id}:$id"

    private companion object {
        const val PARALLEL = 4
    }
}

/** What the player and casting ask before anything is played ([com.ribin.lumenplay.core.playback.PlaybackRepository]). */
interface TitleGuard {
    /** [items] of [session]'s server that may be played. */
    suspend fun allowed(session: ServerSession, items: List<MediaItem>): List<MediaItem>
}
