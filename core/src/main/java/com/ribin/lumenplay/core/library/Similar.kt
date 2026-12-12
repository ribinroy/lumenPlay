package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Details' "More like this" row: every server that has the title is asked for its similar
 * titles (Plex `/library/metadata/{id}/similar`, Jellyfin / Emby `/Items/{id}/Similar`); the
 * answers are interleaved (neither server buries the other), merged across servers by
 * [TitleIdentity] — a title on both servers is one card with every version — and the title
 * itself is dropped. Pure; the web port (`tv/web/src/similar.ts`) mirrors it case for case.
 */
object SimilarTitles {
    /** The most cards the row shows. */
    const val LIMIT = 20

    /** Asked of each server: a little over [LIMIT], since the merge and the filters drop some. */
    const val FETCH = 24

    /** Only movies (similar movies) and shows (similar shows) get the row. */
    fun supports(type: MediaType): Boolean = type == MediaType.MOVIE || type == MediaType.SERIES

    /**
     * [versions] = the title's copies (any server); [perServer] = each server's similar list in
     * its own order. Keeps items of the title's own type, drops every copy of the title, merges.
     */
    fun build(versions: List<MediaItem>, perServer: List<List<MediaItem>>, limit: Int = LIMIT): List<MergedTitle> {
        val type = versions.firstOrNull()?.type ?: return emptyList()
        if (!supports(type)) return emptyList()
        val candidates = HomeRowsBuilder.interleave(perServer).filter { c ->
            c.type == type && versions.none { v -> v.key == c.key || TitleIdentity.same(v, c) }
        }
        return HomeRowsBuilder.merge(candidates).take(limit)
    }
}

/** Fetches [SimilarTitles] from the servers that have the title; a slow / failing server is skipped quietly. */
class SimilarRepository(private val perCallTimeoutMs: Long = 12_000L) {

    /** One call per server among [versions] (its first copy there); empty when nothing came back. */
    suspend fun similar(versions: List<MediaItem>, sources: List<LibrarySource>, limit: Int = SimilarTitles.LIMIT): List<MergedTitle> = coroutineScope {
        val first = versions.firstOrNull() ?: return@coroutineScope emptyList()
        if (!SimilarTitles.supports(first.type)) return@coroutineScope emptyList()
        val perServer = versions.distinctBy { it.server }.mapNotNull { v ->
            val src = sources.firstOrNull { it.server == v.server } ?: return@mapNotNull null
            async {
                val r = withTimeoutOrNull(perCallTimeoutMs) { src.similar(v, SimilarTitles.FETCH) }
                r?.exceptionOrNull()?.let { CoreLog.w(TAG, "${src.server.kind} similar failed", it) }
                r?.getOrNull().orEmpty()
            }
        }.awaitAll()
        SimilarTitles.build(versions, perServer, limit)
    }

    private companion object {
        const val TAG = "SimilarRepository"
    }
}
