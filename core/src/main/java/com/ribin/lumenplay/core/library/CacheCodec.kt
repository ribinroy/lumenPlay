package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.ExternalIds
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.MediaVersion
import com.ribin.lumenplay.core.model.Person
import com.ribin.lumenplay.core.model.PersonKind
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * The on-disk JSON of the app's two disk caches — the last Home ([encodeHome] / [decodeHome])
 * and the watched-elsewhere lookups ([encodeWatched] / [decodeWatched]). Hand-written over the
 * kotlinx.serialization tree API (no reflection, no compiler plugin), so R8's renaming between
 * releases can't break it the way Java serialization did. Each file carries a schema version
 * ([HOME_VERSION] / [WATCHED_VERSION]): another version, a different tag or anything malformed
 * decodes to null, and the caller just starts without a cache. Pure: JVM-tested (round trip).
 * Holds titles / artwork paths only — never a token.
 */
object CacheCodec {
    const val HOME_VERSION = 1
    const val WATCHED_VERSION = 1

    private val json = Json { ignoreUnknownKeys = true }

    // ── Home ────────────────────────────────────────────────────────────────────────────

    fun encodeHome(tag: String, s: HomeSnapshot): String = buildJsonObject {
        put("v", HOME_VERSION)
        put("tag", tag)
        put("at", s.loadedAtMs)
        put("rows", buildJsonArray { s.rows.forEach { add(row(it)) } })
        list("libs", s.libraries) { library(it) }
        list("failed", s.failedServers) { server(it) }
    }.toString()

    /** The snapshot stored for [tag]; null for another tag / version or a damaged file. */
    fun decodeHome(text: String, tag: String): HomeSnapshot? = runCatching {
        val o = json.parseToJsonElement(text).jsonObj()
        if (o.int("v") != HOME_VERSION || o.string("tag") != tag) return null
        HomeSnapshot(
            rows = o.objs("rows").map(::readRow),
            libraries = o.objs("libs").map(::readLibrary),
            failedServers = o.items("failed").map(::readServer),
            loadedAtMs = o.long("at") ?: 0L,
        )
    }.getOrNull()

    private fun row(r: HomeRow) = buildJsonObject {
        put("k", r.key)
        put("kind", r.kind.name)
        put("t", r.title)
        r.subtitle?.let { put("st", it) }
        put("style", r.style.name)
        put("items", buildJsonArray { r.items.forEach { add(title(it)) } })
    }

    private fun readRow(o: JsonObject) = HomeRow(
        key = o.req("k"),
        kind = HomeRowKind.valueOf(o.req("kind")),
        title = o.req("t"),
        subtitle = o.string("st"),
        style = CardStyle.valueOf(o.req("style")),
        items = o.objs("items").map(::readTitle),
    )

    /** [MergedTitle.versions] holds the primary first: stored once (no "p" then). */
    private fun title(t: MergedTitle) = buildJsonObject {
        val primaryFirst = t.versions.firstOrNull() == t.primary
        if (!primaryFirst) put("p", item(t.primary))
        put("vs", buildJsonArray { t.versions.forEach { add(item(it)) } })
        t.watched?.let { w -> put("w", buildJsonArray { w.forEach { add(JsonPrimitive(it.name)) } }) }
    }

    private fun readTitle(o: JsonObject): MergedTitle {
        val versions = o.objs("vs").map(::readItem)
        val primary = o.obj("p")?.let(::readItem) ?: versions.first()
        val watched = (o["w"] as? JsonArray)?.map { ServerKind.valueOf((it as JsonPrimitive).content) }
        return MergedTitle(primary, if (versions.isEmpty()) listOf(primary) else versions, watched)
    }

    // ── watched elsewhere ───────────────────────────────────────────────────────────────

    /** One cached lookup: when it ran and the other servers' copies it found. */
    data class WatchedEntry(val atMs: Long, val found: List<MediaItem>)

    fun encodeWatched(entries: Map<String, WatchedEntry>): String = buildJsonObject {
        put("v", WATCHED_VERSION)
        put("e", buildJsonArray {
            entries.forEach { (k, e) ->
                add(buildJsonObject {
                    put("k", k)
                    put("at", e.atMs)
                    put("f", buildJsonArray { e.found.forEach { add(item(it)) } })
                })
            }
        })
    }.toString()

    /** The stored lookups in their order; null for another version or a damaged file. */
    fun decodeWatched(text: String): LinkedHashMap<String, WatchedEntry>? = runCatching {
        val o = json.parseToJsonElement(text).jsonObj()
        if (o.int("v") != WATCHED_VERSION) return null
        LinkedHashMap<String, WatchedEntry>().apply {
            o.objs("e").forEach { e -> put(e.req("k"), WatchedEntry(e.long("at") ?: 0L, e.objs("f").map(::readItem))) }
        }
    }.getOrNull()

    // ── model pieces ────────────────────────────────────────────────────────────────────

    /** [kind, id, name] */
    private fun server(s: Server): JsonElement = buildJsonArray { add(JsonPrimitive(s.kind.name)); add(JsonPrimitive(s.id)); add(JsonPrimitive(s.name)) }

    private fun readServer(e: JsonElement): Server {
        val a = e as JsonArray
        return Server(ServerKind.valueOf(a.str(0)), a.str(1), a.str(2))
    }

    private fun library(l: Library) = buildJsonObject {
        put("s", server(l.server)); put("id", l.id); put("t", l.title); put("kind", l.kind.name)
    }

    private fun readLibrary(o: JsonObject) = Library(readServer(o["s"]!!), o.req("id"), o.req("t"), LibraryKind.valueOf(o.req("kind")))

    private fun art(a: Artwork) = buildJsonObject { put("p", a.path); a.tag?.let { put("t", it) } }

    private fun readArt(o: JsonObject) = Artwork(o.req("p"), o.string("t"))

    private fun version(v: MediaVersion) = buildJsonObject {
        v.id?.let { put("id", it) }
        v.resolution?.let { put("res", it) }
        v.hdr?.let { put("hdr", it) }
        v.audio?.let { put("au", it) }
        v.videoCodec?.let { put("vc", it) }
        v.container?.let { put("c", it) }
        v.sizeBytes?.let { put("sz", it) }
        v.name?.let { put("n", it) }
        v.height?.let { put("h", it) }
        v.bitrateKbps?.let { put("br", it) }
        v.durationMs?.let { put("d", it) }
        if (v.linked) put("lk", true)
    }

    private fun readVersion(o: JsonObject) = MediaVersion(o.string("id"), o.string("res"), o.string("hdr"), o.string("au"), o.string("vc"), o.string("c"), o.long("sz"),
        name = o.string("n"), height = o.long("h")?.toInt(), bitrateKbps = o.long("br")?.toInt(), durationMs = o.long("d"),
        linked = o.bool("lk") ?: false)

    private fun person(p: Person) = buildJsonObject {
        put("n", p.name)
        p.role?.let { put("r", it) }
        put("kind", p.kind.name)
        p.photoUrl?.let { put("pu", it) }
        p.photo?.let { put("ph", art(it)) }
        p.id?.let { put("id", it) }
        p.server?.let { put("s", server(it)) }
    }

    private fun readPerson(o: JsonObject) = Person(
        name = o.req("n"),
        role = o.string("r"),
        kind = PersonKind.valueOf(o.req("kind")),
        photoUrl = o.string("pu"),
        photo = o.obj("ph")?.let(::readArt),
        id = o.string("id"),
        server = o["s"]?.let(::readServer),
    )

    /** Every [MediaItem] field (defaults left out). */
    private fun item(i: MediaItem) = buildJsonObject {
        put("s", server(i.server))
        put("id", i.id)
        put("type", i.type.name)
        put("t", i.title)
        i.year?.let { put("y", it) }
        i.overview?.let { put("ov", it) }
        if (!i.ids.isEmpty) put("ids", buildJsonObject {
            i.ids.imdb?.let { put("imdb", it) }; i.ids.tmdb?.let { put("tmdb", it) }; i.ids.tvdb?.let { put("tvdb", it) }
        })
        i.durationMs?.let { put("dur", it) }
        if (i.resumePositionMs != 0L) put("pos", i.resumePositionMs)
        if (i.played) put("played", true)
        i.poster?.let { put("poster", art(it)) }
        i.backdrop?.let { put("bd", art(it)) }
        i.still?.let { put("still", art(it)) }
        i.logo?.let { put("logo", art(it)) }
        i.seriesTitle?.let { put("serT", it) }
        i.seriesId?.let { put("serId", it) }
        i.seasonNumber?.let { put("sn", it) }
        i.episodeNumber?.let { put("en", it) }
        i.seasonId?.let { put("seaId", it) }
        strings("genres", i.genres)
        i.contentRating?.let { put("cr", it) }
        i.releaseDate?.let { put("rel", it) }
        i.addedAtMs?.let { put("added", it) }
        i.lastPlayedAtMs?.let { put("lastPlayed", it) }
        i.libraryId?.let { put("lib", it) }
        list("vers", i.versions) { version(it) }
        list("people", i.people) { person(it) }
        i.trailerId?.let { put("tr", it) }
        if (i.hasLocalTrailer) put("localTr", true)
        strings("yt", i.remoteTrailerYoutubeIds)
        i.unwatchedCount?.let { put("unw", it) }
        i.sortTitle?.let { put("sortT", it) }
        i.rating?.let { put("rat", it) }
        i.childCount?.let { put("cc", it) }
        if (i.fileCount > 0) put("fc", i.fileCount)
        i.plexGuid?.let { put("guid", it) }
        if (i.favorite) put("fav", true)
        i.request?.let { put("req", it.name) }
    }

    private fun readItem(o: JsonObject) = MediaItem(
        server = readServer(o["s"]!!),
        id = o.req("id"),
        type = MediaType.valueOf(o.req("type")),
        title = o.req("t"),
        year = o.int("y"),
        overview = o.string("ov"),
        ids = o.obj("ids")?.let { ExternalIds(it.string("imdb"), it.string("tmdb"), it.string("tvdb")) } ?: ExternalIds(),
        durationMs = o.long("dur"),
        resumePositionMs = o.long("pos") ?: 0L,
        played = o.bool("played") ?: false,
        poster = o.obj("poster")?.let(::readArt),
        backdrop = o.obj("bd")?.let(::readArt),
        still = o.obj("still")?.let(::readArt),
        logo = o.obj("logo")?.let(::readArt),
        seriesTitle = o.string("serT"),
        seriesId = o.string("serId"),
        seasonNumber = o.int("sn"),
        episodeNumber = o.int("en"),
        seasonId = o.string("seaId"),
        genres = o.strings("genres"),
        contentRating = o.string("cr"),
        releaseDate = o.string("rel"),
        addedAtMs = o.long("added"),
        lastPlayedAtMs = o.long("lastPlayed"),
        libraryId = o.string("lib"),
        versions = o.objs("vers").map(::readVersion),
        people = o.objs("people").map(::readPerson),
        trailerId = o.string("tr"),
        hasLocalTrailer = o.bool("localTr") ?: false,
        remoteTrailerYoutubeIds = o.strings("yt"),
        unwatchedCount = o.int("unw"),
        sortTitle = o.string("sortT"),
        fileCount = o.int("fc") ?: 0,
        rating = o.double("rat"),
        childCount = o.int("cc"),
        plexGuid = o.string("guid"),
        favorite = o.bool("fav") ?: false,
        request = o.string("req")?.let(RequestState::valueOf),
    )

    // ── helpers (exact: a string stays a string, "" included) ───────────────────────────

    private fun <T> JsonObjectBuilder.list(key: String, xs: List<T>, f: (T) -> JsonElement) {
        if (xs.isNotEmpty()) put(key, buildJsonArray { xs.forEach { add(f(it)) } })
    }

    private fun JsonObjectBuilder.strings(key: String, xs: List<String>) = list(key, xs) { JsonPrimitive(it) }

    private fun JsonElement.jsonObj(): JsonObject = this as? JsonObject ?: error("not an object")
    private fun JsonObject.prim(k: String): JsonPrimitive? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }
    private fun JsonObject.string(k: String): String? = prim(k)?.takeIf { it.isString }?.content
    private fun JsonObject.req(k: String): String = string(k) ?: error("missing $k")
    private fun JsonObject.long(k: String): Long? = prim(k)?.takeIf { !it.isString }?.longOrNull
    private fun JsonObject.int(k: String): Int? = prim(k)?.takeIf { !it.isString }?.intOrNull
    private fun JsonObject.double(k: String): Double? = prim(k)?.takeIf { !it.isString }?.doubleOrNull
    private fun JsonObject.bool(k: String): Boolean? = prim(k)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.items(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()
    private fun JsonObject.objs(k: String): List<JsonObject> = items(k).map { it.jsonObj() }
    private fun JsonObject.strings(k: String): List<String> = items(k).map { (it as JsonPrimitive).also { p -> require(p.isString) }.content }
    private fun JsonArray.str(i: Int): String = (this[i] as JsonPrimitive).also { require(it.isString) }.content
}
