package com.ribin.lumenplay.data

import android.content.Context
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.core.playback.VersionRanking
import com.ribin.lumenplay.data.demo.DemoMode

/**
 * The file picked for a title (Details' picker, an episode's "Choose version…"), remembered so it
 * opens and plays with it next time; for an episode also for its show, so the other episodes
 * follow ([PlayableFiles.pick] has the rules). Keys are provider ids ("imdb:tt…") or "series:…";
 * values [PlayableFiles.choice] / [PlayableFiles.seriesChoice]. No tokens.
 */
class VersionChoices(
    context: Context,
    /** Settings → Servers "Same title on both servers", for an entry of a server that answers. */
    private val preferred: (MediaItem) -> Boolean = { false },
) {
    private val prefs = context.applicationContext.getSharedPreferences("version_choices", Context.MODE_PRIVATE)
    /** Demo mode keeps its picks for the session only. */
    private val demo = HashMap<String, String>()

    private fun get(key: String?): String? = if (key == null) null else if (DemoMode.active) demo[key] else prefs.getString(key, null)

    /** Index of the one of [entries] (files of one title) to offer and play. */
    fun pick(entries: List<MediaItem>, fits: (MediaItem) -> Boolean = { true }): Int =
        if (entries.size < 2) 0
        else PlayableFiles.pick(entries, get(ownKey(entries)) ?: get(VersionRanking.titleKey(entries)), get(PlayableFiles.seriesKey(entries[0])), preferred, fits)

    /** What plays well here, for picks made from a card (Details works its own out as it loads). */
    @Volatile var cardFits: (MediaItem) -> Boolean = { true }

    /** The copy a card's Play plays from the start: the remembered or default one of those [t] stands for. */
    fun cardCopy(t: MergedTitle): MediaItem {
        if ((t.primary.type != MediaType.MOVIE && t.primary.type != MediaType.EPISODE) || t.versions.size < 2) return t.primary
        val entries = PlayableFiles.expand(t.versions)
        return entries[pick(entries, cardFits)]
    }

    /** Whether something was picked for this episode or its show. */
    fun knows(episode: MediaItem): Boolean = get(ownKey(listOf(episode))) != null || get(PlayableFiles.seriesKey(episode)) != null

    /** The user picked [entry], one of [entries]. */
    fun remember(entries: List<MediaItem>, entry: MediaItem) {
        val own = ownKey(entries) ?: return
        val series = PlayableFiles.seriesKey(entry)
        if (DemoMode.active) {
            demo[own] = PlayableFiles.choice(entry)
            if (series != null) demo[series] = PlayableFiles.seriesChoice(entry)
            return
        }
        prefs.edit().apply {
            putString(own, PlayableFiles.choice(entry))
            if (series != null) putString(series, PlayableFiles.seriesChoice(entry))
        }.apply()
    }

    /** The title's key; an episode without provider ids goes by its show and number (each of its files may be an item of its own). */
    private fun ownKey(entries: List<MediaItem>): String? {
        val e = entries.firstOrNull() ?: return null
        if (e.type == MediaType.EPISODE && entries.all { it.ids.isEmpty } && e.seasonNumber != null && e.episodeNumber != null)
            PlayableFiles.seriesKey(e)?.let { return "$it:${e.seasonNumber}:${e.episodeNumber}" }
        return VersionRanking.titleKey(entries)
    }
}
