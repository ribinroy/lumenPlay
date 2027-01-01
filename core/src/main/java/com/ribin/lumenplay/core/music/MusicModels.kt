package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import java.util.Locale
import kotlin.math.roundToLong

/*
 * Music, whichever server it comes from: what the music pages, the queue and the player know. A
 * MusicSource turns its server's answers into these. Web port: tv/web/src/music/model.ts.
 * Nothing here ever holds an address or a sign-in.
 */

/** One server's own copy of an album, artist, playlist or song. */
data class MusicRef(val kind: ServerKind, val serverId: String, val id: String) {
    constructor(server: Server, id: String) : this(server.kind, server.id, id)

    val serverKey: String get() = "$kind:$serverId"
    val key: String get() = "$kind:$serverId:$id"
}

/** A picture as its server ([Server.key]) names it. */
data class MusicPic(val serverKey: String, val art: Artwork)

/** An album, artist or playlist. [refs]: its copies (two when both servers hold the same one, see [MusicMerge]). */
sealed interface MusicItem {
    val refs: List<MusicRef>
    val title: String
    val pic: MusicPic?
}

data class Album(
    override val refs: List<MusicRef>,
    override val title: String,
    val artist: String,
    val artistRef: MusicRef? = null,
    val year: Int? = null,
    val tracks: Int? = null,
    override val pic: MusicPic? = null,
) : MusicItem

data class Artist(override val refs: List<MusicRef>, override val title: String, override val pic: MusicPic? = null) : MusicItem

data class Playlist(
    override val refs: List<MusicRef>,
    override val title: String,
    val tracks: Int? = null,
    val durationMs: Long? = null,
    override val pic: MusicPic? = null,
) : MusicItem

data class Track(
    val refs: List<MusicRef>,
    val title: String,
    /** Who performs it (may differ from the album's artist). */
    val artist: String,
    val album: String,
    val durationMs: Long,
    val albumRef: MusicRef? = null,
    val artistRef: MusicRef? = null,
    val disc: Int? = null,
    val index: Int? = null,
    /** The source's own hint for playing it (Plex: the file's path on the server). */
    val media: String? = null,
    /** The server said whether it has lyrics for it; null = it has to be asked. */
    val words: Boolean? = null,
    val pic: MusicPic? = null,
) {
    /** The same song, for marking it in a list. */
    fun isSame(other: Track?): Boolean = other != null && refs.any { it in other.refs }
}

enum class MusicType { ALBUM, ARTIST, PLAYLIST }

val MusicItem.type: MusicType
    get() = when (this) { is Album -> MusicType.ALBUM; is Artist -> MusicType.ARTIST; is Playlist -> MusicType.PLAYLIST }

/** The words and numbers of the music pages (the web says the same). */
object MusicText {
    /** "3:07", "1:02:45". */
    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = s % 3600 / 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s % 60) else String.format(Locale.ROOT, "%d:%02d", m, s % 60)
    }

    /** "42 min", "1 h 12 min". */
    fun longTime(ms: Long): String {
        val min = (ms / 60_000.0).roundToLong().coerceAtLeast(1)
        return if (min < 60) "$min min" else "${min / 60} h" + if (min % 60 > 0) " ${min % 60} min" else ""
    }

    fun songs(n: Int): String = if (n == 1) "1 song" else "$n songs"

    fun subtitle(m: MusicItem): String = when (m) {
        is Artist -> "Artist"
        is Playlist -> m.tracks?.takeIf { it > 0 }?.let(::songs) ?: "Playlist"
        is Album -> by(m)
    }

    /** Who a song or an album is by; "" = nobody is named, and its line goes away. */
    fun by(t: Track): String = t.artist.trim()
    fun by(a: Album): String = a.artist.trim()

    /** An album's songs: those that name nobody are by the album's artist. */
    fun credited(songs: List<Track>, a: Album): List<Track> =
        if (by(a).isEmpty()) songs else songs.map { if (by(it).isEmpty()) it.copy(artist = a.artist, artistRef = it.artistRef ?: a.artistRef) else it }
}
