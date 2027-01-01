package com.ribin.lumenplay.ui.music

import android.app.Application
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.music.CoverContrast
import com.ribin.lumenplay.core.music.Folder
import com.ribin.lumenplay.core.music.Folders
import com.ribin.lumenplay.core.music.Level
import com.ribin.lumenplay.core.music.MusicRef
import com.ribin.lumenplay.core.music.QueueFrom
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.music.Music
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.phone.press
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

/*
 * Folders: the Music tab's "Folders", and a page for each folder opened from it. Nothing is merged here:
 * this is each server as it is. Rules: core Folders.kt; web port: tv/web/src/music/folder.ts.
 */

sealed interface FolderState {
    /** [say]: what to say instead of a list; [button]: and what can be done about it. */
    data class Words(val say: String, val button: Button? = null) : FolderState
    enum class Button(val label: String) { AGAIN("Try again"), BACK("Go back") }
    /** [here]: what is open; null = the music libraries themselves. */
    data class Open(val level: Level, val here: MusicRef?) : FolderState
}

/**
 * What is in [trail]'s last folder (none: the first level, which is the music libraries or, when there is
 * only one, what is in it). [show] also hears how far a large one is.
 */
internal suspend fun Music.openFolder(trail: List<Folder>, show: (FolderState) -> Unit) {
    val reading = { n: Int, total: Int -> show(FolderState.Words("Reading ${Folders.thousands(n)}${if (total > n) " of ${Folders.thousands(total)}" else ""}…")) }
    var here = trail.lastOrNull()?.ref
    runSuspendCatching {
        here?.let { return@runSuspendCatching Folders.read(source(it) ?: error("gone"), it, reading) }
        var failure: Throwable? = null
        val roots = Folders.roots(coroutineScope {
            sources.mapNotNull { s -> s.folders?.let { f -> async { s.server to runSuspendCatching { f.roots() }.onFailure { failure = it }.getOrNull() } } }.awaitAll()
        })
        if (roots.isEmpty()) failure?.let { throw it }
        val only = roots.singleOrNull()?.ref ?: return@runSuspendCatching Level(roots, emptyList())
        here = only
        Folders.read(source(only) ?: error("gone"), only, reading)
    }.onSuccess {
        show(
            if (!it.isEmpty) FolderState.Open(it, here)
            else FolderState.Words(if (here == null) "No music library here." else "This folder is empty.", FolderState.Button.BACK.takeIf { trail.isNotEmpty() }),
        )
    }.onFailure { show(FolderState.Words(Folders.failWords(it), FolderState.Button.AGAIN)) }
}

/** A folder and those above it, as the page's route has them: [[id, title], …]. */
internal object FolderTrail {
    fun write(trail: List<Folder>): String = JsonArray(trail.map { JsonArray(listOf(JsonPrimitive(it.ref.id), JsonPrimitive(it.title))) }).toString()
    fun read(serverKey: String, text: String): List<Folder> = runCatching {
        val kind = ServerKind.valueOf(serverKey.substringBefore(':'))
        Json.parseToJsonElement(text).jsonArray.map { f -> f.jsonArray.let { Folder(MusicRef(kind, serverKey.substringAfter(':'), it[0].jsonPrimitive.content), it[1].jsonPrimitive.content) } }
    }.getOrDefault(emptyList())
}

class MusicFolderViewModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    private val music = (app as LumenPlayApp).graph.music
    val trail: List<Folder> = FolderTrail.read(saved.get<String>(Routes.ARG_SERVER).orEmpty(), saved.get<String>(Routes.ARG_TRAIL).orEmpty())
    /** Null: being read. */
    private val _state = MutableStateFlow<FolderState?>(null)
    val state: StateFlow<FolderState?> = _state.asStateFlow()
    private var reading: Job? = null

    init { load() }

    fun load() {
        reading?.cancel()
        _state.value = null
        reading = viewModelScope.launch { music.openFolder(trail) { _state.value = it } }
    }
}

/** The page of one folder. Back is the one above, as it was left. */
@Composable
fun MusicFolderScreen(vm: MusicFolderViewModel, ui: MusicUi) {
    val s by vm.state.collectAsState()
    val page = rememberPageFocus(START)
    val list = rememberLazyListState()
    val now by ui.player.now.collectAsState()
    // what it opens on comes after the page itself
    val there = (s as? FolderState.Words)?.button != null || s is FolderState.Open
    if (!ui.phone) LaunchedEffect(there) { if (there) page.requester.requestWhenAttached() }
    MusicFrame(ui, coverColor(now?.track?.pic, CoverContrast.GLOW), page, list, tab = false) {
        item("head", "head") { PathHead(ui, vm.trail) }
        when (val c = s) {
            null -> item("wait") { Waiting(ui) }
            else -> folder(ui, page, c, vm.trail, vm::load)
        }
    }
}

@Composable
private fun PathHead(ui: MusicUi, trail: List<Folder>) {
    val phone = ui.phone
    val title = trail.lastOrNull()?.title.orEmpty()
    Column(Modifier.fillMaxWidth().padding(start = ui.edge, end = ui.edge, top = if (phone) 8.dp else 0.dp, bottom = if (phone) 4.dp else 0.dp)) {
        Row(Modifier.fillMaxWidth().height(if (phone) 24.dp else 17.dp), verticalAlignment = Alignment.CenterVertically) {
            val parts = remember(trail) { Folders.path(trail.map { it.title }) }
            parts.forEachIndexed { i, p ->
                val last = i == parts.size - 1
                if (i > 0) Txt("/", mStyle(phone, 22f, 13.5f, FontWeight.SemiBold, LumenColors.Muted.copy(alpha = 0.5f)), Modifier.padding(horizontal = if (phone) 7.dp else 6.dp))
                // a finger's short way up; the remote has Back
                val up = p.depth?.let { trail.size - it } ?: 0
                Txt(
                    p.title, mStyle(phone, 22f, 13.5f, FontWeight.SemiBold, if (last) LumenColors.Text2 else LumenColors.Muted),
                    Modifier.weight(if (last) 2f else 1f, fill = false).then(if (phone && up > 0) Modifier.press(0.97f, onClick = { ui.up(up) }) else Modifier),
                )
            }
        }
        Txt(
            title, if (title.length > 34) mStyle(phone, 42f, 26f, FontWeight.ExtraBold, LumenColors.Text, 72f, 32f, if (phone) -0.4f else -0.6f) else mStyle(phone, 58f, 26f, FontWeight.ExtraBold, LumenColors.Text, 72f, 32f, if (phone) -0.4f else -1.2f),
            Modifier.padding(top = if (phone) 2.dp else 3.dp), maxLines = if (phone) 2 else 1,
        )
    }
}

/** What [s] says or holds: its folders, then its songs, which play like an album's from the one chosen. */
internal fun LazyListScope.folder(ui: MusicUi, page: PageFocus, s: FolderState, trail: List<Folder>, again: () -> Unit) {
    if (s is FolderState.Words) {
        item("words") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Words(ui, s.say)
                s.button?.let { b -> MusicButton(ui, page, START, b.label, Modifier.offset(y = if (ui.phone) (-66).dp else (-42).dp), onClick = { if (b == FolderState.Button.AGAIN) again() else ui.up(1) }, icon = {}) }
            }
        }
        return
    }
    s as FolderState.Open
    val l = s.level
    val from = s.here?.let(QueueFrom::List)
    s.here?.let { ref -> item("fo-top") { FolderTop(ui, page, l, ref, tab = trail.isEmpty()) } }
    val n = l.folders.size
    songs(ui, page, "file", n + l.songs.size, 1) { i, k, m ->
        val key = if (i == 0) START else k
        if (i < n) {
            val f = l.folders[i]
            FolderRow(ui, f, page, key, m, numbers = l.songs.isNotEmpty()) { ui.openFolder(trail + f) }
        } else SongRow(ui, l.songs[i - n], "${i - n + 1}", page, key, m, art = true, album = true) { ui.player.play(l.songs, i - n, from = from) }
    }
}

@Composable
private fun FolderTop(ui: MusicUi, page: PageFocus, l: Level, ref: MusicRef, tab: Boolean) {
    val phone = ui.phone
    val facts: @Composable (Modifier) -> Unit = { m -> Txt(remember(l) { Folders.facts(l) }, mStyle(phone, 21f, 13f, FontWeight.Medium, LumenColors.Muted), m, maxLines = 2) }
    val buttons: @Composable (Modifier) -> Unit = { m ->
        PlayButton(ui, page, "fo-play", ui.isOn(QueueFrom.List(ref)), m) { ui.take(ref, MusicUi.Take.PLAY, l) }
        ShuffleButton(ui, page, "fo-mix", m) { ui.take(ref, MusicUi.Take.SHUFFLE, l) }
    }
    if (phone) Column(Modifier.fillMaxWidth().padding(start = ui.edge, end = ui.edge, bottom = 16.dp)) {
        facts(Modifier)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons(Modifier.weight(1f)) }
    } else Row(Modifier.fillMaxWidth().padding(start = ui.edge, end = ui.edge, bottom = 9.dp).offset(y = if (tab) 0.dp else (-2).dp).staysInRow(), verticalAlignment = Alignment.CenterVertically) {
        facts(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) { buttons(Modifier) }
    }
}

/** A folder in the list, as high and as wide as a song. [numbers]: songs follow, whose numbers' column lines them up. */
@Composable
private fun FolderRow(ui: MusicUi, f: Folder, page: PageFocus, key: String, modifier: Modifier, numbers: Boolean, onOpen: () -> Unit) {
    val phone = ui.phone
    var focused by remember { mutableStateOf(false) }
    val lit by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "folder")
    val shape = RoundedCornerShape(if (phone) 11.dp else 7.dp)
    val menu = { ui.menuOf(f, onOpen, page::request) }
    Row(
        modifier.semantics(mergeDescendants = true) { role = Role.Button }
            .musicSpot(ui, page, key, onMenu = menu, onPlay = { ui.take(f.ref, MusicUi.Take.PLAY) }, pressScale = 0.985f, onFocus = { focused = it }, onClick = onOpen)
            .height(songHeight(phone)).clip(shape)
            .then(if (focused) Modifier.background(LumenColors.Rim.copy(alpha = 0.12f)).border(1.5.dp, LumenColors.Rim, shape) else Modifier)
            .padding(start = if (phone || numbers) 4.dp else 8.dp, end = if (phone) 6.dp else 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val s: Dp = if (phone) 42.dp else 26.dp
        Box(
            Modifier.padding(start = if (!phone && numbers) 32.dp else 0.dp, end = if (phone) 12.dp else 10.dp).size(s)
                .background(LumenColors.Accent.copy(alpha = 0.12f), RoundedCornerShape(if (phone) 7.dp else 4.5.dp)),
            contentAlignment = Alignment.Center,
        ) { MIcon(MGlyph.FOLDER, LumenColors.Accent, if (phone) 23.dp else 15.dp) }
        Column(Modifier.weight(1f)) {
            Txt(f.title, mStyle(phone, 24f, 15f, FontWeight.SemiBold, LumenColors.Text, 30f, 20f))
            f.sub?.let { Txt(it, mStyle(phone, 19f, 13f, FontWeight.Medium, if (focused) LumenColors.Text2 else LumenColors.Muted, 24f, 17f)) }
        }
        if (phone) Box(Modifier.press(0.9f, onClick = menu).size(38.dp, 44.dp).semantics { contentDescription = "More" }, contentAlignment = Alignment.Center) { MIcon(MGlyph.MORE, LumenColors.Text2.copy(alpha = 0.6f), 20.dp) }
        MIcon(MGlyph.INTO, lerp(LumenColors.Muted, LumenColors.Text, lit), if (phone) 18.dp else 13.dp, Modifier.padding(start = if (phone) 0.dp else 8.dp).width(if (phone) 18.dp else 13.dp))
    }
}
