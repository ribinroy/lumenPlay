package com.ribin.lumenplay.core.favorites

import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind

/**
 * Favorites across servers — pure rules (no I/O; JVM-tested, mirrored by the web app's
 * `tv/web/src/favorites.ts` and bound by `spec/cases/favorites.json`).
 *
 * - Jellyfin / Emby: the user's favorites (`UserData.IsFavorite`; written with
 *   `POST` / `DELETE /Users/{uid}/FavoriteItems/{id}`).
 * - Plex has no server-side favorite: the plex.tv **Watchlist** stands in (`PUT
 *   discover.provider.plex.tv/actions/addToWatchlist?ratingKey=…`). A local Plex title maps to
 *   it through its agent GUID `plex://movie/<key>`; a title matched by a legacy agent (no
 *   `plex://` GUID) can't be put on the Watchlist and is skipped.
 *
 * Only movies and shows are favorites (the Watchlist holds nothing else). A server takes part
 * when its Settings → Servers "Use favorites" switch is on; toggling writes to every
 * participating server that has the title, and a title is a favorite when ANY participating
 * server says so.
 */
object FavoritesPlan {

    /** Movies and shows only (the Plex Watchlist has no seasons / episodes). */
    fun favoritable(type: MediaType): Boolean = type == MediaType.MOVIE || type == MediaType.SERIES

    /** `plex://movie/5d776b59ad5437001f79c6f8` → `5d776b59ad5437001f79c6f8` (the Discover ratingKey). */
    fun plexRatingKey(guid: String?): String? {
        val g = guid?.trim().orEmpty()
        if (!g.startsWith("plex://")) return null
        val key = g.substringAfterLast('/')
        return key.takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() } }
    }

    /** Why a copy gets no write. */
    enum class Skip(val wire: String) {
        /** Its server's "Use favorites" is off. */
        OFF("off"),
        /** Not a movie or show. */
        TYPE("type"),
        /** A Plex title without a `plex://` GUID (legacy agent): not on plex.tv's Watchlist. */
        NO_PLEX_GUID("no-plex-guid"),
    }

    /** One copy of the title and whether it is written ([skip] = null) or why not. */
    data class Target(val item: MediaItem, val skip: Skip? = null) {
        val writes: Boolean get() = skip == null
    }

    fun serverKey(s: Server): String = "${s.kind}:${s.id}"

    /**
     * Which copies a toggle writes to: one per server (the first copy of a server wins), in
     * the order given. [participating] = server keys ([serverKey]) with "Use favorites" on.
     */
    fun targets(copies: List<MediaItem>, participating: Set<String>): List<Target> =
        copies.distinctBy { it.server }.map { c ->
            Target(
                c,
                when {
                    serverKey(c.server) !in participating -> Skip.OFF
                    !favoritable(c.type) -> Skip.TYPE
                    c.server.kind == ServerKind.PLEX && plexRatingKey(c.plexGuid) == null -> Skip.NO_PLEX_GUID
                    else -> null
                },
            )
        }

    /** The notice after writes some servers refused (their state was rolled back); null = none failed. */
    fun failureMessage(failed: List<ServerKind>): String? {
        val kinds = failed.distinct().sortedBy { it.ordinal }
        if (kinds.isEmpty()) return null
        val names = kinds.joinToString(" and ") { if (it == ServerKind.PLEX) "your Plex Watchlist" else it.label() }
        return "Couldn't update $names. Try again."
    }

    /** Settings → Servers "Use favorites" sub-text for a server of [kind] (switch [on]). */
    fun switchSummary(kind: ServerKind, on: Boolean): String = when {
        kind == ServerKind.PLEX && on -> "Uses your Plex Watchlist."
        kind == ServerKind.PLEX -> "Off · your Plex Watchlist isn't read or changed."
        on -> "♡ titles are saved to this server's favorites."
        else -> "Off · this server's favorites aren't read or changed."
    }

    /** The Favorites grid in the chosen sort (on the device: the list is the whole book). */
    fun sorted(titles: List<MergedTitle>, sort: BrowseSort): List<MergedTitle> =
        titles.sortedWith(compareBy(sort.comparator) { it.primary })

    /** The Favorites screen with nothing in it. */
    const val EMPTY = "No favorites yet — press ♡ on any title"
    const val ADD = "Add to favorites"
    const val REMOVE = "Remove from favorites"
}

/**
 * What is a favorite where: each participating server's favorite movies + shows (Plex: the
 * Watchlist titles that are in its libraries). Immutable; every change returns a new book.
 * [isFavorite] matches across servers with [TitleIdentity] — a title favorited on Jellyfin
 * shows its heart on the Plex copy's card too.
 */
class FavoritesBook private constructor(private val byServer: Map<String, List<MediaItem>>) {

    /** Server keys ([FavoritesPlan.serverKey]) this book has read. */
    val servers: Set<String> get() = byServer.keys

    val isEmpty: Boolean get() = byServer.values.all { it.isEmpty() }

    /** Every favorite copy (server order of the book, then the server's own order). */
    val items: List<MediaItem> get() = byServer.values.flatten()

    private val keys: Set<String> by lazy { items.mapTo(HashSet()) { it.key } }
    private val idKeys: Set<String> by lazy { items.flatMapTo(HashSet()) { TitleIdentity.idKeys(it) } }
    private val byTitleYear: Map<String, List<MediaItem>> by lazy {
        items.mapNotNull { i -> TitleIdentity.titleYearKey(i)?.let { it to i } }.groupBy({ it.first }, { it.second })
    }

    /** [server]'s favorites replaced by [items] (movies + shows only, one per id). */
    fun withServer(server: Server, items: List<MediaItem>): FavoritesBook =
        FavoritesBook(byServer + (FavoritesPlan.serverKey(server) to items.filter { FavoritesPlan.favoritable(it.type) }.distinctBy { it.key }))

    /** Only the servers in [serverKeys] (a server switched off, signed out or hidden is dropped). */
    fun only(serverKeys: Set<String>): FavoritesBook =
        if (byServer.keys.all { it in serverKeys }) this else FavoritesBook(byServer.filterKeys { it in serverKeys })

    /**
     * [item] (one server's copy) added to / removed from its server's favorites. Removing
     * drops every entry of that server that is the same title.
     */
    fun set(item: MediaItem, on: Boolean): FavoritesBook {
        if (!FavoritesPlan.favoritable(item.type)) return this
        val k = FavoritesPlan.serverKey(item.server)
        val list = byServer[k].orEmpty()
        val next = if (on) {
            if (list.any { it.key == item.key }) return this
            listOf(item) + list
        } else {
            val kept = list.filterNot { sameOnServer(it, item) }
            if (kept.size == list.size) return this
            kept
        }
        return FavoritesBook(byServer + (k to next))
    }

    /** Is [item]'s server's own copy in the book (a write's previous state, for rollback). */
    fun has(item: MediaItem): Boolean =
        byServer[FavoritesPlan.serverKey(item.server)].orEmpty().any { sameOnServer(it, item) }

    /** A favorite on any server of the book (this copy, or the same title elsewhere). */
    fun isFavorite(item: MediaItem): Boolean {
        if (!FavoritesPlan.favoritable(item.type) || isEmpty) return false
        if (item.key in keys) return true
        if (TitleIdentity.idKeys(item).any { it in idKeys }) return true
        val tk = TitleIdentity.titleYearKey(item) ?: return false
        return byTitleYear[tk].orEmpty().any { TitleIdentity.same(it, item) }
    }

    fun isFavorite(title: MergedTitle): Boolean = title.versions.any { isFavorite(it) }

    /** The book's entries that are [item]'s title (on any server) — what a removal must clear. */
    fun entriesFor(item: MediaItem): List<MediaItem> =
        items.filter { it.key == item.key || TitleIdentity.same(it, item) || (it.server == item.server && sameOnServer(it, item)) }

    /**
     * The Favorites screen: every favorite merged across servers (one card per title, every
     * favorite copy as a version), A–Z ([BrowseSort.sortKey]), then year. No server records when a
     * title became a favorite (Jellyfin / Emby), so the order is by title.
     */
    fun titles(): List<MergedTitle> =
        HomeRowsBuilder.merge(items.sortedBy { it.server.kind.ordinal })
            .sortedWith(compareBy<MergedTitle> { sortKey(it.primary) }.thenBy { it.primary.year ?: Int.MAX_VALUE })

    override fun equals(other: Any?) = other is FavoritesBook && other.byServer == byServer
    override fun hashCode() = byServer.hashCode()
    override fun toString() = "FavoritesBook(${byServer.mapValues { it.value.size }})"

    companion object {
        val EMPTY = FavoritesBook(emptyMap())

        /** The grids' A–Z key ([BrowseSort.sortKey]: sort title, leading article dropped). */
        private fun sortKey(i: MediaItem) = BrowseSort.sortKey(i)

        /** Two entries of ONE server that are the same title (same id, a shared provider id, or title + year without conflict). */
        private fun sameOnServer(a: MediaItem, b: MediaItem): Boolean {
            if (a.key == b.key) return true
            if (TitleIdentity.family(a.type) != TitleIdentity.family(b.type)) return false
            return when (TitleIdentity.idVerdict(a.ids, b.ids)) {
                TitleIdentity.IdVerdict.MATCH -> true
                TitleIdentity.IdVerdict.CONFLICT -> false
                TitleIdentity.IdVerdict.UNKNOWN -> TitleIdentity.titleYearKey(a)?.let { it == TitleIdentity.titleYearKey(b) } == true
            }
        }
    }
}
