package com.ribin.lumenplay.core.prefs

/**
 * Languages offered for audio / subtitle preferences. Stored as ISO 639-2/B (what Jellyfin
 * and Plex stream metadata mostly use: "eng", "ger", "fre"); [normalize] also accepts
 * ISO 639-1 ("de") and 639-2/T ("deu") so stream tags from either server match.
 */
object Languages {
    data class Language(val code: String, val name: String, val iso1: String, val terminology: String? = null)

    val ALL: List<Language> = listOf(
        Language("eng", "English", "en"),
        Language("ger", "German", "de", "deu"),
        Language("fre", "French", "fr", "fra"),
        Language("spa", "Spanish", "es"),
        Language("ita", "Italian", "it"),
        Language("por", "Portuguese", "pt"),
        Language("dut", "Dutch", "nl", "nld"),
        Language("swe", "Swedish", "sv"),
        Language("nor", "Norwegian", "no"),
        Language("dan", "Danish", "da"),
        Language("fin", "Finnish", "fi"),
        Language("pol", "Polish", "pl"),
        Language("cze", "Czech", "cs", "ces"),
        Language("hun", "Hungarian", "hu"),
        Language("gre", "Greek", "el", "ell"),
        Language("tur", "Turkish", "tr"),
        Language("rus", "Russian", "ru"),
        Language("ukr", "Ukrainian", "uk"),
        Language("ara", "Arabic", "ar"),
        Language("heb", "Hebrew", "he"),
        Language("hin", "Hindi", "hi"),
        Language("mal", "Malayalam", "ml"),
        Language("tam", "Tamil", "ta"),
        Language("tel", "Telugu", "te"),
        Language("kan", "Kannada", "kn"),
        Language("ben", "Bengali", "bn"),
        Language("jpn", "Japanese", "ja"),
        Language("kor", "Korean", "ko"),
        Language("chi", "Chinese", "zh", "zho"),
        Language("tha", "Thai", "th"),
        Language("vie", "Vietnamese", "vi"),
        Language("ind", "Indonesian", "id"),
    )

    private val lookup: Map<String, String> = buildMap {
        ALL.forEach { l ->
            put(l.code, l.code); put(l.iso1, l.code)
            l.terminology?.let { put(it, l.code) }
        }
        put("iw", "heb"); put("in", "ind") // legacy Java locale codes
        put("nob", "nor"); put("nno", "nor"); put("nb", "nor"); put("nn", "nor")
    }

    /** Canonical ISO 639-2/B code for [code] ("de", "deu", "ger", "de-DE" → "ger"), or null if unknown. */
    fun normalize(code: String?): String? {
        val c = code?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_') ?: return null
        return lookup[c]
    }

    fun name(code: String): String = ALL.firstOrNull { it.code == normalize(code) }?.name ?: code

    /**
     * The effective preference list: [preferred] if set, otherwise the device language
     * ([deviceLanguage], e.g. `Locale.getDefault().language`).
     */
    fun effective(preferred: List<String>, deviceLanguage: String?): List<String> =
        preferred.ifEmpty { listOfNotNull(normalize(deviceLanguage)) }

    /** True when a stream tagged [streamLanguage] is in one of [languages]. */
    fun matches(streamLanguage: String?, languages: List<String>): Boolean {
        val n = normalize(streamLanguage) ?: return false
        return languages.any { normalize(it) == n }
    }
}
