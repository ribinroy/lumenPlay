package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.Server
import java.text.Normalizer
import java.util.Locale
import java.io.Serializable

/**
 * Library browse sorts (Movies / Shows screens). Each maps to the server's own sort (so
 * paging stays server-side) and to an equivalent [comparator] used to k-way merge the
 * per-library streams into one list.
 */
enum class BrowseSort(val label: String) {
    ADDED("Recently added"),
    TITLE("A–Z"),
    YEAR("Year"),
    RATING("Rating"),
    LAST_PLAYED("Last played");

    /** Same order the servers return for this sort (best effort; ties fall back to title). */
    val comparator: Comparator<MediaItem>
        get() = when (this) {
            ADDED -> compareBy<MediaItem, Long?>(nullsLast(reverseOrder())) { it.addedAtMs }.then(BY_TITLE)
            TITLE -> BY_TITLE
            YEAR -> compareBy<MediaItem, String?>(nullsLast(reverseOrder())) { releaseKey(it) }.then(BY_TITLE)
            RATING -> compareBy<MediaItem, Double?>(nullsLast(reverseOrder())) { it.rating }.then(BY_TITLE)
            LAST_PLAYED -> compareBy<MediaItem, Long?>(nullsLast(reverseOrder())) { it.lastPlayedAtMs }.then(BY_TITLE)
        }

    companion object {
        /** "the matrix" → "matrix": what both servers sort by (articles dropped, case folded). */
        fun sortKey(item: MediaItem): String = normalizeTitle(item.sortTitle ?: item.title)

        fun normalizeTitle(raw: String): String {
            val t = raw.trim().lowercase(Locale.ROOT)
            for (a in ARTICLES) if (t.startsWith(a) && t.length > a.length) return t.substring(a.length).trimStart()
            return t
        }

        /** "2024-03-01" / "2024" → comparable string (release date first, else year). */
        fun releaseKey(item: MediaItem): String? = item.releaseDate ?: item.year?.toString()?.padStart(4, '0')

        private val ARTICLES = listOf("the ", "a ", "an ")
        private val BY_TITLE: Comparator<MediaItem> = compareBy { sortKey(it) }
    }
}

/**
 * What a Movies / Shows grid asks for: a sort, an optional genre (by name, case-insensitive), the
 * other [filters], and with [BrowseSort.TITLE] the [letter] ("M") the listing starts at.
 */
data class BrowseQuery(
    val sort: BrowseSort = BrowseSort.ADDED,
    val genre: String? = null,
    val filters: LibraryFilters = LibraryFilters.NONE,
    val letter: String? = null,
) {
    /** [letter], where it means something. */
    val from: String? get() = letter?.takeIf { sort == BrowseSort.TITLE }
}

/**
 * A person result (cast / crew) on one server. [photoUrl] is a public https image (Plex
 * agent-hosted), [photo] a server-relative one (Jellyfin, fetch via ArtworkUrls). Plex people
 * are section-scoped: [sectionId] + [role] ("actor" / "director") build the filmography query.
 */
data class PersonRef(
    val server: Server,
    val id: String,
    val name: String,
    val photoUrl: String? = null,
    val photo: Artwork? = null,
    val sectionId: String? = null,
    val role: String? = null,
) : Serializable

/** One server's raw search answer. */
data class SearchHits(
    val items: List<MediaItem> = emptyList(),
    val people: List<PersonRef> = emptyList(),
)

/** A person shown once even if several servers / sections know them. */
data class PersonResult(
    val name: String,
    val refs: List<PersonRef>,
) : Serializable {
    val key: String get() = "person:" + SearchText.normalize(name)
    val primary: PersonRef get() = refs.first()
}

/** Unified search results, grouped for display. */
data class SearchGroups(
    val query: String = "",
    val movies: List<MergedTitle> = emptyList(),
    val shows: List<MergedTitle> = emptyList(),
    val episodes: List<MergedTitle> = emptyList(),
    val people: List<PersonResult> = emptyList(),
    /** Servers that failed or timed out (results may be partial). */
    val failedServers: List<Server> = emptyList(),
) {
    val isEmpty: Boolean get() = movies.isEmpty() && shows.isEmpty() && episodes.isEmpty() && people.isEmpty()
}

/** Text normalisation shared by search ranking and people de-duplication. */
object SearchText {
    private val MARKS = Regex("\\p{Mn}+")
    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")

    /** "Amélie (2001)!" → "amelie 2001". */
    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "")
            .lowercase(Locale.ROOT).replace(NON_ALNUM, " ").trim()

    /**
     * Relevance of [text] for [query] (lower is better): 0 exact, 1 prefix, 2 a word starts
     * with it, 3 contains it, 4 other (the server matched on something else, e.g. a
     * person or the original title).
     */
    fun rank(text: String, query: String): Int {
        val t = normalize(text)
        val q = normalize(query)
        if (q.isEmpty()) return 4
        return when {
            t == q -> 0
            t.startsWith(q) -> 1
            t.split(' ').any { it.startsWith(q) } || (" $t").contains(" $q") -> 2
            t.contains(q) -> 3
            else -> 4
        }
    }
}
