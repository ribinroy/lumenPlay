package com.ribin.lumenplay.ui.home

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.DetailsBlock
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderStatus
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.MenuOption
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.Rail
import com.ribin.lumenplay.ui.components.RowHeading
import com.ribin.lumenplay.ui.components.TopNav
import com.ribin.lumenplay.ui.components.Travel
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay
import java.util.Calendar

// Row geometry (mock/home.html): headings at y = 192 / 344 / 496 → 152 dp pitch. The rows
// area starts at y = 168 (just under the details block); the focused row's heading rests
// on the anchor line 24 dp into it.
private val ROWS_TOP = 168.dp
private val ROW_ANCHOR = 24.dp
private val ROW_PITCH = 152.dp

/**
 * Home (mock/home.png): header · details block following the focused card · a vertical
 * stack of independent, left-anchored carousels. Up/Down moves between rows and the focused
 * row slides to the anchor line (springRow); each row remembers its own card.
 */
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenDetails: (MergedTitle) -> Unit,
    onPlay: (MediaItem, Long) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTab: (NavTab) -> Unit = {},
) {
    val ui by vm.state.collectAsState()
    val rows = ui.snapshot?.rows.orEmpty()
    val sound = LocalNavSound.current
    val density = LocalDensity.current

    // refresh only while Home is in front (nav entry RESUMED); the VM skips fresh data
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { vm.refreshIfStale(60_000L); delay(5 * 60_000L) }
        }
    }

    // ---- focus memory ------------------------------------------------------------------
    var activeRowKey by remember { mutableStateOf(vm.focusedRowKey) }
    val activeRow = rows.indexOfFirst { it.key == activeRowKey }.let { if (it < 0) 0 else it }
    val rowIndex = remember { mutableStateMapOf<String, Int>() }
    val listStates = remember { HashMap<String, LazyListState>() }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    fun indexIn(row: HomeRow): Int {
        rowIndex[row.key]?.let { return it.coerceIn(0, (row.items.size - 1).coerceAtLeast(0)) }
        val remembered = vm.focusedItemByRow[row.key]?.let { k -> row.items.indexOfFirst { it.key == k } } ?: -1
        return remembered.coerceAtLeast(0)
    }
    // the focused item may move when data refreshes: follow it by key
    LaunchedEffect(rows) {
        rows.forEach { r ->
            val k = vm.focusedItemByRow[r.key] ?: return@forEach
            val i = r.items.indexOfFirst { it.key == k }
            rowIndex[r.key] = if (i >= 0) i else (rowIndex[r.key] ?: 0).coerceIn(0, (r.items.size - 1).coerceAtLeast(0))
        }
    }
    // restore-with-zoom only for the very first composition after coming back
    val restoreKey = remember { if (vm.hasFocused) vm.focusedRowKey?.let { vm.focusedItemByRow[it] } else null }

    // ---- details block + ambient ------------------------------------------------------
    var focusedTitle by remember { mutableStateOf<MergedTitle?>(null) }
    var shownTitle by remember { mutableStateOf<MergedTitle?>(null) }
    var pendingTravel by remember { mutableStateOf(Travel.NONE) }
    var shownTravel by remember { mutableStateOf(Travel.NONE) }
    var lastFocusAt by remember { mutableLongStateOf(0L) }
    var focusGap by remember { mutableLongStateOf(Long.MAX_VALUE) }
    LaunchedEffect(focusedTitle?.key) {
        // gliding (key repeat): only the card zoom runs; details settle when the glide stops
        if (shownTitle != null && focusGap < 150L) delay(90L)
        shownTravel = pendingTravel
        shownTitle = focusedTitle
    }
    // keep the shown title's data fresh after a refresh (same key → no animation)
    LaunchedEffect(rows) {
        val k = shownTitle?.key ?: return@LaunchedEffect
        rows.firstNotNullOfOrNull { r -> r.items.firstOrNull { it.key == k } }?.let { shownTitle = it; focusedTitle = it }
    }
    var ambientWanted by remember { mutableStateOf(vm.focusedRowKey?.let { rk -> vm.focusedItemByRow[rk] }?.let { CardColors.get(it) } ?: LumenColors.DefaultAmbient) }
    var ambient by remember { mutableStateOf(ambientWanted) }
    var ambientAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(ambientWanted) {
        val wait = 250L - (SystemClock.uptimeMillis() - ambientAt)
        if (wait > 0) delay(wait) // retarget at most every 250 ms (no strobing while gliding)
        ambient = ambientWanted
        ambientAt = SystemClock.uptimeMillis()
    }

    // ---- vertical row motion ----------------------------------------------------------
    val pitchPx = with(density) { ROW_PITCH.toPx() }
    val scrollY = remember { Animatable(activeRow * pitchPx) }
    LaunchedEffect(activeRow, pitchPx) { scrollY.animateTo(activeRow * pitchPx, Motion.springRow()) }

    // ---- focus plumbing ---------------------------------------------------------------
    val navFocus = remember { FocusRequester() }
    var rowsHaveFocus by remember { mutableStateOf(false) }
    var headerHasFocus by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<MergedTitle?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { delay(2600); notice = null } }

    suspend fun focusActiveRow(): Boolean {
        val key = rows.getOrNull(activeRow)?.key ?: return false
        repeat(20) {
            withFrameNanos { }
            if (rowsHaveFocus) return true
            runCatching { requester(key).requestFocus() }
        }
        return rowsHaveFocus
    }
    // initial focus / re-focus after a refresh removed the focused card. With no rows yet the
    // nav takes focus (so Settings is reachable), but rows arriving later take it back
    // unless the user has moved there themselves.
    var navAutoFocused by remember { mutableStateOf(false) }
    LaunchedEffect(rows.isEmpty(), rows) {
        if (menuFor != null) return@LaunchedEffect
        if (rows.isEmpty()) {
            if (!headerHasFocus) repeat(10) {
                withFrameNanos { }
                if (runCatching { navFocus.requestFocus() }.isSuccess) { navAutoFocused = true; return@LaunchedEffect }
            }
        } else if (!rowsHaveFocus && (!headerHasFocus || navAutoFocused)) {
            if (focusActiveRow()) navAutoFocused = false
        }
    }

    fun moveToRow(target: Int) {
        val row = rows.getOrNull(target) ?: return
        sound.play() // before the scroll animation
        runCatching { requester(row.key).requestFocus() }
    }

    // Stable callbacks (remembered wrappers over the latest implementation): a focus move
    // only recomposes the rows whose index / active flag changed; their cards skip.
    val rowKeyImpl by rememberUpdatedState { ev: KeyEvent, r: Int, row: HomeRow ->
        if (ev.action != KeyEvent.ACTION_DOWN) false
        else when (ev.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (r < rows.lastIndex) moveToRow(r + 1); true }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (r > 0) moveToRow(r - 1)
                else { sound.play(); runCatching { navFocus.requestFocus() } }
                true
            }
            // a carousel's ends are walls: 2-D focus search would otherwise escape
            // sideways into the top nav (short rows especially)
            KeyEvent.KEYCODE_DPAD_LEFT -> (rowIndex[row.key] ?: 0) <= 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> (rowIndex[row.key] ?: 0) >= row.items.lastIndex
            else -> false
        }
    }
    val rowFocusImpl by rememberUpdatedState { r: Int, row: HomeRow, i: Int, t: MergedTitle ->
        val now = SystemClock.uptimeMillis()
        val prevIdx = rowIndex[row.key] ?: i
        pendingTravel = when {
            row.key != activeRowKey && activeRowKey != null -> Travel(0, if (r > activeRow) 1 else -1)
            i != prevIdx -> Travel(if (i > prevIdx) 1 else -1, 0)
            else -> Travel.NONE
        }
        focusGap = now - lastFocusAt
        lastFocusAt = now
        rowIndex[row.key] = i
        activeRowKey = row.key
        vm.focusedRowKey = row.key
        vm.focusedItemByRow[row.key] = t.key
        vm.hasFocused = true
        focusedTitle = t
        CardColors.get(t.key)?.let { ambientWanted = it }
        Unit
    }
    val openDetailsNow by rememberUpdatedState(onOpenDetails)
    val onRowKey = remember { { ev: KeyEvent, r: Int, row: HomeRow -> rowKeyImpl(ev, r, row) } }
    val onRowFocus = remember { { r: Int, row: HomeRow, i: Int, t: MergedTitle -> rowFocusImpl(r, row, i, t) } }
    val onCardColor = remember { { k: String, c: Color -> if (k == focusedTitle?.key) ambientWanted = c; Unit } }
    val onCardClick = remember { { t: MergedTitle -> openDetailsNow(t) } }
    val onCardLongPress = remember { { t: MergedTitle -> menuFor = t } }

    BackHandler(enabled = menuFor != null) { menuFor = null }
    LaunchedEffect(menuFor) { if (menuFor == null && vm.hasFocused) focusActiveRow() }

    Box(Modifier.fillMaxSize()) {
        AmbientGlow(ambient, Modifier.fillMaxSize())

        HeaderLogo()
        Box(Modifier.fillMaxWidth().onFocusChanged { headerHasFocus = it.hasFocus }) {
            TopNav(
                active = NavTab.HOME,
                firstFocus = navFocus,
                onSelect = { tab ->
                    when (tab) {
                        NavTab.HOME -> moveToRow(activeRow)
                        NavTab.SETTINGS -> onOpenSettings()
                        else -> onOpenTab(tab)
                    }
                },
                onDown = { moveToRow(activeRow) },
                onFocused = { if (com.ribin.lumenplay.ui.components.NavInput.isUserMove()) navAutoFocused = false },
            )
        }
        HeaderStatus(ui.users)

        DetailsBlock(
            title = shownTitle,
            travel = shownTravel,
            modifier = Modifier.padding(start = Grid.EdgeX, top = 68.dp).width(600.dp),
            placeholder = { EmptyDetails(loading = ui.loading && rows.isEmpty(), offline = ui.offline) },
        )

        // ---- rows area: one offscreen layer masked by the left-edge fade (x 14→36 dp),
        // the top fade under the details block (24 dp) and the bottom peek fade (40 dp).
        Box(
            Modifier
                .padding(top = ROWS_TOP)
                .fillMaxWidth()
                .height(Grid.H - ROWS_TOP)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    // DstIn with alpha 1 is a no-op, so each mask only covers its own edge band
                    // (left 36 dp, top 24 dp, bottom 40 dp) — a fraction of a full-area pass.
                    val dp = density.density
                    val leftW = 36f * dp
                    val topH = 24f * dp
                    val botH = 40f * dp
                    val left = Brush.horizontalGradient(
                        0f to Color.Transparent, (14f / 36f) to Color.Transparent, (26f / 36f) to Color(0x59000000), 1f to Color.Black,
                        startX = 0f, endX = leftW,
                    )
                    val top = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = topH)
                    val bottom = Brush.verticalGradient(0f to Color.Black, 1f to Color(0x4D000000), startY = size.height - botH, endY = size.height)
                    val leftSize = androidx.compose.ui.geometry.Size(leftW, size.height)
                    val topSize = androidx.compose.ui.geometry.Size(size.width, topH)
                    val botSize = androidx.compose.ui.geometry.Size(size.width, botH)
                    val botAt = androidx.compose.ui.geometry.Offset(0f, size.height - botH)
                    onDrawWithContent {
                        drawContent()
                        drawRect(left, size = leftSize, blendMode = BlendMode.DstIn)
                        drawRect(top, size = topSize, blendMode = BlendMode.DstIn)
                        drawRect(bottom, topLeft = botAt, size = botSize, blendMode = BlendMode.DstIn)
                    }
                }
                .onFocusChanged { rowsHaveFocus = it.hasFocus },
        ) {
            rows.forEachIndexed { r, row ->
                // compose the rows around the focused one ahead of time (a row composing at the
                // moment it scrolls in costs a frame); far-away rows are fully masked anyway
                if (r < activeRow - 3 || r > activeRow + 4) return@forEachIndexed
                key(row.key) {
                    val idx = indexIn(row)
                    val enter = remember { row.key !in vm.revealedRows }
                    LaunchedEffect(Unit) { vm.revealedRows += row.key }
                    HomeRowItem(
                        row = row,
                        r = r,
                        idx = idx,
                        active = r == activeRow,
                        state = listStates.getOrPut(row.key) { LazyListState(firstVisibleItemIndex = idx) },
                        requester = requester(row.key),
                        restoreKey = restoreKey,
                        enter = enter,
                        scrollY = scrollY,
                        onKey = onRowKey,
                        onFocusIndex = onRowFocus,
                        onColor = onCardColor,
                        onClick = onCardClick,
                        onLongPress = onCardLongPress,
                    )
                }
            }
        }

        notice?.let {
            Txt(it, LumenType.style(12.sp, FontWeight.Medium, Color(0xFFBFD0EA)), Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
        }

        menuFor?.let { t ->
            val item = t.primary
            val resumable = item.resumePositionMs > 0L && !item.played
            val canWrite = HomeViewModel.key(item.server) in ui.writable
            val options = buildList {
                add(MenuOption(if (resumable) "Resume" else "Play") { menuFor = null; onPlay(item, if (resumable) item.resumePositionMs else 0L) })
                if (resumable) add(MenuOption("Play from start") { menuFor = null; onPlay(item, 0L) })
                add(MenuOption("Details") { menuFor = null; onOpenDetails(t) })
                if (!canWrite && item.server.kind == com.ribin.lumenplay.core.model.ServerKind.PLEX) {
                    add(MenuOption("Mark as watched", hint = "Plex is read-only", enabled = false))
                }
            }
            CardMenu(t, options, onDismiss = { menuFor = null })
        }
    }
}

/** Details block before any card is focused: greeting + status (LumenTV `Feature` empty state). */
@Composable
private fun EmptyDetails(loading: Boolean, offline: Boolean) {
    Column {
        Txt(greeting(), LumenType.HeroTitle.copy(fontSize = 32.sp), Modifier.padding(top = 18.dp))
        val hint = when {
            loading -> "Loading your library…"
            offline -> "Can't reach your server — retrying…"
            else -> "Nothing to show yet"
        }
        Txt(hint, LumenType.Meta, Modifier.padding(top = 8.dp))
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good evening"
}

/** One Home row (heading + carousel) in its own recomposition scope. */
@Composable
private fun HomeRowItem(
    row: HomeRow,
    r: Int,
    idx: Int,
    active: Boolean,
    state: LazyListState,
    requester: FocusRequester,
    restoreKey: String?,
    enter: Boolean,
    scrollY: Animatable<Float, *>,
    onKey: (KeyEvent, Int, HomeRow) -> Boolean,
    onFocusIndex: (Int, HomeRow, Int, MergedTitle) -> Unit,
    onColor: (String, Color) -> Unit,
    onClick: (MergedTitle) -> Unit,
    onLongPress: (MergedTitle) -> Unit,
) {
    Box(
        Modifier
            .offset(y = ROW_ANCHOR + ROW_PITCH * r)
            .fillMaxWidth()
            .height(ROW_PITCH)
            .graphicsLayer { translationY = -scrollY.value }
            .onPreviewKeyEvent { e -> onKey(e.nativeKeyEvent, r, row) },
    ) {
        RowHeading(row.title, row.subtitle, active)
        Rail(
            row = row,
            state = state,
            focusedIndex = idx,
            active = active,
            rowFocus = requester,
            restoreKey = restoreKey,
            enterAnim = enter,
            // mock: track at row top + 8, cards 16 below it (y = 216 for the anchor row)
            modifier = Modifier.padding(top = 8.dp),
            onFocusIndex = { i, t -> onFocusIndex(r, row, i, t) },
            onColor = onColor,
            onClick = onClick,
            onLongPress = onLongPress,
        )
    }
}
