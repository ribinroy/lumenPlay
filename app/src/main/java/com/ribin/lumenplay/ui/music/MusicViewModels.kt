package com.ribin.lumenplay.ui.music

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.Album
import com.ribin.lumenplay.core.music.AlbumOrder
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.MergedList
import com.ribin.lumenplay.core.music.MusicHearts
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.MusicMerge
import com.ribin.lumenplay.core.music.MusicPage
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicSource
import com.ribin.lumenplay.core.music.MusicType
import com.ribin.lumenplay.core.music.Playlist
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.util.sortedByOnce
import com.ribin.lumenplay.ui.nav.Routes
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MusicView(val label: String, val one: String = "", val many: String = "") {
    START("For you"), FAVORITES("Favorites"), ALBUMS("Albums", "album", "albums"), ARTISTS("Artists", "artist", "artists"), SONGS("Songs"), PLAYLISTS("Playlists", "playlist", "playlists"), FOLDERS("Folders")
}

sealed interface MusicContent {
    data class Words(val text: String) : MusicContent
    data class Start(val played: List<Album>, val added: List<Album>, val lists: List<Playlist>, val artists: List<Artist>) : MusicContent
    data class Hearts(val songs: List<Track>, val albums: List<Album>, val artists: List<Artist>) : MusicContent
    data class Songs(val list: SongList) : MusicContent
    data class Files(val files: FolderState) : MusicContent
    data class Grid(val view: MusicView, val items: List<MusicItem>) : MusicContent
}

data class MusicTabState(
    val view: MusicView = MusicView.START,
    /** Null: being read. */
    val content: MusicContent? = null,
    val count: String? = null,
    /** Favorites: every song, not only the first few. */
    val allSongs: Boolean = false,
)

/** The Music tab: what was played and added last, the favorites, all albums, artists and playlists, then the folders. Web port: tv/web/src/screens/music.ts. */
class MusicTabViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val music = (app as LumenPlayApp).graph.music
    private val _state = MutableStateFlow(MusicTabState(view = MusicView.entries.firstOrNull { it.name == saved.get<String>(VIEW) } ?: MusicView.START))
    val state: StateFlow<MusicTabState> = _state.asStateFlow()
    private var reading: Job? = null
    private var list: MergedList<MusicItem>? = null
    private var more: Job? = null
    /** On screen: what is done to a heart here stays put; done elsewhere, the favorites are read again on the way back. */
    private var seen = false
    private var stale = false

    init {
        // at the start, and when a server came or went
        viewModelScope.launch { combine(music.active, music.epoch) { on, from -> from.takeIf { on } }.distinctUntilChanged().collect { if (it != null) show(_state.value.view) } }
        viewModelScope.launch { music.book.hearted.drop(1).collect { if (!seen) stale = true } }
    }

    fun hasHearts() = music.heartSources().isNotEmpty()
    fun hasFolders() = music.sources.any { it.folders != null }
    fun again() = show(_state.value.view)
    fun onScreen(on: Boolean) {
        seen = on
        if (on && stale && _state.value.view == MusicView.FAVORITES) read(MusicView.FAVORITES)
    }
    fun choose(v: MusicView) { if (v != _state.value.view) show(v) }
    fun showAllSongs() = _state.update { it.copy(allSongs = true) }

    private fun show(v: MusicView) {
        val view = if (v == MusicView.FAVORITES && music.active.value && !hasHearts() || v == MusicView.FOLDERS && music.active.value && !hasFolders()) MusicView.START else v
        saved[VIEW] = view.name
        _state.value = MusicTabState(view)
        read(view)
    }

    private fun read(v: MusicView) {
        reading?.cancel()
        more?.cancel()
        list = null
        reading = viewModelScope.launch {
            when (v) {
                MusicView.START -> start()
                MusicView.FAVORITES -> hearts()
                MusicView.SONGS -> coroutineScope { val l = SongList(music, this); _state.update { it.copy(content = MusicContent.Songs(l)) }; awaitCancellation() }
                MusicView.FOLDERS -> music.openFolder(emptyList()) { f -> _state.update { it.copy(content = MusicContent.Files(f)) } }
                else -> { list = MergedList(music.sources.map { s -> { at, size -> s.page(v, at, size) } }); grow(v) }
            }
        }
    }
    private suspend fun MusicSource.page(v: MusicView, at: Int, size: Int): MusicPage<MusicItem> = when (v) {
        MusicView.ALBUMS -> albums(AlbumOrder.TITLE, at, size)
        MusicView.ARTISTS -> artists(at, size)
        else -> playlists(at, size)
    }

    /** One short list from every server, merged; a server that fails is left out. */
    private suspend fun <T : MusicItem> short(read: suspend (MusicSource) -> MusicPage<T>): List<T> = coroutineScope {
        val parts = music.sources.map { s -> async { runSuspendCatching { read(s).items }.getOrDefault(emptyList()) } }.awaitAll()
        MusicMerge.into(emptyList(), MusicMerge.inTurns(parts))
    }

    private suspend fun start() {
        val c = coroutineScope {
            val played = async { short { it.albums(AlbumOrder.PLAYED, 0, 12) } }
            val added = async { short { it.albums(AlbumOrder.ADDED, 0, 20) } }
            val artists = async { short { it.artists(0, 20) } }
            val lists = async { short { it.playlists(0, 20) } }
            MusicContent.Start(played.await(), added.await(), lists.await(), artists.await())
        }
        val none = c.played.isEmpty() && c.added.isEmpty() && c.lists.isEmpty() && c.artists.isEmpty()
        _state.update { it.copy(content = if (none) MusicContent.Words("No music found. Is the server on?") else c) }
    }

    private suspend fun hearts() {
        stale = false
        var failed = false
        /** Every favorite of a kind, A–Z. */
        suspend fun <T> all(read: suspend (MusicHearts, Int) -> MusicPage<T>, title: (T) -> String): List<T> = coroutineScope {
            val parts = music.heartSources().map { s ->
                async {
                    val out = ArrayList<T>()
                    runSuspendCatching { var at: Int? = 0; while (at != null && at < MAX_HEARTS) { val p = read(s, at); out += p.items; at = p.next } }.onFailure { failed = true }
                    out
                }
            }.awaitAll()
            MusicMerge.inTurns(parts).sortedByOnce { MusicMerge.sortName(title(it)) }
        }
        val c = coroutineScope {
            val t = async { all({ s, at -> s.favoriteTracks(at, PAGE) }, Track::title) }
            val al = async { all({ s, at -> s.favoriteAlbums(at, PAGE) }, Album::title) }
            val ar = async { all({ s, at -> s.favoriteArtists(at, PAGE) }, Artist::title) }
            MusicContent.Hearts(MusicMerge.songs(t.await()), MusicMerge.into(emptyList(), al.await()), MusicMerge.into(emptyList(), ar.await()))
        }
        val none = c.songs.isEmpty() && c.albums.isEmpty() && c.artists.isEmpty()
        _state.update {
            it.copy(content = if (none) MusicContent.Words(if (failed) "The server didn't answer." else "No favorites yet. Give a song, an album or an artist a heart.") else c)
        }
    }

    /** The grid's end is near: the next page. */
    fun more() {
        if (more?.isActive == true || reading?.isActive == true || list?.done != false) return
        more = viewModelScope.launch { grow(_state.value.view) }
    }
    private suspend fun grow(v: MusicView) {
        val l = list ?: return
        do l.more() while (l.items.isEmpty() && !l.done)
        val n = l.items.size
        _state.update {
            if (n == 0) it.copy(content = MusicContent.Words(if (l.failed) "The server didn't answer." else "No ${v.many} yet."))
            // the exact number once everything is read: two servers' copies count once
            else it.copy(content = MusicContent.Grid(v, l.items.toList()), count = if (l.done) "$n ${if (n == 1) v.one else v.many}" else "About ${maxOf(n, l.total)} ${v.many}")
        }
    }

    companion object {
        /** The view it opens on, kept over a restart; a route may set it. */
        const val VIEW = "view"
        private const val PAGE = 300
        private const val MAX_HEARTS = 3000
    }
}

data class MusicItemState(
    val item: MusicItem? = null,
    /** An album's or playlist's songs; an artist's most played ones. */
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val loaded: Boolean = false,
    /** What to say instead of a list. */
    val words: String? = null,
)

/** An album, a playlist or an artist. Web port: tv/web/src/music/page.ts. */
class MusicItemViewModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    private val music = (app as LumenPlayApp).graph.music
    val type: MusicType = MusicType.entries.firstOrNull { it.name.equals(saved.get<String>(Routes.ARG_KIND), true) } ?: MusicType.ALBUM
    val ref: MusicRef = saved.get<String>(Routes.ARG_SERVER).orEmpty().let { k ->
        MusicRef(ServerKind.entries.firstOrNull { it.name == k.substringBefore(':') } ?: ServerKind.PLEX, k.substringAfter(':'), saved.get<String>(Routes.ARG_ID).orEmpty())
    }
    private val _state = MutableStateFlow(MusicItemState(MusicHandoff.get(type, ref)))
    val state: StateFlow<MusicItemState> = _state.asStateFlow()

    init { viewModelScope.launch { load() } }

    private suspend fun load() {
        val item = _state.value.item ?: runSuspendCatching { music.source(ref)?.find(type, ref) }.getOrNull()
        if (item == null) { _state.update { it.copy(loaded = true, words = "This isn't on your servers any more.") }; return }
        _state.update { it.copy(item = item) }
        // opened from a song: its copy on the other server, for the heart
        if (item !is Playlist) viewModelScope.launch { runSuspendCatching { music.twins.find(item) } }
        runSuspendCatching { if (item is Artist) artist(item) else songs(item) }
            .onFailure { _state.update { it.copy(loaded = true, words = "The server didn't answer. Go back and try again.") } }
    }

    private suspend fun songs(m: MusicItem) {
        val t = music.tracksOf(m)
        _state.update { it.copy(tracks = t, loaded = true, words = if (t.isEmpty()) "No songs here yet." else null) }
    }

    private suspend fun artist(a: Artist) = coroutineScope {
        val got = a.refs.mapNotNull { r ->
            val s = music.source(r) ?: return@mapNotNull null
            async {
                runSuspendCatching {
                    coroutineScope {
                        val albums = async { s.artistAlbums(r) }
                        val top = async { runSuspendCatching { s.artistTracks(r, TOP_SONGS) }.getOrDefault(emptyList()) }
                        albums.await() to top.await()
                    }
                }
            }
        }.awaitAll()
        // one server away: the other's are shown
        val ok = got.mapNotNull { it.getOrNull() }
        if (ok.isEmpty()) throw (got.firstOrNull()?.exceptionOrNull() ?: java.io.IOException("no server"))
        val albums = MusicMerge.into(emptyList(), ok.flatMap { it.first })
        val top = ok.firstOrNull { it.second.isNotEmpty() }?.second.orEmpty()
        _state.update { it.copy(tracks = top, albums = albums, loaded = true, words = if (top.isEmpty() && albums.isEmpty()) "No albums here yet." else null) }
    }

    private companion object { const val TOP_SONGS = 10 }
}
