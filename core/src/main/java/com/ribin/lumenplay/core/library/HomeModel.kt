package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.requests.Requests
import java.io.Serializable

/**
 * One title as shown on Home: the [primary] item (the card + default playback source) and
 * every [versions] entry that is the same title on another server / library (matched by
 * IMDb / TMDb / TVDb ids). [versions] always contains [primary] first.
 */
data class MergedTitle(
    val primary: MediaItem,
    val versions: List<MediaItem> = listOf(primary),
    /**
     * Servers the title is marked watched ON, when known before cross-server alignment (which
     * copies one copy's watched state onto the others); null = read it from [versions].
     */
    val watched: List<ServerKind>? = null,
) : Serializable {
    val key: String get() = primary.key

    // Derived lists are computed once per instance and kept (not part of equals; @Transient:
    // rebuilt after deserialization). UI cards pass them as parameters, and a fresh list per
    // read made every card in a row recompose on each focus move.
    @Transient private var watchedOnCache: List<ServerKind>? = null
    @Transient private var alsoOnCache: List<Server>? = null
    @Transient private var alsoOnKindsCache: List<ServerKind>? = null

    /** Where it is watched (Jellyfin, Plex — alphabetical, like the source marks). */
    val watchedOn: List<ServerKind>
        get() = watchedOnCache ?: (watched ?: versions.filter { it.played }.map { it.server.kind }).distinct().sortedBy { it.name }
            .also { watchedOnCache = it }

    /** Servers other than the primary's that also have this title. */
    val alsoOn: List<Server>
        get() = alsoOnCache ?: versions.drop(1).map { it.server }.distinct().filter { it != primary.server }.also { alsoOnCache = it }

    /** [alsoOn] as server kinds (the cards' source marks); same instance on every read. */
    val alsoOnKinds: List<ServerKind>
        get() = alsoOnKindsCache ?: alsoOn.map { it.kind }.also { alsoOnKindsCache = it }
}

/** How a row's cards are shaped. */
enum class CardStyle { LANDSCAPE, PORTRAIT }

/** The kinds of Home row. Library rows carry the library they show. */
enum class HomeRowKind { CONTINUE_WATCHING, UP_NEXT, RECENTLY_ADDED, MOVIES, SHOWS, LIBRARY, GENRE, COLLECTIONS, WATCHLIST, FAVOURITES, ON_NOW, REQUESTS }

/** A built Home row, ready to render. */
data class HomeRow(
    /** Stable id (also the config key): see [HomeRowKeys]. */
    val key: String,
    val kind: HomeRowKind,
    val title: String,
    val subtitle: String?,
    val style: CardStyle,
    val items: List<MergedTitle>,
) : Serializable

/** Everything Home shows, from one load across all servers. */
data class HomeSnapshot(
    val rows: List<HomeRow>,
    /** Every library on every configured server (for Settings → Home rows). */
    val libraries: List<Library> = emptyList(),
    /** Servers that failed to answer during this load (rows may be partial). */
    val failedServers: List<Server> = emptyList(),
    val loadedAtMs: Long = 0L,
) : Serializable {
    /** Lookup by any version's key → its merged title (for Details' version picker). */
    @Transient private var indexCache: Map<String, MergedTitle>? = null

    fun find(key: String): MergedTitle? {
        val idx = indexCache ?: buildMap {
            rows.forEach { r -> r.items.forEach { t -> t.versions.forEach { v -> putIfAbsent(v.key, t) } } }
        }.also { indexCache = it }
        return idx[key]
    }

    val isEmpty: Boolean get() = rows.all { it.items.isEmpty() }

    /**
     * Only what [servers] have: other servers' versions are dropped (the next version becomes
     * the card), titles left with none disappear, then empty rows. The same snapshot when
     * nothing changes. (Home: rows still on screen when a server is hidden.)
     */
    fun onlyFrom(servers: Collection<Server>): HomeSnapshot {
        val keep = servers.mapTo(HashSet()) { it.kind to it.id }
        // the request server's titles are on none of them: they stay
        fun ok(s: Server) = (s.kind to s.id) in keep || s.id == Requests.SERVER.id
        if (libraries.all { ok(it.server) } && rows.all { r -> r.items.all { t -> t.versions.all { ok(it.server) } } }) return this
        val kept = rows.map { r ->
            r.copy(items = r.items.mapNotNull { t ->
                val v = t.versions.filter { ok(it.server) }
                when {
                    v.isEmpty() -> null
                    v.size == t.versions.size -> t
                    else -> MergedTitle(v.first(), v)
                }
            })
        }.filter { it.items.isNotEmpty() }
        return copy(rows = kept, libraries = libraries.filter { ok(it.server) }, failedServers = failedServers.filter(::ok))
    }
}

/** Row keys used both for built rows and the persisted row configuration. */
object HomeRowKeys {
    const val CONTINUE_WATCHING = "continue_watching"
    const val UP_NEXT = "up_next"
    const val RECENTLY_ADDED = "recently_added"
    const val MOVIES = "movies"
    const val SHOWS = "shows"
    /** Plex collections + Jellyfin box sets (opt-in). */
    const val COLLECTIONS = "collections"
    /** Plex Watchlist (plex.tv, read-only; opt-in). */
    const val WATCHLIST = "watchlist"
    /** Favorites of every server with "Use favorites" on (Plex: its Watchlist titles in the library; opt-in). */
    const val FAVOURITES = "favourites"
    /** Live TV: what the channels show right now (opt-in; only with a server that has Live TV). */
    const val ON_NOW = "on_now"
    /** What's trending on the connected request server (core/requests; opt-in). */
    const val REQUESTS_TRENDING = "requests_trending"
    /** The user's own requests there, with their state (opt-in). */
    const val REQUESTS_MINE = "requests_mine"
    private const val LIBRARY_PREFIX = "lib:"
    private const val GENRE_PREFIX = "genre:"

    val BUILT_IN = listOf(CONTINUE_WATCHING, UP_NEXT, RECENTLY_ADDED, MOVIES, SHOWS)

    /** Off until the user adds them (Settings → Home screen). */
    val OPTIONAL = listOf(COLLECTIONS, WATCHLIST, FAVOURITES, ON_NOW)

    /** Rows of a connected request server: offered only while one is (see [HomeRowsConfig.resolve]). */
    val REQUESTS = listOf(REQUESTS_TRENDING, REQUESTS_MINE)

    fun isRequests(key: String) = key in REQUESTS

    /** The optional rows that make sense for the servers [libraries] come from. */
    fun optionalFor(libraries: List<Library>): List<String> {
        val kinds = libraries.mapTo(HashSet()) { it.server.kind }
        return buildList {
            if (libraries.isNotEmpty()) add(COLLECTIONS)
            if (ServerKind.PLEX in kinds) add(WATCHLIST)
            if (libraries.isNotEmpty()) add(FAVOURITES)
            // (Settings leaves it out until a server turns out to have channels)
            if (kinds.any { it.jellyfinApi }) add(ON_NOW)
        }
    }

    /** "lib:PLEX:<serverId>:<libraryId>". */
    fun library(lib: Library) = "$LIBRARY_PREFIX${lib.server.kind}:${lib.server.id}:${lib.id}"

    fun isLibrary(key: String) = key.startsWith(LIBRARY_PREFIX)

    /** "genre:Comedy" — every movie + show library on every server, filtered by genre. */
    fun genre(name: String) = GENRE_PREFIX + name.trim().replace("|", "").replace("=", "")

    fun isGenre(key: String) = key.startsWith(GENRE_PREFIX)

    fun genreName(key: String): String? = if (isGenre(key)) key.removePrefix(GENRE_PREFIX).ifBlank { null } else null

    fun kindOf(key: String): HomeRowKind? = when (key) {
        CONTINUE_WATCHING -> HomeRowKind.CONTINUE_WATCHING
        UP_NEXT -> HomeRowKind.UP_NEXT
        RECENTLY_ADDED -> HomeRowKind.RECENTLY_ADDED
        MOVIES -> HomeRowKind.MOVIES
        SHOWS -> HomeRowKind.SHOWS
        COLLECTIONS -> HomeRowKind.COLLECTIONS
        WATCHLIST -> HomeRowKind.WATCHLIST
        FAVOURITES -> HomeRowKind.FAVOURITES
        ON_NOW -> HomeRowKind.ON_NOW
        REQUESTS_TRENDING, REQUESTS_MINE -> HomeRowKind.REQUESTS
        else -> when {
            isLibrary(key) -> HomeRowKind.LIBRARY
            isGenre(key) -> HomeRowKind.GENRE
            else -> null
        }
    }
}

/** One entry of the user's Home row configuration. */
data class RowSetting(val key: String, val enabled: Boolean)

/**
 * The user's ordered Home rows (Settings edits this). Rows not mentioned yet (new
 * libraries, or a fresh install) are appended with their default: built-ins on, per-library
 * rows off (Movies / Shows already cover them).
 */
data class HomeRowsConfig(val rows: List<RowSetting> = DEFAULT) {

    /**
     * The full ordered list for [libraries]: stored entries first, then new ones with defaults.
     * [requests] = a request server is connected: its rows are offered too (else stored ones are
     * kept, so they come back with it, but callers that show rows leave them out).
     */
    fun resolve(libraries: List<Library>, requests: Boolean = false): List<RowSetting> {
        val available = HomeRowKeys.BUILT_IN + HomeRowKeys.optionalFor(libraries) + libraries.map(HomeRowKeys::library) +
            (if (requests) HomeRowKeys.REQUESTS else emptyList())
        // genre rows exist only once the user added them (Settings → Home screen → Add row);
        // with no libraries known yet, stored library / optional rows are kept as they are
        val known = rows.filter {
            it.key in available || HomeRowKeys.isGenre(it.key) || HomeRowKeys.isRequests(it.key) ||
                libraries.isEmpty() && (HomeRowKeys.isLibrary(it.key) || it.key in HomeRowKeys.OPTIONAL)
        }
        val seen = known.mapTo(HashSet()) { it.key }
        val added = available.filter { it !in seen }.map { RowSetting(it, defaultEnabled(it)) }
        return known.distinctBy { it.key } + added
    }

    /** As stored, but [key] is off (Live TV's row in Kids: not even its skeleton shows). */
    fun without(key: String) = HomeRowsConfig(rows.filter { it.key != key })

    /** Ordered keys of the rows to show. */
    fun enabledKeys(libraries: List<Library>): List<String> = resolve(libraries).filter { it.enabled }.map { it.key }

    /** Persisted form: "key=1|key=0|…" (keys never contain "|" or "="). */
    fun encode(): String = rows.joinToString("|") { "${it.key}=${if (it.enabled) 1 else 0}" }

    companion object {
        val DEFAULT = HomeRowKeys.BUILT_IN.map { RowSetting(it, true) }

        fun defaultEnabled(key: String) = !HomeRowKeys.isLibrary(key) && !HomeRowKeys.isGenre(key) && key !in HomeRowKeys.OPTIONAL && !HomeRowKeys.isRequests(key)

        fun decode(raw: String?): HomeRowsConfig {
            if (raw.isNullOrBlank()) return HomeRowsConfig()
            val rows = raw.split('|').mapNotNull { e ->
                val k = e.substringBeforeLast('=', "")
                val v = e.substringAfterLast('=', "")
                if (k.isBlank() || (v != "1" && v != "0")) null else RowSetting(k, v == "1")
            }.distinctBy { it.key }
            return if (rows.isEmpty()) HomeRowsConfig() else HomeRowsConfig(rows)
        }
    }
}
