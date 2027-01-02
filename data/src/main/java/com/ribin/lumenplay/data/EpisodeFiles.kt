package com.ribin.lumenplay.data

import com.ribin.lumenplay.core.library.LibrarySource
import com.ribin.lumenplay.core.library.ShowFiles
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerSession
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.playback.PlaybackRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Which file of an episode plays when nobody is on its page: the next episode, one picked in the
 * player's list, one started from Home. The episode's own choice, then its show's, then the best
 * ([VersionChoices.pick]), over every file of it on its server — also the same show in another
 * library, and files the server lists as episodes of their own. GETs only.
 */
class EpisodeFiles(private val graph: AppGraph) {
    val shows = ShowFiles()

    private suspend fun source(s: ServerSession): LibrarySource? =
        graph.sources(graph.serverStore.read()).firstOrNull { it.server == s.server }

    /** The episode after [current]; null = it was the last (or nothing answered). */
    suspend fun next(s: ServerSession, r: PlaybackRepository, current: MediaItem, fits: (MediaItem) -> Boolean): MediaItem? = withContext(Dispatchers.IO) {
        val own = r.following(s, current).getOrNull().orEmpty()
        val plain = PlayableFiles.next(current, own, emptyList())
        val src = source(s) ?: return@withContext plain.firstOrNull()
        val copies = current.seriesId?.let { shows.otherCopies(src, it) }.orEmpty()
        val seasons = if (copies.isEmpty()) emptyList() else listOfNotNull(current.seasonNumber, plain.firstOrNull()?.seasonNumber).distinct()
        val others = seasons.flatMap { shows.season(src, copies, it).flatten() }
        chosen(src, PlayableFiles.next(current, own, others), fits)
    }

    /** [episode] itself, or the file of it the choices say — an entry to play. */
    suspend fun best(s: ServerSession, episode: MediaItem, fits: (MediaItem) -> Boolean): MediaItem = withContext(Dispatchers.IO) {
        val season = episode.seasonNumber
        val src = source(s)
        if (episode.type != MediaType.EPISODE || season == null || src == null) return@withContext episode
        val own = episode.seasonId?.let { src.children(it).getOrNull() }.orEmpty().filter { it.type == MediaType.EPISODE }
        val copies = episode.seriesId?.let { shows.otherCopies(src, it) }.orEmpty()
        val group = PlayableFiles.pair(listOf(listOf(episode), own) + shows.season(src, copies, season)).first { g -> g.any { it.key == episode.key } }
        chosen(src, group, fits) ?: episode
    }

    /** The player's list around [current]: [own] (its server's answer), one group per episode, with what only the show's other copies have. */
    suspend fun shelf(s: ServerSession, current: MediaItem, own: List<MediaItem>): List<List<MediaItem>> = withContext(Dispatchers.IO) {
        val src = source(s)
        val copies = if (src == null) emptyList() else current.seriesId?.let { shows.otherCopies(src, it) }.orEmpty()
        val seasons = (listOf(current) + own).mapNotNull { it.seasonNumber }.distinct()
        val others = if (src == null || copies.isEmpty()) emptyList() else seasons.flatMap { shows.season(src, copies, it) }
        PlayableFiles.pair(listOf(if (own.any { it.key == current.key }) own else listOf(current) + own) + others)
    }

    private suspend fun chosen(src: LibrarySource, group: List<MediaItem>, fits: (MediaItem) -> Boolean): MediaItem? {
        if (group.isEmpty()) return null
        val entries = shows.files(src, listOf(group)).values.firstOrNull() ?: return group[0]
        return entries[graph.versionChoices.pick(entries, fits)]
    }
}
