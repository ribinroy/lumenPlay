package com.ribin.lumenplay.core.library

/**
 * Turns speech-recogniser output into a search query. Pure logic (no Android): the app
 * hands over `RecognizerIntent.EXTRA_RESULTS` / `EXTRA_CONFIDENCE_SCORES` as plain lists.
 */
object VoiceQuery {
    /** Same cap as typed queries (SearchViewModel.MAX_LEN). */
    const val MAX_LEN = 60

    /** Spoken lead-ins that are not part of the title ("search for dune" → "dune"). */
    private val LEAD_INS = listOf("search for ", "search ", "look for ", "show me ", "find me ")

    /**
     * The best usable query: the most confident non-blank result (recognisers order by
     * confidence already; explicit [confidences] win when given), cleaned by [clean].
     */
    fun pick(results: List<String?>?, confidences: List<Float>? = null): String? {
        val cleaned = results.orEmpty().mapIndexedNotNull { i, r -> clean(r)?.let { it to (confidences?.getOrNull(i) ?: 0f) } }
        if (cleaned.isEmpty()) return null
        if (confidences == null) return cleaned.first().first
        return cleaned.maxBy { it.second }.first
    }

    /**
     * Trim, collapse whitespace, drop a spoken lead-in and trailing punctuation the
     * recogniser adds ("Dune." → "Dune"), cap the length. Null when nothing searchable is left.
     */
    fun clean(raw: String?): String? {
        var q = raw?.replace(Regex("\\s+"), " ")?.trim() ?: return null
        val lower = q.lowercase()
        LEAD_INS.firstOrNull { lower.startsWith(it) && q.length - it.length >= 2 }?.let { q = q.substring(it.length).trim() }
        q = q.trimEnd('.', '?', '!', ',', ';').trim()
        if (q.length > MAX_LEN) q = q.take(MAX_LEN).trimEnd()
        return q.takeIf { it.length >= 2 }
    }
}
