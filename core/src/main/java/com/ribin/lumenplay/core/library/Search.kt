package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.util.CoreLog
import com.ribin.lumenplay.core.util.sortedByOnce
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pure search-result shaping: rank by how well the title matches the query, interleave the
 * servers within a rank, merge the same title across servers (provider ids) and group into
 * Movies / Shows / Episodes / People. No I/O — JVM-testable.
 */
object SearchResultsBuilder {
    const val GROUP_LIMIT = 30

    fun group(query: String, perServer: List<SearchHits>, failed: List<Server> = emptyList(), limit: Int = GROUP_LIMIT): SearchGroups {
        fun pick(type: MediaType): List<MergedTitle> {
            val ranked = perServer.map { hits -> hits.items.filter { it.type == type }.sortedByOnce { rankOf(it, query) } }
            // round-robin keeps both servers visible; the stable sort keeps rank first
            val mixed = HomeRowsBuilder.interleave(ranked).sortedByOnce { rankOf(it, query) }
            return HomeRowsBuilder.merge(mixed).take(limit)
        }
        return SearchGroups(
            query = query,
            movies = pick(MediaType.MOVIE),
            shows = pick(MediaType.SERIES),
            episodes = pick(MediaType.EPISODE),
            people = people(query, perServer.map { it.people }).take(limit),
            failedServers = failed,
        )
    }

    /** Best match of the item's own title or (episodes) its show's title. */
    fun rankOf(item: MediaItem, query: String): Int {
        val own = SearchText.rank(item.title, query)
        val show = item.seriesTitle?.let { SearchText.rank(it, query) } ?: Int.MAX_VALUE
        return minOf(own, show)
    }

    /** People by normalised name: the same person on two servers / sections shows once. */
    fun people(query: String, perServer: List<List<PersonRef>>): List<PersonResult> {
        val ordered = HomeRowsBuilder.interleave(perServer).sortedByOnce { SearchText.rank(it.name, query) }
        val groups = LinkedHashMap<String, MutableList<PersonRef>>()
        ordered.forEach { p ->
            val k = SearchText.normalize(p.name)
            if (k.isNotEmpty()) groups.getOrPut(k) { ArrayList() }.let { refs -> if (refs.none { it.server == p.server && it.id == p.id && it.sectionId == p.sectionId }) refs += p }
        }
        return groups.values.map { refs ->
            // best-ranked spelling of the name; the card's face is the first ref that has one
            val withPhoto = refs.sortedBy { if (it.photoUrl != null || it.photo != null) 0 else 1 }
            PersonResult(refs.first().name, withPhoto)
        }
    }

    /** A person's titles from every server that knows them: newest first, merged across servers. */
    fun filmography(person: PersonResult, perRef: List<List<MediaItem>>): SearchGroups {
        val all = perRef.flatten().sortedWith(
            compareBy<MediaItem, String?>(nullsLast(reverseOrder())) { BrowseSort.releaseKey(it) },
        )
        val merged = HomeRowsBuilder.merge(all)
        return SearchGroups(
            query = person.name,
            movies = merged.filter { it.primary.type == MediaType.MOVIE },
            shows = merged.filter { it.primary.type == MediaType.SERIES },
        )
    }
}

/** Runs a search on every configured server concurrently; a slow / failing server never blocks the other. */
class SearchRepository(private val perCallTimeoutMs: Long = 12_000L) {

    suspend fun search(sources: List<LibrarySource>, query: String): SearchGroups = coroutineScope {
        val q = query.trim()
        if (q.isEmpty()) return@coroutineScope SearchGroups(query = q)
        val results = sources.map { s ->
            async {
                val r = withTimeoutOrNull(perCallTimeoutMs) { s.search(q) }
                r?.getOrNull().also { if (it == null) CoreLog.w(TAG, "${s.server.kind} search failed", r?.exceptionOrNull()) }
            }
        }.awaitAll()
        val failed = sources.filterIndexed { i, _ -> results[i] == null }.map { it.server }
        SearchResultsBuilder.group(q, results.map { it ?: SearchHits() }, failed)
    }

    suspend fun filmography(sources: List<LibrarySource>, person: PersonResult): SearchGroups = coroutineScope {
        val perRef = person.refs.map { ref ->
            async {
                val src = sources.firstOrNull { it.server == ref.server } ?: return@async emptyList()
                withTimeoutOrNull(perCallTimeoutMs) { src.personTitles(ref) }?.getOrNull().orEmpty()
            }
        }.awaitAll()
        SearchResultsBuilder.filmography(person, perRef)
    }

    private companion object {
        const val TAG = "SearchRepository"
    }
}
