package com.ribin.lumenplay.core.delete

import com.ribin.lumenplay.core.library.HomeRepository
import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Every server's copy of what a Delete acts on, at [item]'s level — a card carries only the
 * copies its row knew, but the pick-servers sheet lists them all (none pre-ticked):
 * - a movie / show: [HomeRepository.matchTargetsOf] (the lookup Identify uses);
 * - a season / episode: the show on every server the same way, then the same season number (and
 *   episode number, its ids not contradicting [item]'s) inside each one (a server without that
 *   season / episode has no copy).
 * Each copy is then read afresh, in full: the confirmation names the files that go, and a card can be
 * older than the files. One that can't be read is [DeleteReason.UNREAD] — no delete is offered.
 * [item]'s own copy is always first.
 */
class DeleteCopies(private val repo: HomeRepository, private val perCallTimeoutMs: Long = 20_000L) {

    suspend fun resolve(item: MediaItem, known: List<MediaItem>, sources: List<LibrarySource>): List<DeleteCopy> {
        if (!DeletePlanner.deletable(item.type)) return emptyList()
        val same = (listOf(item.copy(fileId = null)) + known.filter { it.type == item.type }).distinctBy { it.key }
        val copies = when (item.type) {
            MediaType.MOVIE, MediaType.SERIES ->
                runSuspendCatching { repo.matchTargetsOf(MergedTitle(item, same), sources) }.getOrNull().orEmpty()
            else -> children(item, same, sources)
        }
        val all = (same + copies.filter { c -> same.none { it.server == c.server } }).distinctBy { it.server }
        return full(all, sources)
    }

    /** A season / episode on the servers whose copy isn't [same]: found inside each server's show. */
    private suspend fun children(item: MediaItem, same: List<MediaItem>, sources: List<LibrarySource>): List<MediaItem> {
        val season = item.seasonNumber ?: return emptyList()
        val shows = runSuspendCatching { repo.matchTargetsOf(MergedTitle(item, same), sources) }.getOrNull().orEmpty()
        return coroutineScope {
            shows.filter { s -> same.none { it.server == s.server } }.map { show ->
                async {
                    val src = sources.firstOrNull { it.server == show.server } ?: return@async null
                    val seasons = call { src.children(show.id) }.orEmpty()
                    val s = seasons.firstOrNull { it.type == MediaType.SEASON && it.seasonNumber == season } ?: return@async null
                    val found = if (item.type == MediaType.SEASON) s else {
                        val ep = item.episodeNumber ?: return@async null
                        // by number, then [TitleIdentity.sameEpisodes]: one whose own ids contradict
                        // [item]'s is another episode (a different order / cut), not a copy
                        val byNumber = call { src.children(s.id) }.orEmpty().filter { it.type == MediaType.EPISODE && it.episodeNumber == ep }
                        TitleIdentity.sameEpisodes(byNumber, item).firstOrNull()
                    }
                    found?.let { f ->
                        f.copy(seriesId = f.seriesId ?: show.id, seriesTitle = f.seriesTitle ?: show.title, seasonNumber = f.seasonNumber ?: season)
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** [copies] as their servers have them now (files + sizes). */
    private suspend fun full(copies: List<MediaItem>, sources: List<LibrarySource>): List<DeleteCopy> = coroutineScope {
        copies.map { c ->
            async {
                val now = sources.firstOrNull { it.server == c.server }?.let { src -> call { src.details(c.id) } }?.takeIf { it.type == c.type }
                when {
                    now == null -> DeleteCopy(c, DeleteReason.UNREAD)
                    c.type == MediaType.SERIES || c.type == MediaType.SEASON -> DeleteCopy(c) // (its files aren't named one by one)
                    else -> DeleteCopy(now.copy(seriesTitle = now.seriesTitle ?: c.seriesTitle, seriesId = now.seriesId ?: c.seriesId))
                }
            }
        }.awaitAll()
    }

    private suspend fun <T> call(block: suspend () -> Result<T>): T? =
        withTimeoutOrNull(perCallTimeoutMs) { block() }?.getOrNull()
}
