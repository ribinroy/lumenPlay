package com.ribin.lumenplay.ui.music

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.LetterJump
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.Folders
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.NamedShelf
import com.ribin.lumenplay.core.music.SongOrder
import com.ribin.lumenplay.core.music.SongPages
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.music.Music
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private val ORDERS = mapOf(SongOrder.TITLE to "Title", SongOrder.ARTIST to "Artist", SongOrder.ALBUM to "Album", SongOrder.ADDED to "Recently added")

/**
 * The Music tab's "Songs": every song of one server (or Plex library), as long as the server says it is. Only the
 * pages near the view are read; rows still to come hold their place.
 *
 * One list at a time, with a switch, and not both servers merged: each sorts in its own way, so which place a song
 * has in a merged list, and how long that is, is only known once both were read to the end. Web port:
 * tv/web/src/music/songList.ts.
 */
@Stable
class SongList(private val music: Music, private val scope: CoroutineScope) {
    var shelves by mutableStateOf(emptyList<NamedShelf>())
        private set
    var shelf by mutableStateOf<NamedShelf?>(null)
        private set
    var order by mutableStateOf(lastOrder)
        private set
    var letter by mutableStateOf<String?>(null)
        private set
    /** Null: being read. */
    var total by mutableStateOf<Int?>(null)
        private set
    /** What to say instead of a list; [retry]: and it can be tried again. */
    var words by mutableStateOf<String?>(null)
        private set
    var retry by mutableStateOf(false)
        private set
    /** The row to go to: a letter was chosen. */
    var target by mutableStateOf<Int?>(null)
    /** Goes up with another order or server: from the top again. */
    var anew by mutableIntStateOf(0)
        private set

    private var tick by mutableIntStateOf(0)
    private var pages: SongPages<Track>? = null
    private var jumping: Job? = null
    private var job: Job? = null

    init { load() }

    fun load() {
        job?.cancel()
        words = null
        total = null
        pages = null
        job = scope.launch {
            val all = music.feed.shelves()
            val first = all.list.firstOrNull { it.ref == lastShelf } ?: music.feed.best(all.list)
            shelves = all.list
            if (first == null) say(if (all.failed) "The server didn't answer." else "No songs yet.", all.failed) else open(first, lastOrder)
        }
    }
    private fun say(text: String, again: Boolean) { words = text; retry = again }

    fun sort(o: SongOrder) { if (o != order) { lastOrder = o; shelf?.let { open(it, o) } } }
    fun from(s: NamedShelf) { if (s != shelf) { lastShelf = s.ref; open(s, order) } }

    /** What is shown stays until the first songs are there. */
    private fun open(s: NamedShelf, o: SongOrder) {
        val lib = s.source.library ?: return
        jumping?.cancel()
        job?.cancel()
        // (a job of its own, which pages are read in for as long as this list is shown)
        val own = SupervisorJob(scope.coroutineContext[Job])
        job = own
        lateinit var next: SongPages<Track>
        next = SongPages { p ->
            scope.launch(own) {
                runSuspendCatching { lib.songs(s.ref, o, p * SongPages.PAGE, SongPages.PAGE) }.onSuccess { a ->
                    next.got(p, a.items, a.total)
                    if (pages !== next) { if (pages != null) anew++; pages = next; shelf = s; order = o; letter = null }
                    total = a.total
                    tick++
                    if (a.total == 0) say("No songs yet.", false)
                }.onFailure {
                    next.lost(p)
                    if (next.down) say("The server didn't answer.", true)
                    else { delay(SongPages.AGAIN_MS + 50); if (next.waits) seen?.let { next.want(it.first, it.second) } }
                }
            }
        }
        seen = null
        next.want(0, 1)
    }

    private var seen: Pair<Int, Int>? = null
    /** Rows [from] until [to] are in view. */
    fun want(from: Int, to: Int) { seen = from to to; pages?.want(from, to) }
    operator fun get(i: Int): Track? { tick; return pages?.get(i) }

    /** The other servers' copies of what is in view, for the hearts. */
    fun rested() { seen?.let { (a, b) -> for (i in a until b) pages?.get(i)?.let(music.twins::want) } }

    /** Where a letter starts is looked up in the server's own order; the list stays whole. */
    fun jump(l: String?, failed: () -> Unit) {
        val s = shelf ?: return
        val lib = s.source.library ?: return
        jumping?.cancel()
        jumping = scope.launch {
            runSuspendCatching {
                if (l == null) 0 else lib.sorts().let { how -> LetterJump.startOf({ a, n -> lib.songs(s.ref, SongOrder.TITLE, a, n).let { it.items to it.total } }) { t: Track -> how.beforeLetter(t.title, l) } }
            }.onSuccess { letter = l; target = it.coerceIn(0, ((total ?: 1) - 1).coerceAtLeast(0)) }.onFailure { failed() }
        }
    }

    /** [i] plays, and the list goes on behind it. */
    fun play(i: Int) {
        val p = pages ?: return
        val s = shelf ?: return
        if (p[i] == null) return
        var a = i
        var b = i + 1
        while (a > 0 && i - a < BEFORE && p[a - 1] != null) a--
        while (b - i < BEFORE && p[b] != null) b++
        music.feed.playList(s.ref, order, (a until b).mapNotNull { p[it] }, i - a, a)
    }

    private companion object {
        /** Songs in front of the chosen one that are queued with it, for Previous. */
        const val BEFORE = 25
        /** As last chosen, while the app runs. */
        var lastOrder = SongOrder.TITLE
        var lastShelf: MusicRef? = null
    }
}

/** Stands for a song that isn't there yet. */
private val BLANK = Track(emptyList(), "", "", "", 0)
/** What is above the first song: the tab's chips, and the list's own. */
private const val ABOVE = 2
private const val SETTLED_MS = 350L

internal fun LazyListScope.allSongs(ui: MusicUi, page: PageFocus, l: SongList) {
    val words = l.words
    val n = l.total
    when {
        words != null -> item("words") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Words(ui, words)
                if (l.retry) MusicButton(ui, page, "again", "Try again", Modifier.offset(y = if (ui.phone) (-66).dp else (-42).dp), onClick = l::load, icon = {})
            }
        }
        n == null -> item("wait") { Waiting(ui) }
        else -> {
            item("songs-head", "songs-head") { SongsHead(ui, page, l, n) }
            items(n, { "song-$it" }, { "song" }) { i ->
                val t by remember(l, i) { derivedStateOf { l[i] ?: BLANK } }
                SongRow(
                    ui, t, Folders.thousands(i + 1), page, "song-$i", Modifier.padding(start = ui.edge, end = ui.edge, bottom = SONG_GAP).fillMaxWidth(),
                    art = true, album = true, blank = t === BLANK, wide = n > 999, twins = false,
                ) { l.play(i) }
            }
        }
    }
}

@Composable
private fun SongsHead(ui: MusicUi, page: PageFocus, l: SongList, n: Int) {
    val phone = ui.phone
    val count: @Composable (Modifier) -> Unit = { m -> Txt("${Folders.thousands(n)} ${if (n == 1) "song" else "songs"}", mStyle(phone, 29f, 19f, FontWeight.ExtraBold, LumenColors.Text, 38f, 26f, -0.3f), m) }
    val chips: @Composable () -> Unit = {
        MusicChip(ui, page, "songs-sort", "Sort", false, value = ORDERS.getValue(l.order)) {
            ui.ask("Sort by", ORDERS.values.toList(), SongOrder.entries.indexOf(l.order), page::request) { l.sort(SongOrder.entries[it]) }
        }
        if (l.order == SongOrder.TITLE) MusicChip(ui, page, "songs-from", "From", l.letter != null, value = l.letter ?: "A–Z") {
            ui.askLetter(l.letter, page::request) { l.jump(it) { ui.say("The server didn't answer") } }
        }
        val s = l.shelf
        if (l.shelves.size > 1 && s != null) MusicChip(ui, page, "songs-where", if (s.ref.kind == ServerKind.PLEX && s.title.isNotEmpty()) "Library" else "Server", false, value = s.label) {
            ui.ask("Songs from", l.shelves.map { it.label }, l.shelves.indexOf(s), page::request) { l.from(l.shelves[it]) }
        }
    }
    if (phone) Column(Modifier.padding(bottom = 10.dp)) {
        count(Modifier.padding(start = ui.edge, bottom = 10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = ui.edge, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    } else Row(Modifier.padding(start = ui.edge, end = ui.edge, bottom = 9.dp).fillMaxWidth().height(24.dp).staysInRow(), verticalAlignment = Alignment.CenterVertically) {
        count(Modifier.padding(end = 17.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
    }
}

/** Keeps [l] told what is in view, and goes where a letter leads. */
@Composable
internal fun FollowSongs(ui: MusicUi, page: PageFocus, l: SongList, list: LazyListState) {
    LaunchedEffect(l, list) {
        snapshotFlow {
            val rows = list.layoutInfo.visibleItemsInfo.filter { it.contentType == "song" }
            if (rows.isEmpty()) null else Triple(rows.first().index - ABOVE, rows.last().index - ABOVE + 1, l.total to l.anew)
        }.collectLatest {
            val (a, b) = it ?: return@collectLatest
            l.want(a, b)
            delay(SETTLED_MS)
            l.rested()
        }
    }
    LaunchedEffect(l, l.anew) { if (l.anew > 0 && list.firstVisibleItemIndex > 0) list.scrollToItem(0) }
    val above = with(LocalDensity.current) { 110.dp.roundToPx() }
    LaunchedEffect(l, l.target) {
        val i = l.target ?: return@LaunchedEffect
        list.scrollToItem(i + ABOVE, if (ui.phone) 0 else -above)
        if (!ui.phone) { page.last = "song-$i"; page.requester.requestWhenAttached() }
        l.target = null
    }
}
