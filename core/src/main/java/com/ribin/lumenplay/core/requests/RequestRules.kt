package com.ribin.lumenplay.core.requests

import com.ribin.lumenplay.core.library.TitleIdentity
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.RequestState

/**
 * The decisions and texts of the Requests feature. Pure; shared with the web app
 * (tv/web/src/requests/rules.ts) through spec/cases/requests.json.
 */
object RequestRules {
    // MediaRequestStatus
    const val PENDING = 1
    const val APPROVED = 2
    const val DECLINED = 3
    const val FAILED = 4
    const val COMPLETED = 5

    // Permission bits (server/lib/permissions.ts)
    private const val ADMIN = 2L
    private const val MANAGE_REQUESTS = 16L
    private const val REQUEST = 32L
    private const val REQUEST_4K = 1024L
    private const val REQUEST_4K_MOVIE = 2048L
    private const val REQUEST_4K_TV = 4096L
    private const val REQUEST_MOVIE = 262144L
    private const val REQUEST_TV = 524288L

    private fun has(permissions: Long, vararg anyOf: Long) =
        permissions and ADMIN != 0L || anyOf.any { permissions and it != 0L }

    /** MediaStatus → state; null = the status says nothing (unknown, deleted). [seerr] false: 6 is "deleted". */
    fun mediaState(status: Int?, seerr: Boolean): RequestState? = when (status) {
        2 -> RequestState.REQUESTED
        3 -> RequestState.PROCESSING
        4 -> RequestState.PARTIAL
        5 -> RequestState.AVAILABLE
        6 -> if (seerr) RequestState.BLOCKED else null
        else -> null
    }

    /** A title's state: what the server has, else what its newest request of this quality says. */
    fun titleState(mediaStatus: Int?, requests: List<RequestEntry>, is4k: Boolean, seerr: Boolean): RequestState {
        mediaState(mediaStatus, seerr)?.let { return it }
        val newest = requests.filter { it.is4k == is4k }.maxByOrNull { it.id } ?: return RequestState.NONE
        return when (newest.status) {
            PENDING -> RequestState.REQUESTED
            APPROVED -> RequestState.PROCESSING
            DECLINED -> RequestState.DECLINED
            FAILED -> RequestState.FAILED
            else -> RequestState.NONE
        }
    }

    /** One request's own state ("My requests"); [mediaStatus] = its title's in the request's quality. */
    fun requestState(status: Int, mediaStatus: Int?): RequestState = when (status) {
        PENDING -> RequestState.REQUESTED
        DECLINED -> RequestState.DECLINED
        FAILED -> RequestState.FAILED
        // done, but deleted from the library since: nothing to say
        COMPLETED -> if (mediaStatus == 7) RequestState.NONE else RequestState.AVAILABLE
        else -> when (mediaStatus) {
            4 -> RequestState.PARTIAL
            5 -> RequestState.AVAILABLE
            else -> RequestState.PROCESSING
        }
    }

    /** A season's state: its own status, else an open request that includes it. */
    fun seasonState(number: Int, status: Int?, requests: List<RequestEntry>, is4k: Boolean): RequestState {
        mediaState(status, seerr = false)?.let { return it }
        val open = requests.filter { it.is4k == is4k && number in it.seasons }.maxByOrNull { it.id } ?: return RequestState.NONE
        return when (open.status) {
            PENDING -> RequestState.REQUESTED
            APPROVED -> RequestState.PROCESSING
            DECLINED -> RequestState.DECLINED
            FAILED -> RequestState.FAILED
            else -> RequestState.NONE
        }
    }

    /** Nothing open for it: it may be asked for (again). A failed one is retried by the admin. */
    fun open(state: RequestState): Boolean = state == RequestState.NONE || state == RequestState.DECLINED

    /** May this user ask for a [type] in this quality at all? */
    fun allowed(permissions: Long, type: MediaType, is4k: Boolean, info: RequestServerInfo): Boolean {
        val tv = type == MediaType.SERIES
        if (!is4k) return has(permissions, REQUEST, if (tv) REQUEST_TV else REQUEST_MOVIE)
        if (!(if (tv) info.series4k else info.movies4k)) return false
        return has(permissions, REQUEST_4K, if (tv) REQUEST_4K_TV else REQUEST_4K_MOVIE)
    }

    /** The seasons of [title] that can still be asked for. */
    fun openSeasons(title: RequestTitle, is4k: Boolean): List<RequestSeason> =
        title.seasons.filter { open(it.stateOf(is4k)) }

    /** Show the Request button (in this quality)? */
    fun offers(title: RequestTitle, connection: RequestConnection, is4k: Boolean): Boolean {
        if (!allowed(connection.user.permissions, title.ref.type, is4k, connection.info)) return false
        if (title.state == RequestState.BLOCKED) return false
        return if (title.ref.isTv) openSeasons(title, is4k).isNotEmpty() else open(title.stateOf(is4k))
    }

    /** The season picker: [season] toggled in [picked] (null = "All seasons": every open one, or none). */
    fun pick(picked: Set<Int>, open: List<Int>, season: Int?): Set<Int> = when {
        season == null -> if (picked.containsAll(open)) emptySet() else open.toSet()
        season !in open -> picked
        season in picked -> picked - season
        else -> picked + season
    }

    /** The picker's button. */
    fun pickLabel(picked: Set<Int>, open: List<Int>): String = when {
        picked.isEmpty() -> "Pick a season"
        picked.size == open.size && open.size > 1 -> "Request all ${open.size} seasons"
        picked.size == 1 -> "Request 1 season"
        else -> "Request ${picked.size} seasons"
    }

    /** The user's own request that they may take back. */
    fun cancellable(request: RequestEntry, user: RequestUser): Boolean =
        request.userId == user.id &&
            (request.status == PENDING || request.status != COMPLETED && has(user.permissions, MANAGE_REQUESTS))

    /**
     * Search's "Not in your library": [titles] minus what the library results [owned] already show
     * and what the request server itself calls available.
     */
    fun notOwned(titles: List<MediaItem>, owned: List<MediaItem>): List<MediaItem> =
        titles.filter { t -> t.request != RequestState.AVAILABLE && owned.none { TitleIdentity.same(it, t) } }

    // ── texts ──────────────────────────────────────────────────────────────────────────────

    fun label(state: RequestState): String? = when (state) {
        RequestState.NONE -> null
        RequestState.REQUESTED -> "Requested"
        RequestState.PROCESSING -> "Approved"
        RequestState.PARTIAL -> "Partly available"
        RequestState.AVAILABLE -> "Available"
        RequestState.DECLINED -> "Declined"
        RequestState.FAILED -> "Failed"
        RequestState.BLOCKED -> "Blocked"
    }

    /** The line under the state on a title's page. */
    fun explain(state: RequestState): String? = when (state) {
        RequestState.NONE -> null
        RequestState.REQUESTED -> "Waiting for the server's admin to approve it."
        RequestState.PROCESSING -> "It shows up in your library once the server has it."
        RequestState.PARTIAL -> "Some of it is in your library already."
        RequestState.AVAILABLE -> "It's in your library."
        RequestState.DECLINED -> "The server's admin turned this request down."
        RequestState.FAILED -> "The server couldn't process the request. Its admin can try again."
        RequestState.BLOCKED -> "The server's admin blocked this title."
    }

    /** A card's second line: the state, else "Movie · 2024". */
    fun cardLine(type: MediaType, year: Int?, state: RequestState?): String =
        state?.let(::label) ?: listOfNotNull(if (type == MediaType.SERIES) "Show" else "Movie", year?.toString()).joinToString(" · ")

    /** A row of "My requests": "Season 1, 3–5 · 4K". Null = nothing to add. */
    fun requestLine(seasons: List<Int>, is4k: Boolean): String? {
        val s = seasons.distinct().sorted()
        val runs = ArrayList<IntRange>()
        for (n in s) if (runs.isNotEmpty() && runs.last().last == n - 1) runs[runs.lastIndex] = runs.last().first..n else runs += n..n
        val text = if (s.isEmpty()) null else (if (s.size == 1) "Season " else "Seasons ") +
            runs.joinToString(", ") { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" }
        return listOfNotNull(text, "4K".takeIf { is4k }).joinToString(" · ").ifEmpty { null }
    }

    /** "2 of 5 movie requests left (every 7 days)"; null = no limit. */
    fun quotaLine(q: RequestQuota, tv: Boolean): String? {
        val limit = q.limit?.takeIf { it > 0 } ?: return null
        val left = (q.remaining ?: 0).coerceAtLeast(0)
        val per = q.days?.takeIf { it > 0 }?.let { " (every ${if (it == 1) "day" else "$it days"})" }.orEmpty()
        return "$left of $limit ${if (tv) "season" else "movie"} requests left$per"
    }

    /** What the server's refusal means, in plain words. [message] = its own text. */
    fun errorText(code: Int, message: String?): String {
        val m = message.orEmpty().trim()
        val low = m.lowercase()
        return when {
            code == 202 || "no seasons available" in low -> "There are no seasons left to request."
            code == 409 -> "This title is already requested."
            "csrf" in low -> "The request server has CSRF protection on, which blocks apps. Its admin can turn it off in its network settings."
            "quota" in low -> if ("series" in low) "You've reached the server's limit for show requests." else "You've reached the server's limit for movie requests."
            "permission to make" in low -> {
                val what = if ("series" in low) "shows" else "movies"
                "Your account may not request $what${if ("4k" in low) " in 4K" else ""}."
            }
            "permission to delete" in low -> "The server doesn't let you cancel this request."
            "blocklisted" in low || "blacklisted" in low -> "The server's admin blocked this title."
            code == 401 || code == 403 -> SIGNED_OUT
            m.isNotEmpty() -> "The request server says: ${m.take(160)}"
            else -> "The request server answered with an error (HTTP $code)."
        }
    }

    const val UNREACHABLE = "Couldn't reach the request server."
    const val SIGNED_OUT = "The request server no longer accepts this sign-in. Connect it again in Settings → Servers."
    const val NOT_IN_LIBRARY = "Not in your library"
    const val API_KEY_NOTE = "An API key has admin rights on the request server. A user sign-in is safer; use a key only if you have to."
}
