package com.ribin.lumenplay.music

import com.ribin.lumenplay.core.kids.KidsManager
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.Album
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.HeartBook
import com.ribin.lumenplay.core.music.Lyrics
import com.ribin.lumenplay.core.music.MusicHearts
import com.ribin.lumenplay.core.music.MusicHits
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.MusicMerge
import com.ribin.lumenplay.core.music.MusicOutput
import com.ribin.lumenplay.core.music.MusicOwner
import com.ribin.lumenplay.core.music.MusicPlayer
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicSource
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.PlayQueue
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.music.Playlist
import com.ribin.lumenplay.core.music.QueueFrom
import com.ribin.lumenplay.core.music.QueueKeeper
import com.ribin.lumenplay.core.music.QueueMemory
import com.ribin.lumenplay.core.music.SongFeed
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.core.music.Twins
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.PreferredSource
import com.ribin.lumenplay.core.store.JellyfinApiConfig
import com.ribin.lumenplay.core.store.PlexConfig
import com.ribin.lumenplay.core.store.StoredServers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Music in the app: which servers offer it, the one player, and everything that may keep it quiet.
 * Lives as long as the process; main thread only. Rules: core `music`; web port:
 * tv/web/src/music/store.ts.
 */
class Music(
    private val scope: CoroutineScope,
    /** The servers signed in and shown, whether they answer or not. */
    servers: Flow<StoredServers>,
    /** The ones known to be away ([com.ribin.lumenplay.core.library.ServerHealth.unavailable]). */
    away: Flow<Set<String>>,
    /**
     * THE music switch ([KidsManager.music]: off in Kids, and until the setup is read). Off = nothing is
     * offered, listed, asked for, brought back or played, and what is on ends; the tab, the pages, the
     * bar, the notification and the keys only reflect it.
     */
    val allowed: StateFlow<Boolean>,
    private val settings: () -> AppSettings,
    private val sourcesOf: suspend (StoredServers, HeartBook) -> List<MusicSource>,
    output: MusicOutput,
    memory: QueueMemory,
    /** Theme music stays silent while music sounds. */
    private val themes: ThemeHold,
) {
    interface ThemeHold { fun hold(); fun free() }

    val book = HeartBook()
    private var video = 0
    private var stored = StoredServers()
    private val offered = MutableStateFlow<List<MusicSource>>(emptyList())

    /** The servers with music this user can see; none while it isn't [allowed]. */
    val sources: List<MusicSource> get() = if (allowed.value) offered.value else emptyList()
    val active: StateFlow<Boolean> = combine(offered, allowed) { s, ok -> ok && s.isNotEmpty() }.stateIn(scope, SharingStarted.Eagerly, false)
    /** Goes up when the servers offering music changed: lists are read again. */
    val epoch: StateFlow<List<String>> = offered.map { l -> l.map { it.server.key } }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Why there is no music, where there is none. */
    enum class Look { READING, THERE, NONE, AWAY }
    private val _look = MutableStateFlow(Look.READING)
    /** Whether the servers offer music: asked still, yes, no music library on any, or no answer (asked again by itself). */
    val look: StateFlow<Look> = _look.asStateFlow()
    private val asked = MutableStateFlow(0)
    fun lookAgain() { asked.value++ }

    val player = MusicPlayer(scope, output, ::holding, { !allowed.value || video > 0 }, { settings().servers.reportProgress })
    val twins = Twins(scope, ::sources)
    /** Songs and Shuffle all: queues without an end. */
    val feed = SongFeed(scope, player, { sources }, {
        settings().servers.preferredSource.let { want -> if (want == PreferredSource.BEST) null else { r -> (r.kind == ServerKind.PLEX) == (want == PreferredSource.PLEX) } }
    }, memory)
    private val keeper = QueueKeeper(scope, player, memory, ::owners)
    private val kept = MusicCache(this)

    private val _stopped = MutableStateFlow<Stopped?>(null)
    /** What Stop just ended: can come back for a few seconds. */
    val stopped: StateFlow<Stopped?> = _stopped.asStateFlow()
    class Stopped(val queue: PlayQueue, val positionMs: Long)

    init {
        scope.launch { allowed.collect { if (!it) offer(emptyList()) } }
        scope.launch { player.now.collect { twins.want(it?.track, first = true) } }
        scope.launch { twins.copies.collect { player.learn(twins::all) } }
        scope.launch {
            player.state.map { it == PlayState.PLAYING || it == PlayState.LOADING }.distinctUntilChanged().collect { on ->
                if (on) { _stopped.value = null; themes.hold() } else if (video == 0) themes.free()
            }
        }
        scope.launch {
            // paused for long: the decoder and the connection go, the place stays
            player.state.collectLatest { if (it == PlayState.PAUSED) { delay(REST_MS); player.giveWay() } }
        }
        scope.launch {
            combine(combine(servers, away, allowed) { s, off, ok -> Triple(s, off, ok) }.distinctUntilChanged(), asked) { now, _ -> now }.collectLatest { (s, off, ok) ->
                val before = ownersOf(stored)
                val now = ownersOf(s)
                stored = s
                if (before != now && before.isNotEmpty()) {
                    // signed out, hidden, or someone else signed in: their songs and hearts go
                    book.forget()
                    _stopped.value = null
                    val stay = now.filter { it in before }.map { it.serverKey }
                    player.restrict { it.serverKey in stay }
                }
                if (!ok) { offer(emptyList()); return@collectLatest }
                val all = runSuspendCatching { sourcesOf(s, book) }.getOrDefault(emptyList()).filter { it.server.key !in off }
                fun known(x: MusicSource) = offered.value.any { it.server.key == x.server.key }
                offer(all.filter(::known))
                _look.value = if (offered.value.isNotEmpty()) Look.THERE else if (all.isNotEmpty()) Look.READING else if (s.isEmpty) Look.NONE else Look.AWAY
                launch {
                    // (a change of profile comes in several steps: only the last one counts)
                    delay(SETTLE_MS)
                    keeper.prune()
                }
                var waitMs = RETRY_MS
                while (all.isNotEmpty()) {
                    val got = coroutineScope { all.map { x -> async { runSuspendCatching { x.available() }.getOrNull() } }.awaitAll() }
                    offer(all.filterIndexed { i, x -> got[i] ?: known(x) })
                    _look.value = if (offered.value.isNotEmpty()) Look.THERE else if (got.any { it == null }) Look.AWAY else Look.NONE
                    if (got.none { it == null }) break
                    delay(waitMs)
                    waitMs = (waitMs * 2).coerceAtMost(RETRY_MAX_MS)
                }
            }
        }
    }

    private fun ownersOf(s: StoredServers) = s.configs.mapNotNull { c ->
        when (c) {
            is PlexConfig -> MusicOwner(ServerKind.PLEX, c.machineId, c.displayUser.name)
            is JellyfinApiConfig -> MusicOwner(c.kind, c.serverId, c.userId)
        }
    }
    private fun owners() = ownersOf(stored)

    private suspend fun offer(next: List<MusicSource>) {
        if (next.map { it.server.key } != offered.value.map { it.server.key }) { twins.forget(); kept.clear() }
        offered.value = next
        twins.want(player.track, first = true)
        // Kids took over, or its server is away: what plays ends, and is kept for when that is over
        player.track?.let { if (holding(it).isEmpty()) keeper.suspendQueue() }
        if (sources.isEmpty() || !keeper.restore { holding(it).isNotEmpty() }) return
        val refs = player.queue.value.entries.flatMap { it.track.refs }.distinct()
        for (s in sources) s.hearts?.let { h ->
            val ids = refs.filter { it.serverKey == s.server.key }.map { it.id }
            if (ids.isNotEmpty()) scope.launch { runSuspendCatching { h.read(ids) } }
        }
    }

    fun source(ref: MusicRef): MusicSource? = sources.firstOrNull { it.server.key == ref.serverKey }
    private fun holding(t: Track): List<MusicSource> = ranked(t.refs).mapNotNull(::source)

    /** The copies with the preferred server's first (Settings → Servers "Same title on both servers"; "best": as they came). */
    fun ranked(refs: List<MusicRef>): List<MusicRef> {
        val want = settings().servers.preferredSource
        return MusicMerge.ranked(refs, if (want == PreferredSource.BEST) null else { r -> (r.kind == ServerKind.PLEX) == (want == PreferredSource.PLEX) })
    }

    // ---- what silences it ----

    /** A video's screen is up (film, trailer, live channel, Watch together): music stops, gives its decoder up and stays silent until it closed. */
    fun videoUp() { video++; themes.hold(); player.giveWay() }
    fun videoDown() { video = (video - 1).coerceAtLeast(0); if (video == 0 && !player.on) themes.free() }
    /** A title plays on a Cast device now. */
    fun castStarted() = player.giveWay()
    val videoShowing: Boolean get() = video > 0

    /** What the remote's play key does instead of pausing the player: set by the cover or song that has the focus. */
    var playKey: (() -> Unit)? = null

    /** Stop: the queue goes and is forgotten, unless [undoStop] brings it back, paused, while it can. */
    fun stop() {
        val q = player.queue.value
        if (q.isEmpty) return
        val s = Stopped(q, player.positionMs)
        player.stop()
        _stopped.value = s
    }

    fun undoStop() {
        val s = _stopped.value ?: return
        _stopped.value = null
        player.restore(s.queue, s.positionMs)
    }

    fun stoppedSeen() { _stopped.value = null }

    /** The app leaves the screen: where it is, is written down. */
    fun leaving() = keeper.place()

    // ---- reading ----

    /** The songs behind [m], from the first of its servers that answers. Throws when none does. */
    suspend fun tracksOf(m: MusicItem): List<Track> {
        var failure: Throwable? = null
        twins.know(m)
        for (ref in ranked(twins.all(m.refs))) {
            val s = source(ref) ?: continue
            val r = runSuspendCatching {
                when (m) {
                    is Album -> MusicText.credited(s.albumTracks(ref), m)
                    is Playlist -> s.playlistTracks(ref)
                    is Artist -> s.artistAlbums(ref).take(ARTIST_ALBUMS).flatMap { a -> runSuspendCatching { MusicText.credited(s.albumTracks(a.refs[0]), a) }.getOrDefault(emptyList()) }
                }
            }
            r.onSuccess { if (it.isNotEmpty()) return it }.onFailure { failure = it }
        }
        failure?.let { throw it }
        return emptyList()
    }

    /** Play [m] from the top, or mixed. False when there was nothing to play. */
    suspend fun playItem(m: MusicItem, shuffle: Boolean = false): Boolean {
        val list = runSuspendCatching { tracksOf(m) }.getOrDefault(emptyList())
        if (list.isEmpty()) return false
        player.play(list, if (shuffle) null else 0, shuffle, (m as? Playlist)?.let { QueueFrom.List(it.refs[0]) })
        return true
    }

    /** [t]'s lyrics; the Music page's row and Now playing may ask for the same ones at once: that is one request. */
    suspend fun lyricsOf(t: Track): Lyrics? {
        val now = asking?.takeIf { it.first == t.refs && it.second.isActive } ?: (t.refs to scope.async { kept.lyrics(t) }).also { asking = it }
        return now.second.await()
    }
    private var asking: Pair<List<MusicRef>, Deferred<Lyrics?>>? = null
    /** Null: not asked (or not answered) yet, or no music, as in Kids. */
    fun found(text: String): MusicHits? = if (active.value) kept.found(text) else null
    suspend fun search(text: String): MusicHits? = kept.search(text)

    // ---- hearts ----

    fun canHeart(refs: List<MusicRef>): Boolean = hearts(refs).isNotEmpty()

    /** The copies whose server takes part: it keeps favorites for music, and its "Use favorites" is on. */
    fun hearts(refs: List<MusicRef>): List<MusicRef> {
        val on = stored.favoriteServers.map { it.key }
        return refs.filter { it.serverKey in on && source(it)?.hearts != null }
    }

    fun heartSources(): List<MusicHearts> {
        val on = stored.favoriteServers.map { it.key }
        return sources.filter { it.server.key in on }.mapNotNull { it.hearts }
    }

    /** Turn the heart over, on every server that has it. The answer is what to tell the user, if anything. */
    suspend fun toggleHeart(refs: List<MusicRef>): String? {
        val all = hearts(twins.all(refs))
        val on = all.none(book::isHearted)
        val to = if (on) all else all.filter(book::isHearted)
        val failed = coroutineScope {
            to.map { r -> async { r.kind.takeIf { !book.change(r, on) { source(r)?.hearts?.set(r, on) ?: error("gone") } } } }.awaitAll()
        }.filterNotNull().map { it.label() }.distinct().sorted()
        return if (failed.isEmpty()) null else "Couldn't update your favorites on ${failed.joinToString(" and ")}. Try again."
    }

    companion object {
        const val NO_PLEX = "Plex has no favorites for music"
        const val HEARTS_OFF = "Favorites are turned off in Settings"
        private const val RETRY_MS = 30_000L
        private const val RETRY_MAX_MS = 10 * 60_000L
        private const val REST_MS = 5 * 60_000L
        private const val SETTLE_MS = 2_000L
        private const val ARTIST_ALBUMS = 30
    }
}
