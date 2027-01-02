package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.PlexSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.trimUrl
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.PlaybackReporter
import com.ribin.lumenplay.core.playback.PlexReporter
import com.ribin.lumenplay.core.playback.ReportEvent
import com.ribin.lumenplay.core.playback.ReportState
import com.ribin.lumenplay.core.plex.PlexWrites
import com.ribin.lumenplay.core.plexHeaders
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Music on a Plex server. The calls follow python-plexapi; they have only been run against fakes. No
 * favorites: Plex keeps none for music, only star ratings, and those are the user's own: never read or
 * written. Web port: tv/web/src/music/plex.ts.
 */
class PlexMusic(
    private val session: PlexSession,
    private val identity: ClientIdentity,
    private val http: OkHttpClient = Http.client,
) : MusicSource {
    override val server: Server = session.server
    @Volatile private var sections: List<String>? = null

    /** A song played twice counts twice: a reporter marks a title played once, so each play has its own. */
    private var reporter: PlexReporter? = null

    private fun request(url: HttpUrl) = Request.Builder().url(url).get().plexHeaders(identity, session.token).build()

    private suspend fun get(path: String, vararg params: Pair<String, Any?>): JsonObject {
        val url = session.baseUrl.apiUrl(path) { params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v.toString()) } }
        return http.fetch(request(url)) { Js.parseObject(it).obj("MediaContainer") ?: JsonObject(emptyMap()) }
    }

    private fun rows(o: JsonObject) = o.arr("Metadata")?.objects().orEmpty()
    private fun ref(id: String) = MusicRef(server, id)
    private fun pic(vararg paths: String?): MusicPic? = paths.firstOrNull { it != null }?.let { MusicPic(server.key, Artwork(it)) }

    private fun album(o: JsonObject): Album? = Album(
        listOf(ref(o.str("ratingKey") ?: return null)), o.str("title").orEmpty(), o.str("parentTitle").orEmpty(), o.str("parentRatingKey")?.let(::ref),
        o.int("year"), o.int("leafCount")?.takeIf { it > 0 }, pic(o.str("thumb")), // (not the artist's photo: that is no cover)
    )

    private fun artist(o: JsonObject): Artist? = o.str("ratingKey")?.let { Artist(listOf(ref(it)), o.str("title").orEmpty(), pic(o.str("thumb"))) }

    private fun playlist(o: JsonObject): Playlist? =
        o.str("ratingKey")?.let { Playlist(listOf(ref(it)), o.str("title").orEmpty(), o.int("leafCount"), o.long("duration"), pic(o.str("composite"), o.str("thumb"))) }

    /** The album's cover if the song is on one, else a picture of its own; never the artist's or that of a pile of loose songs. */
    private fun cover(o: JsonObject): MusicPic? {
        val album = o.str("parentThumb")
        val own = o.str("thumb")?.takeIf { it != album && it != o.str("grandparentThumb") }
        val name = o.str("parentTitle").orEmpty()
        return if (MusicMerge.onAlbum(name, name)) pic(album, own) else pic(own)
    }

    private fun track(o: JsonObject): Track? = Track(
        refs = listOf(ref(o.str("ratingKey") ?: return null)), title = o.str("title").orEmpty(), artist = o.str("originalTitle") ?: o.str("grandparentTitle").orEmpty(),
        album = o.str("parentTitle").orEmpty(), durationMs = o.long("duration") ?: 0, albumRef = o.str("parentRatingKey")?.let(::ref), artistRef = o.str("grandparentRatingKey")?.let(::ref),
        disc = o.int("parentIndex"), index = o.int("index"), media = o.arr("Media")?.objects()?.firstOrNull()?.arr("Part")?.objects()?.firstOrNull()?.str("key"),
        pic = cover(o),
    )

    private suspend fun libraries() = get("library/sections").arr("Directory")?.objects().orEmpty().filter { it.str("type") == "artist" }
    private suspend fun libs(): List<String> = sections ?: libraries().mapNotNull { it.str("key") }.also { sections = it }

    /**
     * /library/sections/<library>/folder, and under it ?parent=<number>. A folder is listed with that address
     * as its key and has no other id: here "<library>/<number>", so that no address a server names is ever followed.
     */
    override val folders: MusicFolders = object : MusicFolders {
        override suspend fun roots(): List<Folder> = libraries().mapNotNull { d -> d.str("key")?.let { Folder(ref(it), d.str("title").orEmpty()) } }

        override suspend fun list(ref: MusicRef, start: Int, size: Int): FolderPart {
            val lib = ref.id.substringBefore('/')
            val o = get("library/sections/$lib/folder", "parent" to ref.id.substringAfter('/', "").ifEmpty { null }, START to start, SIZE to size)
            val got = o.arr("Directory")?.objects().orEmpty() + rows(o)
            val end = start + got.size
            val total = o.int("totalSize") ?: end
            val folders = ArrayList<Folder>()
            val songs = ArrayList<FolderPart.Song>()
            for (x in got) {
                val id = FOLDER_KEY.find(x.str("key").orEmpty())?.groupValues?.get(1)
                if (id != null) folders += Folder(ref("$lib/$id"), x.str("title").orEmpty())
                else if (x.str("type") == "track") track(x)?.let { songs += FolderPart.Song(it, x.arr("Media")?.objects()?.firstOrNull()?.arr("Part")?.objects()?.firstOrNull()?.str("file")?.ifEmpty { null }) }
            }
            return FolderPart(folders, songs, end.takeIf { got.isNotEmpty() && it < total }, total)
        }
    }

    /** One list per music library: Plex can't sort across them. */
    override val library: SongLibrary = object : SongLibrary {
        override suspend fun shelves(): List<Shelf> = libraries().let { l -> l.mapNotNull { d -> d.str("key")?.let { Shelf(ref(it), if (l.size > 1) d.str("title").orEmpty() else "") } } }

        override suspend fun songs(shelf: MusicRef, order: SongOrder?, start: Int, size: Int): SongPage {
            val place = "track.absoluteIndex,track.index,track.titleSort,track.id"
            val by = when (order) {
                SongOrder.TITLE -> "titleSort,track.id"
                SongOrder.ARTIST -> "artist.titleSort,album.titleSort,album.year,$place"
                SongOrder.ALBUM -> "album.titleSort,artist.titleSort,album.year,$place"
                SongOrder.ADDED -> "addedAt:desc,track.id"
                null -> "random"
            }
            val o = get("library/sections/${shelf.id}/all", "type" to 10, "sort" to by, "includeCollections" to 0, START to start, SIZE to size)
            val got = rows(o).mapNotNull(::track)
            return SongPage(got, o.int("totalSize") ?: (start + got.size))
        }

        override suspend fun sorts() = TitleSort.BARE
    }

    override suspend fun available(): Boolean { sections = null; return libs().isNotEmpty() }

    /** One page over all music libraries: each is asked for the same window. */
    private suspend fun <T : Any> all(type: Int, sort: String, start: Int, size: Int, map: (JsonObject) -> T?): MusicPage<T> {
        val parts = coroutineScope {
            libs().map { id -> async { get("library/sections/$id/all", "type" to type, "sort" to sort, "includeCollections" to 0, START to start, SIZE to size) } }.awaitAll()
        }
        var total = 0
        var more = false
        for (p in parts) {
            val got = rows(p).size
            val t = p.int("totalSize") ?: (start + got)
            total += t
            if (got > 0 && start + got < t) more = true
        }
        return MusicPage(parts.flatMap(::rows).mapNotNull(map), if (more) start + size else null, total)
    }

    override suspend fun albums(order: AlbumOrder, start: Int, size: Int): MusicPage<Album> = when (order) {
        AlbumOrder.TITLE -> all(9, "titleSort", start, size, ::album)
        AlbumOrder.ADDED -> all(9, "addedAt:desc", start, size, ::album)
        AlbumOrder.PLAYED -> all(9, "lastViewedAt:desc", start, size) { o -> if ((o.long("lastViewedAt") ?: 0) > 0) album(o) else null }
    }

    override suspend fun artists(start: Int, size: Int): MusicPage<Artist> = all(8, "titleSort", start, size, ::artist)

    override suspend fun playlists(start: Int, size: Int): MusicPage<Playlist> {
        val o = get("playlists", "playlistType" to "audio", START to start, SIZE to size)
        val got = rows(o)
        val total = o.int("totalSize") ?: (start + got.size)
        return MusicPage(got.mapNotNull(::playlist), (start + got.size).takeIf { got.isNotEmpty() && it < total }, total)
    }

    override suspend fun find(type: MusicType, ref: MusicRef): MusicItem? {
        val o = rows(get(if (type == MusicType.PLAYLIST) "playlists/${ref.id}" else "library/metadata/${ref.id}")).firstOrNull() ?: return null
        return when {
            o.str("type") != type.name.lowercase() -> null
            type == MusicType.ALBUM -> album(o)
            type == MusicType.ARTIST -> artist(o)
            else -> playlist(o)
        }
    }

    override suspend fun albumTracks(ref: MusicRef): List<Track> = tracks("library/metadata/${ref.id}/children")
    override suspend fun playlistTracks(ref: MusicRef): List<Track> = tracks("playlists/${ref.id}/items")

    private suspend fun tracks(path: String): List<Track> {
        val out = ArrayList<Track>()
        var start = 0
        while (start < MAX_TRACKS) {
            val o = get(path, START to start, SIZE to TRACKS)
            val got = rows(o)
            out += got.filter { it.str("type") == "track" }.mapNotNull(::track)
            start += got.size
            if (got.isEmpty() || start >= (o.int("totalSize") ?: start)) break
        }
        return out
    }

    override suspend fun artistAlbums(ref: MusicRef): List<Album> =
        rows(get("library/metadata/${ref.id}/children")).filter { it.str("type") == "album" }.mapNotNull(::album).sortedByDescending { it.year ?: 0 }

    override suspend fun artistTracks(ref: MusicRef, limit: Int): List<Track> = coroutineScope {
        libs().map { id -> async { get("library/sections/$id/all", "type" to 10, "artist.id" to ref.id, "sort" to "viewCount:desc", START to 0, SIZE to limit) } }.awaitAll()
    }.flatMap(::rows).mapNotNull(::track).take(limit)

    override suspend fun search(text: String, limit: Int): MusicHits {
        val hubs = get("hubs/search", "query" to text, "limit" to limit, "includeCollections" to 0, "includeExternalMedia" to 0).arr("Hub")?.objects().orEmpty()
        fun of(type: String) = hubs.filter { it.str("type") == type }.flatMap(::rows)
        return MusicHits(
            of("artist").mapNotNull(::artist), of("album").mapNotNull(::album), of("track").mapNotNull(::track),
            of("playlist").filter { it.str("playlistType") == "audio" }.mapNotNull(::playlist),
        )
    }

    /**
     * Lyrics are streams of the song's file (streamType 4), listed only when it is asked for by itself:
     * local .lrc / .txt files, or those Plex finds for Plex Pass owners. Timed ones first.
     */
    override suspend fun lyrics(track: Track): Lyrics? {
        val ref = own(track) ?: return null
        val o = rows(get("library/metadata/${ref.id}")).firstOrNull() ?: return null
        val streams = o.arr("Media")?.objects().orEmpty().flatMap { it.arr("Part")?.objects().orEmpty() }.flatMap { it.arr("Stream")?.objects().orEmpty() }
            .filter { it.int("streamType") == 4 }.sortedByDescending { it.bool("timed") == true || (it.str("format") ?: it.str("codec")) == "lrc" }
        for (s in streams) {
            val r = http.exchange(request(here(s.str("key")) ?: continue), MAX_LYRICS)
            if (r.isSuccessful) LyricsParser.fromPlex(r.text)?.let { return it }
        }
        return null
    }

    /** A path the server named, on this server and nowhere else. */
    private fun here(path: String?): HttpUrl? {
        if (path == null || !path.startsWith("/") || path.startsWith("//")) return null
        val base = session.baseUrl.trimUrl().toHttpUrl()
        return runCatching { (session.baseUrl.trimUrl() + path).toHttpUrl() }.getOrNull()?.takeIf { it.host == base.host && it.port == base.port }
    }

    private fun own(t: Track): MusicRef? = t.refs.firstOrNull { it.serverKey == server.key }

    override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String): MusicStream? {
        val ref = own(track) ?: return null
        if (!converted) return here(track.media)?.let { MusicStream(it.toString(), false) }
        val seconds = fromMs / 1000
        return MusicStream(this.session.baseUrl.apiUrl("music/:/transcode/universal/start.mp3") {
            addQueryParameter("path", "/library/metadata/${ref.id}")
            addQueryParameter("mediaIndex", "0")
            addQueryParameter("partIndex", "0")
            addQueryParameter("protocol", "http")
            addQueryParameter("directPlay", "0")
            addQueryParameter("directStream", "0")
            addQueryParameter("musicBitrate", "256")
            addQueryParameter("offset", seconds.toString())
            addQueryParameter("session", session)
            addQueryParameter("X-Plex-Client-Identifier", identity.deviceId)
            addQueryParameter("X-Plex-Product", identity.product)
            addQueryParameter("X-Plex-Platform", identity.platform)
        }.toString(), true, seconds * 1000)
    }

    override suspend fun report(r: MusicReport) {
        val ref = own(r.track) ?: return
        val to = reporter.takeIf { it != null && r.event != ReportEvent.START } ?: PlexReporter(PlexWrites(identity, http), session).also { reporter = it }
        to.send(r, ref)
    }

    private companion object {
        private val FOLDER_KEY = Regex("^/library/sections/[^/]+/folder\\?(?:.*&)?parent=([0-9]+)")
        const val START = "X-Plex-Container-Start"
        const val SIZE = "X-Plex-Container-Size"
        const val TRACKS = 300
        const val MAX_TRACKS = 5_000
        const val MAX_LYRICS = 256L * 1024
    }
}

/** A song's report in the words the films' reporters use. */
internal suspend fun PlaybackReporter.send(r: MusicReport, ref: MusicRef) {
    val s = ReportState(
        itemId = ref.id, mediaSourceId = ref.id, playSessionId = r.session, positionMs = r.positionMs, paused = r.paused,
        method = if (r.converted) PlayMethod.TRANSCODE else PlayMethod.DIRECT_PLAY, audioIndex = null, subtitleIndex = null, durationMs = r.track.durationMs,
    )
    when (r.event) { ReportEvent.START -> started(s); ReportEvent.PROGRESS -> progress(s); ReportEvent.STOP -> stopped(s) }
}
