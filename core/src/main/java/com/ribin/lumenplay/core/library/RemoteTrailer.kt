package com.ribin.lumenplay.core.library

/**
 * Details' Trailer button fallback: a Jellyfin / Emby title's `RemoteTrailers` (YouTube links
 * from the metadata provider), used only when the server has no local trailer. The app opens the
 * picked video in the YouTube app; stream URLs are never extracted. The web app implements the
 * same rule; keep both identical.
 *
 * - Candidates: entries whose URL is YouTube: `youtube.com/watch?v=ID` (any subdomain, e.g. www /
 *   m), `youtu.be/ID`, `youtube.com/embed/ID`; ID = 11 chars `[A-Za-z0-9_-]`. Others are ignored.
 * - Ranked by name, case-insensitive, first match wins, ties keep list order: (1) contains
 *   "official trailer"; (2) "final trailer"; (3) "trailer" but not "teaser"; (4) "teaser";
 *   (5) otherwise the first candidate.
 * - [ranked]: that pick first, then every other candidate in list order, de-duplicated by id.
 */
object RemoteTrailer {
    /** One `RemoteTrailers` entry as the server sent it. */
    data class Entry(val name: String?, val url: String?)

    private val ID = Regex("^[A-Za-z0-9_-]{11}$")
    private val URL = Regex("^(?:https?://)?([^/?#]+)(/[^?#]*)?(?:\\?([^#]*))?(?:#.*)?$", RegexOption.IGNORE_CASE)

    /** The YouTube video id of [url], or null when it isn't one of the accepted YouTube forms. */
    fun youtubeId(url: String?): String? {
        val m = URL.matchEntire(url?.trim() ?: return null) ?: return null
        val host = m.groupValues[1].substringBefore(':').lowercase()
        val path = m.groupValues[2]
        val query = m.groupValues[3]
        val id = when {
            host == "youtu.be" -> path.removePrefix("/").substringBefore('/')
            host == "youtube.com" || host.endsWith(".youtube.com") -> when {
                path == "/watch" || path == "/watch/" -> query.split('&')
                    .firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
                path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/')
                else -> null
            }
            else -> null
        }
        return id?.takeIf { ID.matches(it) }
    }

    /** The picked trailer's YouTube id from [entries] (list order as the server sent it); null = none. */
    fun pick(entries: List<Entry>): String? = ranked(entries).firstOrNull()

    /**
     * Every YouTube candidate's id, de-duplicated: the [pick] first, then the rest in the server's
     * list order (the web app's trailer shelf; Android opens only the first). Empty = none.
     */
    fun ranked(entries: List<Entry>): List<String> {
        val candidates = entries.mapNotNull { e -> youtubeId(e.url)?.let { it to (e.name ?: "").lowercase() } }
        if (candidates.isEmpty()) return emptyList()
        val ranks: List<(String) -> Boolean> = listOf(
            { n -> "official trailer" in n },
            { n -> "final trailer" in n },
            { n -> "trailer" in n && "teaser" !in n },
            { n -> "teaser" in n },
        )
        val best = ranks.firstNotNullOfOrNull { rank -> candidates.firstOrNull { rank(it.second) } }?.first
            ?: candidates.first().first
        return (listOf(best) + candidates.map { it.first }).distinct()
    }
}
