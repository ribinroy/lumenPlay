package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Asks the servers that have a show for the episodes they know but don't have (GETs, after the
 * page's own data). Plex-only titles ask nothing. When a server can't answer whether it has the
 * episodes, none are reported: "not on your server" is never a guess.
 */
object MissingEpisodesLoader {
    /** What the season tabs need: seasons no server has a single episode of. */
    data class Seasons(
        /** Entirely missing seasons, one per number. */
        val missing: List<MediaItem> = emptyList(),
        /** Ids of seasons without an episode on their own server (also when another server has it). */
        val emptyIds: Set<String> = emptySet(),
    ) {
        /** [tabs] without the empty seasons, plus (when [show]) the entirely missing ones, in series order. */
        fun tabs(tabs: List<SeasonTabs.Tab>, show: Boolean): List<SeasonTabs.Tab> {
            val kept = tabs.filter { it.id !in emptyIds }
            if (!show) return kept
            val numbers = kept.mapNotNull { it.number }.toSet()
            return SeasonTabs.ordered(kept + SeasonTabs.tabs(missing).filter { it.number !in numbers }.map { it.copy(unwatched = false) })
        }
    }

    /** [copies]: every server's copy of the show (or of an episode of it), the shown one first. */
    suspend fun seasons(copies: List<MediaItem>, sources: List<LibrarySource>): Seasons {
        val asked = shows(copies, sources)
        if (asked.none { it.first.knowsMissing }) return Seasons()
        return coroutineScope {
            val gone = asked.map { (src, show) -> async { if (src.knowsMissing) src.missingSeasons(show).getOrDefault(emptyList()) else emptyList() } }.awaitAll().flatten()
            val ids = gone.map { it.id }.toSet()
            if (gone.isEmpty()) return@coroutineScope Seasons()
            val all = asked.map { (src, show) -> async { src.children(show).getOrNull() } }.awaitAll()
            if (all.any { it == null }) return@coroutineScope Seasons(emptyIds = ids)
            val have = all.flatMap { it.orEmpty() }.filter { it.type == MediaType.SEASON && it.id !in ids }.mapNotNull { it.seasonNumber }.toSet()
            Seasons(gone.filter { it.seasonNumber != null && it.seasonNumber !in have }.distinctBy { it.seasonNumber }, ids)
        }
    }

    /** The episodes of [season] no server has. */
    suspend fun episodes(season: Int, copies: List<MediaItem>, sources: List<LibrarySource>): List<MissingEpisode> {
        val asked = shows(copies, sources)
        if (asked.none { it.first.knowsMissing }) return emptyList()
        return coroutineScope {
            val found = asked.map { (src, show) ->
                async {
                    val seasonIds = src.children(show).getOrNull()?.filter { it.type == MediaType.SEASON && it.seasonNumber == season }?.map { it.id }
                    val missing = if (!src.knowsMissing) emptyList() else seasonIds.orEmpty().flatMap { src.missingEpisodes(it).getOrDefault(emptyList()) }
                    Triple(src, seasonIds, missing)
                }
            }.awaitAll()
            val candidates = found.flatMap { it.third }
            if (candidates.isEmpty()) return@coroutineScope emptyList()
            val present = found.map { (src, seasonIds, _) ->
                async { seasonIds?.map { src.children(it).getOrNull() ?: return@async null }?.flatten() }
            }.awaitAll()
            if (present.any { it == null }) return@coroutineScope emptyList()
            MissingEpisodes.select(candidates, present.flatMap { it.orEmpty() }, season)
        }
    }

    /** Each server's id of the show, once per server. */
    private fun shows(copies: List<MediaItem>, sources: List<LibrarySource>): List<Pair<LibrarySource, String>> =
        copies.mapNotNull { c ->
            val id = when (c.type) { MediaType.SERIES -> c.id; MediaType.EPISODE -> c.seriesId; else -> null } ?: return@mapNotNull null
            sources.firstOrNull { it.server == c.server }?.let { it to id }
        }.distinct()
}
