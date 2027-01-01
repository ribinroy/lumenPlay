package com.ribin.lumenplay.ui.search

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import com.ribin.lumenplay.core.music.CoverContrast
import com.ribin.lumenplay.ui.music.pitch
import com.ribin.lumenplay.ui.music.coverColor
import com.ribin.lumenplay.ui.music.TunesRow
import com.ribin.lumenplay.ui.music.Tunes
import com.ribin.lumenplay.ui.music.PageFocus
import com.ribin.lumenplay.ui.music.LocalMusicUi
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.versionChoices
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.delete.DeleteSheets
import com.ribin.lumenplay.ui.delete.rememberDelete
import com.ribin.lumenplay.ui.identify.FixMatchSheets
import com.ribin.lumenplay.ui.identify.rememberFixMatch
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.PersonRef
import com.ribin.lumenplay.core.library.PersonResult
import com.ribin.lumenplay.core.library.ServerMarks
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.menuOptions
import com.ribin.lumenplay.ui.components.rememberNotice
import com.ribin.lumenplay.ui.components.rememberRowScroll
import com.ribin.lumenplay.ui.components.rowTops
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.Rail
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.components.railTopPadding
import com.ribin.lumenplay.ui.components.SkeletonFade
import com.ribin.lumenplay.ui.components.SkeletonRail
import com.ribin.lumenplay.ui.components.skeletonVisible
import com.ribin.lumenplay.ui.components.RowHeading
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.ui.components.TopNav
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.components.refocusEachFrame
import com.ribin.lumenplay.ui.theme.TextShadowTitle
import kotlinx.coroutines.delay

// Left panel (x = 48): query line · recent searches (chips) · 6 × 6 keyboard · actions.
// Results (x ≥ 282): Home-style stack of left-anchored rows, anchored at y = 66.
private val QUERY_Y = 58.dp
private val KB_Y = 104.dp
/** Recent-search chips sit where the keyboard starts without them; the keyboard moves down a row. */
private val RECENT_Y = KB_Y
private val RECENT_H = 24.dp
private val KB_Y_RECENTS = KB_Y + RECENT_H + 12.dp
private val RESULTS_X = 282.dp
private val RESULTS_TOP = 52.dp
private val ROW_ANCHOR = 14.dp
// (row tops / scroll: the shared row stack, ui/components/RowStack.kt; people rows are plain)
private const val MAX_RECENT = 4

private sealed interface ResultRow {
    val key: String
    val title: String
    val subtitle: String?
    val size: Int
}

private data class TitlesRow(val row: HomeRow) : ResultRow {
    override val key get() = row.key
    override val title get() = row.title
    override val subtitle get() = row.subtitle
    override val size get() = row.items.size
}

private class TunesRowOf(override val key: String, val row: Tunes) : ResultRow {
    override val title get() = row.title
    override val subtitle: String? get() = null
    override val size get() = row.keys.size
}

private data class PeopleRow(override val key: String, override val title: String, override val subtitle: String?, val people: List<PersonResult>) : ResultRow {
    override val size get() = people.size
}

/**
 * Unified search (Plex + Jellyfin): LumenTV-style on-screen keyboard on the left (physical
 * keys, `adb input text`, the system IME and voice also type), results on the right grouped
 * Movies / Shows / Episodes / People as Home-style rails. Picking a person opens their page.
 * Typing is debounced; focus never jumps while results update.
 */
@Composable
fun SearchScreen(
    vm: SearchViewModel,
    onOpenDetails: (MergedTitle) -> Unit,
    onOpenTab: (NavTab) -> Unit,
    onPlay: (MediaItem, Long) -> Unit = { _, _ -> },
    /** A person in the People row: their page (who they are + their titles on every server). */
    onOpenPersonPage: (PersonRef) -> Unit = {},
) {
    val ui by vm.state.collectAsState()
    val sound = LocalNavSound.current
    val density = LocalDensity.current
    val ctx = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    // ---- rows -----------------------------------------------------------------------
    val cardArt = LocalAppSettings.current.display.cardArt
    val titleStyle = if (cardArt == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else CardStyle.PORTRAIT
    val rows: List<ResultRow> = LocalServerMarks.current.let { named -> remember(ui.results, ui.requests, ui.requestsQuery, ui.tunes, titleStyle, named) { buildRows(ui, titleStyle, named) } }

    // ---- focus plumbing -----------------------------------------------------------------
    val navFocus = remember { FocusRequester() }
    val kbReqs = remember { HashMap<KbTarget, FocusRequester>() }
    fun kbReq(t: KbTarget) = kbReqs.getOrPut(t) { FocusRequester() }
    val fieldFocus = remember { FocusRequester() }
    var lastKb by remember { mutableStateOf<KbTarget>(restoreKb(vm.lastKey)) }
    // Up from the keyboard's top row returns to the chip focused last; Down from a chip to the
    // top-row key it was left from
    var lastRecent by remember { mutableIntStateOf(0) }
    var lastTopCol by remember { mutableIntStateOf(0) }
    var kbHasFocus by remember { mutableStateOf(false) }
    var resultsHaveFocus by remember { mutableStateOf(false) }
    var imeActive by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<MergedTitle?>(null) }
    // Identify / Refresh / Unmatch, opened from the card menu (an overlay like the menu itself)
    val fix = rememberFixMatch()
    // Delete… (admins only): pick servers → held confirm → result
    val del = rememberDelete()
    val menuOpen = menuFor != null || fix.step != null || del.step != null
    var notice by rememberNotice()
    val favs = LocalFavorites.current

    var activeRowKey by remember { mutableStateOf(vm.focusedRowKey) }
    val activeRow = rows.indexOfFirst { it.key == activeRowKey }.let { if (it < 0) 0 else it }
    val rowIndex = remember { mutableStateMapOf<String, Int>() }
    val listStates = remember { HashMap<String, LazyListState>() }
    val rowReqs = remember { HashMap<String, FocusRequester>() }
    fun rowReq(key: String) = rowReqs.getOrPut(key) { FocusRequester() }
    // music's rows keep their own focus: which of their parts takes it
    val musicUi = LocalMusicUi.current
    val tunePages = remember { HashMap<String, PageFocus>() }
    fun tunePage(row: TunesRowOf) = tunePages.getOrPut(row.key) { PageFocus(vm.focusedItemByRow[row.key] ?: row.row.keys[0], rowReq(row.key)) }
        .also { if (it.last !in row.row.keys) it.last = row.row.keys[0] }
    fun indexIn(row: ResultRow): Int {
        rowIndex[row.key]?.let { return it.coerceIn(0, (row.size - 1).coerceAtLeast(0)) }
        val remembered = vm.focusedItemByRow[row.key]?.let { k ->
            when (row) {
                is TitlesRow -> row.row.items.indexOfFirst { it.key == k }
                is PeopleRow -> row.people.indexOfFirst { it.key == k }
                is TunesRowOf -> row.row.keys.indexOf(k)
            }
        } ?: -1
        return remembered.coerceAtLeast(0)
    }
    val restoreKey = remember { if (vm.hasFocused) vm.focusedRowKey?.let { vm.focusedItemByRow[it] } else null }

    val scale = cardScale()
    val tops = remember(rows, scale) { rowTops(rows.map { (it as? TitlesRow)?.row?.style }, scale, rows.map { (it as? TunesRowOf)?.row?.pitch }) }
    val targetPx = with(density) { tops[activeRow.coerceIn(0, tops.size - 1)].dp.toPx() }
    val scrollY = rememberRowScroll(targetPx)
    // a new result set starts at its first row; per-row state of old sets is dropped
    LaunchedEffect(rows.map { it.key }) {
        val live = rows.mapTo(HashSet()) { it.key }
        listStates.keys.retainAll(live)
        rowReqs.keys.retainAll(live)
        tunePages.keys.retainAll(live)
        rowIndex.keys.retainAll(live)
        if (!resultsHaveFocus && rows.none { it.key == activeRowKey }) { activeRowKey = rows.firstOrNull()?.key; scrollY.snapTo(0f) }
    }

    // ambient follows the focused result
    var ambientWanted by remember { mutableStateOf(LumenColors.DefaultAmbient) }
    var ambient by remember { mutableStateOf(ambientWanted) }
    var ambientAt by remember { mutableLongStateOf(0L) }
    var focusedKey by remember { mutableStateOf<String?>(null) }
    // (songs and covers: their picture's colour, known or read)
    val tune = rows.getOrNull(activeRow).takeIf { resultsHaveFocus }.let { it as? TunesRowOf }?.let { r ->
        val i = r.row.keys.indexOf(tunePage(r).last)
        when (val t = r.row) { is Tunes.Covers -> t.items.getOrNull(i)?.pic; is Tunes.Songs -> t.songs.getOrNull(i)?.pic }
    }
    val tuneColor = coverColor(tune, CoverContrast.GLOW)
    LaunchedEffect(tune, tuneColor) { if (tune != null) ambientWanted = tuneColor }
    LaunchedEffect(ambientWanted) {
        val wait = 250L - (SystemClock.uptimeMillis() - ambientAt)
        if (wait > 0) delay(wait)
        ambient = ambientWanted
        ambientAt = SystemClock.uptimeMillis()
    }

    fun focusKb(t: KbTarget = lastKb) {
        // a recent that no longer exists (list shrank) → the first key
        val ok = t !is KbTarget.Recent || t.index < ui.recent.take(MAX_RECENT).size
        runCatching { kbReq(if (ok) t else KbTarget.Char(0)).requestFocus() }
    }
    fun moveToRow(target: Int): Boolean {
        val row = rows.getOrNull(target) ?: return false
        sound.play()
        return runCatching { rowReq(row.key).requestFocus() }.isSuccess
    }
    fun toResults(): Boolean {
        if (rows.isEmpty()) return false
        return moveToRow(activeRow.coerceIn(0, rows.lastIndex))
    }

    // initial focus: back from Details → the card / key we left; nothing typed yet with recent
    // searches → the first recent chip (one press re-runs it); otherwise the keyboard
    LaunchedEffect(Unit) {
        val toRecent = !vm.hasFocused && ui.query.isEmpty() && ui.recent.isNotEmpty()
        refocusEachFrame(20, { kbHasFocus || resultsHaveFocus }) {
            if (vm.hasFocused && restoreKey != null && rows.isNotEmpty()) rowReq(rows[activeRow].key).requestFocus()
            else if (toRecent) kbReq(KbTarget.Recent(0)).requestFocus()
            else focusKb(lastKb)
        }
    }
    // the focused result disappeared (new query) -> back to the keyboard
    var navHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(rows) {
        withFrameNanos { }
        // (not while the card menu is up: a watched change re-builds the rows under it)
        if (!kbHasFocus && !resultsHaveFocus && !navHasFocus && !imeActive && !menuOpen && musicUi?.menu == null && musicUi?.bar?.held != true) focusKb()
    }

    // keyboard D-pad routing (by hand: deterministic, never escapes into results / nav)
    val recent = ui.recent.take(MAX_RECENT)
    val canVoice = remember { VoiceSearch.available(ctx) }
    fun moveKb(from: KbTarget, code: Int): Boolean {
        val up = code == KeyEvent.KEYCODE_DPAD_UP
        val down = code == KeyEvent.KEYCODE_DPAD_DOWN
        val left = code == KeyEvent.KEYCODE_DPAD_LEFT
        val right = code == KeyEvent.KEYCODE_DPAD_RIGHT
        val bottomAction = if (canVoice) KbTarget.Voice else KbTarget.Ime
        val target: KbTarget? = when (from) {
            is KbTarget.Char -> {
                val r = from.index / KB_COLS
                val c = from.index % KB_COLS
                val lastRow = (KB_CHARS.size - 1) / KB_COLS
                when {
                    up -> when {
                        r > 0 -> KbTarget.Char(from.index - KB_COLS)
                        recent.isNotEmpty() -> { lastTopCol = c; KbTarget.Recent(lastRecent.coerceIn(0, recent.lastIndex)) }
                        else -> { sound.play(); runCatching { navFocus.requestFocus() }; return true }
                    }
                    down -> if (r < lastRow) KbTarget.Char(from.index + KB_COLS) else when (c) { 0, 1 -> KbTarget.Space; 2, 3 -> KbTarget.Delete; else -> KbTarget.Clear }
                    left -> if (c == 0) null else KbTarget.Char(from.index - 1)
                    else -> if (c == KB_COLS - 1) { toResults(); return true } else KbTarget.Char(from.index + 1)
                }
            }
            KbTarget.Space -> when { up -> KbTarget.Char(30); down -> bottomAction; left -> null; else -> KbTarget.Delete }
            KbTarget.Delete -> when { up -> KbTarget.Char(32); down -> KbTarget.Ime; left -> KbTarget.Space; else -> KbTarget.Clear }
            KbTarget.Clear -> when { up -> KbTarget.Char(34); down -> KbTarget.Ime; left -> KbTarget.Delete; else -> { toResults(); return true } }
            KbTarget.Voice -> when { up -> KbTarget.Space; down -> null; left -> null; else -> KbTarget.Ime }
            KbTarget.Ime -> when {
                up -> KbTarget.Clear
                down -> null
                left -> if (canVoice) KbTarget.Voice else null
                else -> { toResults(); return true }
            }
            // the chips row above the keyboard: Left / Right along it, Down into the keyboard
            is KbTarget.Recent -> when {
                up -> { sound.play(); runCatching { navFocus.requestFocus() }; return true }
                down -> KbTarget.Char(lastTopCol.coerceIn(0, KB_COLS - 1))
                left -> if (from.index == 0) null else KbTarget.Recent(from.index - 1)
                else -> if (from.index < recent.lastIndex) KbTarget.Recent(from.index + 1) else { toResults(); return true }
            }
        }
        if (target != null) { sound.play(); focusKb(target) }
        else if (down) musicUi?.bar?.take { focusKb(from) }
        return true
    }

    // voice: the platform recogniser, if the device has one; what it heard runs at once
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        VoiceSearch.queryOf(res)?.let { vm.submit(it) }
    }
    // the remote's mic key (MainActivity) heard something: run it here
    val pendingVoice by VoiceSearch.pendingQuery.collectAsState()
    LaunchedEffect(pendingVoice) {
        val q = pendingVoice ?: return@LaunchedEffect
        VoiceSearch.pendingQuery.value = null
        if (resultsHaveFocus) focusKb()
        vm.submit(q)
    }

    // stable callbacks for rails
    val rowKeyImpl by rememberUpdatedState { ev: KeyEvent, r: Int, row: ResultRow ->
        if (ev.action != KeyEvent.ACTION_DOWN) false
        else if (row is TunesRowOf && row.row is Tunes.Songs && tunePage(row).let { p ->
                // a column of songs: up and down inside it first, then the rows above and below
                val i = row.row.keys.indexOf(p.last)
                val at = i % Tunes.HIGH
                val to = when (ev.keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> (i + 1).takeIf { at < Tunes.HIGH - 1 && it < row.size }
                    KeyEvent.KEYCODE_DPAD_UP -> (i - 1).takeIf { at > 0 }
                    KeyEvent.KEYCODE_DPAD_LEFT -> (i - Tunes.HIGH).takeIf { it >= 0 }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (i - at + Tunes.HIGH < row.size) minOf(row.size - 1, i + Tunes.HIGH) else i
                    else -> null
                }
                if (to != null && to != i) { p.last = row.row.keys[to]; scope.launch { p.requester.requestWhenAttached(12) } }
                to != null
            }) true
        else when (ev.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (r < rows.lastIndex) moveToRow(r + 1) else musicUi?.bar?.take { moveToRow(r) }; true }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (r > 0) moveToRow(r - 1) else { sound.play(); runCatching { navFocus.requestFocus() } }
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> if (row is TunesRowOf && (row.row is Tunes.Songs || tunePage(row).last == row.row.keys[0]) || row !is TunesRowOf && (rowIndex[row.key] ?: 0) <= 0) { sound.play(); focusKb(); true } else false
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (row is TunesRowOf) tunePage(row).last == row.row.keys.last() else (rowIndex[row.key] ?: 0) >= row.size - 1
            else -> false
        }
    }
    val focusIndexImpl by rememberUpdatedState { row: ResultRow, i: Int, key: String ->
        rowIndex[row.key] = i
        activeRowKey = row.key
        vm.focusedRowKey = row.key
        vm.focusedItemByRow[row.key] = key
        vm.hasFocused = true
        focusedKey = key
        CardColors.get(key)?.let { ambientWanted = it }
        Unit
    }
    val openNow by rememberUpdatedState(onOpenDetails)
    val onRowKey = remember { { ev: KeyEvent, r: Int, row: ResultRow -> rowKeyImpl(ev, r, row) } }
    val onFocusIndex = remember { { row: ResultRow, i: Int, key: String -> focusIndexImpl(row, i, key) } }
    val onColor = remember { { k: String, c: Color -> if (k == focusedKey) ambientWanted = c; Unit } }
    val onOpenTitle = remember { { t: MergedTitle -> vm.commitRecent(); TitleIndex.put(t); openNow(t) } }
    val openPersonNow by rememberUpdatedState(onOpenPersonPage)
    val onOpenPerson = remember { { p: PersonResult -> vm.commitRecent(); openPersonNow(p.primary) } }
    val onLongPress = remember { { t: MergedTitle -> menuFor = t } }
    BackHandler(enabled = menuFor != null) { menuFor = null }
    // the menu closed: focus goes back to the card it was opened on
    var menuWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(menuOpen) {
        if (menuOpen) { menuWasOpen = true; return@LaunchedEffect }
        if (!menuWasOpen) return@LaunchedEffect
        menuWasOpen = false
        refocusEachFrame(20, { resultsHaveFocus }) { rows.getOrNull(activeRow)?.let { rowReq(it.key).requestFocus() } }
    }

    // IME mode: the query line becomes a real text field (system keyboard / its mic)
    LaunchedEffect(imeActive) {
        if (!imeActive) return@LaunchedEffect
        if (fieldFocus.requestWhenAttached()) keyboard?.show()
    }

    Box(
        Modifier
            .fillMaxSize()
            // physical keyboards / `adb shell input text` type anywhere on the screen
            .onPreviewKeyEvent { e ->
                val ev = e.nativeKeyEvent
                if (imeActive || menuOpen || ev.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when {
                    ev.keyCode == KeyEvent.KEYCODE_DEL -> { vm.backspace(); true }
                    else -> {
                        val ch = ev.unicodeChar.toChar()
                        if (ev.unicodeChar != 0 && (ch.isLetterOrDigit() || ch == ' ' || ch in "'-:&.!?")) {
                            if (resultsHaveFocus) focusKb()
                            vm.setQuery(ui.query + ch)
                            true
                        } else false
                    }
                }
            },
    ) {
        AmbientGlow(ambient, Modifier.fillMaxSize())

        HeaderLogo()
        Box(Modifier.fillMaxWidth().onFocusChanged { navHasFocus = it.hasFocus }) {
        TopNav(
            active = NavTab.SEARCH,
            firstFocus = navFocus,
            onSelect = { tab -> if (tab == NavTab.SEARCH) { sound.play(); focusKb() } else onOpenTab(tab) },
            onDown = { sound.play(); if (recent.isNotEmpty()) focusKb(KbTarget.Recent(lastRecent.coerceIn(0, recent.lastIndex))) else focusKb() },
            onFocused = {},
        )
        }

        // ---- left panel ---------------------------------------------------------------------
        QueryLine(
            query = ui.query,
            caretOn = kbHasFocus,
            imeActive = imeActive,
            fieldFocus = fieldFocus,
            onValue = { vm.setQuery(it) },
            onImeDone = { keyboard?.hide(); imeActive = false; focusKb(KbTarget.Ime) },
            onFieldFocusLost = { imeActive = false },
            modifier = Modifier.padding(start = Grid.EdgeX, top = QUERY_Y),
        )
        Column(
            Modifier
                .padding(start = Grid.EdgeX, top = RECENT_Y)
                .onFocusChanged { kbHasFocus = it.hasFocus },
        ) {
            if (recent.isNotEmpty()) {
                // recent searches, right under the query line: dimmed (still reachable) once
                // something is typed, so the keyboard never jumps
                val dim by animateFloatAsState(if (ui.query.isEmpty()) 1f else 0.45f, tween(Motion.T_FAST), label = "recentDim")
                Row(
                    Modifier.width(KB_WIDTH).height(RECENT_H).graphicsLayer { alpha = dim }
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    recent.forEachIndexed { i, q ->
                        val t = KbTarget.Recent(i)
                        key(q) {
                            RecentChip(
                                q,
                                Modifier.focusRequester(kbReq(t)).onPreviewKeyEvent { e ->
                                    val ev = e.nativeKeyEvent
                                    ev.action == KeyEvent.ACTION_DOWN && ev.keyCode in DPAD_KEYS && moveKb(t, ev.keyCode)
                                },
                                onFocused = { lastKb = t; lastRecent = i; vm.lastKey = keyName(t) },
                            ) { vm.setQuery(q) }
                        }
                    }
                }
                Spacer(Modifier.height(KB_Y_RECENTS - RECENT_Y - RECENT_H))
            }
            SearchKeyboard(
                requester = ::kbReq,
                canVoice = canVoice,
                onFocused = { t -> lastKb = t; vm.lastKey = keyName(t) },
                onMove = ::moveKb,
                onChar = { vm.type(it) },
                onSpace = { if (ui.query.isNotEmpty() && !ui.query.endsWith(' ')) vm.type(' ') },
                onDelete = { vm.backspace() },
                onClear = { vm.clear() },
                onVoice = { runCatching { voiceLauncher.launch(VoiceSearch.intent()) } },
                onIme = { imeActive = true },
            )
        }

        // ---- results ------------------------------------------------------------------------
        Box(
            Modifier
                .padding(start = RESULTS_X, top = RESULTS_TOP)
                .fillMaxWidth()
                .height(Grid.H - RESULTS_TOP)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val dp = density.density
                    val leftW = 36f * dp
                    val topH = 14f * dp
                    val botH = 40f * dp
                    val left = Brush.horizontalGradient(
                        0f to Color.Transparent, (14f / 36f) to Color.Transparent, (26f / 36f) to Color(0x59000000), 1f to Color.Black,
                        startX = 0f, endX = leftW,
                    )
                    val top = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = topH)
                    val bottom = Brush.verticalGradient(0f to Color.Black, 1f to Color(0x4D000000), startY = size.height - botH, endY = size.height)
                    val leftSize = Size(leftW, size.height)
                    val topSize = Size(size.width, topH)
                    val botSize = Size(size.width, botH)
                    val botAt = Offset(0f, size.height - botH)
                    onDrawWithContent {
                        drawContent()
                        drawRect(left, size = leftSize, blendMode = BlendMode.DstIn)
                        drawRect(top, size = topSize, blendMode = BlendMode.DstIn)
                        drawRect(bottom, topLeft = botAt, size = botSize, blendMode = BlendMode.DstIn)
                    }
                }
                .onFocusChanged { resultsHaveFocus = it.hasFocus },
        ) {
            val pending = searchPending(ui) || rows.isEmpty() && ui.musicSearching // (nothing but music may be coming)
            SkeletonFade(visible = skeletonVisible(pending, rows.isNotEmpty())) { ResultsSkeleton(titleStyle) }
            if (rows.isEmpty()) {
                if (!pending) ResultsHint(ui, musicUi?.music?.active?.collectAsState()?.value == true)
            } else {
                rows.forEachIndexed { r, row ->
                    if (r < activeRow - 2 || r > activeRow + 3) return@forEachIndexed
                    key(row.key) {
                        val idx = indexIn(row)
                        Box(
                            Modifier
                                .offset(y = ROW_ANCHOR + tops[r].dp)
                                .fillMaxWidth()
                                .height((tops[r + 1] - tops[r]).dp)
                                .graphicsLayer { translationY = -scrollY.value }
                                .onPreviewKeyEvent { e -> onRowKey(e.nativeKeyEvent, r, row) },
                        ) {
                            // while typing every row reads at full strength; in the results only the focused one
                            val lit = !resultsHaveFocus || r == activeRow
                            RowHeading(row.title, row.subtitle, lit)
                            val state = listStates.getOrPut(row.key) { LazyListState(firstVisibleItemIndex = idx) }
                            when (row) {
                                is TunesRowOf -> if (musicUi != null) {
                                    val p = tunePage(row)
                                    var inIt by remember { mutableStateOf(false) }
                                    LaunchedEffect(inIt, p.last) { if (inIt) onFocusIndex(row, row.row.keys.indexOf(p.last).coerceAtLeast(0), p.last) }
                                    val fade by animateFloatAsState(if (lit) 1f else 0.5f, tween(Motion.T_DIM), label = "tunes")
                                    TunesRow(
                                        musicUi, row.row, p, Grid.EdgeX,
                                        Modifier.padding(top = if (row.row is Tunes.Songs) 27.dp else 23.dp).graphicsLayer { alpha = fade }.onFocusChanged { inIt = it.hasFocus },
                                        used = vm::commitRecent,
                                    )
                                }
                                is TitlesRow -> Rail(
                                    row = row.row,
                                    state = state,
                                    focusedIndex = idx,
                                    active = lit,
                                    rowFocus = rowReq(row.key),
                                    restoreKey = restoreKey,
                                    enterAnim = true,
                                    modifier = Modifier.padding(top = railTopPadding(cardHeight(row.row.style, scale))),
                                    onFocusIndex = { i, t -> onFocusIndex(row, i, t.key) },
                                    onColor = onColor,
                                    onClick = onOpenTitle,
                                    onLongPress = onLongPress,
                                )
                                is PeopleRow -> PeopleRail(
                                    people = row.people,
                                    state = state,
                                    focusedIndex = idx,
                                    active = lit,
                                    rowFocus = rowReq(row.key),
                                    modifier = Modifier.padding(top = 8.dp),
                                    onFocusIndex = { i, p -> onFocusIndex(row, i, p.key) },
                                    onClick = onOpenPerson,
                                )
                            }
                        }
                    }
                }
            }
        }

        Notice(notice)

        // long press on a result: the card menu (as on the grids: only movies / episodes play)
        val choices = versionChoices()
        menuFor?.let { t ->
            val item = t.primary
            val canWrite = Routes.serverKey(item.server) in ui.writable
            val options = menuOptions(CardMenuRules.entries(item, MenuPlace.GRID, canWrite, canFix = fix.canFix(t), canDelete = del.canDelete(t), favorite = favs.state(t))) { id ->
                menuFor = null
                when (id) {
                    MenuId.RESUME -> { vm.commitRecent(); onPlay(item, item.resumePositionMs) }
                    MenuId.PLAY, MenuId.START -> { vm.commitRecent(); onPlay(choices.cardCopy(t), 0L) }
                    MenuId.VERSION -> Unit // (Details' episode cards only)
                    MenuId.DETAILS, MenuId.OPEN -> onOpenTitle(t)
                    MenuId.WATCHED, MenuId.UNWATCHED ->
                        vm.setWatched(item, id == MenuId.WATCHED) { notice = CardMenuRules.WRITE_FAILED }
                    MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH -> id.matchAction?.let { fix.start(it, t) }
                    MenuId.FAVORITE, MenuId.UNFAVORITE -> favs.toggle(t, id == MenuId.FAVORITE) { notice = it }
                    MenuId.DELETE, MenuId.DELETE_SEASON -> del.start(t)
                }
            }
            CardMenu(t, options, onDismiss = { menuFor = null })
        }
        FixMatchSheets(fix)
        DeleteSheets(del)
    }
}

/** The query as typed (with a blinking caret while the keyboard has focus), or the IME field. */
@Composable
private fun QueryLine(
    query: String,
    caretOn: Boolean,
    imeActive: Boolean,
    fieldFocus: FocusRequester,
    onValue: (String) -> Unit,
    onImeDone: () -> Unit,
    onFieldFocusLost: () -> Unit,
    modifier: Modifier,
) {
    val light = LocalLightweight.current
    val style = LumenType.style(22.sp, FontWeight.ExtraBold, Color.White, letterSpacing = (-0.2).sp)
    val underline by animateFloatAsState(if (imeActive) 1f else 0f, tween(Motion.T_FAST), label = "qLine")
    Column(modifier.width(KB_WIDTH)) {
        Box(Modifier.height(32.dp).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            if (imeActive) {
                var had by remember { mutableStateOf(false) }
                BasicTextField(
                    value = query,
                    onValueChange = onValue,
                    singleLine = true,
                    textStyle = style,
                    cursorBrush = SolidColor(LumenColors.Accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onImeDone() }, onDone = { onImeDone() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(fieldFocus)
                        .focusProperties { canFocus = imeActive }
                        .onFocusChanged { if (it.isFocused) had = true else if (had) onFieldFocusLost() }
                        .onPreviewKeyEvent { e ->
                            val ev = e.nativeKeyEvent
                            ev.action == KeyEvent.ACTION_DOWN && ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && run { onImeDone(); true }
                        },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (query.isEmpty()) Txt("Search", style.copy(color = Color(0x47FFFFFF)))
                    else Txt(query, style)
                    if (caretOn) Caret(blink = !light, Modifier.padding(start = if (query.isEmpty()) 0.dp else 2.dp))
                }
            }
        }
        Box(
            Modifier.padding(top = 4.dp).fillMaxWidth().height(1.dp)
                .background(lerp(Color(0x24FFFFFF), LumenColors.Accent, underline)),
        )
    }
}

@Composable
private fun Caret(blink: Boolean, modifier: Modifier) {
    val alpha = if (blink) {
        val tr = rememberInfiniteTransition(label = "caret")
        tr.animateFloat(1f, 0f, infiniteRepeatable(tween(530, easing = LinearEasing), RepeatMode.Reverse), label = "caretA")
    } else null
    Box(
        modifier
            .width(2.dp)
            .height(22.dp)
            .graphicsLayer { this.alpha = alpha?.value?.let { if (it > 0.5f) 1f else 0.15f } ?: 1f }
            .background(LumenColors.Accent),
    )
}

/** A query is on its way. */
private fun searchPending(ui: SearchUiState): Boolean {
    val q = ui.query.trim()
    return q.length >= SearchViewModel.MIN_LEN && (ui.searching || ui.results.query != q || ui.requestsSearching)
}

/** Two result rows (heading + cards) at the real rows' places while searching. */
@Composable
private fun ResultsSkeleton(style: CardStyle) {
    val landscape = style == CardStyle.LANDSCAPE
    val scale = cardScale()
    val h = cardHeight(style, scale)
    val tops = remember(style, scale) { rowTops(listOf(style, style), scale) }
    repeat(2) { r ->
        SkeletonRail(
            headingW = if (r == 0) 70.dp else 56.dp,
            cardW = if (landscape) h * (16f / 9f) else h * (2f / 3f),
            cardH = h,
            count = if (landscape) 4 else 8,
            startX = Grid.EdgeX,
            modifier = Modifier.offset(y = ROW_ANCHOR + tops[r].dp),
        )
    }
}

/** Results area when there are no rows: hint, searching, or nothing found. */
@Composable
private fun ResultsHint(ui: SearchUiState, music: Boolean) {
    val q = ui.query.trim()
    val (title, sub) = when {
        q.length < SearchViewModel.MIN_LEN -> "Search your libraries" to (if (music) "Movies · Shows · People · Artists · Albums · Songs — on every server" else "Movies · Shows · Episodes · People — on every server")
        ui.results.failedServers.isNotEmpty() && ui.results.isEmpty -> "Can't reach your servers" to "Try again in a moment"
        else -> "No results" to "Nothing matches “$q”"
    }
    Column(Modifier.padding(start = Grid.EdgeX, top = ROW_ANCHOR + 4.dp)) {
        Txt(title, LumenType.style(20.sp, FontWeight.ExtraBold, Color.White, shadow = TextShadowTitle))
        Txt(sub, LumenType.Meta, Modifier.padding(top = 6.dp))
    }
}

/** [titleStyle]: Settings → Display "Card artwork" for the movie / show rows. [named] false (one
 *  server connected): the rows' subtitles don't name it. */
private fun buildRows(ui: SearchUiState, titleStyle: CardStyle, named: Boolean = true): List<ResultRow> {
    val g = ui.results
    if (g.query.isEmpty()) return emptyList()
    fun servers(items: List<MergedTitle>) = ServerMarks.rowSubtitle(items.flatMap { t -> t.versions.map { it.server.kind } }, named)
    val q = g.query.lowercase()
    return listOfNotNull(
        g.movies.takeIf { it.isNotEmpty() }?.let { TitlesRow(HomeRow("q:$q:movies", HomeRowKind.LIBRARY, "Movies", servers(it), titleStyle, it)) },
        g.shows.takeIf { it.isNotEmpty() }?.let { TitlesRow(HomeRow("q:$q:shows", HomeRowKind.LIBRARY, "Shows", servers(it), titleStyle, it)) },
        g.episodes.takeIf { it.isNotEmpty() }?.let { TitlesRow(HomeRow("q:$q:episodes", HomeRowKind.LIBRARY, "Episodes", servers(it), CardStyle.LANDSCAPE, it)) },
        g.people.takeIf { it.isNotEmpty() }?.let { PeopleRow("q:$q:people", "People", ServerMarks.rowSubtitle(it.flatMap { p -> p.refs.map { r -> r.server.kind } }, named), it) },
        ui.notOwned.takeIf { it.isNotEmpty() }?.let { TitlesRow(HomeRow("q:$q:requests", HomeRowKind.REQUESTS, RequestRules.NOT_IN_LIBRARY, "Can be requested", titleStyle, it)) },
        // music last, whenever it comes: what is above it stays where it is
    ) + Tunes.of(ui.tunes).map { TunesRowOf("q:$q:${it.id}", it) }
}

private val DPAD_KEYS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

private fun keyName(t: KbTarget): String = when (t) {
    is KbTarget.Char -> "c${t.index}"
    KbTarget.Space -> "space"
    KbTarget.Delete -> "del"
    KbTarget.Clear -> "clear"
    KbTarget.Voice -> "voice"
    KbTarget.Ime -> "ime"
    is KbTarget.Recent -> "r${t.index}"
}

private fun restoreKb(name: String?): KbTarget = when {
    name == null -> KbTarget.Char(0)
    name.startsWith("c") -> name.drop(1).toIntOrNull()?.let { KbTarget.Char(it.coerceIn(0, KB_CHARS.lastIndex)) } ?: KbTarget.Char(0)
    name == "space" -> KbTarget.Space
    name == "del" -> KbTarget.Delete
    name == "clear" -> KbTarget.Clear
    name == "ime" -> KbTarget.Ime
    // voice / recents may not exist any more: fall back to the first key
    else -> KbTarget.Char(0)
}
