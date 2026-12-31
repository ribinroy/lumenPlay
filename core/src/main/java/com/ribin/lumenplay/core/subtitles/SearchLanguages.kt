package com.ribin.lumenplay.core.subtitles

import com.ribin.lumenplay.core.prefs.Languages

/**
 * The languages of one "Search online…" (TV, phone, web: spec/cases/subtitle-search.json
 * `searchLanguages`): the preferred subtitle languages from Settings, or the one language [chosen]
 * on the search sheet for this title. Choosing never changes Settings.
 */
data class SearchLanguages(
    /** What Settings ask for (ISO 639-2 codes; the device's language when nothing is set there). */
    val preferred: List<String>,
    /** The language list, likely ones first ([order]). */
    val choices: List<String> = emptyList(),
    /** The language picked for this title; null = [preferred]. */
    val chosen: String? = null,
) {
    /** The languages to ask the server for, in order. */
    val searched: List<String> get() = chosen?.let(::listOf) ?: preferred

    /** The language list's rows (label, tag): back to Settings' languages first, then [choices]. */
    val rows: List<Pair<String, String?>>
        get() = listOf(PREFERRED to SubtitleSearchText.languages(preferred)) + choices.map { Languages.name(it) to null }

    /** The row in effect. */
    val selectedRow: Int get() = if (chosen == null) 0 else choices.indexOf(chosen) + 1

    /** The language [row] stands for (null: the preferred ones). */
    fun at(row: Int): String? = choices.getOrNull(row - 1)

    companion object {
        /** The list's first row. */
        const val PREFERRED = "Preferred languages"

        /** [preferred] = Settings' list (may be empty); [audio] / [subtitles] = the languages of the file's tracks. */
        fun of(preferred: List<String>, audio: List<String?>, subtitles: List<String?>, device: String?, chosen: String? = null) = SearchLanguages(
            preferred = Languages.effective(preferred, device).ifEmpty { listOf("eng") },
            choices = order(preferred, audio, subtitles, device),
            chosen = Languages.normalize(chosen),
        )

        /**
         * Every language the app knows, each once: the preferred ones, then those of the file's
         * audio and subtitle tracks, then the device's, then the rest by name.
         */
        fun order(preferred: List<String>, audio: List<String?>, subtitles: List<String?>, device: String?): List<String> =
            ((preferred + audio + subtitles + device).mapNotNull { Languages.normalize(it) } + Languages.ALL.sortedBy { it.name }.map { it.code }).distinct()
    }
}
