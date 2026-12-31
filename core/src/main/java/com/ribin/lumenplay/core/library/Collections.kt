package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.requests.fromRequests

/**
 * One Plex Watchlist title as plex.tv lists it: [item] lives on [Watchlist.SERVER] (it is
 * not on any of the user's servers until matched), [plexGuid] is its `plex://movie/…` id.
 */
data class WatchlistEntry(
    val item: MediaItem,
    val plexGuid: String?,
)

object Watchlist {
    /** Pseudo server for Watchlist titles that aren't in any of the user's libraries. */
    val SERVER = Server(ServerKind.PLEX, "plex-watchlist", "Plex Watchlist")
}

/** False for a Watchlist / request-server title that none of the user's servers has (nothing to play). */
val MediaItem.inLibrary: Boolean get() = server.id != Watchlist.SERVER.id && !fromRequests

/**
 * Pure building of the Collections / Watchlist / Favourites rows (no I/O — JVM-tested).
 * Duplicates across servers become one [MergedTitle] holding every version.
 */
object CollectionRows {

    /**
     * Collections from every server, A–Z by sort title. A Plex collection and a Jellyfin box
     * set with the same (normalised) name are one card — collections carry no provider ids,
     * so the name is all there is; two collections of one server never merge.
     */
    fun collections(perServer: List<List<MediaItem>>, limit: Int = HomeRowsBuilder.ROW_LIMIT): List<MergedTitle> {
        val sorted = perServer.flatten().distinctBy { it.key }.sortedBy { sortKey(it) }
        val groups = ArrayList<MutableList<MediaItem>>()
        for (c in sorted) {
            val n = TitleIdentity.collectionNameKey(c.title)
            val group = if (n.isEmpty()) null
            else groups.firstOrNull { g -> TitleIdentity.collectionNameKey(g.first().title) == n && g.none { it.server == c.server } }
            if (group != null) group += c else groups += mutableListOf(c)
        }
        return groups.map { MergedTitle(it.first(), it.toList()) }.take(limit)
    }

    /**
     * The Watchlist in plex.tv's order. Each entry becomes the titles that match it on the
     * user's servers ([matched]: per server, any order) — one card with every version, the
     * first server's as primary — or, when no server has it, the bare entry (shown as
     * "Not in your libraries").
     */
    fun watchlist(
        entries: List<WatchlistEntry>,
        matched: List<List<MediaItem>>,
        limit: Int = HomeRowsBuilder.ROW_LIMIT,
    ): List<MergedTitle> {
        val out = ArrayList<MergedTitle>()
        val used = HashSet<String>()
        for (e in entries) {
            val versions = matched.mapNotNull { list -> list.firstOrNull { TitleIdentity.same(e.item, it) } }
                .filter { used.add(it.key) }
            out += if (versions.isEmpty()) MergedTitle(e.item) else MergedTitle(versions.first(), versions)
        }
        return out.distinctBy { it.key }.take(limit)
    }

    /**
     * Titles of a (possibly merged) collection: every server's list de-duplicated, in release
     * order (the order a collection is told in); undated titles last.
     */
    fun collectionTitles(perServer: List<List<MediaItem>>): List<MergedTitle> =
        HomeRowsBuilder.merge(perServer.flatten()).sortedWith(
            compareBy<MergedTitle> { it.primary.releaseDate ?: it.primary.year?.toString() ?: "￿" }
                .thenBy { sortKey(it.primary) },
        )

    private fun sortKey(i: MediaItem) = (i.sortTitle ?: i.title).lowercase()

}
