package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.ClientIdentity
import com.ribin.lumenplay.core.jellyfin.JellyfinClient
import com.ribin.lumenplay.core.jellyfin.JellyfinParser
import com.ribin.lumenplay.core.jellyfinHeaders
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.JellyfinSession
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.HttpStatusException
import com.ribin.lumenplay.core.net.apiUrl
import com.ribin.lumenplay.core.net.fetch
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.playback.JellyfinReporter
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.long
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/** Music on a Jellyfin or Emby server (the same calls; Emby is untested). Web port: tv/web/src/music/jellyfin.ts. */
class JellyfinMusic(
    private val session: JellyfinSession,
    private val identity: ClientIdentity,
    private val book: HeartBook,
    private val http: OkHttpClient = Http.client,
) : MusicSource, MusicHearts {
    override val server: Server = session.server
    override val hearts: MusicHearts get() = this
    private val client = JellyfinClient(identity, http)
    private val reporter = JellyfinReporter(identity, session, http)

    /** GET [path]; what it says about favorites goes to the [book]. */
    private suspend fun get(path: String, vararg params: Pair<String, Any?>): JsonObject {
        val since = book.readStarts()
        val url = session.baseUrl.apiUrl(path) { params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v.toString()) } }
        val (o, seen) = http.fetch(Request.Builder().url(url).get().jellyfinHeaders(identity, session.token, server.kind).build()) { text ->
            val o = Js.parseObject(text)
            o to (o.arr("Items")?.objects() ?: listOf(o)).mapNotNull { x -> x.str("Id")?.let { id -> x.obj("UserData")?.bool("IsFavorite")?.let { MusicRef(server, id) to it } } }.toMap()
        }
        if (seen.isNotEmpty()) book.saw(seen, since)
        return o
    }

    private suspend fun items(vararg params: Pair<String, Any?>): JsonObject =
        get("Users/${session.userId}/Items", *(if (params.any { it.first == "Recursive" }) emptyArray() else arrayOf<Pair<String, Any?>>("Recursive" to true)), "EnableImageTypes" to "Primary", *params)

    private fun ref(id: String) = MusicRef(server, id)

    private fun picture(id: String?, tag: String?): MusicPic? = if (id == null || tag == null) null else MusicPic(server.key, Artwork("/Items/$id/Images/Primary", tag))
    private fun pic(o: JsonObject): MusicPic? = picture(o.str("Id"), o.obj("ImageTags")?.str("Primary"))

    /** Albums' names by id, as far as songs without a picture of their own needed them ([tracks]). */
    private val albumNames = ConcurrentHashMap<String, String>()

    /** The song's own picture, else its album's. The server makes an album of any folder with songs, and gives each of them its cover: only for those that name it. */
    private fun cover(o: JsonObject): MusicPic? = pic(o) ?: o.str("AlbumId")?.let { id ->
        albumNames[id]?.takeIf { MusicMerge.onAlbum(o.str("Album").orEmpty(), it) }?.let { picture(id, o.str("AlbumPrimaryImageTag")) }
    }

    /** [o]'s songs. What their albums are called is asked once an album; without an answer they have no cover. */
    private suspend fun tracks(o: JsonObject): List<Track> { nameAlbums(rows(o)); return rows(o).mapNotNull(::track) }
    private suspend fun nameAlbums(songs: List<JsonObject>) {
        val ids = songs.filter { pic(it) == null && it.str("AlbumPrimaryImageTag") != null && !it.str("Album").isNullOrBlank() }.mapNotNull { it.str("AlbumId") }.distinct().filter { !albumNames.containsKey(it) }
        for (some in ids.chunked(100)) runSuspendCatching {
            rows(items("Ids" to some.joinToString(","))).forEach { a -> a.str("Id")?.let { albumNames[it] = a.str("Name").orEmpty() } }
        }
    }

    private fun album(o: JsonObject): Album? {
        val by = o.arr("AlbumArtists")?.objects()?.firstOrNull()
        return Album(
            listOf(ref(o.str("Id") ?: return null)), o.str("Name").orEmpty(), o.str("AlbumArtist") ?: by?.str("Name").orEmpty(),
            by?.str("Id")?.let(::ref), o.int("ProductionYear"), o.int("ChildCount")?.takeIf { it > 0 }, pic(o),
        )
    }

    private fun artist(o: JsonObject): Artist? = o.str("Id")?.let { Artist(listOf(ref(it)), o.str("Name").orEmpty(), pic(o)) }

    private fun playlist(o: JsonObject): Playlist? = o.str("Id")?.takeIf { o.str("MediaType") == "Audio" }?.let {
        Playlist(listOf(ref(it)), o.str("Name").orEmpty(), o.int("ChildCount"), o.long("RunTimeTicks")?.div(TICKS)?.takeIf { ms -> ms > 0 }, pic(o))
    }

    private fun track(o: JsonObject): Track? {
        if (o.str("Type").let { it != null && it != "Audio" }) return null
        val by = o.arr("ArtistItems")?.objects()?.firstOrNull() ?: o.arr("AlbumArtists")?.objects()?.firstOrNull()
        val names = o.arr("Artists").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
        return Track(
            refs = listOf(ref(o.str("Id") ?: return null)), title = o.str("Name").orEmpty(),
            artist = names.joinToString(", ").ifEmpty { o.str("AlbumArtist") ?: o.arr("AlbumArtists")?.objects()?.firstOrNull()?.str("Name").orEmpty() }, album = o.str("Album").orEmpty(),
            durationMs = ((o.long("RunTimeTicks") ?: 0) + TICKS / 2) / TICKS, albumRef = o.str("AlbumId")?.let(::ref), artistRef = by?.str("Id")?.let(::ref),
            disc = o.int("ParentIndexNumber"), index = o.int("IndexNumber"), words = o.bool("HasLyrics"), pic = cover(o),
        )
    }

    private fun rows(o: JsonObject) = o.arr("Items")?.objects().orEmpty()

    private fun <T : Any> page(o: JsonObject, start: Int, map: (JsonObject) -> T?): MusicPage<T> {
        val all = rows(o)
        val total = o.int("TotalRecordCount")
        val end = start + all.size
        return MusicPage(all.mapNotNull(map), if (all.isNotEmpty() && (total == null || end < total)) end else null, total)
    }

    private suspend fun libs() = rows(get("Users/${session.userId}/Views")).filter { it.str("CollectionType").equals("music", ignoreCase = true) }
    override suspend fun available(): Boolean = libs().isNotEmpty()

    /**
     * Every folder of a music library comes as what the server takes it for: an album, an artist or a plain
     * Folder. An album is named by its songs' tags, and its subfolders' songs come as its own: the paths tell.
     */
    override val folders: MusicFolders = object : MusicFolders {
        /** Folders' own paths, as listed; "" = a library, which has none. */
        private val paths = ConcurrentHashMap<String, String>()
        override val listings = Listings()

        override suspend fun roots(): List<Folder> = libs().mapNotNull { v -> v.str("Id")?.let { paths[it] = ""; Folder(ref(it), v.str("Name").orEmpty()) } }

        override suspend fun list(ref: MusicRef, start: Int, size: Int): FolderPart {
            val o = items("ParentId" to ref.id, "Recursive" to false, "Fields" to "Path", "SortBy" to "IsFolder,SortName", "SortOrder" to "Ascending", "StartIndex" to start, "Limit" to size)
            val folders = ArrayList<Folder>()
            val songs = ArrayList<FolderPart.Song>()
            nameAlbums(rows(o).filter { it.str("Type") == "Audio" })
            for (x in rows(o)) {
                val path = x.str("Path")?.ifEmpty { null }
                val type = x.str("Type")
                if (type == "Audio") track(x)?.let { songs += FolderPart.Song(it, path) }
                // (a playlist file counts as a folder there)
                else if (x.bool("IsFolder") == true && type != "Playlist" && type != "BoxSet") {
                    val id = x.str("Id") ?: continue
                    if (path != null) paths[id] = path
                    folders += Folder(ref(id), path?.let(Folders::fileName) ?: x.str("Name").orEmpty())
                }
            }
            return FolderPart(folders, songs, page(o, start) { it }.next, o.int("TotalRecordCount"))
        }

        override suspend fun where(ref: MusicRef): String? = (paths[ref.id] ?: get("Users/${session.userId}/Items/${ref.id}").let { o ->
            (if (o.str("Type") == "CollectionFolder" || o.str("Type") == "UserView") "" else o.str("Path").orEmpty()).also { paths[ref.id] = it }
        }).ifEmpty { null }
    }

    /**
     * Songs' own SortName starts with their track number: they are sorted by Name. Jellyfin before 10.11 compares
     * it by character code. (Emby has no Name to sort by; untested.) Ties go by album and number, so pages don't overlap.
     */
    override val library: SongLibrary = object : SongLibrary {
        private var version: String? = null
        private val name = if (server.kind == ServerKind.EMBY) "SortName" else "Name"

        override suspend fun shelves(): List<Shelf> = listOf(Shelf(ref("songs"), ""))

        override suspend fun songs(shelf: MusicRef, order: SongOrder?, start: Int, size: Int): SongPage {
            val place = "ParentIndexNumber,IndexNumber,$name"
            val by = when (order) {
                SongOrder.TITLE -> "$name,Album,SortName"
                SongOrder.ARTIST -> "Artist,Album,$place"
                SongOrder.ALBUM -> "Album,AlbumArtist,$place"
                SongOrder.ADDED -> "DateCreated,Album,$place"
                null -> "Random"
            }
            val o = items("IncludeItemTypes" to "Audio", "SortBy" to by, "SortOrder" to if (order == SongOrder.ADDED) "Descending,Ascending" else "Ascending", "StartIndex" to start, "Limit" to size)
            val got = tracks(o)
            return SongPage(got, o.int("TotalRecordCount") ?: (start + got.size))
        }

        override suspend fun sorts(): TitleSort {
            if (server.kind == ServerKind.EMBY) return TitleSort.BARE
            val v = version ?: get("System/Info/Public").str("Version").orEmpty().also { version = it }
            val (a, b) = v.split('.').map { it.toIntOrNull() ?: 0 }.let { it.getOrElse(0) { 0 } to it.getOrElse(1) { 0 } }
            return if (a == 10 && b < 11) TitleSort.RAW else TitleSort.PLAIN
        }
    }

    override suspend fun albums(order: AlbumOrder, start: Int, size: Int): MusicPage<Album> {
        if (order == AlbumOrder.PLAYED) {
            // an album carries no play date of its own: the songs played last tell
            val played = items("IncludeItemTypes" to "Audio", "SortBy" to "DatePlayed", "SortOrder" to "Descending", "Filters" to "IsPlayed", "Limit" to 120)
            val ids = rows(played).mapNotNull { it.str("AlbumId") }.distinct().take(size)
            if (ids.isEmpty()) return MusicPage(emptyList(), null)
            return MusicPage(rows(items("Ids" to ids.joinToString(","), "Fields" to "ChildCount")).mapNotNull(::album).sortedBy { ids.indexOf(it.refs[0].id) }, null)
        }
        val added = order == AlbumOrder.ADDED
        return page(items(
            "IncludeItemTypes" to "MusicAlbum", "SortBy" to if (added) "DateCreated,SortName" else "SortName", "SortOrder" to if (added) "Descending" else "Ascending",
            "Fields" to "ChildCount", "StartIndex" to start, "Limit" to size,
        ), start, ::album)
    }

    override suspend fun artists(start: Int, size: Int): MusicPage<Artist> = page(get(
        "Artists/AlbumArtists", "UserId" to session.userId, "SortBy" to "SortName", "SortOrder" to "Ascending", "EnableImageTypes" to "Primary", "StartIndex" to start, "Limit" to size,
    ), start, ::artist)

    override suspend fun playlists(start: Int, size: Int): MusicPage<Playlist> =
        page(items("IncludeItemTypes" to "Playlist", "SortBy" to "SortName", "Fields" to "ChildCount", "StartIndex" to start, "Limit" to size), start, ::playlist)

    override suspend fun find(type: MusicType, ref: MusicRef): MusicItem? {
        val o = get("Users/${session.userId}/Items/${ref.id}")
        return when (type) {
            MusicType.ALBUM -> if (o.str("Type") == "MusicAlbum") album(o) else null
            MusicType.ARTIST -> if (o.str("Type") == "MusicArtist") artist(o) else null
            MusicType.PLAYLIST -> if (o.str("Type") == "Playlist") playlist(o) else null
        }
    }

    override suspend fun albumTracks(ref: MusicRef): List<Track> = allTracks { start ->
        items("ParentId" to ref.id, "IncludeItemTypes" to "Audio", "SortBy" to "ParentIndexNumber,IndexNumber,SortName", "StartIndex" to start, "Limit" to TRACKS)
    }

    override suspend fun playlistTracks(ref: MusicRef): List<Track> = allTracks { start ->
        get("Playlists/${ref.id}/Items", "UserId" to session.userId, "EnableImageTypes" to "Primary", "StartIndex" to start, "Limit" to TRACKS)
    }

    private suspend fun allTracks(read: suspend (Int) -> JsonObject): List<Track> {
        val out = ArrayList<Track>()
        var start: Int? = 0
        while (start != null && start < MAX_TRACKS) {
            val o = read(start)
            nameAlbums(rows(o))
            val p = page(o, start, ::track)
            out += p.items
            start = p.next
        }
        return out
    }

    override suspend fun artistAlbums(ref: MusicRef): List<Album> = rows(items(
        "AlbumArtistIds" to ref.id, "IncludeItemTypes" to "MusicAlbum", "SortBy" to "ProductionYear,SortName", "SortOrder" to "Descending", "Fields" to "ChildCount", "Limit" to 300,
    )).mapNotNull(::album)

    override suspend fun artistTracks(ref: MusicRef, limit: Int): List<Track> =
        tracks(items("ArtistIds" to ref.id, "IncludeItemTypes" to "Audio", "SortBy" to "PlayCount,SortName", "SortOrder" to "Descending,Ascending", "Limit" to limit))

    override suspend fun search(text: String, limit: Int): MusicHits = coroutineScope {
        suspend fun find(type: String) = items("searchTerm" to text, "IncludeItemTypes" to type, "Fields" to "ChildCount", "Limit" to limit)
        suspend fun <T> maybe(read: suspend () -> List<T>): List<T> = runSuspendCatching { read() }.getOrDefault(emptyList())
        val artists = async { maybe { rows(get("Artists", "searchTerm" to text, "UserId" to session.userId, "EnableImageTypes" to "Primary", "Limit" to limit)).mapNotNull(::artist) } }
        val songs = async { maybe { tracks(find("Audio")) } }
        val lists = async { maybe { rows(find("Playlist")).mapNotNull(::playlist) } }
        // the albums' answer says whether the server is there; any other may be missing
        val albums = rows(find("MusicAlbum")).mapNotNull(::album)
        MusicHits(artists.await(), albums, songs.await(), lists.await())
    }

    private suspend fun favorites(type: String, start: Int, size: Int) =
        items("IsFavorite" to true, "IncludeItemTypes" to type, "Fields" to "ChildCount", "SortBy" to "SortName", "SortOrder" to "Ascending", "StartIndex" to start, "Limit" to size)

    override suspend fun favoriteTracks(start: Int, size: Int): MusicPage<Track> = favorites("Audio", start, size).let { nameAlbums(rows(it)); page(it, start, ::track) }
    override suspend fun favoriteAlbums(start: Int, size: Int): MusicPage<Album> = page(favorites("MusicAlbum", start, size), start, ::album)

    // Artists, not AlbumArtists: a guest on one song can be a favorite too
    override suspend fun favoriteArtists(start: Int, size: Int): MusicPage<Artist> = page(get(
        "Artists", "IsFavorite" to true, "UserId" to session.userId, "EnableImageTypes" to "Primary", "SortBy" to "SortName", "SortOrder" to "Ascending", "StartIndex" to start, "Limit" to size,
    ), start, ::artist)

    override suspend fun read(ids: List<String>) { ids.chunked(100).forEach { items("Ids" to it.joinToString(",")) } }
    override suspend fun set(ref: MusicRef, on: Boolean) { client.setFavorite(session, ref.id, on).getOrThrow() }

    override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String): MusicStream? {
        val ref = own(track) ?: return null
        val base = this.session.baseUrl
        if (!converted) return MusicStream(base.apiUrl("Audio/${ref.id}/stream") { addQueryParameter("static", "true") }.toString(), false)
        return MusicStream(base.apiUrl("Audio/${ref.id}/stream.mp3") {
            addQueryParameter("audioCodec", "mp3")
            addQueryParameter("audioBitRate", "256000")
            addQueryParameter("startTimeTicks", (fromMs * TICKS).toString())
            addQueryParameter("playSessionId", session)
            addQueryParameter("deviceId", identity.deviceId)
        }.toString(), true, fromMs)
    }

    /** Jellyfin 10.9 and later; an older one answers 404, as for a song without any. Emby has no such call. */
    override suspend fun lyrics(track: Track): Lyrics? {
        val ref = own(track)
        if (ref == null || server.kind != ServerKind.JELLYFIN || (track.words == false && track.refs.first() == ref)) return null
        val url = session.baseUrl.apiUrl("Audio/${ref.id}/Lyrics")
        return try {
            http.fetch(Request.Builder().url(url).get().jellyfinHeaders(identity, session.token, server.kind).build(), parse = LyricsParser::fromJellyfin)
        } catch (e: HttpStatusException) { if (e.code == 404) null else throw e }
    }

    private fun own(t: Track): MusicRef? = t.refs.firstOrNull { it.serverKey == server.key }

    override suspend fun report(r: MusicReport) { own(r.track)?.let { reporter.send(r, it) } }

    companion object {
        private const val TICKS = JellyfinParser.TICKS_PER_MS
        private const val TRACKS = 300
        private const val MAX_TRACKS = 5_000
    }
}
