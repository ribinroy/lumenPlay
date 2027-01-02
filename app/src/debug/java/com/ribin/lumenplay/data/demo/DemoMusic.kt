package com.ribin.lumenplay.data.demo

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.Album
import com.ribin.lumenplay.core.music.AlbumOrder
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.Folder
import com.ribin.lumenplay.core.music.FolderPart
import com.ribin.lumenplay.core.music.HeartBook
import com.ribin.lumenplay.core.music.Lyrics
import com.ribin.lumenplay.core.music.MusicFolders
import com.ribin.lumenplay.core.music.MusicHearts
import com.ribin.lumenplay.core.music.MusicHits
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.MusicMerge.plainName
import com.ribin.lumenplay.core.music.MusicMerge.sortName
import com.ribin.lumenplay.core.music.MusicPage
import com.ribin.lumenplay.core.music.MusicPic
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicReport
import com.ribin.lumenplay.core.music.MusicSource
import com.ribin.lumenplay.core.music.MusicStream
import com.ribin.lumenplay.core.music.MusicType
import com.ribin.lumenplay.core.music.Playlist
import com.ribin.lumenplay.core.music.Shelf
import com.ribin.lumenplay.core.music.SongLibrary
import com.ribin.lumenplay.core.music.SongOrder
import com.ribin.lumenplay.core.music.SongPage
import com.ribin.lumenplay.core.music.TitleSort
import com.ribin.lumenplay.core.music.Track
import java.text.Normalizer

/**
 * Demo mode's music: made-up artists on the two demo servers, some albums on both, the same as the web
 * demo's (tv/web/src/music/demo.ts). Covers ([DemoCovers]) and songs ([DemoMusicSound]) are made on the spot.
 */
internal class DemoMusic(override val server: Server, private val book: HeartBook) : MusicSource {
    private class Row(val artist: String, val title: String, val year: Int, val where: String, val songs: List<String>) { val slug = slug(title) }
    private class List_(val id: String, val title: String, val on: ServerKind, val songs: List<String>)

    private val rows = ROWS.filter { it.where == "b" || it.where == if (server.kind == ServerKind.PLEX) "p" else "j" }
    private val lists = LISTS.filter { it.on == server.kind }
    private val artists = rows.map { it.artist }.distinct()
    private var loved = LOVED

    private fun ref(id: String) = MusicRef(server, id)
    private fun pic(kind: String, slug: String) = MusicPic(server.key, Artwork("/demo/$kind/$slug", "1"))
    /** (the demo's Jellyfin server says with each thing whether it is a favorite) */
    private fun seen(id: String): List<MusicRef> = listOf(ref(id)).also { if (hearts != null) book.saw(mapOf(it[0] to (id in loved)), book.readStarts()) }

    private fun album(r: Row) = Album(seen(r.slug), r.title, r.artist, ref(slug(r.artist)), r.year, r.songs.size, pic("cover", r.slug))
    private fun artist(name: String) = Artist(seen(slug(name)), name, pic("person", slug(name)))
    private fun song(r: Row, i: Int): Track {
        val id = "${r.slug}/$i"
        return Track(
            seen(id), r.songs[i], if (r.slug == "second-summer" && i == 3) "${r.artist}, Juniper Vale" else r.artist, r.title, DemoMusicSound.length(id),
            ref(r.slug), ref(slug(r.artist)), 1, i + 1, pic = pic("cover", r.slug),
        )
    }
    private fun at(id: String): Track? {
        val r = rows.firstOrNull { it.slug == id.substringBefore('/') } ?: return null
        return id.substringAfter('/', "").toIntOrNull()?.takeIf { it in r.songs.indices }?.let { song(r, it) }
    }
    private fun playlist(l: List_) = Playlist(listOf(ref(l.id)), l.title, l.songs.size, l.songs.sumOf(DemoMusicSound::length), pic("cover", "list-${l.id}"))
    private fun <T> page(all: List<T>, start: Int, size: Int) = MusicPage(all.drop(start).take(size), (start + size).takeIf { it < all.size }, all.size)

    override suspend fun available() = true
    override suspend fun albums(order: AlbumOrder, start: Int, size: Int): MusicPage<Album> {
        val by = when (order) { AlbumOrder.ADDED -> ADDED; AlbumOrder.PLAYED -> PLAYED; AlbumOrder.TITLE -> null }
        return page((if (by == null) rows.sortedBy { it.title } else rows.filter { it.slug in by }.sortedBy { by.indexOf(it.slug) }).map(::album), start, size)
    }
    override suspend fun artists(start: Int, size: Int) = page(artists.sorted().map(::artist), start, size)
    override suspend fun playlists(start: Int, size: Int) = page(lists.map(::playlist), start, size)
    override suspend fun find(type: MusicType, ref: MusicRef): MusicItem? = when (type) {
        MusicType.ALBUM -> rows.firstOrNull { it.slug == ref.id }?.let(::album)
        MusicType.ARTIST -> artists.firstOrNull { slug(it) == ref.id }?.let(::artist)
        MusicType.PLAYLIST -> lists.firstOrNull { it.id == ref.id }?.let(::playlist)
    }
    override suspend fun albumTracks(ref: MusicRef) = rows.firstOrNull { it.slug == ref.id }?.let { r -> r.songs.indices.map { song(r, it) } }.orEmpty()
    override suspend fun playlistTracks(ref: MusicRef) = lists.firstOrNull { it.id == ref.id }?.songs?.mapNotNull(::at).orEmpty()
    override suspend fun artistAlbums(ref: MusicRef) = rows.filter { slug(it.artist) == ref.id }.map(::album)
    override suspend fun artistTracks(ref: MusicRef, limit: Int) = rows.filter { slug(it.artist) == ref.id }.flatMap { r -> (r.songs.indices step 2).map { song(r, it) } }.take(limit)
    override suspend fun search(text: String, limit: Int): MusicHits {
        val q = plainName(text)
        fun has(s: String) = q in plainName(s)
        return MusicHits(
            artists.filter(::has).take(limit).map(::artist), rows.filter { has(it.title) || has(it.artist) }.take(limit).map(::album),
            rows.flatMap { r -> r.songs.indices.filter { has(r.songs[it]) || has(r.artist) }.map { song(r, it) } }.sortedByDescending { has(it.title) }.take(limit),
            lists.filter { has(it.title) }.take(limit).map(::playlist),
        )
    }

    /** Artist / year - album / number name, and the mixes. */
    override val folders = object : MusicFolders {
        override suspend fun roots() = listOf(Folder(ref("music"), "Music"))
        override suspend fun list(ref: MusicRef, start: Int, size: Int): FolderPart {
            val top = if (ref.id == "music") artists.map { Folder(ref(slug(it)), it) } + Folder(ref("Mixes"), "Mixes") else emptyList()
            val dirs = top + rows.filter { slug(it.artist) == ref.id }.map { Folder(ref(it.slug), "${it.year} - ${it.title}") } +
                TAPES.keys.filter { '/' in it && it.substringBeforeLast('/') == ref.id }.map { Folder(ref(it), it.substringAfterLast('/')) }
            val songs = rows.firstOrNull { it.slug == ref.id }?.let { r -> r.songs.mapIndexed { i, t -> FolderPart.Song(song(r, i), "/${i + 1} $t.flac") } }
                ?: TAPES[ref.id].orEmpty().mapIndexedNotNull { i, x -> at(x)?.let { FolderPart.Song(it, "/${i + 1}.mp3") } }
            val p = page(dirs + songs, start, size)
            return FolderPart(p.items.filterIsInstance<Folder>(), p.items.filterIsInstance<FolderPart.Song>(), p.next, p.total)
        }
    }

    override val library = object : SongLibrary {
        override suspend fun shelves() = listOf(Shelf(ref("songs"), ""))
        override suspend fun sorts() = TitleSort.BARE
        override suspend fun songs(shelf: MusicRef, order: SongOrder?, start: Int, size: Int): SongPage {
            val inAlbum = compareBy<Track>({ it.album }, { it.index })
            val all = rows.flatMap { r -> r.songs.indices.map { song(r, it) } }
            val by = when (order) {
                SongOrder.TITLE -> all.sortedWith(compareBy<Track> { sortName(it.title) }.then(inAlbum))
                SongOrder.ARTIST -> all.sortedWith(compareBy<Track> { sortName(it.artist) }.then(inAlbum))
                SongOrder.ALBUM -> all.sortedWith(inAlbum)
                SongOrder.ADDED -> all.sortedWith(compareBy<Track> { t -> ADDED.indexOf(t.albumRef?.id).let { if (it < 0) ADDED.size else it } }.then(inAlbum))
                null -> all.shuffled()
            }
            return SongPage(by.drop(start).take(size), all.size)
        }
    }

    private fun mine(t: Track) = t.refs.firstOrNull { it.serverKey == server.key }?.id
    override suspend fun lyrics(track: Track): Lyrics? = mine(track)?.let { DemoMusicSound.words(it, track.durationMs) }
    override fun stream(track: Track, converted: Boolean, fromMs: Long, session: String) = mine(track)?.takeIf { !converted }?.let { MusicStream("http://${DemoCatalog.HOST}/demo/song/$it", false) }
    override suspend fun report(r: MusicReport) = Unit

    override val hearts: MusicHearts? = if (server.kind == ServerKind.PLEX) null else object : MusicHearts {
        override suspend fun favoriteTracks(start: Int, size: Int) = page(loved.mapNotNull(::at), start, size)
        override suspend fun favoriteAlbums(start: Int, size: Int) = page(rows.filter { it.slug in loved }.map(::album), start, size)
        override suspend fun favoriteArtists(start: Int, size: Int) = page(artists.filter { slug(it) in loved }.map(::artist), start, size)
        override suspend fun read(ids: List<String>) = ids.forEach { seen(it) }
        override suspend fun set(ref: MusicRef, on: Boolean) { loved = loved - ref.id + if (on) listOf(ref.id) else emptyList() }
    }

    private companion object {
        private val MARKS = Regex("\\p{Mn}+")
        private val OTHER = Regex("[^a-z0-9]+")
        fun slug(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace(OTHER, "-").trim('-')

        /** artist | album | year | where (p = Home Server, j = Media Room, b = both) | songs */
        val ROWS = """
Ada Lowell|Paper Weather|2024|b|First Light;Paper Weather;Kitchen Radio;Small Hours;The Long Way Down;Umbrella Season;Salt on the Window;Leave a Note;Every Other Sunday
Ada Lowell|Harbour Songs|2021|p|Harbour Lights;Ferryman;Low Tide;Rope and Tar;Gulls;The Last Boat;Anchor
Night Ferry|Coastlines|2023|b|Departure;Coastlines;Signal Fires;North Sea Static;Half Awake;Breakwater;Green Water;Arrivals
Night Ferry|Slow Engines|2019|j|Slow Engines;Diesel Hymn;Deck Three;Fog Horn;Sleeper Cabin;Kettle Point
Marlow & the Tides|Second Summer|2022|b|Second Summer;Postcards;Your Brother's Car;Lemonade Stand;Motel Pool;August;Sunburn;Drive Home Slow;Radio On;Goodnight Marlow
Marlow & the Tides|Live at the Boathouse|2024|j|Postcards (Live);August (Live);Motel Pool (Live);Second Summer (Live);Radio On (Live)
Oslo Hours|Blue Room|2020|p|Blue Room;Winter Lamp;Tram 11;Glass Stairs;Quiet Carriage;Snow on the Line;Four in the Morning
Oslo Hours|Northbound|2025|b|Northbound;Station Clock;Birch;Long Platform;Window Seat;Half Past Nine;Terminus;Night Bus
Juniper Vale|Wildflower Radio|2025|j|Wildflower Radio;Honey;Barefoot;Fence Posts;Tall Grass;Cicadas;Porch Light;Rain Dance;One More Mile
Juniper Vale|Kindling|2022|p|Kindling;Matchbook;Cedar;Ash and Ember;Smoke Signals;Warm
The Copper Kites|Tin Roof Dancing|2018|p|Tin Roof Dancing;Brass Monkey Morning;Shoelaces;Left Foot First;Kite String;Hullabaloo;Market Day;Encore
The Copper Kites|Parade|2023|j|Parade;Confetti;Big Bass Drum;Side Street;Umbrella Man;After the Band
Solenne|Velours|2024|b|Velours;Minuit;Rue des Lilas;Café Noir;Lumière;Sans Toi;La Dernière Danse;Aube
Solenne|Encre|2020|j|Encre;Papier;Lettre à Personne;Gris;Marée;Silence
Kestrel Drive|Overpass|2021|p|Overpass;Headlights;Exit 9;Concrete Garden;Rear View;Night Shift;Flyover;Sodium Glow
Kestrel Drive|Midnight Garage|2025|b|Midnight Garage;Ignition;Redline;Velvet Seats;Tape Deck;Neon Diner;Last Exit
Tomas Brandt|Études for Rain|2017|j|No. 1, Drizzle;No. 2, Gutters;No. 3, Umbrellas;No. 4, Thunder Far Off;No. 5, Puddles;No. 6, Clearing
Tomas Brandt|Still Life with Piano|2022|b|Bowl of Pears;Blue Jug;Folded Cloth;Open Window;Table by Morning;The Empty Chair
Mira Okafor|Gold Thread|2023|p|Gold Thread;Needlework;Sunday Best;Hem;Satin;Mother's Hands;Loom;Selvedge
Mira Okafor|Market Street|2019|b|Market Street;Plantain;Umbrella Shade;Haggle;Two for One;Closing Time;Carry Me Home
Paper Lions|Origami|2024|p|Origami;Fold Here;Crane;Crease;Tiger Paper;Unfold
Paper Lions|Loud Houses|2020|j|Loud Houses;Upstairs Neighbours;Doorbell;Bass Through the Wall;Borrowed Sugar;Quiet Hours
Halden Choir|Winter Mass|2016|j|Kyrie of Snow;Candle Hymn;The Frozen Lake;Star Carol;Midnight Bells
Echo Park Union|Rooftop Sessions|2022|b|Rooftop;Water Tower;Pigeons;Fire Escape;Skyline in G;Sundown;Last Call
""".trim().lines().map { l -> l.split("|").let { Row(it[0], it[1], it[2].toInt(), it[3], it[4].split(";")) } }

        val LISTS = listOf(
            List_("morning", "Slow Morning", ServerKind.PLEX, listOf("paper-weather/0", "blue-room/1", "harbour-songs/2", "gold-thread/2", "kindling/5", "blue-room/5", "origami/0", "harbour-songs/6")),
            List_("drive", "Night Drive", ServerKind.JELLYFIN, listOf("midnight-garage/1", "coastlines/2", "slow-engines/0", "midnight-garage/5", "parade/3", "northbound/7", "velours/1", "wildflower-radio/8", "coastlines/0")),
            List_("focus", "Deep Focus", ServerKind.JELLYFIN, listOf("still-life-with-piano/0", "etudes-for-rain/0", "still-life-with-piano/3", "encre/3", "etudes-for-rain/5", "winter-mass/2", "still-life-with-piano/4")),
            List_("sunday", "Sunday Kitchen", ServerKind.PLEX, listOf("market-street/1", "second-summer/3", "tin-roof-dancing/0", "gold-thread/2", "market-street/4", "rooftop-sessions/0", "tin-roof-dancing/6", "second-summer/8")),
            List_("friends", "Friends Over", ServerKind.PLEX, listOf("overpass/1", "midnight-garage/0", "origami/4", "tin-roof-dancing/7", "rooftop-sessions/5", "second-summer/0", "market-street/0")),
        )
        /** The folder of everybody's songs on both servers: no album among them. */
        val TAPES = mapOf(
            "Mixes" to listOf("second-summer/0", "northbound/2"),
            "Mixes/2009" to listOf("velours/2", "market-street/5", "coastlines/4"),
            "Mixes/2010" to listOf("northbound/5", "midnight-garage/2", "paper-weather/2", "rooftop-sessions/1", "second-summer/6"),
            "Mixes/2010/Rainy Kitchen Tapes" to listOf("paper-weather/5", "market-street/6", "still-life-with-piano/3"),
        )
        val PLAYED = listOf("northbound", "paper-weather", "velours", "midnight-garage", "still-life-with-piano", "second-summer", "rooftop-sessions", "gold-thread", "coastlines")
        val ADDED = listOf("wildflower-radio", "midnight-garage", "northbound", "origami", "live-at-the-boathouse", "paper-weather", "velours", "coastlines", "parade", "gold-thread", "second-summer", "still-life-with-piano")
        /** What the demo's listener has given a heart; those given while it runs are added. */
        val LOVED = listOf("northbound", "wildflower-radio", "night-ferry", "paper-weather/3", "northbound/1", "coastlines/2", "wildflower-radio/1", "live-at-the-boathouse/1", "still-life-with-piano/0")
    }
}
