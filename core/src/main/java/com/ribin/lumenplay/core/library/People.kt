package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.PersonKind
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.util.CoreLog
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Serializable

/**
 * What a server knows about a person (Jellyfin / Emby `/Users/{uid}/Items/{personId}`; Plex
 * servers have no person endpoint). Dates are ISO `yyyy-MM-dd`.
 */
data class PersonDetails(
    val server: Server,
    val id: String,
    val name: String,
    val overview: String? = null,
    val birthDate: String? = null,
    val deathDate: String? = null,
    val birthPlace: String? = null,
    val photoUrl: String? = null,
    val photo: Artwork? = null,
    val ids: ExternalIds = ExternalIds(),
) : Serializable

/** An outside page about the person (IMDb / TMDb); TV shows the label only. */
data class PersonLink(val label: String, val url: String) : Serializable

/** The person page: one person across every server that knows them, and their titles there. */
data class PersonPage(
    val name: String,
    val refs: List<PersonRef>,
    val overview: String? = null,
    val birthDate: String? = null,
    val deathDate: String? = null,
    val birthPlace: String? = null,
    /** The face: an https URL (Plex agents) or a server image ([photoServer]). */
    val photoUrl: String? = null,
    val photo: Artwork? = null,
    val photoServer: Server? = null,
    val links: List<PersonLink> = emptyList(),
    val movies: List<MergedTitle> = emptyList(),
    val shows: List<MergedTitle> = emptyList(),
    /** Servers that failed or timed out (the page may be partial). */
    val failedServers: List<Server> = emptyList(),
) : Serializable {
    val servers: List<Server> get() = refs.map { it.server }.distinct()
}

/** Pure person-page shaping: ref matching across servers, details merge. JVM-testable. */
object PersonPageBuilder {

    /** The [PersonRef] for a Details cast / crew entry; null when the server sent no id. */
    fun ref(person: Person, fallbackServer: Server? = null): PersonRef? {
        val server = person.server ?: fallbackServer ?: return null
        val id = person.id?.takeIf { it.isNotBlank() } ?: return null
        return PersonRef(
            server = server,
            id = id,
            name = person.name,
            photoUrl = person.photoUrl,
            photo = person.photo,
            role = plexRole(person.kind),
        )
    }

    /** Plex filter key for a person kind (`actor=`, `director=`, `writer=`). */
    fun plexRole(kind: PersonKind): String = when (kind) {
        PersonKind.DIRECTOR -> "director"
        PersonKind.WRITER -> "writer"
        else -> "actor"
    }

    /**
     * [start] plus the same person on the other servers ([candidates]: their people search for
     * the name), matched by normalised name. Plex refs drop their section (a tag id is
     * library-wide, so every movie / show section is asked) and show once per server + id.
     */
    fun refs(start: PersonRef, candidates: List<PersonRef>): List<PersonRef> {
        val key = SearchText.normalize(start.name)
        val all = listOf(start) + candidates.filter { it.server != start.server && SearchText.normalize(it.name) == key }
        val out = ArrayList<PersonRef>()
        val seenServers = HashSet<Server>()
        for (r in all) {
            val ref = if (r.server.kind == ServerKind.PLEX) r.copy(sectionId = null, role = r.role ?: start.role) else r
            // one ref per server: two people with the same name on one server are ambiguous
            if (seenServers.add(ref.server)) out += ref
        }
        return out
    }

    /** Details from several servers → one page header: first non-empty value wins (start first). */
    fun page(name: String, refs: List<PersonRef>, details: List<PersonDetails>, titles: SearchGroups, failed: List<Server>): PersonPage {
        fun <T> first(f: (PersonDetails) -> T?): T? = details.firstNotNullOfOrNull(f)
        val photoRef = refs.firstOrNull { it.photoUrl != null || it.photo != null }
        val photoDetails = details.firstOrNull { it.photoUrl != null || it.photo != null }
        val ids = ExternalIds(imdb = first { it.ids.imdb }, tmdb = first { it.ids.tmdb })
        return PersonPage(
            name = name,
            refs = refs,
            overview = first { it.overview?.trim()?.takeIf(String::isNotEmpty) },
            birthDate = first { it.birthDate },
            deathDate = first { it.deathDate },
            birthPlace = first { it.birthPlace?.trim()?.takeIf(String::isNotEmpty) },
            photoUrl = photoDetails?.photoUrl ?: photoRef?.photoUrl,
            photo = if (photoDetails != null) photoDetails.photo else photoRef?.photo,
            photoServer = photoDetails?.server ?: photoRef?.server,
            links = links(ids),
            movies = titles.movies,
            shows = titles.shows,
            failedServers = failed,
        )
    }

    fun links(ids: ExternalIds): List<PersonLink> = listOfNotNull(
        ids.imdb?.takeIf { it.startsWith("nm") }?.let { PersonLink("IMDb", "https://www.imdb.com/name/$it") },
        ids.tmdb?.takeIf { s -> s.all { it.isDigit() } }?.let { PersonLink("TMDb", "https://www.themoviedb.org/person/$it") },
    )

    /** "1956-07-09" → "9 July 1956"; anything else as given. */
    fun formatDate(iso: String?): String? {
        if (iso.isNullOrBlank()) return null
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(iso) ?: return iso
        val (y, mo, d) = m.destructured
        val month = MONTHS.getOrNull(mo.toInt() - 1) ?: return iso
        return "${d.toInt()} $month $y"
    }

    /** Age in whole years at [deathDate] or [today] (ISO dates); null if unknown. */
    fun age(birthDate: String?, deathDate: String?, today: String): Int? {
        fun parts(s: String?) = s?.let { Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(it)?.destructured?.toList()?.map(String::toInt) }
        val b = parts(birthDate) ?: return null
        val e = parts(deathDate) ?: parts(today) ?: return null
        var age = e[0] - b[0]
        if (e[1] < b[1] || (e[1] == b[1] && e[2] < b[2])) age--
        return age.takeIf { it in 0..130 }
    }

    private val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December",
    )
}

/** Loads a person page from every configured server; a slow / failing server never blocks the others. */
class PersonRepository(
    private val perCallTimeoutMs: Long = 12_000L,
    private val search: SearchRepository = SearchRepository(perCallTimeoutMs),
) {

    suspend fun load(sources: List<LibrarySource>, start: PersonRef): PersonPage = coroutineScope {
        val failed = LinkedHashSet<Server>()
        // the same person on the other servers, by name
        val candidates = sources.filter { it.server != start.server }.map { s ->
            async {
                val r = withTimeoutOrNull(perCallTimeoutMs) { s.findPeople(start.name) }
                r?.getOrNull() ?: run {
                    CoreLog.w(TAG, "${s.server.kind} people lookup failed", r?.exceptionOrNull())
                    synchronized(failed) { failed += s.server }
                    emptyList()
                }
            }
        }.awaitAll().flatten()
        val refs = PersonPageBuilder.refs(start, candidates)
        val details = refs.map { ref ->
            async {
                val src = sources.firstOrNull { it.server == ref.server } ?: return@async null
                withTimeoutOrNull(perCallTimeoutMs) { src.personDetails(ref) }?.getOrNull()
            }
        }
        val titles = async { search.filmography(sources, PersonResult(start.name, refs)) }
        PersonPageBuilder.page(start.name, refs, details.awaitAll().filterNotNull(), titles.await(), failed.toList())
    }

    private companion object {
        const val TAG = "PersonRepository"
    }
}
