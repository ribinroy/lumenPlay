package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.library.Extra
import com.ribin.lumenplay.core.library.ExtraKind
import com.ribin.lumenplay.core.library.Extras
import com.ribin.lumenplay.core.library.MissingEpisode
import com.ribin.lumenplay.core.library.PersonDetails
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.PersonKind
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.model.SignedInUser
import com.ribin.lumenplay.core.store.JellyfinConfig
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.StoredServers
import java.time.LocalDate

/**
 * Debug demo mode's made-up library (README screenshots): fictional titles, people, servers
 * and users. Every title, name, overview and year here is invented; the artwork is generated
 * on the device ([DemoArt]). Two fake servers share some titles (same made-up provider ids),
 * so merged cards, stacked source marks and the version picker all show.
 */
internal object DemoCatalog {
    const val HOST = "media.local"
    private const val TOKEN = "demo" // never sent anywhere: demo artwork + data never hit the network

    val plexServer = Server(ServerKind.PLEX, "demo-plex", "Home Server")
    val jellyfinServer = Server(ServerKind.JELLYFIN, "demo-jellyfin", "Media Room")

    val servers = StoredServers(
        plex = PlexConfig(
            baseUrl = "http://$HOST:32400", token = TOKEN, machineId = plexServer.id, serverName = plexServer.name,
            user = SignedInUser("Alex"),
        ),
        jellyfin = JellyfinConfig(
            baseUrl = "http://$HOST:8096", token = TOKEN, userId = "demo-user", userName = "Alex",
            serverId = jellyfinServer.id, serverName = jellyfinServer.name,
        ),
    )

    // ------------------------------------------------------------------ titles

    private class Title(
        val slug: String,
        val name: String,
        val year: Int,
        val genres: List<String>,
        val overview: String,
        val rating: Double,
        val cert: String,
        val minutes: Int,
        /** Which servers have it: "p" Plex, "j" Jellyfin, "pj" both. */
        val on: String,
        /** Shows only: episodes per season. */
        val seasons: List<Int> = emptyList(),
        val tagline: String? = null,
    )

    private val MOVIES = listOf(
        Title("glass-orchard", "The Glass Orchard", 2024, listOf("Drama", "Mystery"),
            "When a storm shatters the greenhouse her grandmother built, a botanist finds letters buried under the roots — and a family secret that grew for fifty years.",
            8.1, "PG-13", 124, "pj", tagline = "Some things only grow in the dark"),
        Title("northbound", "Northbound", 2023, listOf("Adventure", "Thriller"),
            "Two estranged brothers drive a failing truck across the tundra to deliver a cargo nobody will name, racing the last ferry before the ice closes in.",
            7.6, "R", 112, "pj", tagline = "The road ends where the ice begins"),
        Title("paper-lanterns", "Paper Lanterns", 2022, listOf("Romance", "Drama"),
            "Every summer a lantern maker and a night-ferry pilot meet on the same pier for one evening. This year, one of them doesn't come.",
            7.9, "PG", 108, "pj"),
        Title("quiet-meridian", "The Quiet Meridian", 2025, listOf("Sci-Fi", "Drama"),
            "Aboard a research station drifting along the terminator line of a tidally locked world, a linguist decodes a signal that answers before it's asked.",
            8.4, "PG-13", 131, "pj", tagline = "Listen to the light"),
        Title("cobalt-summer", "Cobalt Summer", 2024, listOf("Comedy", "Drama"),
            "Four friends spend the last summer before college restoring a lakeside cinema — and screening one impossible film.",
            7.2, "PG-13", 98, "pj"),
        Title("saltwater-hymn", "Saltwater Hymn", 2021, listOf("Drama"),
            "A choir director returns to her fishing village to rebuild the chapel choir, one stubborn voice at a time.",
            7.4, "PG", 117, "p"),
        Title("ember-and-ash", "Ember & Ash", 2019, listOf("Fantasy", "Action"),
            "The last smith of a fire-worshipping order must forge a blade that can cut the smoke-king's shadow from the sky.",
            6.9, "PG-13", 126, "p"),
        Title("low-tide-motel", "Low Tide Motel", 2020, listOf("Thriller", "Comedy"),
            "A night clerk, a lost wedding party and a suitcase that keeps coming back: nobody checks out of the Low Tide before sunrise.",
            7.0, "R", 101, "p"),
        Title("small-hours", "A Map of Small Hours", 2023, listOf("Drama"),
            "An insomniac cartographer starts mapping the city only as it exists between 2 and 5 a.m. — and someone starts following the map.",
            7.8, "PG-13", 113, "p"),
        Title("last-lighthouse", "The Last Lighthouse Keeper", 2018, listOf("Drama", "History"),
            "In 1962 the final keeper of an automated light refuses to leave his island, logging ships that no longer pass.",
            7.5, "PG", 119, "p"),
        Title("static-bloom", "Static Bloom", 2025, listOf("Sci-Fi", "Thriller"),
            "A radio astronomer discovers that the interference ruining her data is shaped exactly like a flower opening.",
            7.3, "PG-13", 109, "p"),
        Title("velvet-circuit", "Velvet Circuit", 2021, listOf("Action", "Sci-Fi"),
            "A getaway driver with a borrowed memory races through a neon city that rewrites its own streets every night.",
            6.8, "R", 104, "p"),
        Title("marrow-hill", "Wolves of Marrow Hill", 2022, listOf("Thriller", "Mystery"),
            "A wildlife ranger tracking a missing pack uncovers a town that would rather the wolves stayed lost.",
            7.1, "R", 115, "p"),
        Title("kite-season", "Kite Season", 2020, listOf("Family", "Comedy"),
            "A grandfather and his eight-year-old granddaughter enter the windiest kite festival on the coast with a kite made from old maps.",
            7.7, "G", 94, "j"),
        Title("iron-orchids", "Iron Orchids", 2024, listOf("Action", "Drama"),
            "Three retired stunt performers reunite for one last job: rescuing the film set that made them famous.",
            6.7, "PG-13", 107, "j"),
        Title("midnight-atlas", "Midnight Atlas", 2023, listOf("Animation", "Adventure"),
            "A paper-folding girl and a clockwork fox follow a star map that only appears on the darkest night of the year.",
            8.0, "PG", 96, "j", tagline = "Follow the stars that aren't there"),
        Title("cartographers-daughter", "The Cartographer's Daughter", 2019, listOf("Drama", "History"),
            "Charting an uncharted coastline in 1789, a young mapmaker hides her name — and the island her father swore never to draw.",
            7.6, "PG-13", 128, "j"),
        Title("copper-moon", "Under a Copper Moon", 2025, listOf("Western", "Drama"),
            "A retired stagecoach guard escorts a stolen telescope across the desert so a schoolteacher can watch one eclipse.",
            7.4, "PG-13", 118, "j"),
    )

    private val SHOWS = listOf(
        Title("northern-static", "Northern Static", 2022, listOf("Sci-Fi", "Mystery"),
            "In a remote Arctic town every radio picks up the same broadcast — from a station that closed forty years ago.",
            8.3, "TV-14", 52, "pj", seasons = listOf(8, 8)),
        Title("harbor-line", "The Harbor Line", 2021, listOf("Drama"),
            "The crew of a failing ferry company fights to keep the last line between three islands running.",
            7.9, "TV-14", 48, "p", seasons = listOf(8, 8, 6)),
        Title("fable-and-fern", "Fable & Fern", 2023, listOf("Comedy"),
            "Two rival booksellers share one tiny shop after a lease mix-up and discover they're writing the same novel.",
            7.6, "TV-PG", 28, "pj", seasons = listOf(10)),
        Title("starfall-academy", "Starfall Academy", 2024, listOf("Fantasy", "Adventure"),
            "Students at a school built inside a fallen star learn to bend light — and why the star fell.",
            7.8, "TV-PG", 44, "p", seasons = listOf(8)),
        Title("ridgeline", "Ridgeline", 2020, listOf("Thriller"),
            "A mountain rescue team on a remote ridge realises the hikers they save keep describing the same stranger.",
            7.5, "TV-MA", 50, "p", seasons = listOf(6, 6)),
        Title("night-bakery", "The Night Bakery", 2023, listOf("Comedy", "Drama"),
            "Between midnight and dawn, a bakery feeds the city's night workers — and keeps their secrets.",
            7.7, "TV-14", 32, "p", seasons = listOf(8)),
        Title("ninth-signal", "Ninth Signal", 2025, listOf("Mystery", "Sci-Fi"),
            "Nine lighthouses along one coast start blinking in a pattern no keeper programmed.",
            8.0, "TV-14", 46, "j", seasons = listOf(6)),
        Title("driftwood-county", "Driftwood County", 2019, listOf("Drama", "Crime"),
            "A small-town sheriff and a big-city reporter untangle a decades-old flood that changed the river's course.",
            7.4, "TV-MA", 55, "j", seasons = listOf(8, 8)),
        Title("glasswater-bay", "Glasswater Bay", 2021, listOf("Drama"),
            "Three generations of a boatbuilding family weather one storm season on a bay that freezes like glass.",
            7.3, "TV-PG", 47, "p", seasons = listOf(6)),
        Title("orbit-diaries", "The Orbit Diaries", 2024, listOf("Comedy", "Sci-Fi"),
            "Six strangers win a lottery for a year on an orbital hotel that is very much still under construction.",
            7.5, "TV-14", 30, "j", seasons = listOf(8)),
        Title("lanternfall", "Lanternfall", 2022, listOf("Fantasy", "Adventure"),
            "When the sky lanterns that guard a valley start falling, an apprentice lamplighter climbs to find out why.",
            8.1, "TV-PG", 49, "pj", seasons = listOf(6, 6)),
        Title("quiet-frequencies", "Quiet Frequencies", 2023, listOf("Mystery"),
            "A late-night radio host takes calls from listeners describing events that haven't happened yet.",
            7.7, "TV-14", 44, "p", seasons = listOf(8)),
        Title("salt-and-cedar", "Salt & Cedar", 2020, listOf("Drama", "Romance"),
            "Two rival restaurants on the same harbour pier, one shared kitchen garden and a decade of grudges.",
            7.2, "TV-PG", 41, "j", seasons = listOf(10)),
        Title("coldharbour", "Coldharbour", 2025, listOf("Crime", "Thriller"),
            "A harbour-master turned detective reopens the case of a ship that docked with no crew aboard.",
            7.9, "TV-MA", 54, "pj", seasons = listOf(6)),
    )

    private val EPISODE_WORDS = listOf(
        "Pilot Light", "The Long Hour", "Undertow", "Paper Walls", "Signal Fire", "Cold Open", "Low Orbit", "Weathervane",
        "Second Tide", "The Quiet Part", "Glass Houses", "Static", "Northern Lights", "Thaw", "Driftwood", "Overture",
        "Lantern Hour", "Small Mercies", "Crosswind", "The Far Shore", "Afterglow", "Dead Reckoning", "Fault Lines", "Homecoming",
    )

    private val PEOPLE = listOf(
        "Mara Ellison", "Theo Vance", "Ines Okafor", "Jonah Pryce", "Lena Hart", "Ravi Castell", "Saoirse Lund", "Mateo Brandt",
        "Yuki Haldane", "Corin Ashby", "Priya Nolan", "Elias Mercer", "Noor Calloway", "Felix Arden", "Hana Rowe", "Dmitri Vale",
    )
    private val CHARACTERS = listOf(
        "Wren", "Captain Hale", "Dr. Ivo Marsh", "Juniper", "Sheriff Dunn", "Odette", "Cass", "Father Lowell",
        "Mika", "The Keeper", "Rosalind", "Tobias", "Agent Sorrel", "Nell", "August", "Vera",
    )

    // ------------------------------------------------------------------ libraries

    private fun lib(server: Server, id: String, title: String, kind: LibraryKind) = Library(server, id, title, kind)

    val libraries: Map<ServerKind, List<Library>> = mapOf(
        ServerKind.PLEX to listOf(lib(plexServer, "1", "Movies", LibraryKind.MOVIES), lib(plexServer, "2", "TV Shows", LibraryKind.SHOWS)),
        ServerKind.JELLYFIN to listOf(lib(jellyfinServer, "jm", "Films", LibraryKind.MOVIES), lib(jellyfinServer, "js", "Series", LibraryKind.SHOWS)),
    )

    // ------------------------------------------------------------------ items

    private const val DAY = 86_400_000L
    /** The catalogue's "now" (dates are relative to it; the spec export reads it). */
    internal val now = System.currentTimeMillis()

    private fun server(kind: ServerKind) = if (kind == ServerKind.PLEX) plexServer else jellyfinServer
    private fun code(kind: ServerKind) = if (kind == ServerKind.PLEX) "p" else "j"

    /** Made-up provider ids, shared by both servers' copies (that's what merges them). */
    private fun ids(index: Int, show: Boolean) = ExternalIds(
        imdb = "tt9%06d".format(index + if (show) 500 else 100),
        tmdb = (990_000 + index + if (show) 500 else 0).toString(),
    )

    private fun art(kind: String, slug: String) = Artwork("/demo/$kind/$slug", "1")

    /**
     * Demo clear logos: most titles have one; [NO_LOGO] titles show their name, and
     * [JELLYFIN_ONLY_LOGO] titles have one on Jellyfin only (the merged card takes the other
     * copy's). Web: demo.ts (same lists).
     */
    private val NO_LOGO = setOf("northbound", "harbor-line", "small-hours", "kite-season", "ridgeline", "salt-and-cedar")
    private val JELLYFIN_ONLY_LOGO = setOf("quiet-meridian")
    private fun logo(kind: ServerKind, slug: String) =
        if (slug in NO_LOGO || (slug in JELLYFIN_ONLY_LOGO && kind != ServerKind.JELLYFIN)) null else art("logo", slug)

    private fun versionsFor(kind: ServerKind, i: Int): List<MediaVersion> =
        if (kind == ServerKind.PLEX) listOf(
            if (i % 3 == 0) MediaVersion("v1", "4K", "HDR10", "Atmos", "hevc", "mkv", 38_400_000_000L)
            else MediaVersion("v1", "1080p", null, "5.1", "h264", "mkv", 9_800_000_000L),
        ) else listOf(
            if (i % 3 == 0) MediaVersion("v1", "1080p", null, "5.1", "hevc", "mkv", 7_600_000_000L)
            else MediaVersion("v1", "4K", "Dolby Vision", "7.1", "hevc", "mkv", 41_200_000_000L),
        )

    /** Titles with several files, to try the picker: one movie on Jellyfin, half a season on Plex (tv/web/src/demo.ts moreFiles: the same). */
    private fun moreFiles(kind: ServerKind, slug: String, s: Int = 0, e: Int = 0): List<MediaVersion> = when {
        kind == ServerKind.JELLYFIN && slug == "glass-orchard" -> listOf(
            MediaVersion("v2", "1080p", null, "5.1", "hevc", "mkv", 9_100_000_000L, name = "1080p Directors Cut"),
            MediaVersion("v3", "720p", null, "Stereo", "h264", "mp4", 2_300_000_000L, name = "720p"),
        )
        kind == ServerKind.PLEX && slug == "northern-static" && s == 2 && e % 2 == 0 -> listOf(
            MediaVersion("v2", "720p", null, "Stereo", "h264", "mp4", 1_200_000_000L, name = "720p"),
        )
        else -> emptyList()
    }

    /** Cast with ids as the servers give them (a person id per server: the person page opens from them). */
    private fun people(i: Int, kind: ServerKind): List<Person> = buildList {
        for (k in 0 until 6) {
            val p = PEOPLE[(i * 5 + k * 3) % PEOPLE.size]
            add(Person(p, CHARACTERS[(i + k * 7) % CHARACTERS.size], PersonKind.ACTOR, photo = art("person", slugOf(p)), id = slugOf(p), server = server(kind)))
        }
        val d = PEOPLE[(i * 7 + 11) % PEOPLE.size]
        add(Person(d, "Director", PersonKind.DIRECTOR, photo = art("person", slugOf(d)), id = slugOf(d), server = server(kind)))
    }

    private val PLACES = listOf(
        "Lyon, France", "Cork, Ireland", "Lagos, Nigeria", "Portland, Oregon, USA", "Gothenburg, Sweden", "Pune, India",
        "Melbourne, Australia", "Hamburg, Germany",
    )

    /** The demo person's Jellyfin details (Plex servers have none, as for real): invented people, invented lives. */
    fun personDetails(server: Server, name: String): PersonDetails? {
        val i = PEOPLE.indexOf(name).takeIf { it >= 0 } ?: return null
        val place = PLACES[i % PLACES.size]
        val first = name.substringBefore(' ')
        return PersonDetails(
            server = server, id = slugOf(name), name = name,
            overview = "$name grew up in ${place.substringBefore(',')} and started out on the stage before moving to film. " +
                "$first is known for quiet, precise performances in character-driven dramas and for a long run of ensemble work " +
                "with the same small circle of directors, often playing people who say less than they mean.",
            birthDate = "%d-%02d-%02d".format(1958 + (i * 7) % 36, 1 + i % 12, 2 + (i * 3) % 26),
            deathDate = if (i == 13) "2021-03-14" else null,
            birthPlace = place,
            photo = art("person", slugOf(name)),
            ids = ExternalIds(imdb = "nm${9000000 + i * 137}", tmdb = "${5000000 + i}"),
        )
    }

    private fun slugOf(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.replace(' ', '-')

    private fun movie(kind: ServerKind, t: Title, i: Int): MediaItem = MediaItem(
        server = server(kind),
        id = "${code(kind)}m$i",
        type = MediaType.MOVIE,
        title = t.name,
        year = t.year,
        overview = t.overview,
        ids = ids(i, show = false),
        durationMs = t.minutes * 60_000L,
        poster = art("poster", t.slug),
        backdrop = art("backdrop", t.slug),
        logo = logo(kind, t.slug),
        genres = t.genres,
        contentRating = t.cert,
        releaseDate = "%d-%02d-%02d".format(t.year, 1 + i % 12, 3 + i % 25),
        addedAtMs = now - (i * 2 + (if (kind == ServerKind.PLEX) 1 else 3)) * DAY,
        libraryId = libraries.getValue(kind)[0].id,
        versions = versionsFor(kind, i) + moreFiles(kind, t.slug),
        people = people(i, kind),
        rating = t.rating,
    )

    private fun show(kind: ServerKind, t: Title, i: Int): MediaItem = MediaItem(
        server = server(kind),
        id = "${code(kind)}s$i",
        type = MediaType.SERIES,
        title = t.name,
        year = t.year,
        overview = t.overview,
        ids = ids(i, show = true),
        poster = art("poster", t.slug),
        backdrop = art("backdrop", t.slug),
        logo = logo(kind, t.slug),
        genres = t.genres,
        contentRating = t.cert,
        releaseDate = "%d-%02d-%02d".format(t.year, 1 + i % 12, 5 + i % 20),
        addedAtMs = now - (i * 3 + (if (kind == ServerKind.PLEX) 2 else 4)) * DAY,
        libraryId = libraries.getValue(kind)[1].id,
        people = people(i + 20, kind),
        rating = t.rating,
        unwatchedCount = t.seasons.sum() - 3, started = true,
        childCount = t.seasons.size,
    )

    private fun season(series: MediaItem, n: Int, count: Int) = series.copy(
        id = "${series.id}-s$n",
        type = MediaType.SEASON,
        title = "Season $n",
        seriesTitle = series.title,
        seriesId = series.id,
        seasonNumber = n,
        ids = ExternalIds(),
        people = emptyList(),
        childCount = count,
    )

    private fun episode(series: MediaItem, t: Title, s: Int, e: Int, showIndex: Int): MediaItem = MediaItem(
        server = series.server,
        id = "${series.id}-s$s-e$e",
        type = MediaType.EPISODE,
        title = EPISODE_WORDS[(showIndex * 7 + s * 5 + e) % EPISODE_WORDS.size],
        year = t.year + s - 1,
        overview = "${t.name}, season $s: ${EPISODE_LINES[(showIndex + s + e) % EPISODE_LINES.size]}",
        durationMs = t.minutes * 60_000L,
        poster = series.poster,
        backdrop = series.backdrop,
        logo = series.logo,
        still = art("still", "${t.slug}-$s-$e"),
        seriesTitle = t.name,
        seriesId = series.id,
        seasonId = "${series.id}-s$s",
        seasonNumber = s,
        episodeNumber = e,
        genres = t.genres,
        contentRating = t.cert,
        libraryId = series.libraryId,
        versions = versionsFor(series.server.kind, showIndex + e) + moreFiles(series.server.kind, t.slug, s, e),
    )

    private val EPISODE_LINES = listOf(
        "an old friend arrives with a warning nobody wants to hear.",
        "the crew splits up to chase two leads before the storm hits.",
        "a long-buried recording surfaces at the worst possible moment.",
        "everyone keeps a secret for one more night.",
        "a deal is struck that will cost more than anyone admits.",
        "the town gathers for a festival while something waits offshore.",
    )

    private class DemoExtra(val name: String, val kind: ExtraKind, val seconds: Int, val on: String)

    /** Extras per slug (web: demo.ts EXTRAS, the same). */
    private val EXTRAS = mapOf(
        "glass-orchard" to listOf(
            DemoExtra("Building the Greenhouse", ExtraKind.BEHIND_THE_SCENES, 744, "pj"), DemoExtra("Glass and Light", ExtraKind.FEATURETTE, 333, "j"),
            DemoExtra("The Letters We Cut", ExtraKind.DELETED_SCENE, 161, "p"), DemoExtra("A Conversation in the Orchard", ExtraKind.INTERVIEW, 487, "j"),
            DemoExtra("Official Trailer", ExtraKind.TRAILER, 125, "pj"), DemoExtra("Teaser", ExtraKind.TRAILER, 58, "j"),
        ),
        "northern-static" to listOf(DemoExtra("Inside the Station", ExtraKind.BEHIND_THE_SCENES, 552, "pj"), DemoExtra("The Missing Hour", ExtraKind.DELETED_SCENE, 200, "j")),
    )

    /** What [of]'s demo server keeps with it. */
    fun extras(of: MediaItem): List<Extra> {
        val slug = of.poster?.path?.substringAfterLast('/')
        return EXTRAS[slug].orEmpty().mapIndexedNotNull { i, x ->
            if (code(of.server.kind) !in x.on) null
            else Extras.of(of.copy(id = "${of.id}-x${i + 1}", title = x.name, overview = null, durationMs = x.seconds * 1000L, poster = art("still", "$slug-9-${i + 1}")), x.kind, of)
        }
    }

    // ------------------------------------------------------------------ per server

    class ServerData(
        val movies: List<MediaItem>,
        val shows: List<MediaItem>,
        val seasons: Map<String, List<MediaItem>>,
        val episodes: Map<String, List<MediaItem>>,
        val continueWatching: List<MediaItem>,
        val upNext: List<MediaItem>,
    ) {
        val all: List<MediaItem> get() = movies + shows
        val byId: Map<String, MediaItem> by lazy {
            (movies + shows + seasons.values.flatten() + episodes.values.flatten()).associateBy { it.id }
        }
    }

    // only kinds with demo libraries (Emby has none yet: building it crashed demo mode)
    val data: Map<ServerKind, ServerData> by lazy { ServerKind.entries.filter { it in libraries }.associateWith(::build) }

    private fun build(kind: ServerKind): ServerData {
        val c = code(kind)
        val movies = MOVIES.mapIndexedNotNull { i, t -> if (c in t.on) movie(kind, t, i) else null }
        val shows = SHOWS.mapIndexedNotNull { i, t -> if (c in t.on) show(kind, t, i) else null }
        val seasons = HashMap<String, List<MediaItem>>()
        val episodes = HashMap<String, List<MediaItem>>()
        shows.forEach { sh ->
            val i = SHOWS.indexOfFirst { it.name == sh.title }
            val t = SHOWS[i]
            seasons[sh.id] = t.seasons.mapIndexed { si, n -> season(sh, si + 1, n) }
            t.seasons.forEachIndexed { si, n ->
                episodes["${sh.id}-s${si + 1}"] = (1..n).map { e -> episode(sh, t, si + 1, e, i) }
            }
        }
        fun ep(slug: String, s: Int, e: Int): MediaItem? {
            val sh = shows.firstOrNull { it.poster?.path?.endsWith("/$slug") == true } ?: return null
            return episodes["${sh.id}-s$s"]?.getOrNull(e - 1)
        }
        fun mv(slug: String) = movies.firstOrNull { it.poster?.path?.endsWith("/$slug") == true }
        fun MediaItem.at(fraction: Double, hoursAgo: Int) =
            copy(resumePositionMs = ((durationMs ?: 0L) * fraction).toLong(), lastPlayedAtMs = now - hoursAgo * 3_600_000L)

        val cw: List<MediaItem>
        val next: List<MediaItem>
        if (kind == ServerKind.PLEX) {
            cw = listOfNotNull(
                mv("glass-orchard")?.at(0.46, 2),
                ep("northern-static", 2, 4)?.at(0.31, 5),
                ep("harbor-line", 3, 2)?.at(0.62, 20),
                mv("small-hours")?.at(0.18, 30),
                mv("quiet-meridian")?.at(0.55, 44),
            )
            next = listOfNotNull(ep("ridgeline", 1, 3), ep("starfall-academy", 1, 2), ep("night-bakery", 1, 5), ep("fable-and-fern", 1, 6))
        } else {
            cw = listOfNotNull(
                mv("paper-lanterns")?.at(0.22, 3),
                ep("fable-and-fern", 1, 5)?.at(0.4, 9),
                mv("midnight-atlas")?.at(0.71, 26),
                mv("quiet-meridian")?.at(0.55, 44),
            )
            next = listOfNotNull(ep("ninth-signal", 1, 2), ep("driftwood-county", 2, 1), ep("northern-static", 2, 5))
        }
        return ServerData(movies, shows, seasons, episodes, cw, next)
    }

    /** A title by the player route's server key ("PLEX:demo-plex") and id, as the demo shows it. */
    fun playable(serverKey: String, id: String): MediaItem? {
        val d = data.entries.firstOrNull { (k, _) -> "$k:${server(k).id}" == serverKey }?.value ?: return null
        val item = d.continueWatching.firstOrNull { it.id == id } ?: d.byId[id] ?: return null
        return DemoWatched.apply(item)
    }

    /**
     * Every episode of [item]'s show, as the player's episode shelf gets them from a server
     * (the web demo's `demoShowEpisodes`): episodes before the show's Continue Watching one
     * are watched, that one is part-way.
     */
    fun showEpisodes(item: MediaItem): List<MediaItem> {
        val d = data[item.server.kind] ?: return emptyList()
        val show = item.seriesId ?: return emptyList()
        val all = d.seasons[show].orEmpty().flatMap { d.episodes[it.id].orEmpty() }
        val cw = d.continueWatching.firstOrNull { it.seriesId == show }
        fun before(e: MediaItem, c: MediaItem): Boolean {
            val es = e.seasonNumber ?: 0
            val cs = c.seasonNumber ?: 0
            return es < cs || (es == cs && (e.episodeNumber ?: 0) < (c.episodeNumber ?: 0))
        }
        return all.map { e ->
            val marked = when {
                cw == null -> e
                e.id == cw.id -> e.copy(resumePositionMs = cw.resumePositionMs, lastPlayedAtMs = cw.lastPlayedAtMs)
                before(e, cw) -> e.copy(played = true)
                else -> e
            }
            DemoWatched.apply(marked)
        }
    }

    /**
     * What the demo's Jellyfin knows about but doesn't have (Details' missing / upcoming cards; the
     * web demo's `demoMissing`): after "Fable & Fern"'s ten episodes one that aired five days
     * ago and one that airs in nine — always relative to today.
     */
    fun missingEpisodes(kind: ServerKind, seasonId: String, today: LocalDate = LocalDate.now()): List<MissingEpisode> {
        val d = data[kind]?.takeIf { kind != ServerKind.PLEX } ?: return emptyList()
        val show = d.shows.firstOrNull { it.poster?.path?.endsWith("/fable-and-fern") == true && seasonId == "${it.id}-s1" } ?: return emptyList()
        fun ep(n: Int, title: String, overview: String, airs: LocalDate) = MissingEpisode(
            server = show.server, id = "$seasonId-e$n", title = title, seriesTitle = show.title, seasonNumber = 1, episodeNumber = n,
            overview = overview, premiere = airs.toString(), still = art("still", "fable-and-fern-1-$n"), backdrop = show.backdrop,
        )
        return listOf(
            ep(11, "The Borrowed Ending", "A customer returns a novel with its last chapter rewritten — in both booksellers' handwriting.", today.minusDays(5)),
            ep(12, "Last Page First", "With the lease up for renewal, the shop opens for one night only, and the shelves run backwards.", today.plusDays(9)),
        )
    }

    /** Fictional person refs for Search. */
    val peopleNames: List<String> get() = PEOPLE
}
