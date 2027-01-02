package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.playback.ReportEvent

enum class AlbumOrder { TITLE, ADDED, PLAYED }

/** [next]: where the following page starts; null = that was all. */
data class MusicPage<out T>(val items: List<T>, val next: Int?, val total: Int? = null)

data class MusicHits(
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val songs: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
) {
    val isEmpty: Boolean get() = artists.isEmpty() && albums.isEmpty() && songs.isEmpty() && playlists.isEmpty()
}

/**
 * Where a song plays from. [url] never carries a sign-in (that travels in headers). [offsetMs]: the
 * song's time at the stream's start; a converted stream can't be sought in, only asked for anew.
 */
data class MusicStream(val url: String, val converted: Boolean, val offsetMs: Long = 0)

/** One play of a song as it is told to its server. */
data class MusicReport(val event: ReportEvent, val track: Track, val positionMs: Long, val paused: Boolean, val session: String, val converted: Boolean)

/**
 * One server's music. The reading calls throw when the server doesn't answer. Web port:
 * tv/web/src/music/source.ts.
 */
interface MusicSource {
    val server: Server

    /** The user has a music library here. */
    suspend fun available(): Boolean
    suspend fun albums(order: AlbumOrder, start: Int, size: Int): MusicPage<Album>
    suspend fun artists(start: Int, size: Int): MusicPage<Artist>
    suspend fun playlists(start: Int, size: Int): MusicPage<Playlist>
    /** [ref] by itself; null = it isn't there, or it is something else. */
    suspend fun find(type: MusicType, ref: MusicRef): MusicItem?
    suspend fun albumTracks(ref: MusicRef): List<Track>
    suspend fun playlistTracks(ref: MusicRef): List<Track>
    suspend fun artistAlbums(ref: MusicRef): List<Album>
    suspend fun artistTracks(ref: MusicRef, limit: Int): List<Track>
    suspend fun search(text: String, limit: Int): MusicHits

    /** The favorites this server keeps for music; null = it keeps none (Plex has only star ratings, and those are the user's own). */
    val hearts: MusicHearts? get() = null

    /** The music as it lies on the server, where it can say so. */
    val folders: MusicFolders? get() = null

    /** Every song, as the server sorts it. */
    val library: SongLibrary? get() = null

    /** Null = it has none. */
    suspend fun lyrics(track: Track): Lyrics?

    /** [track] from here: the file itself, or [converted] by the server from [fromMs] on. Null = not in this way. */
    fun stream(track: Track, converted: Boolean, fromMs: Long, session: String): MusicStream?

    suspend fun report(r: MusicReport)
}

/** One server-sorted list of songs: a Jellyfin server's, or one Plex library's. [title]: its name among the server's; empty = the only one. */
data class Shelf(val ref: MusicRef, val title: String)

/** Songs [start]… of [total]: as many as were asked for, in the server's order; nothing is merged or left out, so places stay true. */
data class SongPage(val items: List<Track>, val total: Int)

interface SongLibrary {
    suspend fun shelves(): List<Shelf>
    /** [order] null: random songs. Throws when it didn't answer. */
    suspend fun songs(shelf: MusicRef, order: SongOrder?, start: Int, size: Int): SongPage
    /** How it sorts titles. */
    suspend fun sorts(): TitleSort
}

/** A server's own favorites for songs, albums and artists. */
interface MusicHearts {
    suspend fun favoriteTracks(start: Int, size: Int): MusicPage<Track>
    suspend fun favoriteAlbums(start: Int, size: Int): MusicPage<Album>
    suspend fun favoriteArtists(start: Int, size: Int): MusicPage<Artist>
    /** Ask whether these are favorites: the answers go to the [HeartBook]. */
    suspend fun read(ids: List<String>)
    /** Throws when the server refuses. */
    suspend fun set(ref: MusicRef, on: Boolean)
}
