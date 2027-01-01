package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.library.BrowseQuery
import com.ribin.lumenplay.core.library.LetterJump
import com.ribin.lumenplay.core.library.LibraryFilters
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.RowSort
import com.ribin.lumenplay.core.library.SearchHits
import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.library.WatchedEdit
import com.ribin.lumenplay.core.library.Watching
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Page
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerCapabilities
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.ServerSession
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay

/**
 * Debug demo mode: one fake server answering from [DemoCatalog] in memory. No network, no
 * disk. [latencyMs] (first Home load only, see [DemoMode]) keeps the skeletons on screen.
 */
internal class DemoSource(
    override val session: ServerSession,
    /** Settings → Servers "Use favorites" for this fake server. */
    private val favoritesOn: Boolean = true,
    private val latencyMs: () -> Long,
) : LibrarySource {
    override val server: Server get() = session.server
    override val capabilities = ServerCapabilities.READ_ONLY.copy(favorites = favoritesOn)
    private val data = DemoCatalog.data.getValue(server.kind)

    private suspend fun <T> answer(v: () -> T): Result<T> {
        val wait = latencyMs()
        delay(if (wait > 0) wait else 40L)
        return Result.success(v())
    }

    override suspend fun libraries() = answer { DemoCatalog.libraries.getValue(server.kind) }

    override suspend fun watching() = answer {
        Watching(data.continueWatching.map(::w).filter { !it.played }, data.upNext.map(::w).filter { !it.played })
    }

    override suspend fun recentlyAdded(limit: Int) = answer {
        data.all.sortedByDescending { it.addedAtMs ?: 0L }.take(limit).map(::w)
    }

    private fun itemsOf(library: Library): List<MediaItem> = when (library.kind) {
        LibraryKind.MOVIES -> data.movies
        LibraryKind.SHOWS -> data.shows
        else -> data.all
    }

    override suspend fun libraryItems(library: Library, sort: RowSort, limit: Int) = answer {
        itemsOf(library).sortedByDescending {
            if (sort == RowSort.NEWEST_ADDED) it.addedAtMs ?: 0L else (it.year ?: 0).toLong()
        }.take(limit).map(::w)
    }

    override suspend fun randomItems(library: Library, size: Int, start: Int) = answer {
        itemsOf(library).let { Page(it.shuffled().take(size), 0, it.size) }
    }

    /**
     * A title as its server would answer: with the Continue Watching resume point (as on the web
     * demo), so Details shows its progress, Resume and Play from start.
     */
    override suspend fun details(id: String): Result<MediaItem> {
        val item = data.byId[id] ?: data.byId[id.substringBeforeLast("-x")]?.let { of -> DemoCatalog.extras(of).firstOrNull { it.item.id == id }?.item } ?: return Result.failure(NoSuchElementException(id))
        return answer { w(resumed(item)) }
    }

    override suspend fun files(items: List<MediaItem>) = answer { items.mapNotNull { i -> (data.byId[i.id] ?: data.episodes.values.flatten().firstOrNull { it.id == i.id })?.let(::w) } }

    override suspend fun children(parentId: String) = answer {
        (data.seasons[parentId] ?: data.episodes[parentId].orEmpty()).map { w(resumed(it)) }
    }

    override val knowsMissing: Boolean get() = server.kind != ServerKind.PLEX

    override suspend fun missingEpisodes(seasonId: String) = answer { DemoCatalog.missingEpisodes(server.kind, seasonId) }

    private fun resumed(item: MediaItem): MediaItem {
        val cw = data.continueWatching.firstOrNull { it.id == item.id } ?: return item
        return item.copy(resumePositionMs = cw.resumePositionMs, lastPlayedAtMs = cw.lastPlayedAtMs)
    }

    override suspend fun findSame(item: MediaItem, series: MediaItem?) = answer {
        if (item.ids.isEmpty) emptyList() else data.all.filter { TitleIdentity.idsMatch(it, item) }
    }

    override suspend fun onNow() = answer {
        val now = System.currentTimeMillis()
        if (DemoLive.on(server)) DemoLive.onNow(server, now).map { it.toItem(now) } else emptyList()
    }

    override suspend fun trailer(item: MediaItem): Result<String?> = Result.success(null)

    override suspend fun extras(item: MediaItem) = answer { DemoCatalog.extras(data.byId[item.id] ?: item) }

    /**
     * "More like this" in demo mode: this server's titles of the same kind sharing a genre, most
     * shared genres first, then catalogue order (tv/web/src/demo.ts demoSimilar: the same rule).
     */
    override suspend fun similar(item: MediaItem, limit: Int) = answer {
        val pool = when (item.type) {
            MediaType.MOVIE -> data.movies
            MediaType.SERIES -> data.shows
            else -> emptyList()
        }
        val genres = (data.byId[item.id] ?: item).genres
        pool.filter { it.id != item.id }
            .map { it to it.genres.count { g -> g in genres } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { w(it.first) }
    }

    override suspend fun genres(library: Library) = answer { itemsOf(library).flatMap { it.genres }.distinct().sorted() }

    override suspend fun genreItems(library: Library, genre: String, limit: Int) = answer {
        itemsOf(library).filter { genre in it.genres }.take(limit).map(::w)
    }

    override suspend fun browse(library: Library, query: BrowseQuery, start: Int, size: Int) = answer {
        val all = itemsOf(library)
            .filter { query.genre == null || it.genres.any { g -> g.equals(query.genre, ignoreCase = true) } }
            .map(::w)
            .filter { t -> query.filters.matches(t) && query.from.let { it == null || !LetterJump.before(t, it) } }
            .sortedWith(query.sort.comparator)
        Page(all.drop(start).take(size), start, all.size)
    }

    override suspend fun watchedTitles(library: Library) = answer { itemsOf(library).map(::w).filter(LibraryFilters::isWatched) }

    override suspend fun search(query: String, limit: Int) = answer {
        val q = query.trim().lowercase()
        val items = if (q.isEmpty()) emptyList() else
            (data.all + data.episodes.values.flatten()).filter { it.title.lowercase().contains(q) }.take(limit)
        val people = DemoCatalog.peopleNames.filter { q.isNotEmpty() && it.lowercase().contains(q) }.map {
            PersonRef(server, it, it, photo = Artwork("/demo/person/" + it.lowercase().replace(' ', '-'), "1"))
        }
        SearchHits(items.map(::w), people)
    }

    override suspend fun personTitles(person: PersonRef) = answer {
        data.all.filter { t -> t.people.any { it.name == person.name } }.map(::w)
    }

    override suspend fun findPeople(name: String) = answer {
        DemoCatalog.peopleNames.filter { it.equals(name.trim(), ignoreCase = true) }.map {
            PersonRef(server, it.lowercase().replace(' ', '-'), it, photo = Artwork("/demo/person/" + it.lowercase().replace(' ', '-'), "1"), role = "actor")
        }
    }

    override suspend fun personDetails(person: PersonRef) = answer {
        if (server.kind == ServerKind.PLEX) null else DemoCatalog.personDetails(server, person.name)
    }

    /** Demo "Mark as watched / unwatched": only the in-memory marks change ([DemoWatched]). */
    override suspend fun setPlayed(item: MediaItem, played: Boolean): Result<Unit> {
        delay(120L)
        DemoWatched.set(item, played)
        return Result.success(Unit)
    }

    /** Demo items carry their watched marks; Plex movies / shows a made-up `plex://` GUID (Watchlist key). */
    private fun w(item: MediaItem): MediaItem = DemoWatched.apply(item).let { i ->
        if (i.server.kind != ServerKind.PLEX || i.plexGuid != null) i
        else when (i.type) {
            MediaType.MOVIE -> i.copy(plexGuid = "plex://movie/demo${DemoFavorites.slug(i).replace("-", "")}")
            MediaType.SERIES -> i.copy(plexGuid = "plex://show/demo${DemoFavorites.slug(i).replace("-", "")}")
            else -> i
        }
    }

    override suspend fun collections(libraries: List<Library>) = answer { emptyList<MediaItem>() }

    /**
     * Demo favorites ([DemoFavorites]: in memory; Plex's stand for its Watchlist), newest added
     * first as a Jellyfin server sends them (web: demo.ts demoFavorites, the same order).
     */
    override suspend fun favourites() = answer {
        if (!favoritesOn) emptyList() else data.all.filter { DemoFavorites.isOn(it) }.sortedByDescending { it.addedAtMs ?: 0L }.map(::w)
    }

    override suspend fun setFavorite(item: MediaItem, favorite: Boolean): Result<Unit> {
        if (!favoritesOn) return super.setFavorite(item, favorite)
        delay(120L)
        DemoFavorites.set(item, favorite)
        return Result.success(Unit)
    }

}

/**
 * Demo mode's favorites, seeded with a few titles (the web demo seeds the same ones):
 * The Glass Orchard on both servers, Paper Lanterns on Plex, Northern Static and Kite Season
 * on Jellyfin. In memory only.
 */
internal object DemoFavorites {
    private val on = ConcurrentHashMap<String, Boolean>()
    private val SEED = setOf(
        "PLEX:glass-orchard", "JELLYFIN:glass-orchard", "PLEX:paper-lanterns",
        "JELLYFIN:northern-static", "JELLYFIN:kite-season",
    )

    /** The catalogue slug (the poster path ends with it). */
    fun slug(item: MediaItem): String = item.poster?.path?.substringAfterLast('/') ?: item.id

    private fun key(item: MediaItem) = "${item.server.kind}:${slug(item)}"

    fun isOn(item: MediaItem): Boolean = on[key(item)] ?: (key(item) in SEED)

    fun set(item: MediaItem, favorite: Boolean) { on[key(item)] = favorite }
}

/**
 * Demo mode's watched marks (per item key; a show's mark covers its episodes and seasons
 * until one of them gets its own). In memory only, for the life of the process.
 */
internal object DemoWatched {
    private val marks = ConcurrentHashMap<String, Boolean>()

    fun set(item: MediaItem, played: Boolean) {
        if (item.type == MediaType.SERIES) {
            val prefix = "${item.server.kind}:${item.server.id}:${item.id}-s"
            marks.keys.removeAll { it.startsWith(prefix) }
        }
        marks[item.key] = played
    }

    fun apply(item: MediaItem): MediaItem {
        if (marks.isEmpty()) return item
        val v = marks[item.key]
            ?: item.seriesId?.let { marks["${item.server.kind}:${item.server.id}:$it"] }
            ?: return item
        return WatchedEdit.asWatched(item, v)
    }
}
