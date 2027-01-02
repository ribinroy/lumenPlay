package com.ribin.lumenplay.ui.details

import com.ribin.lumenplay.core.delete.DeleteEdit
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.components.MenuEntry
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.delete.DeleteState

/**
 * Delete on Details (TV and phone): the "More" entries and what a delete does to the page.
 * A show offers the whole show and the season whose episodes are shown; an episode / movie
 * itself. Pure, unit-tested.
 */
object DetailsDeletes {

    /** The season whose episodes [episodes] are, as a deletable item of [title]'s show (null: not a show / nothing shown). */
    fun season(title: MediaItem?, episodes: List<MediaItem>): MediaItem? {
        if (title?.type != MediaType.SERIES) return null
        val e = episodes.firstOrNull { it.seasonId != null && it.server == title.server && (it.seriesId == null || it.seriesId == title.id) } ?: return null // (not a season of the show's copy in another library)
        return MediaItem(
            server = title.server,
            id = e.seasonId!!,
            type = MediaType.SEASON,
            title = e.seasonNumber?.let { if (it == 0) "Specials" else "Season $it" } ?: "Season",
            seriesId = title.id,
            seriesTitle = title.title,
            seasonNumber = e.seasonNumber,
            libraryId = title.libraryId,
            poster = title.poster,
            ids = title.ids,
        )
    }

    /** "More": Identify… · Refresh metadata · Unmatch when [canFix], then Delete show… / Delete Season N… when allowed. */
    fun moreEntries(canFix: Boolean, deletable: MediaItem?, season: MediaItem?): List<MenuEntry> = buildList {
        if (canFix) addAll(CardMenuRules.FIX_MATCH)
        if (deletable != null) add(MenuEntry(MenuId.DELETE, DeleteState.titleEntry(deletable)))
        if (season != null) add(MenuEntry(MenuId.DELETE_SEASON, DeleteState.seasonEntry(season)))
    }

    /** [s] without the [deleted] copies; [DetailsUiState.gone] once no copy of the title is left. */
    fun apply(s: DetailsUiState, deleted: List<MediaItem>): DetailsUiState {
        val versions = s.versions.filterNot { DeleteEdit.gone(deleted, it) }
        // an episode's card goes with its last file: another entry of it takes the card over
        val files = LinkedHashMap<String, List<MediaItem>>()
        s.episodeFiles.forEach { (_, all) -> all.filterNot { DeleteEdit.gone(deleted, it) }.let { if (it.isNotEmpty()) files[it[0].key] = it } }
        fun left(e: MediaItem): MediaItem? = if (!DeleteEdit.gone(deleted, e)) e else s.episodeFiles[e.key]?.firstOrNull { !DeleteEdit.gone(deleted, it) }
        val episodes = s.episodes.mapNotNull(::left)
        val playEpisodes = s.playEpisodes.mapNotNull(::left)
        if (versions.size == s.versions.size && files.values.sumOf { it.size } == s.episodeFiles.values.sumOf { it.size } && episodes.size == s.episodes.size && playEpisodes.size == s.playEpisodes.size) return s
        if (versions.isEmpty()) return s.copy(episodes = episodes, playEpisodes = playEpisodes, gone = true)
        val key = s.item?.let(PlayableFiles::entryKey)
        return s.copy(
            versions = versions,
            selected = versions.indexOfFirst { PlayableFiles.entryKey(it) == key }.coerceAtLeast(0),
            episodes = episodes,
            playEpisodes = playEpisodes,
            episodeFiles = files.filterValues { it.size > 1 },
            episodePicks = emptyMap(),
            episodesElsewhere = s.episodesElsewhere.filterNot { DeleteEdit.gone(deleted, it) },
        )
    }
}
