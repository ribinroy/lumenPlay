package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.requests.MyRequest
import com.ribin.lumenplay.core.requests.RequestAuth
import com.ribin.lumenplay.core.requests.RequestBackend
import com.ribin.lumenplay.core.requests.RequestConnection
import com.ribin.lumenplay.core.requests.RequestEntry
import com.ribin.lumenplay.core.requests.RequestMediaServer
import com.ribin.lumenplay.core.requests.RequestQuota
import com.ribin.lumenplay.core.requests.RequestQuotas
import com.ribin.lumenplay.core.requests.RequestRef
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestSeason
import com.ribin.lumenplay.core.requests.RequestServerInfo
import com.ribin.lumenplay.core.requests.RequestTitle
import com.ribin.lumenplay.core.requests.RequestUser
import com.ribin.lumenplay.core.requests.Requests
import kotlinx.coroutines.delay

/**
 * Debug demo mode's request server: invented titles that aren't in the demo libraries, in every
 * state. Requests and cancels change it in memory only. The web demo has the same titles
 * (tv/web/src/requests/demo.ts; spec/demo.json "requests" checks it).
 */
internal class DemoRequests : RequestBackend {
    override val connection = CONNECTION
    private val requests = REQUESTS.toMutableList()
    private var nextId = 200

    override suspend fun search(query: String): Result<List<MediaItem>> {
        delay(250)
        val q = query.trim().lowercase()
        return Result.success(TITLES.filter { q in it.name.lowercase() || it.genres.any { g -> g.lowercase().startsWith(q) } }.map { item(it) })
    }

    override suspend fun trending(): Result<List<MediaItem>> = Result.success(TITLES.map { item(it) })

    override suspend fun details(ref: RequestRef): Result<RequestTitle> {
        delay(150)
        val t = TITLES.firstOrNull { it.ref == ref } ?: return Result.failure(NoSuchElementException())
        return Result.success(title(t))
    }

    override suspend fun mine(): Result<List<MyRequest>> = Result.success(requests.sortedByDescending { it.entry.id }.map { r ->
        val t = TITLES.first { it.ref == r.ref }
        val state = RequestRules.requestState(r.entry.status, if (t.available.isNotEmpty() && r.entry.seasons.all { it in t.available }) 5 else 3)
        MyRequest(r.entry.id, item(t).copy(request = state), state, r.entry.is4k, r.entry.seasons, RequestRules.cancellable(r.entry, connection.user))
    })

    override suspend fun quotas() = Result.success(RequestQuotas(movies = RequestQuota(limit = 10, days = 7, remaining = 8)))

    override suspend fun request(title: RequestTitle, seasons: List<Int>, is4k: Boolean): Result<Unit> {
        delay(500)
        requests += Made(title.ref, RequestEntry(nextId++, RequestRules.PENDING, is4k, USER_ID, seasons))
        return Result.success(Unit)
    }

    override suspend fun cancel(requestId: Int): Result<Unit> { requests.removeAll { it.entry.id == requestId }; return Result.success(Unit) }
    override suspend fun refreshed() = Result.success(connection)
    override suspend fun signOut() = Unit

    private fun title(t: Title): RequestTitle {
        val own = requests.filter { it.ref == t.ref }.map { it.entry }
        val seasons = t.seasons.mapIndexed { i, episodes ->
            val n = i + 1
            RequestSeason(n, "Season $n", episodes, t.year + i, RequestRules.seasonState(n, 5.takeIf { n in t.available }, own, false))
        }
        return RequestTitle(item(t), t.ref, state(t, false), state(t, true), seasons, own)
    }

    private fun state(t: Title, is4k: Boolean): RequestState =
        RequestRules.titleState(4.takeIf { !is4k && t.available.isNotEmpty() }, requests.filter { it.ref == t.ref }.map { it.entry }, is4k, seerr = true)

    private fun item(t: Title) = MediaItem(
        server = Requests.SERVER, id = t.ref.id, type = t.ref.type, title = t.name, year = t.year, overview = t.overview,
        ids = ExternalIds(tmdb = t.ref.tmdbId.toString()),
        durationMs = t.minutes * 60_000L,
        poster = art("poster", t.slug, 500, 750), backdrop = art("backdrop", t.slug, 1280, 720),
        genres = t.genres, contentRating = t.cert, rating = t.rating,
        people = CAST.mapIndexed { i, (name, role) -> Person(name, role, photo = art("person", CAST_FACES[(i + t.ref.tmdbId) % CAST_FACES.size], 320, 320)) },
        request = state(t, false),
    )

    internal class Title(
        val slug: String, val ref: RequestRef, val name: String, val year: Int, val genres: List<String>, val overview: String,
        val rating: Double, val cert: String, val minutes: Int, val seasons: List<Int> = emptyList(), val available: List<Int> = emptyList(),
    )

    internal class Made(val ref: RequestRef, val entry: RequestEntry)

    companion object {
        private const val USER_ID = 7
        internal val CONNECTION = RequestConnection(
            RequestServerInfo("http://${DemoCatalog.HOST}:5055", "Movie Night", "3.5.2", RequestMediaServer.JELLYFIN, "Media Room", movies4k = true),
            RequestUser(USER_ID, "Alex", 32L or 1024L), RequestAuth.Session("demo"), // may request, also in 4K
        )

        private fun movie(id: Int) = RequestRef(MediaType.MOVIE, id)
        private fun tv(id: Int) = RequestRef(MediaType.SERIES, id)

        internal val TITLES = listOf(
            Title("glass-harbor", movie(995001), "Glass Harbor", 2025, listOf("Thriller", "Drama"),
                "A harbor pilot guiding ships through the fog hears a distress call in her own voice, sent from a boat that won't exist until spring.",
                7.8, "PG-13", 116),
            Title("north-of-winter", tv(995002), "North of Winter", 2023, listOf("Drama", "Mystery"),
                "Three generations of a ferry family keep an ice road open for a town that insists nobody lives on the other side.",
                8.2, "TV-14", 51, seasons = listOf(8, 8, 6), available = listOf(1)),
            Title("paper-tiger-club", movie(995003), "The Paper Tiger Club", 2023, listOf("Comedy"),
                "Four shy accountants start a self-defence class for people who would rather apologise, and accidentally win a tournament.",
                7.1, "PG", 101),
            Title("night-tram", movie(995004), "Night Tram", 2024, listOf("Mystery", "Drama"),
                "The last tram of the night gains one passenger at every stop. By the depot, the driver is the only one who paid.",
                7.4, "PG-13", 97),
            Title("signal-ridge", tv(995005), "Signal Ridge", 2024, listOf("Sci-Fi"),
                "A mountain relay station starts forwarding messages between two towns that were never connected.",
                7.9, "TV-14", 47, seasons = listOf(10, 10, 8, 8)),
            Title("lantern-coast", movie(995006), "Lantern Coast", 2022, listOf("Adventure", "Family"),
                "Two cousins row from light to light along a dark coast to bring back the colour their village lost in a storm.",
                7.6, "PG", 104),
            Title("violet-hour", movie(995007), "The Violet Hour", 2021, listOf("Romance"),
                "A piano tuner and a night nurse share one apartment in shifts and fall for each other's notes on the fridge.",
                7.3, "PG-13", 109),
            Title("harbor-nights", tv(995008), "Harbor Nights", 2022, listOf("Crime", "Drama"),
                "A customs officer and the smuggler she never caught open a restaurant together. The old crew keeps booking tables.",
                7.7, "TV-MA", 54, seasons = listOf(6, 6)),
        )

        internal val REQUESTS = listOf(
            Made(movie(995007), RequestEntry(101, RequestRules.DECLINED, false, USER_ID)),
            Made(tv(995002), RequestEntry(102, RequestRules.APPROVED, false, USER_ID, listOf(1))),
            Made(movie(995006), RequestEntry(103, RequestRules.APPROVED, false, USER_ID)),
            Made(movie(995003), RequestEntry(104, RequestRules.PENDING, false, USER_ID)),
        )

        private val CAST = listOf("Mara Ellison" to "Wren", "Theo Vance" to "Captain Hale", "Ines Okafor" to "Juniper", "Jonah Pryce" to "The Keeper", "Lena Hart" to "Odette", "Ravi Castell" to "August")
        private val CAST_FACES = listOf("mara-ellison", "theo-vance", "ines-okafor", "jonah-pryce", "lena-hart", "ravi-castell")

        private fun art(kind: String, slug: String, w: Int, h: Int) = Artwork("https://${DemoCatalog.HOST}/demo/$kind/$slug?width=$w&height=$h")

        fun titleOf(slug: String): Pair<String, String?>? = TITLES.firstOrNull { it.slug == slug }?.let { it.name to it.year.toString() }
    }
}
