package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.PlayableFiles
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

/**
 * The files of a show's episodes beyond what its own listing says: the same show in another
 * library of the same server (a 4K and a 1080p one), and the files of episodes that have several.
 * GETs only; what doesn't answer just adds nothing. In memory for the process.
 */
class ShowFiles {
    private val others = ConcurrentHashMap<String, List<MediaItem>>()
    private val seasons = ConcurrentHashMap<String, List<MediaItem>>()

    /** The show [seriesId]'s other copies on [src]'s server (asked once). */
    suspend fun otherCopies(src: LibrarySource, seriesId: String): List<MediaItem> {
        val key = "${src.server.key}:$seriesId"
        others[key]?.let { return it }
        val show = src.details(seriesId).getOrNull()?.takeIf { it.type == MediaType.SERIES } ?: return emptyList()
        val found = src.findSame(show).getOrNull() ?: return emptyList()
        return found.filter { it.type == MediaType.SERIES && it.server == src.server && it.id != seriesId }.also { others[key] = it }
    }

    /** The episodes of season [number] of each of [shows] (copies on [src]'s server), one list per show. */
    suspend fun season(src: LibrarySource, shows: List<MediaItem>, number: Int): List<List<MediaItem>> = coroutineScope {
        shows.map { show ->
            async {
                val list = seasons[show.key] ?: src.children(show.id).getOrNull()?.also { seasons[show.key] = it }
                val season = list.orEmpty().firstOrNull { it.type == MediaType.SEASON && it.seasonNumber == number } ?: return@async emptyList()
                src.children(season.id).getOrNull().orEmpty().filter { it.type == MediaType.EPISODE }
            }
        }.awaitAll()
    }

    /**
     * The files of each group of [groups] ([PlayableFiles.pair]) that has more than one, by the
     * key of its first episode: one entry per file ([PlayableFiles.expand]).
     */
    suspend fun files(src: LibrarySource, groups: List<List<MediaItem>>): Map<String, List<MediaItem>> {
        // (Emby's listings don't count files: every episode is asked for)
        val ask = groups.filter { g -> g.size > 1 || PlayableFiles.count(g[0]) > 1 || src.server.kind == ServerKind.EMBY }.flatten()
        if (ask.isEmpty()) return emptyMap()
        val full = src.files(ask).getOrNull().orEmpty().associateBy { it.key }
        return groups.associate { g ->
            g[0].key to PlayableFiles.expand(g.map { e -> full[e.key]?.let { f -> e.copy(versions = f.versions, durationMs = f.durationMs ?: e.durationMs) } ?: e })
        }.filterValues { it.size > 1 }
    }
}
