package com.ribin.lumenplay.ui.music

import com.ribin.lumenplay.ui.components.NavInput
import androidx.compose.runtime.withFrameNanos
import android.os.SystemClock
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.LifecycleOwner
import androidx.navigation.NavHostController
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.Album
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.Folder
import com.ribin.lumenplay.core.music.Folders
import com.ribin.lumenplay.core.music.Level
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.MusicPic
import com.ribin.lumenplay.core.music.MusicPlayer
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.MusicText
import com.ribin.lumenplay.core.music.MusicType
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.music.Playlist
import com.ribin.lumenplay.core.music.QueueFrom
import com.ribin.lumenplay.core.music.SongFeed
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.core.music.type
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.music.Music
import com.ribin.lumenplay.ui.components.MenuOption
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.update.UpdateCardState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** An item a music page was opened with: shown at once while its songs are read. In memory only, the last few. */
internal object MusicHandoff {
    private const val MAX = 16
    private val items = object : LinkedHashMap<String, MusicItem>(MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MusicItem>?) = size > MAX
    }
    fun put(m: MusicItem) { items["${m.type}:${m.refs[0].key}"] = m }
    fun get(type: MusicType, ref: MusicRef): MusicItem? = items["$type:${ref.key}"]
}

/**
 * What songs and covers do wherever they are shown (the music pages, Search, the bar): open, play,
 * queue, the heart, the menu, and what is said about it. One per layout root. Web port:
 * tv/web/src/music/acts.ts.
 */
@Stable
class MusicUi(val music: Music, val phone: Boolean, private val nav: NavHostController, private val scope: CoroutineScope) {
    val player get() = music.player

    class Menu(val title: String, val sub: String?, val pic: MusicPic?, val options: List<MenuOption>, val back: () -> Unit)
    var menu by mutableStateOf<Menu?>(null)
        private set
    /** The menu last open: a phone's sheet still shows it on its way out. */
    var lastMenu by mutableStateOf<Menu?>(null)
        private set
    fun closeMenu() { val m = menu; menu = null; m?.back?.invoke() }

    /** One of several ([options]), or a [letter] to jump to. */
    class Question(val title: String, val options: List<String>, val selected: Int, val letter: String?, val back: () -> Unit, val pick: (Int) -> Unit, val pickLetter: (String?) -> Unit)
    var question by mutableStateOf<Question?>(null)
        private set
    /** The one last asked: a phone's sheet still shows it on its way out. */
    var lastQuestion by mutableStateOf<Question?>(null)
        private set
    fun ask(title: String, options: List<String>, selected: Int, back: () -> Unit, pick: (Int) -> Unit) { question = Question(title, options, selected, null, back, pick, {}); lastQuestion = question }
    fun askLetter(now: String?, back: () -> Unit, pick: (String?) -> Unit) { question = Question("Jump to", emptyList(), 0, now, back, {}, pick); lastQuestion = question }
    fun closeQuestion() { val q = question; question = null; q?.back?.invoke() }

    /** A short word over the page ([noteId]: the same one again). */
    var note by mutableStateOf<String?>(null)
        private set
    var noteId by mutableIntStateOf(0)
        private set
    fun say(text: String) { note = text; noteId++ }
    fun said() { note = null }

    // ---- where to ----

    private fun go(route: String) = nav.navigate(route) { launchSingleTop = true }
    fun open(m: MusicItem) { MusicHandoff.put(m); nav.navigate(Routes.musicItem(m.type, m.refs[0])) }
    fun open(type: MusicType, ref: MusicRef) = nav.navigate(Routes.musicItem(type, ref))
    fun openPlaying() = go(Routes.MUSIC_PLAYING)
    /** [then], each time the page [me] is the top one again without having been away: Back before the one over it had quite come. */
    internal suspend fun backOn(me: LifecycleOwner, then: suspend () -> Unit) =
        nav.currentBackStackEntryFlow.map { it === me }.distinctUntilChanged().drop(1).filter { it }.collect { then() }

    /** End the music and empty the queue; "Undo" is offered for a few seconds. Now playing closes with it, and by remote the Undo is at hand. */
    fun stop() {
        music.stop()
        if (closePlaying() && !phone) bar.offerUndo = true
    }
    /** Phones: a finger on the bar pulls Now playing up, [at] of the way so far. */
    internal fun pullUp(at: Float): Hand = Hand(at).also { bar.hand = it; openPlaying() }
    /** The finger is lifted: up to the top, or down again and the bar is there as before. */
    internal fun letGo(h: Hand, open: Boolean) {
        h.let = true
        if (open) { if (bar.hand === h) bar.hand = null } else closePlaying()
        scope.launch {
            animate(h.at, if (open) 1f else 0f, 0f, tween(if (open) 300 else 240, easing = Motion.EaseOut)) { v, _ -> h.at = v }
            if (bar.hand === h) bar.hand = null
        }
    }
    internal fun closePlaying(): Boolean = nav.currentBackStackEntry?.destination?.route == Routes.MUSIC_PLAYING && nav.popBackStack()
    internal fun undoStop() = music.undoStop()

    // ---- playing ----

    fun start(m: MusicItem, shuffle: Boolean = false) {
        scope.launch { if (!music.playItem(m, shuffle)) say(if (m is Playlist) "This playlist is empty" else "Couldn't play this. Is the server on?") }
    }
    private var mixing = false
    /** Random songs of everything there is. */
    fun shuffleAll() {
        if (mixing) return
        mixing = true
        scope.launch {
            try {
                when (music.feed.shuffleAll()) {
                    SongFeed.Started.NONE -> say("No songs found")
                    SongFeed.Started.FAILED -> say("The server didn't answer. Try again")
                    else -> Unit
                }
            } finally { mixing = false }
        }
    }
    /** The cover that is playing pauses and goes on; any other starts. */
    fun toggle(m: MusicItem) { if (player.isFrom(music.twins.all(m.refs))) player.toggle() else start(m) }
    private fun queue(m: MusicItem, next: Boolean) {
        scope.launch {
            runSuspendCatching { music.tracksOf(m) }
                .onSuccess { if (it.isEmpty()) say("Nothing to play here") else queue(it, next) }
                .onFailure { say("Couldn't read the songs") }
        }
    }
    private fun queue(songs: List<Track>, next: Boolean) { player.add(songs, next); say(if (next) "Plays next" else "Added to the queue") }

    // ---- folders ----

    enum class Take { PLAY, SHUFFLE, NEXT, ADD }
    /** What was asked for last: reading a large folder takes a while, and something else may play by then. */
    private var asked = 0
    /** Everything in and under [f]: played, or put into the queue. [level]: what is in it, if it is open already. */
    fun take(f: MusicRef, how: Take, level: Level? = null) {
        val source = music.source(f) ?: return
        val mine = ++asked
        val before = player.queue.value.entries
        val plays = how == Take.PLAY || how == Take.SHUFFLE
        scope.launch {
            val slow = launch { delay(700); say("Reading the songs…") }
            val got = runSuspendCatching { Folders.collect(f, mix = if (how == Take.SHUFFLE) Math::random else null) { if (it == f && level != null) level else Folders.read(source, it) } }
            slow.cancel()
            // someone else watches, or other music was started meanwhile
            if (mine != asked || music.source(f) !== source || (plays && player.queue.value.entries !== before)) return@launch
            val songs = got.getOrElse { say("Couldn't read the songs"); return@launch }.songs
            val more = got.getOrThrow().more
            val n = Folders.thousands(songs.size)
            if (songs.isEmpty()) { say("No songs in this folder"); return@launch }
            if (plays) {
                player.play(songs, if (how == Take.PLAY) 0 else null, how == Take.SHUFFLE, QueueFrom.List(f))
                if (more) say(if (how == Take.PLAY) "Plays the first $n songs" else "Plays $n of its songs")
            } else {
                player.add(songs, how == Take.NEXT)
                say(if (how == Take.NEXT) (if (more) "The first $n of its songs play next" else "Plays next") else if (more) "Added the first $n of its songs to the queue" else "Added to the queue")
            }
        }
    }
    fun openFolder(trail: List<Folder>) = nav.navigate(Routes.musicFolder(trail))
    /** [n] pages back: a folder further up. */
    fun up(n: Int) { repeat(n) { nav.popBackStack() } }
    fun menuOf(f: Folder, open: () -> Unit, back: () -> Unit = {}) = show(f.title, f.sub, null, back, listOf(
        option("Open", open), option("Play") { take(f.ref, Take.PLAY) }, option("Shuffle") { take(f.ref, Take.SHUFFLE) },
        option("Play next") { take(f.ref, Take.NEXT) }, option("Add to queue") { take(f.ref, Take.ADD) },
    ))

    // ---- hearts ----

    fun canHeart(refs: List<MusicRef>) = music.canHeart(music.twins.all(refs))
    fun hearted(refs: List<MusicRef>) = music.twins.all(refs).any(music.book::isHearted)
    fun heart(refs: List<MusicRef>) { scope.launch { music.toggleHeart(refs)?.let(::say) } }
    /** Why there can be no heart. */
    fun noHeart(refs: List<MusicRef>) = if (music.twins.all(refs).all { it.kind == ServerKind.PLEX }) Music.NO_PLEX else Music.HEARTS_OFF

    // ---- menus ----

    private fun option(label: String, act: () -> Unit) = MenuOption(label) { closeMenu(); act() }
    private fun show(title: String, sub: String?, pic: MusicPic?, back: () -> Unit, options: List<MenuOption>) { menu = Menu(title, sub, pic, options, back); lastMenu = menu }
    private fun heartOption(refs: List<MusicRef>) = if (canHeart(refs)) option(if (hearted(refs)) "Remove from favorites" else "Add to favorites") { heart(refs) } else null

    /** [back]: gives the focus back to what it was opened on. */
    fun menuOf(m: MusicItem, back: () -> Unit = {}) = show(m.title, MusicText.subtitle(m).ifEmpty { null }, m.pic, back, listOfNotNull(
        option("Play") { start(m) }, option("Shuffle") { start(m, true) },
        if (m is Artist) null else option("Play next") { queue(m, true) },
        if (m is Artist) null else option("Add to queue") { queue(m, false) },
        if (m is Playlist) null else heartOption(m.refs),
        (m as? Album)?.artistRef?.let { option("Go to artist") { open(MusicType.ARTIST, it) } },
    ))

    fun menuOf(t: Track, play: () -> Unit, back: () -> Unit = {}) {
        val now = t.isSame(player.track)
        show(t.title, MusicText.by(t).ifEmpty { null }, t.pic, back, listOf(
            option(if (now && player.on) "Pause" else "Play") { if (now) player.toggle() else play() },
            option("Play next") { queue(listOf(t), true) }, option("Add to queue") { queue(listOf(t), false) },
        ) + rest(t))
    }
    private fun rest(t: Track) = listOfNotNull(
        heartOption(t.refs),
        t.albumRef?.let { option("Go to album") { open(MusicType.ALBUM, it) } },
        t.artistRef?.let { option("Go to artist") { open(MusicType.ARTIST, it) } },
    )

    /** A song in the queue, by its entry's [id]: its place may change while the menu is up. */
    fun menuOfEntry(id: Long, back: () -> Unit = {}, move: (() -> Unit)? = null) {
        val q = player.queue.value
        val i = q.entries.indexOfFirst { it.id == id }
        val t = q.entries.getOrNull(i)?.track ?: return
        val now = i == q.at
        fun place(act: (Int) -> Unit) { val at = player.queue.value.entries.indexOfFirst { it.id == id }; if (at >= 0) act(at) }
        show(t.title, MusicText.by(t).ifEmpty { null }, t.pic, back, listOfNotNull(
            option(if (now && player.on) "Pause" else "Play") { place { if (it == player.queue.value.at) player.toggle() else player.jump(it) } },
            move?.takeIf { q.entries.size > 1 }?.let { option("Move", it) },
            if (!now && i != q.at + 1) option("Play next") { place { player.move(it, player.queue.value.afterCurrent(it)) } } else null,
            if (!now) option("Remove from queue") { place { player.remove(it) } } else null,
        ) + rest(t))
    }

    val bar = BarState()
}

/** The mini player (a phone's now-playing bar) as the pages see it. */
@Stable
class BarState {
    var shown by mutableStateOf(false)
        internal set
    /** "Stopped · Undo" stands in its place. */
    internal var undo by mutableStateOf(false)
    /** The Music page's row with what plays (TV), while that page is there; [rowHere]: it is on screen, in the mini player's stead. */
    internal var row by mutableStateOf<RowState?>(null)
    internal var rowHere by mutableStateOf(false)
    /** It was on screen when its page was left: so it is again when that one comes back, before it is laid out. */
    internal var rowLeft = true
    /** It has the focus (TV). */
    var held by mutableStateOf(false)
        internal set
    internal val spots = PageFocus("play")
    /** The part that gets the focus first. */
    internal var first = "info"
    private var back: () -> Unit = {}

    /** Give the bar (or the Undo in its place) the focus; [back] takes it again. False = there is neither. */
    fun take(back: () -> Unit): Boolean {
        if (!shown && !undo) return false
        // (a second key before it is there: what to go back to is known)
        if (held) return true
        this.back = back
        first = "info"
        held = true
        return true
    }

    /** The pages as one: where the focus goes back to if what had it is gone. */
    internal val pages = FocusRequester()
    /** The window's nodes: what has the focus, whichever page it is part of, is found and given it back through them. */
    internal var window: RootForTest? = null
    /** The focus is somewhere in a page. */
    internal var inPage by mutableStateOf(false)
    /** The focus is on its way back: a page that leads it elsewhere when entered lets it through. */
    internal var returning = false
        private set

    private fun find(fits: (SemanticsNode) -> Boolean): SemanticsNode? {
        val open = ArrayDeque(listOf(window?.semanticsOwner?.unmergedRootSemanticsNode ?: return null))
        while (open.isNotEmpty()) { val n = open.removeFirst(); if (fits(n)) return n; open.addAll(n.children) }
        return null
    }
    /** As [take], for a Down or a Back that no page answered: the focus goes back to just where it was. */
    internal fun takeFromPage(): Boolean {
        if (!shown && !undo) return false
        val from = find { it.config.getOrNull(SemanticsProperties.Focused) == true }?.id
        return take {
            returning = true
            val back = from != null && find { it.id == from }?.config?.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() == true
            returning = false
            if (!back) runCatching { pages.requestFocus() }
        }
    }
    /** Stop was pressed on Now playing: the Undo gets the focus once the page under it has its own. */
    internal var offerUndo by mutableStateOf(false)
    internal fun leave() { if (!held) return; held = false; val b = back; back = {}; runCatching { b() } }
    internal fun drop() { held = false; back = {} }
    /** Now playing opens from it: the page has its focus back before it is left, so Back finds it there (web: open in bar.ts). */
    internal fun open(now: () -> Unit) {
        leave()
        left = focused()?.let { Place(said(it), it.boundsInRoot.center) }
        leftOn = page
        now()
    }

    /** What had the focus on a page that is made anew when it comes back: its words, and where it was. */
    internal class Place(val words: String, val at: Offset)
    /** The page on screen (its entry's id), as the host sees it. */
    internal var page: Any? = null
    private var left: Place? = null
    private var leftOn: Any? = null
    private fun focused() = find { it.config.getOrNull(SemanticsProperties.Focused) == true }
    private fun said(n: SemanticsNode): String {
        val own = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        return (own + n.children.map(::said)).filter { it.isNotEmpty() }.joinToString("|")
    }

    /**
     * [page] is back from Now playing: the focus goes to where it was, also where a page would start at its first button.
     * It is held there until the page has settled; an arrow pressed meanwhile counts more.
     */
    internal suspend fun comeBack(page: Any?) {
        val place = left?.takeIf { page != null && page == leftOn } ?: return
        left = null
        val since = SystemClock.uptimeMillis()
        var still = 0
        repeat(40) {
            withFrameNanos { }
            if (NavInput.lastUserMoveAt > since || held) return
            if (focused()?.let(::said) == place.words) { if (++still == 12) return } else {
                still = 0
                val all = ArrayList<Pair<Place, SemanticsNode>>()
                find { n -> if (n.config.contains(SemanticsActions.RequestFocus)) said(n).let { if (it == place.words) all += Place(it, n.boundsInRoot.center) to n }; false }
                val to = nearest(all.map { it.first }, place) ?: return@repeat
                returning = true
                runCatching { all[to].second.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() }
                returning = false
            }
        }
    }
    /** Nothing takes the focus from it, but the update card when that appears ([held] stays: it gets it back). */
    internal fun keeps(card: UpdateCardState?): Boolean = held && card?.held != true

    /** Its cover, and how far down the bar is slid (0 = it stands, 1 = away). */
    internal var art: LayoutCoordinates? = null
    internal var slide = 0f
    /** Where its cover lies at rest, in the root; Now playing comes out of it and goes back into it. */
    internal fun spot(slidePx: Float): CoverSpot? {
        row?.let { r -> r.cover()?.let { return CoverSpot(it, card = true, ring = r.held) } }
        val c = art?.takeIf { it.isAttached && it.size.width > 0 } ?: return null
        val r = c.boundsInRoot()
        val k = r.width / c.size.width
        return if (r.isEmpty) null else CoverSpot(r.translate(0f, -slide * slidePx * k))
    }
    /** A finger pulls Now playing up from it: bar and page stay as they are meanwhile. */
    internal var hand by mutableStateOf<Hand?>(null)
    /** Phones: where the bar's upper edge lies at rest, in the root; NaN = it wasn't there yet. Now playing grows out of it. */
    internal var top by mutableFloatStateOf(Float.NaN)
    /** Phones: how far up Now playing is (0..1) while it comes out of the bar or goes back; null = it doesn't. */
    internal var rising by mutableStateOf<(() -> Float)?>(null)
    /** How much of the bar is to be seen: it turns into the page. */
    internal val veil: Float get() = rising?.let { (1f - it() * 6f).coerceIn(0f, 1f) } ?: 1f
    /** How far the tab bar is down for it: the page passes behind it. */
    internal val tabsAway: Float get() = rising?.let { (it() * 2f).coerceIn(0f, 1f) } ?: 0f
    /** Its cover is away with Now playing. */
    internal var lent by mutableStateOf(false)
}

/** Which of [all] is [was]: the same words, and of several the one closest to where it was. Null: it is gone. */
internal fun nearest(all: List<BarState.Place>, was: BarState.Place): Int? =
    all.indices.filter { was.words.isNotEmpty() && all[it].words == was.words }.minByOrNull { (all[it].at - was.at).getDistanceSquared() }

/** How far down the bar slides away. */
internal val SLIDE = 75.dp

/** Room a TV page keeps free at its foot while the mini player lies there. */
@Composable
internal fun barRoom(): Dp = if (LocalMusicUi.current?.bar?.shown == true) 50.dp else 0.dp

val LocalMusicUi = staticCompositionLocalOf<MusicUi?> { null }

@Composable
fun rememberMusicUi(music: Music, phone: Boolean, nav: NavHostController): MusicUi {
    val scope = rememberCoroutineScope()
    return remember(music, nav, phone) { MusicUi(music, phone, nav, scope) }
}

/** Recompose the caller with the hearts, and with the copies found on the other server (no scope of its own: that one would recompose alone). */
@NonRestartableComposable
@Composable
internal fun MusicUi.watchHearts() {
    music.book.hearted.collectAsState().value
    music.twins.copies.collectAsState().value
    music.active.collectAsState().value
}

/** Whether something is what plays or waits, and whether it sounds. */
internal data class On(val here: Boolean, val sounds: Boolean)

@Composable
internal fun MusicUi.isOn(refs: List<MusicRef>): On {
    val q by player.queue.collectAsState()
    val s by player.state.collectAsState()
    val from = MusicPlayer.isFrom(q, music.twins.all(refs))
    return On(from, from && s.on)
}

@Composable
internal fun MusicUi.isOn(from: QueueFrom): On {
    val q by player.queue.collectAsState()
    val s by player.state.collectAsState()
    val here = q.from == from && !q.isEmpty
    return On(here, here && s.on)
}

@Composable
internal fun MusicUi.isOn(t: Track): On {
    val now by player.now.collectAsState()
    val s by player.state.collectAsState()
    val here = t.isSame(now?.track)
    return On(here, here && s.on)
}

internal val PlayState.on get() = this == PlayState.PLAYING || this == PlayState.LOADING
