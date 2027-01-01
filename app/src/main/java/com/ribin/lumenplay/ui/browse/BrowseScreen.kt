package com.ribin.lumenplay.ui.browse

import com.ribin.lumenplay.ui.music.LocalMusicUi
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.ui.components.LogoPrefetch
import com.ribin.lumenplay.ui.components.versionChoices
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.delete.DeleteSheets
import com.ribin.lumenplay.ui.delete.rememberDelete
import com.ribin.lumenplay.ui.identify.FixMatchSheets
import com.ribin.lumenplay.ui.identify.rememberFixMatch
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ribin.lumenplay.core.library.BrowseSort
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.LibraryFilters
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.ui.components.rememberRowScroll
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import androidx.compose.ui.unit.Dp
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.DetailsBlock
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.menuOptions
import com.ribin.lumenplay.ui.components.rememberNotice
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.PosterCard
import com.ribin.lumenplay.ui.components.DetailsSkeleton
import com.ribin.lumenplay.ui.components.BACKDROP_H
import com.ribin.lumenplay.ui.components.BACKDROP_W
import com.ribin.lumenplay.ui.components.SkeletonCardRow
import com.ribin.lumenplay.ui.components.SkeletonFade
import com.ribin.lumenplay.ui.components.skeletonVisible
import com.ribin.lumenplay.ui.components.TopNav
import com.ribin.lumenplay.ui.components.artLoadsNow
import com.ribin.lumenplay.ui.components.composedNow
import com.ribin.lumenplay.ui.components.TitleBackdrop
import com.ribin.lumenplay.ui.components.Travel
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.components.refocusEachFrame
import kotlin.math.abs
import kotlinx.coroutines.delay

// Grid geometry on the 960×540 canvas: 7 portrait columns of 101 × 152 dp between the 48 dp
// edges (26 dp gutters leave room for the 1.1× zoom). The details block keeps Home's
// position (48, 68, 110 tall); the filter chips sit at y = 184..206; the grid area starts
// right under them (y = 206) and the focused row rests so its 1.1× zoom tops out at y = 222
// (a clear 16 dp under the chips, where the top fade is opaque); the next row peeks under
// the bottom fade.
/** Grid area top: right under the chips (184 + 22). */
private val GRID_TOP = 206.dp
/** Height of the grid's top fade (transparent for its first 9 dp, opaque at 16). */
private val GRID_FADE = 16.dp
/** Grid geometry for one card style (Settings → Display → Card artwork). */
private class GridSpec(val cols: Int, val cellW: Dp, val cellH: Dp, val pitch: Dp, val style: CardStyle) {
    val gapX: Dp = (Grid.W - Grid.EdgeX * 2 - cellW * cols) / (cols - 1)
    /** The focused row's card top inside the grid area: its 1.1× zoom (cellH × 0.05 above
     *  the card) starts exactly where the top fade turns opaque. */
    val anchor: Dp = GRID_FADE + cellH * 0.05f
}
/** Narrowest gutter between cells: room for both neighbours' 1.1× zoom plus air. */
private const val MIN_GAP_X = 20f

/**
 * The grid for a card style at a Settings → Display → Card size scale. At L: posters 7 columns
 * of 101 × 152 (the mock's 9 × 84 × 126, ~10 % bigger, then posters another ~10 %), 16 dp row
 * gap; landscape thumbs 4 columns of 190 × 107, 18 dp row gap. Other sizes scale the cell and
 * take as many columns as fit with at least MIN_GAP_X between them (never squeezed); the row
 * gap grows with the zoom so the row above always stays hidden in the top fade.
 */
private fun gridSpec(art: CardArt, scale: Float): GridSpec {
    val landscape = art == CardArt.LANDSCAPE
    val w = (if (landscape) 190f else 101f) * scale
    val h = (if (landscape) 107f else 152f) * scale
    val avail = (Grid.W - Grid.EdgeX * 2).value
    val cols = ((avail + MIN_GAP_X) / (w + MIN_GAP_X)).toInt().coerceAtLeast(2)
    // previous row's bottom (anchor − gap) must stay in the fade's clear 9 dp
    val gapY = maxOf(if (landscape) 18f else 16f, GRID_FADE.value - 9f + h * 0.05f)
    return GridSpec(cols, w.dp, h.dp, (h + gapY).dp, if (landscape) CardStyle.LANDSCAPE else CardStyle.PORTRAIT)
}
private val CHIPS_Y = 184.dp
/** Room the count line needs at the right of the chips. */
private val COUNT_W = 110.dp
private const val GRID_ART_WARMUP_MS = 1200L

private enum class Sheet { SORT, GENRE, FILTER, LETTER }

/**
 * Movies / Shows (same family as Home): header + top nav · the details block following the
 * focused poster · library / sort / genre chips · an 8-column poster grid. The focused row
 * slides to one anchor line (springRow, translation only — no relayout per frame); rows
 * above slide up under the chips and fade (mask). Focus look = LumenTV's PosterCard (1.1×,
 * 1.5 dp rim, badge hidden on focus). Only the rows around the focused one are composed.
 */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    onOpenDetails: (MergedTitle) -> Unit,
    onPlay: (MediaItem, Long) -> Unit,
    onOpenTab: (NavTab) -> Unit,
) {
    val ui by vm.state.collectAsState()
    val musicBar = LocalMusicUi.current?.bar
    val titles = ui.titles
    val display = LocalAppSettings.current.display
    val g = remember(display.cardArt, display.cardSize) { gridSpec(display.cardArt, display.cardSize.scale) }
    val sound = LocalNavSound.current
    val density = LocalDensity.current
    val gen = ui.generation

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.retryIfFailed() }
    }
    // every server failed ("… — retrying…"): ask again every 30 s while the grid is shown (web: the same)
    LaunchedEffect(owner, ui.offline) {
        if (!ui.offline) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { delay(30_000L); vm.retryIfFailed() } }
    }

    // ---- focus memory -------------------------------------------------------------------
    var focusedIndex by remember(gen) { mutableIntStateOf(vm.focusedIndex.coerceAtLeast(0)) }
    val activeRow = focusedIndex / g.cols
    val requesters = remember(gen) { HashMap<Int, FocusRequester>() }
    // restore-with-zoom only for the first composition after coming back from Details
    val restoreKey = remember { if (vm.hasFocused) titles.getOrNull(vm.focusedIndex)?.key else null }

    // ---- details block + ambient (Home's logic: debounce while gliding) ---------------
    var focusedTitle by remember { mutableStateOf<MergedTitle?>(null) }
    var shownTitle by remember { mutableStateOf<MergedTitle?>(null) }
    var pendingTravel by remember { mutableStateOf(Travel.NONE) }
    var shownTravel by remember { mutableStateOf(Travel.NONE) }
    var lastFocusAt by remember { mutableLongStateOf(0L) }
    var focusGap by remember { mutableLongStateOf(Long.MAX_VALUE) }
    var gridHasFocus by remember { mutableStateOf(false) }
    // Did the last focus live in the grid? Set by the cell callback; cleared only when another
    // region (header, chips, menu, sheet) actually TAKES focus. The grid container's own
    // onFocusChanged can't tell: it reports hasFocus = false while focus moves between two of
    // its cells (and fires after the cell's callback), so every move looked like an entry.
    var focusInGrid by remember { mutableStateOf(false) }
    var chipsHaveFocus by remember { mutableStateOf(false) }
    var headerHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(focusedTitle?.key, gridHasFocus) {
        val target = if (gridHasFocus) focusedTitle else null
        if (shownTitle != null && target != null && focusGap < 150L) delay(90L)
        shownTravel = if (target == null) Travel.LEAVE_UP else pendingTravel
        shownTitle = target
    }
    // keep the shown title's data fresh when a page merges another version into it
    LaunchedEffect(titles) {
        val k = shownTitle?.key ?: return@LaunchedEffect
        titles.getOrNull(focusedIndex)?.takeIf { it.key == k }?.let { shownTitle = it; focusedTitle = it }
    }
    var ambientWanted by remember { mutableStateOf(titles.getOrNull(focusedIndex)?.let { CardColors.get(it.key) } ?: LumenColors.DefaultAmbient) }
    var ambient by remember { mutableStateOf(ambientWanted) }
    var ambientAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(ambientWanted) {
        val wait = 250L - (SystemClock.uptimeMillis() - ambientAt)
        if (wait > 0) delay(wait)
        ambient = ambientWanted
        ambientAt = SystemClock.uptimeMillis()
    }

    // ---- vertical motion: one Animatable read in graphicsLayer (no relayout) -----------
    val pitchPx = with(density) { g.pitch.toPx() }
    val scrollY = rememberRowScroll(activeRow * pitchPx, key = gen)

    // ---- focus plumbing -----------------------------------------------------------------
    val navFocus = remember { FocusRequester() }
    val chipReqs = remember { HashMap<String, FocusRequester>() }
    fun chipReq(key: String) = chipReqs.getOrPut(key) { FocusRequester() }
    var lastChip by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    var sheetFrom by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<MergedTitle?>(null) }
    // Identify / Refresh / Unmatch, opened from the card menu (an overlay like the menu itself)
    val fix = rememberFixMatch()
    // Delete… (admins only): pick servers → held confirm → result
    val del = rememberDelete()
    val menuOpen = menuFor != null || fix.step != null || del.step != null
    var notice by rememberNotice()
    val favs = LocalFavorites.current
    var pendingFocus by remember { mutableStateOf<Int?>(null) }

    val showLibraryChips = ui.libraries.size > 1
    val chipKeys = buildList {
        if (showLibraryChips) { add(CHIP_ALL); ui.libraries.forEach { add(BrowseViewModel.libraryKey(it)) } }
        add(CHIP_SORT)
        if (ui.genres.isNotEmpty()) add(CHIP_GENRE)
        if (!ui.kind.isList && ui.libraries.isNotEmpty()) {
            add(CHIP_FILTER)
            if (ui.sort == BrowseSort.TITLE) add(CHIP_LETTER)
            if (ui.narrowed) add(CHIP_CLEAR)
        }
    }
    fun defaultChip() = when {
        lastChip != null && lastChip in chipKeys -> lastChip!!
        showLibraryChips -> ui.filter ?: CHIP_ALL
        else -> CHIP_SORT
    }

    suspend fun focusGrid(index: Int): Boolean {
        if (refocusEachFrame(20, { gridHasFocus && focusedIndex == index }) { requesters[index]?.requestFocus() }) return true
        if (gridHasFocus) return true
        // the wanted cell never became focusable: take the nearest cell that is composed, so a
        // key press is never swallowed (focus must not be left on the chips / nav)
        val near = requesters.keys.filter { it <= titles.lastIndex }.sortedBy { abs(it - index) }.take(24)
        for (i in near) {
            runCatching { requesters[i]?.requestFocus() }
            withFrameNanos { }
            if (gridHasFocus) return true
        }
        return gridHasFocus
    }
    fun moveTo(target: Int) {
        sound.play() // before the scroll animation
        val r = requesters[target]
        if (r == null || runCatching { r.requestFocus() }.isFailure) pendingFocus = target
    }
    LaunchedEffect(pendingFocus) {
        val p = pendingFocus ?: return@LaunchedEffect
        focusGrid(p)
        pendingFocus = null
    }
    fun focusChips() {
        sound.play()
        runCatching { chipReq(defaultChip()).requestFocus() }
    }

    // first focus: the nav while nothing is loaded (so tabs stay reachable); the grid once
    // titles arrive, unless the user already moved somewhere themselves
    var navAutoFocused by remember { mutableStateOf(false) }
    LaunchedEffect(titles.isEmpty(), gen) {
        if (menuOpen || sheet != null) return@LaunchedEffect
        if (titles.isEmpty()) {
            if (!headerHasFocus && !chipsHaveFocus && navFocus.requestWhenAttached()) navAutoFocused = true
        } else if (!gridHasFocus && !chipsHaveFocus && (!headerHasFocus || navAutoFocused)) {
            if (focusGrid(focusedIndex.coerceAtMost(titles.lastIndex))) navAutoFocused = false
        }
    }

    // stable callbacks for the cells (updated-state holders → cards skip recomposition)
    val logoCtx = LocalContext.current
    val artwork = LocalArtwork.current
    val onCellFocusImpl by rememberUpdatedState { i: Int, t: MergedTitle ->
        val now = SystemClock.uptimeMillis()
        val prev = focusedIndex
        pendingTravel = Travel.grid(prev, i, g.cols, fromOutside = !focusInGrid)
        // the logos of the next titles in the direction of travel load before focus gets there
        val step = when {
            !focusInGrid || prev < 0 -> 1
            i / g.cols != prev / g.cols -> if (i > prev) g.cols else -g.cols
            else -> if (i < prev) -1 else 1
        }
        LogoPrefetch.ahead(logoCtx, artwork, density.density, titles, i, step)
        focusInGrid = true
        focusGap = now - lastFocusAt
        lastFocusAt = now
        focusedIndex = i
        vm.onFocus(i)
        focusedTitle = t
        CardColors.get(t.key)?.let { ambientWanted = it }
        Unit
    }
    val openNow by rememberUpdatedState(onOpenDetails)
    val onCellFocus = remember { { i: Int, t: MergedTitle -> onCellFocusImpl(i, t) } }
    val onCellColor = remember { { k: String, c: Color -> if (k == focusedTitle?.key) ambientWanted = c; Unit } }
    val onCellClick = remember { { t: MergedTitle -> TitleIndex.put(t); openNow(t) } }
    val onCellLongPress = remember { { t: MergedTitle -> menuFor = t } }

    BackHandler(enabled = menuFor != null) { menuFor = null }
    val overlayOpen = menuOpen || sheet != null
    LaunchedEffect(overlayOpen) { if (overlayOpen) focusInGrid = false }
    LaunchedEffect(menuOpen) { if (!menuOpen && vm.hasFocused && sheet == null) focusGrid(focusedIndex) }
    LaunchedEffect(sheet) {
        if (sheet == null) sheetFrom?.let { from ->
            chipReq(from).requestWhenAttached()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AmbientGlow(ambient, Modifier.fillMaxSize())
        // Home's backdrop (TitleBackdrop.kt): the focused poster's fanart, top right behind the
        // details block, sliding with the move; it leaves with the details (chips / nav focused)
        TitleBackdrop(
            { if (gridHasFocus) focusedTitle else null },
            Modifier.align(Alignment.TopEnd).size(BACKDROP_W, BACKDROP_H),
            travel = { if (gridHasFocus) pendingTravel else Travel.LEAVE_UP },
        )

        HeaderLogo()
        Box(Modifier.fillMaxWidth().onFocusChanged { headerHasFocus = it.hasFocus; if (it.hasFocus) focusInGrid = false }) {
            TopNav(
                active = ui.kind.tab,
                firstFocus = navFocus,
                onSelect = { tab -> if (tab == ui.kind.tab) focusChips() else onOpenTab(tab) },
                onDown = { focusChips() },
                onFocused = { if (NavInput.isUserMove()) navAutoFocused = false },
            )
        }

        DetailsBlock(
            title = shownTitle,
            travel = shownTravel,
            modifier = Modifier.padding(start = Grid.EdgeX, top = 68.dp).width(600.dp),
            placeholder = { Summary(ui) },
        )

        // ---- chips: library filter · sort · genre · filter · from a letter -----------------
        var chipsEnd by remember { mutableIntStateOf(0) }
        Row(
            Modifier
                .padding(top = CHIPS_Y)
                .widthIn(max = Grid.W)
                // more chips than fit: the row scrolls with the focus
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Grid.EdgeX)
                .onSizeChanged { chipsEnd = it.width }
                .onFocusChanged { chipsHaveFocus = it.hasFocus; if (it.hasFocus) focusInGrid = false }
                .onPreviewKeyEvent { e ->
                    val ev = e.nativeKeyEvent
                    if (ev.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                    val at = chipKeys.indexOf(lastChip)
                    when (ev.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> { sound.play(); runCatching { navFocus.requestFocus() }; true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (titles.isNotEmpty()) moveTo(focusedIndex.coerceAtMost(titles.lastIndex))
                            true
                        }
                        // the bar's ends are walls (2-D search would otherwise escape)
                        KeyEvent.KEYCODE_DPAD_LEFT -> at <= 0
                        KeyEvent.KEYCODE_DPAD_RIGHT -> at >= chipKeys.lastIndex
                        else -> false
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showLibraryChips) {
                FilterChip("All", Modifier.focusRequester(chipReq(CHIP_ALL)), selected = ui.filter == null,
                    onFocused = { lastChip = CHIP_ALL }) { vm.setFilter(null) }
                ui.libraries.forEach { lib ->
                    val k = BrowseViewModel.libraryKey(lib)
                    key(k) {
                        FilterChip(lib.title, Modifier.focusRequester(chipReq(k)), selected = ui.filter == k, mark = lib.server.kind,
                            onFocused = { lastChip = k }) { vm.setFilter(k) }
                    }
                }
                Box(Modifier.padding(horizontal = 6.dp).width(1.dp).height(12.dp).background(Color(0x2EFFFFFF)))
            }
            FilterChip("Sort", Modifier.focusRequester(chipReq(CHIP_SORT)), value = ui.sort.label,
                onFocused = { lastChip = CHIP_SORT }) { sheetFrom = CHIP_SORT; sheet = Sheet.SORT }
            if (ui.genres.isNotEmpty()) {
                FilterChip("Genre", Modifier.focusRequester(chipReq(CHIP_GENRE)), value = ui.genre ?: "All", selected = ui.genre != null,
                    onFocused = { lastChip = CHIP_GENRE }) { sheetFrom = CHIP_GENRE; sheet = Sheet.GENRE }
            }
            if (CHIP_FILTER in chipKeys) {
                FilterChip("Filter", Modifier.focusRequester(chipReq(CHIP_FILTER)), value = LibraryFilters.chipValue(ui.filters), selected = !ui.filters.isEmpty,
                    onFocused = { lastChip = CHIP_FILTER }) { sheetFrom = CHIP_FILTER; sheet = Sheet.FILTER }
            }
            if (CHIP_LETTER in chipKeys) {
                FilterChip("From", Modifier.focusRequester(chipReq(CHIP_LETTER)), value = ui.letter ?: "A–Z", selected = ui.letter != null,
                    onFocused = { lastChip = CHIP_LETTER }) { sheetFrom = CHIP_LETTER; sheet = Sheet.LETTER }
            }
            if (CHIP_CLEAR in chipKeys) {
                FilterChip("Clear", Modifier.focusRequester(chipReq(CHIP_CLEAR)), onFocused = { lastChip = CHIP_CLEAR }) {
                    // the chip goes with what it clears: the focus first
                    runCatching { chipReq(CHIP_FILTER).requestFocus() }
                    vm.clearFilters()
                }
            }
        }
        // (the count beside the chips, while they leave it room; the summary says what is on)
        countLabel(ui, full = false)?.takeIf { with(density) { chipsEnd.toDp() } < Grid.W - Grid.EdgeX * 2 - COUNT_W }?.let {
            Txt(it, LumenType.style(10.5.sp, FontWeight.SemiBold, Color(0x99AEB6C4), letterSpacing = 0.2.sp),
                Modifier.align(Alignment.TopEnd).padding(end = Grid.EdgeX, top = CHIPS_Y + 4.dp))
        }

        // ---- grid: one offscreen layer, masked at the top (rows slide under the chips and
        // fade) and the bottom (peek fade). DstIn with alpha 1 is a no-op, so each mask only
        // touches its own band.
        Box(
            Modifier
                .padding(top = GRID_TOP)
                .fillMaxWidth()
                .height(Grid.H - GRID_TOP)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val dp = density.density
                    val topH = GRID_FADE.toPx()
                    val botH = 40f * dp
                    val top = Brush.verticalGradient(0f to Color.Transparent, (9f / 16f) to Color.Transparent, 1f to Color.Black, startY = 0f, endY = topH)
                    val bottom = Brush.verticalGradient(0f to Color.Black, 1f to Color(0x4D000000), startY = size.height - botH, endY = size.height)
                    val topSize = Size(size.width, topH)
                    val botSize = Size(size.width, botH)
                    val botAt = Offset(0f, size.height - botH)
                    onDrawWithContent {
                        drawContent()
                        drawRect(top, size = topSize, blendMode = BlendMode.DstIn)
                        drawRect(bottom, topLeft = botAt, size = botSize, blendMode = BlendMode.DstIn)
                    }
                }
                .onFocusChanged { gridHasFocus = it.hasFocus }
                .onPreviewKeyEvent { e ->
                    val ev = e.nativeKeyEvent
                    if (ev.action != KeyEvent.ACTION_DOWN || titles.isEmpty()) return@onPreviewKeyEvent false
                    val i = focusedIndex
                    val last = titles.lastIndex
                    when (ev.keyCode) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            val t = i + g.cols
                            when {
                                t <= last -> moveTo(t)
                                i / g.cols < last / g.cols -> moveTo(last) // partial last row
                                else -> musicBar?.take { moveTo(i) }
                            }
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> { if (i < g.cols) focusChips() else moveTo(i - g.cols); true }
                        KeyEvent.KEYCODE_DPAD_LEFT -> { if (i % g.cols != 0) moveTo(i - 1); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { if (i % g.cols != g.cols - 1 && i < last) moveTo(i + 1); true }
                        else -> false
                    }
                },
        ) {
            // first load: skeleton cells at the real cells' places, fading out over them
            SkeletonFade(visible = skeletonVisible(ui.loading, titles.isNotEmpty())) { SkeletonRows(g) }
            if (titles.isEmpty()) {
                if (!ui.loading) EmptyGrid(ui)
            } else {
                val enter = remember(gen, titles.isEmpty()) { gen !in vm.revealed }
                // rows below the first screen fetch art once it has settled (see Home)
                var artWarm by remember(gen) { mutableStateOf(gen in vm.revealed) }
                LaunchedEffect(gen) { if (!artWarm) { delay(GRID_ART_WARMUP_MS); artWarm = true } }
                LaunchedEffect(gen) { delay(900); vm.revealed += gen }
                val rows = (titles.size + g.cols - 1) / g.cols
                // first frames: only the visible rows; the ones composed ahead follow (see Home)
                var composeAhead by remember(gen) { mutableStateOf(gen in vm.revealed) }
                LaunchedEffect(gen) { if (!composeAhead) { repeat(6) { withFrameNanos { } }; composeAhead = true } }
                // The composed window, as a plain list: every row is a keyed group with a STABLE
                // key (its index), emitted by one forEach with no conditional skips. A `continue`
                // between keyed groups made Compose dispose and rebuild EVERY row whenever the
                // window's first row changed — including the focused card, so focus fell to the nav.
                val window = (0 until rows).filter { r -> composedNow(r, activeRow, composeAhead, above = 2, below = 3) }
                key(gen, g.cols) {
                    window.forEach { r ->
                        key(r) {
                            GridRow(
                                g = g,
                                r = r,
                                // same list instance until a page lands → the row skips on focus moves
                                items = remember(titles, g) { titles.subList(r * g.cols, minOf(titles.size, (r + 1) * g.cols)) },
                                sort = ui.sort,
                                scrollY = scrollY,
                                requesters = requesters,
                                restoreKey = restoreKey,
                                enter = enter && r <= 2,
                                loadArt = artLoadsNow(r, activeRow, artWarm),
                                onFocus = onCellFocus,
                                onColor = onCellColor,
                                onClick = onCellClick,
                                onLongPress = onCellLongPress,
                            )
                        }
                    }
                }
            }
        }

        Notice(notice)

        val choices = versionChoices()
        menuFor?.let { t ->
            val item = t.primary
            val canWrite = Routes.serverKey(item.server) in ui.writable
            val options = menuOptions(CardMenuRules.entries(item, MenuPlace.GRID, canWrite, canFix = fix.canFix(t), canDelete = del.canDelete(t), favorite = favs.state(t))) { id ->
                menuFor = null
                when (id) {
                    MenuId.RESUME -> onPlay(item, item.resumePositionMs)
                    MenuId.PLAY, MenuId.START -> onPlay(choices.cardCopy(t), 0L)
                    MenuId.VERSION -> Unit // (Details' episode cards only)
                    MenuId.DETAILS, MenuId.OPEN -> { TitleIndex.put(t); onOpenDetails(t) }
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

        when (sheet) {
            Sheet.SORT -> OptionSheet(
                title = "Sort by",
                options = BrowseSort.entries.map { it.label },
                selected = ui.sort.ordinal,
                onPick = { i -> sheet = null; vm.setSort(BrowseSort.entries[i]) },
                onDismiss = { sheet = null },
            )
            Sheet.GENRE -> {
                val options = listOf("All genres") + ui.genres
                OptionSheet(
                    title = "Genre",
                    options = options,
                    selected = ui.genre?.let { g -> ui.genres.indexOfFirst { it.equals(g, ignoreCase = true) } + 1 } ?: 0,
                    onPick = { i -> sheet = null; vm.setGenre(if (i == 0) null else ui.genres[i - 1]) },
                    onDismiss = { sheet = null },
                )
            }
            Sheet.FILTER -> {
                // the choices are taken over when the sheet closes
                var draft by remember { mutableStateOf(ui.filters) }
                val take = { sheet = null; vm.setFilters(draft) }
                ChipSheet(
                    title = "Filter ${ui.kind.title}",
                    sections = LibraryFilters.sections(draft, remember { thisYear() }),
                    onPick = { draft = LibraryFilters.pick(draft, it) },
                    onDismiss = take,
                    note = LibraryFilters.note(draft, ui.kind == BrowseKind.SHOWS, ui.shownServers),
                    onClear = if (draft.isEmpty) null else ({ draft = LibraryFilters.NONE }),
                    onDone = take,
                )
            }
            Sheet.LETTER -> ChipSheet(
                title = "Jump to",
                sections = letterSections(ui.letter),
                onPick = { sheet = null; vm.setLetter(it.ifEmpty { null }) },
                onDismiss = { sheet = null },
            )
            null -> Unit
        }
    }
}

private const val CHIP_ALL = "chip:all"
private const val CHIP_SORT = "chip:sort"
private const val CHIP_GENRE = "chip:genre"
private const val CHIP_FILTER = "chip:filter"
private const val CHIP_LETTER = "chip:letter"
private const val CHIP_CLEAR = "chip:clear"

/** One grid row in its own recomposition scope; positioned once, moved by translation. */
@Composable
private fun GridRow(
    g: GridSpec,
    r: Int,
    items: List<MergedTitle>,
    sort: BrowseSort,
    scrollY: Animatable<Float, *>,
    requesters: HashMap<Int, FocusRequester>,
    restoreKey: String?,
    enter: Boolean,
    loadArt: Boolean,
    onFocus: (Int, MergedTitle) -> Unit,
    onColor: (String, Color) -> Unit,
    onClick: (MergedTitle) -> Unit,
    onLongPress: (MergedTitle) -> Unit,
) {
    val enterOnce = remember { enter }
    Row(
        Modifier
            .offset(y = g.anchor + g.pitch * r)
            .padding(start = Grid.EdgeX)
            .graphicsLayer { translationY = -scrollY.value },
        horizontalArrangement = Arrangement.spacedBy(g.gapX),
    ) {
        items.forEachIndexed { c, t ->
            val index = r * g.cols + c
            key(t.key) {
                // One requester per grid POSITION, looked up on every composition: a title can
                // move to another index when a page merges in (and a cell leaving the window must
                // never delete a requester the cell now at that index is using). Never removed:
                // the map is bounded by the title count.
                val req = requesters.getOrPut(index) { FocusRequester() }
                PosterCard(
                    item = t.primary,
                    style = g.style,
                    alsoOn = t.alsoOnKinds,
                    watchedOn = t.watchedOn,
                    // the cell width wins over the card's own art-aspect width: a grid never reflows
                    modifier = Modifier.width(g.cellW).focusRequester(req),
                    height = g.cellH,
                    initiallyFocused = restoreKey != null && restoreKey == t.key,
                    enterDelayMs = if (enterOnce) (minOf(c + r, 6) * 30) else -1,
                    subLabel = subLabel(t.primary, sort),
                    loadArt = loadArt,
                    onFocused = { onFocus(index, t) },
                    onColor = { col -> onColor(t.key, col) },
                    onClick = { onClick(t) },
                    onLongPress = { onLongPress(t) },
                )
            }
        }
    }
}

/** Placeholder rows while the first page loads (not focusable). */
@Composable
private fun SkeletonRows(g: GridSpec) {
    Column(Modifier.offset(y = g.anchor).padding(start = Grid.EdgeX), verticalArrangement = Arrangement.spacedBy(g.pitch - g.cellH)) {
        repeat(3) { SkeletonCardRow(g.cols, g.cellW, g.cellH, g.gapX) }
    }
}

@Composable
private fun EmptyGrid(ui: BrowseUiState) {
    val text = when {
        ui.kind.isList -> FavoritesPlan.EMPTY
        ui.offline -> "Can't reach your servers right now"
        ui.libraries.isEmpty() -> "No ${ui.kind.noun} libraries on your servers"
        else -> emptyText(ui)
    }
    Box(Modifier.fillMaxWidth().padding(top = 96.dp), contentAlignment = Alignment.TopCenter) {
        Txt(text, LumenType.style(13.sp, FontWeight.SemiBold, LumenColors.Muted))
    }
}

/** Details block when no poster is focused: the screen's name + what's in view. */
@Composable
private fun Summary(ui: BrowseUiState) {
    if (ui.loading && ui.titles.isEmpty()) { DetailsSkeleton(); return }
    // one server connected: the summary doesn't name it (just the count)
    val named = LocalServerMarks.current
    val favKinds = LocalFavorites.current.servers.takeIf { named }.orEmpty()
    Column {
        Txt(ui.kind.title, LumenType.HeroTitle.copy(fontSize = 32.sp), Modifier.padding(top = 18.dp))
        val hint = when {
            ui.offline -> "Can't reach your servers — retrying…"
            // the grid below already says "No favorites yet": name the servers they'd come from (as web)
            ui.kind.isList && ui.titles.isEmpty() -> favKinds
            ui.kind.isList -> listOfNotNull(
                countLabel(ui),
                // the servers the favorites are on
                ui.titles.flatMap { t -> t.versions.map { it.server.kind } }.distinct().sorted().joinToString(" + ") { it.label() }.ifEmpty { null }?.takeIf { named },
            ).joinToString("  ·  ")
            ui.libraries.isEmpty() && !ui.loading -> "No ${ui.kind.noun} libraries yet"
            else -> listOfNotNull(
                countLabel(ui),
                ui.libraries.map { it.server.kind.label() }.distinct().joinToString(" + ").ifEmpty { null }?.takeIf { named },
            ).joinToString("  ·  ").ifEmpty { "" }
        }
        Txt(hint, LumenType.Meta, Modifier.padding(top = 8.dp))
    }
}

/** Card second line, chosen to explain the current sort. */
private fun subLabel(item: MediaItem, sort: BrowseSort): String? = when (sort) {
    BrowseSort.RATING -> Format.score(item) ?: baseSub(item)
    BrowseSort.LAST_PLAYED -> item.lastPlayedAtMs?.let { "Played " + ago(System.currentTimeMillis() - it) } ?: baseSub(item)
    else -> baseSub(item)
}

private fun baseSub(item: MediaItem): String? = when {
    item.type == MediaType.SERIES && (item.unwatchedCount ?: 0) > 0 -> "${item.unwatchedCount} unwatched"
    item.year != null -> item.year.toString()
    item.type == MediaType.SERIES -> "Series"
    else -> "Movie"
}

private fun ago(ms: Long): String {
    val d = (ms / 86_400_000L).coerceAtLeast(0)
    return when {
        d == 0L -> "today"
        d == 1L -> "yesterday"
        d < 7 -> "${d}d ago"
        d < 60 -> "${d / 7}w ago"
        d < 730 -> "${d / 30}mo ago"
        else -> "${d / 365}y ago"
    }
}
