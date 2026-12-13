package com.ribin.lumenplay.ui.home

import com.ribin.lumenplay.ui.components.LocalFavorites
import com.ribin.lumenplay.ui.delete.DeleteSheets
import com.ribin.lumenplay.ui.delete.rememberDelete
import com.ribin.lumenplay.ui.identify.FixMatchSheets
import com.ribin.lumenplay.ui.identify.rememberFixMatch
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.components.rememberRowScroll
import com.ribin.lumenplay.ui.components.rowTops
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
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
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.ui.details.HomeThemeMusicEffect
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LogoPrefetch
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.CardMenu
import com.ribin.lumenplay.ui.components.CARD_HEIGHT
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.components.railTopPadding
import com.ribin.lumenplay.ui.components.DetailsBlock
import com.ribin.lumenplay.ui.components.DetailsSkeleton
import com.ribin.lumenplay.ui.components.BACKDROP_H
import com.ribin.lumenplay.ui.components.BACKDROP_W
import com.ribin.lumenplay.ui.components.SkeletonFade
import com.ribin.lumenplay.ui.components.SkeletonRail
import com.ribin.lumenplay.ui.components.skeletonVisible
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.LocalSignedOutServers
import com.ribin.lumenplay.ui.components.SignedOutBanner
import com.ribin.lumenplay.ui.components.menuOptions
import com.ribin.lumenplay.ui.components.rememberNotice
import com.ribin.lumenplay.ui.components.NavTab
import com.ribin.lumenplay.ui.components.Rail
import com.ribin.lumenplay.ui.components.RowHeading
import com.ribin.lumenplay.ui.components.TopNav
import com.ribin.lumenplay.ui.components.artLoadsNow
import com.ribin.lumenplay.ui.components.composedNow
import com.ribin.lumenplay.ui.components.TitleBackdrop
import com.ribin.lumenplay.ui.components.Travel
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.components.refocusEachFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

// Row geometry (mock/home.html, cards 10 % bigger than the mock's 104 dp): a landscape row
// is 156 dp (heading + rail padding 42 dp + 114 dp thumbs); poster rows are taller by their
// cards' extra height (125 dp posters → 167 dp). Rows stack at their own heights, so the
// row after the focused one shows in full and the one after that peeks under the bottom
// fade. The rows area starts at y = 168 (just under the details block); the focused row's
// heading rests on the anchor line 20 dp into it (the top fade ends there).
// (row tops / scroll: the shared row stack, ui/components/RowStack.kt)
private val ROWS_TOP = 168.dp
private val ROW_ANCHOR = 20.dp
/** Frames the first screen gets to itself before the rows around it are composed. */
private const val AHEAD_AFTER_FRAMES = 6

/** After the first rows show, how long rows below the first screen wait before fetching art. */
private const val ART_WARMUP_MS = 1500L

/** Inactive rows' cards rest at this alpha (motion §3). */
private const val DIM_ALPHA = 0.72f
/** The dim band starts just under the row heading (cards at +24 dp; a zoomed card at +18.8). */
private val DIM_BAND_TOP = 18.dp

/**
 * Home (mock/home.png): header · details block following the focused card · a vertical
 * stack of independent, left-anchored carousels. Up/Down moves between rows and the focused
 * row slides to the anchor line (springRow); each row remembers its own card.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onOpenDetails: (MergedTitle) -> Unit,
    onPlay: (MediaItem, Long) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTab: (NavTab) -> Unit = {},
) {
    val ui by vm.state.collectAsState()
    val prefs = LocalAppSettings.current
    // rows still loading (one row at a time, see HomeViewModel) are skeleton rows in place
    val pending = ui.pending
    val rows = displayRows(ui.snapshot?.rows.orEmpty(), prefs.display.cardArt, prefs.home.hideWatched, pending)
    val rowsNow by rememberUpdatedState(rows)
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
    // per-row focused index, one state each: a move recomposes only its own row
    val rowIndex = remember { HashMap<String, MutableIntState>() }
    fun indexState(key: String) = rowIndex.getOrPut(key) { mutableIntStateOf(-1) }
    val listStates = remember { HashMap<String, LazyListState>() }
    val requesters = remember { HashMap<String, FocusRequester>() }
    fun requester(key: String) = requesters.getOrPut(key) { FocusRequester() }
    fun indexIn(row: HomeRow): Int {
        indexState(row.key).intValue.takeIf { it >= 0 }?.let { return it.coerceIn(0, (row.items.size - 1).coerceAtLeast(0)) }
        val remembered = vm.focusedItemByRow[row.key]?.let { k -> row.items.indexOfFirst { it.key == k } } ?: -1
        return remembered.coerceAtLeast(0)
    }
    // the focused item may move when data refreshes: follow it by key
    LaunchedEffect(rows) {
        rows.forEach { r ->
            val k = vm.focusedItemByRow[r.key] ?: return@forEach
            val i = r.items.indexOfFirst { it.key == k }
            val st = indexState(r.key)
            st.intValue = if (i >= 0) i else st.intValue.coerceAtLeast(0).coerceIn(0, (r.items.size - 1).coerceAtLeast(0))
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
    // (read through snapshotFlow / child scopes, not in this body: a focus move must not
    // recompose the whole screen — only the moved row, the details block and the glow)
    LaunchedEffect(Unit) {
        snapshotFlow { focusedTitle?.key }.collectLatest {
            // gliding (key repeat): only the card zoom runs; details settle when the glide stops
            if (shownTitle != null && focusGap < 150L) delay(90L)
            shownTravel = pendingTravel
            shownTitle = focusedTitle
        }
    }
    // keep the shown title's data fresh after a refresh (same key → no animation)
    LaunchedEffect(rows) {
        val k = shownTitle?.key ?: return@LaunchedEffect
        rows.firstNotNullOfOrNull { r -> r.items.firstOrNull { it.key == k } }?.let { shownTitle = it; focusedTitle = it }
    }
    // Settings → Theme music: the focused card's theme once focus rests ~1 s on it
    val themeTitle = remember { { focusedTitle?.primary } }
    HomeThemeMusicEffect(themeTitle)
    var ambientWanted by remember { mutableStateOf(vm.focusedRowKey?.let { rk -> vm.focusedItemByRow[rk] }?.let { CardColors.get(it) } ?: LumenColors.DefaultAmbient) }
    var ambient by remember { mutableStateOf(ambientWanted) }
    var ambientAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        snapshotFlow { ambientWanted }.collectLatest { wanted ->
            val wait = 250L - (SystemClock.uptimeMillis() - ambientAt)
            if (wait > 0) delay(wait) // retarget at most every 250 ms (no strobing while gliding)
            ambient = wanted
            ambientAt = SystemClock.uptimeMillis()
        }
    }

    // ---- vertical row motion ----------------------------------------------------------
    // per-row heights (poster rows are taller): tops computed once per row list, used for
    // the row offsets, the scroll target, the dim bands and nothing else
    val scale = cardScale()
    val tops = remember(rows, scale) { rowTops(rows.map { it.style }, scale) }
    val topsNow by rememberUpdatedState(tops)
    val targetPx = with(density) { tops[activeRow.coerceIn(0, tops.size - 1)].dp.toPx() }
    val scrollY = rememberRowScroll(targetPx)

    // ---- inactive-row dim (cards rest at alpha 0.72, 180 ms tween) ----------------------
    // Applied per ROW as a DstIn band over the card strip inside the rows layer below (which
    // is offscreen anyway for its edge masks): multiplying the layer's premultiplied pixels
    // by 0.72 is exactly a 0.72 group opacity — the same pixels as dimming every card on
    // its own, without one offscreen layer per dimmed card per frame. Read only at draw time.
    val rowDim = remember { HashMap<String, Animatable<Float, *>>() }
    rows.forEachIndexed { r, row ->
        // rows above the focused one leave completely: sliding up under the details block,
        // their white progress bars / rims otherwise flickered through the top fade
        val target = when {
            r == activeRow -> 1f
            r < activeRow -> 0f
            row.key in pending -> 1f // skeletons look like the first-load skeleton
            else -> DIM_ALPHA
        }
        key(row.key) {
            val a = rowDim.getOrPut(row.key) { Animatable(target) }
            LaunchedEffect(row.key, target) { a.animateTo(target, tween(if (target == 0f) 110 else 180)) }
        }
    }

    // ---- focus plumbing ---------------------------------------------------------------
    val navFocus = remember { FocusRequester() }
    // signed-out servers: the "sign in again" banner (top right, under the header)
    val signedOut = LocalSignedOutServers.current
    val signedOutNow by rememberUpdatedState(signedOut)
    val bannerFocus = remember { FocusRequester() }
    var rowsHaveFocus by remember { mutableStateOf(false) }
    var headerHasFocus by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<MergedTitle?>(null) }
    // Identify / Refresh / Unmatch, opened from the card menu (an overlay like the menu itself)
    val fix = rememberFixMatch()
    // Delete… (admins only): pick servers → held confirm → result
    val del = rememberDelete()
    val menuOpen = menuFor != null || fix.step != null || del.step != null
    var notice by rememberNotice()
    val favs = LocalFavorites.current

    suspend fun focusActiveRow(): Boolean {
        val key = rows.getOrNull(activeRow)?.key ?: return false
        return refocusEachFrame(20, { rowsHaveFocus }) { requester(key).requestFocus() }
    }
    // initial focus / re-focus after a refresh removed the focused card. With no rows yet the
    // nav takes focus (so Settings is reachable), but rows arriving later take it back
    // unless the user has moved there themselves.
    var navAutoFocused by remember { mutableStateOf(false) }
    LaunchedEffect(rows.isEmpty(), rows) {
        if (menuOpen) return@LaunchedEffect
        if (rows.isEmpty()) {
            if (!headerHasFocus && navFocus.requestWhenAttached()) navAutoFocused = true
        } else if (!rowsHaveFocus && (!headerHasFocus || navAutoFocused)) {
            if (focusActiveRow()) navAutoFocused = false
        }
    }

    // First composition builds only the first screen's rows; the rows composed ahead (for
    // smooth scrolling) follow a few frames later, so the first frame isn't paying for them.
    var composeAhead by remember { mutableStateOf(false) }
    LaunchedEffect(rows.isNotEmpty()) {
        if (rows.isEmpty() || composeAhead) return@LaunchedEffect
        repeat(AHEAD_AFTER_FRAMES) { withFrameNanos { } }
        composeAhead = true
    }

    // Rows below the first screen fetch their art only once it has settled (or as soon as
    // the user moves near them): the visible posters get the network + the one decoder first.
    var artWarm by remember { mutableStateOf(false) }
    LaunchedEffect(rows.isNotEmpty()) { if (rows.isNotEmpty() && !artWarm) { delay(ART_WARMUP_MS); artWarm = true } }

    val moveScope = rememberCoroutineScope()
    var moveJob by remember { mutableStateOf<Job?>(null) }
    fun moveToRow(target: Int) {
        val row = rows.getOrNull(target) ?: return
        sound.play() // before the scroll animation
        runCatching { requester(row.key).requestFocus() }
        // The row's remembered card can be off-screen (a refresh merged new titles in before
        // it), so not laid out and unfocusable: bring it into view and retry; failing that,
        // take the row's first visible card. Never leave the key swallowed.
        moveJob?.cancel()
        moveJob = moveScope.launch {
            withFrameNanos { }
            if (activeRowKey == row.key) return@launch
            val st = listStates[row.key]
            val want = indexIn(row)
            if (st != null && st.layoutInfo.visibleItemsInfo.none { it.index == want }) {
                runCatching { st.scrollToItem(want) }
            }
            if (refocusEachFrame(6, { activeRowKey == row.key }) { requester(row.key).requestFocus() }) return@launch
            if (st == null) return@launch
            val first = st.firstVisibleItemIndex.coerceIn(0, (row.items.size - 1).coerceAtLeast(0))
            indexState(row.key).intValue = first
            refocusEachFrame(6, { activeRowKey == row.key }) { requester(row.key).requestFocus() }
        }
    }

    // Stable callbacks (remembered wrappers over the latest implementation): a focus move
    // only recomposes the rows whose index / active flag changed; their cards skip.
    val rowKeyImpl by rememberUpdatedState { ev: KeyEvent, r: Int, row: HomeRow ->
        if (ev.action != KeyEvent.ACTION_DOWN) false
        else when (ev.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (r < rows.lastIndex) moveToRow(r + 1); true }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (r > 0) moveToRow(r - 1)
                // the signed-out banner sits between the rows and the top nav
                else { sound.play(); runCatching { (if (signedOutNow.isNotEmpty()) bannerFocus else navFocus).requestFocus() } }
                true
            }
            // a carousel's ends are walls: 2-D focus search would otherwise escape
            // sideways into the top nav (short rows especially)
            KeyEvent.KEYCODE_DPAD_LEFT -> indexState(row.key).intValue.coerceAtLeast(0) <= 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> indexState(row.key).intValue.coerceAtLeast(0) >= row.items.lastIndex
            // the remote's Play: the focused title plays straight away (Settings → Resume applies;
            // a show its next episode, as the card menu's Play); a collection / a Watchlist title in
            // no library opens instead (web home.ts does the same)
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                val t = row.items.getOrNull(indexState(row.key).intValue.coerceAtLeast(0))
                if (t != null && ev.repeatCount == 0 && menuFor == null) {
                    if (CardMenuRules.onAServer(t.primary)) onPlay(t.primary, Routes.POS_AUTO) else onOpenDetails(t)
                }
                true
            }
            else -> false
        }
    }
    val logoCtx = LocalContext.current
    val artwork = LocalArtwork.current
    val rowFocusImpl by rememberUpdatedState { r: Int, row: HomeRow, i: Int, t: MergedTitle ->
        val now = SystemClock.uptimeMillis()
        // previous row from the live key (not the `activeRow` of the last composition, which
        // can lag a move behind); a row without a remembered card counts as no sideways move
        val prevRow = activeRowKey?.let { k -> rowsNow.indexOfFirst { it.key == k } } ?: -1
        val prevIdx = indexState(row.key).intValue
        pendingTravel = Travel.rows(prevRow, r, prevIdx, i)
        focusGap = now - lastFocusAt
        lastFocusAt = now
        indexState(row.key).intValue = i
        // the logos of the next cards in the direction of travel load before focus gets there
        LogoPrefetch.ahead(logoCtx, artwork, density.density, row.items, i, if (prevRow == r && i < prevIdx) -1 else 1)
        activeRowKey = row.key
        vm.focusedRowKey = row.key
        vm.focusedItemByRow[row.key] = t.key
        vm.hasFocused = true
        focusedTitle = t
        CardColors.get(t.key)?.let { ambientWanted = it }
        Unit
    }
    val indexInNow by rememberUpdatedState(::indexIn)
    val idxOf = remember { { row: HomeRow -> indexInNow(row) } }
    val openDetailsNow by rememberUpdatedState(onOpenDetails)
    val onRowKey = remember { { ev: KeyEvent, r: Int, row: HomeRow -> rowKeyImpl(ev, r, row) } }
    val onRowFocus = remember { { r: Int, row: HomeRow, i: Int, t: MergedTitle -> rowFocusImpl(r, row, i, t) } }
    val onCardColor = remember { { k: String, c: Color -> if (k == focusedTitle?.key) ambientWanted = c; Unit } }
    val onCardClick = remember { { t: MergedTitle -> openDetailsNow(t) } }
    val onCardLongPress = remember { { t: MergedTitle -> menuFor = t } }
    val onPendingFocus = remember { { row: HomeRow -> activeRowKey = row.key; vm.focusedRowKey = row.key } }

    BackHandler(enabled = menuFor != null) { menuFor = null }
    LaunchedEffect(menuOpen) { if (!menuOpen && vm.hasFocused) focusActiveRow() }

    // Focus entering Home from nowhere (a D-pad press that beats the restore after Back)
    // goes to the active row's card, never to the top nav.
    // Only a row whose focus target is attached: a loading row's placeholder, or a loaded
    // row's current card once its LazyRow has laid it out. Right after a row's cards arrive
    // (its focused placeholder just left) the card isn't composed yet — handing Compose that
    // unattached requester crashed the app ("FocusRequester is not initialized"); cancel
    // instead, and the rows-changed effect below focuses the card a frame later.
    val enterRow by rememberUpdatedState(rows.getOrNull(activeRow))
    // the nav's callbacks are the same instances on every recomposition (they read the latest
    // row through updated state): an up / down move no longer recomposes the whole top nav
    val navSelectImpl by rememberUpdatedState { tab: NavTab ->
        when (tab) {
            NavTab.HOME -> moveToRow(activeRow)
            NavTab.SETTINGS -> onOpenSettings()
            else -> onOpenTab(tab)
        }
    }
    val navDownImpl by rememberUpdatedState { moveToRow(activeRow) }
    val onNavSelect = remember { { tab: NavTab -> navSelectImpl(tab) } }
    val onNavDown = remember { { navDownImpl() } }
    val onNavFocused = remember { { if (NavInput.isUserMove()) navAutoFocused = false } }
    val pendingNow by rememberUpdatedState(pending)
    fun focusReady(row: HomeRow): Boolean {
        if (row.key in pendingNow) return true
        val st = listStates[row.key] ?: return false
        val want = indexIn(row)
        return st.layoutInfo.visibleItemsInfo.any { it.index == want }
    }
    Box(
        Modifier
            .fillMaxSize()
            .focusProperties {
                enter = {
                    val row = enterRow
                    when {
                        row == null -> FocusRequester.Default
                        focusReady(row) -> requester(row.key)
                        else -> FocusRequester.Cancel
                    }
                }
            }
            .focusGroup(),
    ) {
        Deferred { AmbientGlow(ambient, Modifier.fillMaxSize()) }
        // the focused title's fanart, top right behind the details block (TitleBackdrop.kt),
        // sliding with the move like the details; reads the focus inside its own flow: a focus
        // move doesn't recompose Home
        TitleBackdrop({ focusedTitle }, Modifier.align(Alignment.TopEnd).size(BACKDROP_W, BACKDROP_H), travel = { pendingTravel })

        HeaderLogo()
        Box(Modifier.fillMaxWidth().onFocusChanged { headerHasFocus = it.hasFocus }) {
            TopNav(
                active = NavTab.HOME,
                firstFocus = navFocus,
                onSelect = onNavSelect,
                onDown = onNavDown,
                onFocused = onNavFocused,
            )
        }

        SignedOutBanner(
            signedOut,
            onSignIn = { vm.requestSignIn(it.kind); onOpenSettings() },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 58.dp, end = Grid.HeaderSide),
            buttonModifier = Modifier.focusRequester(bannerFocus),
            onUp = { sound.play(); runCatching { navFocus.requestFocus() }; true },
            onDown = { moveToRow(activeRow); true },
        )

        val emptyLoading = ui.loading && rows.all { it.key in pending }
        val offline = ui.offline
        Deferred {
            DetailsBlock(
                title = shownTitle,
                travel = shownTravel,
                modifier = Modifier.padding(start = Grid.EdgeX, top = 68.dp).width(600.dp),
                placeholder = { EmptyDetails(loading = emptyLoading, offline = offline) },
            )
        }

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
                    // (left 36 dp, top 20 dp, bottom 40 dp) — a fraction of a full-area pass.
                    val dp = density.density
                    val leftW = 36f * dp
                    val topH = ROW_ANCHOR.value * dp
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
                    val bandTop = (ROW_ANCHOR + DIM_BAND_TOP).toPx()
                    val bandInset = DIM_BAND_TOP.toPx()
                    onDrawWithContent {
                        drawContent()
                        // inactive rows' card strips (below each heading) × their dim alpha
                        val y0 = scrollY.value
                        val rt = topsNow
                        for (r in rowsNow.indices) {
                            if (r + 1 >= rt.size) break
                            val a = rowDim[rowsNow[r].key]?.value ?: continue
                            if (a >= 0.999f) continue
                            val top = bandTop + rt[r] * dp - y0
                            val bandH = (rt[r + 1] - rt[r]) * dp - bandInset
                            if (top > size.height || top + bandH < 0f) continue
                            drawRect(
                                Color.Black.copy(alpha = a),
                                topLeft = Offset(0f, top),
                                size = Size(size.width, bandH),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                        drawRect(left, size = leftSize, blendMode = BlendMode.DstIn)
                        drawRect(top, size = topSize, blendMode = BlendMode.DstIn)
                        drawRect(bottom, topLeft = botAt, size = botSize, blendMode = BlendMode.DstIn)
                    }
                }
                .onFocusChanged { rowsHaveFocus = it.hasFocus },
        ) {
            // first load: skeleton rows at the real rows' places, fading out over them
            // (until the per-row skeletons take over at the same places)
            if (pending.isEmpty()) SkeletonFade(visible = skeletonVisible(ui.loading, rows.isNotEmpty())) {
                HomeSkeletonRows(prefs.display.cardArt)
            }
            // compose the rows around the focused one ahead of time (a row composing at the
            // moment it scrolls in costs a frame); far-away rows are fully masked anyway.
            // The window is a plain list emitted by one loop with no conditional skips between
            // keyed groups (a skip made Compose rebuild every row when the window moved —
            // focused card included — and focus fell to the nav).
            val window = rows.indices.filter { r -> composedNow(r, activeRow, composeAhead, above = 3, below = 4) }
            window.forEach { r ->
                val row = rows[r]
                key(row.key) {
                    val enter = remember { row.key !in vm.revealedRows }
                    LaunchedEffect(Unit) { vm.revealedRows += row.key }
                    val loading = row.key in pending
                    // a row still loading holds focus (Up / Down work as usual) until its
                    // cards arrive; then focus lands on its first card
                    if (loading) PendingRowFocus(row, r, tops[r].dp, (tops[r + 1] - tops[r]).dp, requester(row.key), scrollY, onRowKey, onPendingFocus)
                    SkeletonFade(visible = loading) { PendingRowSkeleton(row, r, tops[r].dp, scrollY) }
                    if (!loading) HomeRowItem(
                        row = row,
                        r = r,
                        top = tops[r].dp,
                        height = (tops[r + 1] - tops[r]).dp,
                        idxOf = idxOf,
                        active = r == activeRow,
                        loadArt = artLoadsNow(r, activeRow, artWarm),
                        // initial list position only (not observed: moves must not recompose Home)
                        state = listStates.getOrPut(row.key) {
                            LazyListState(firstVisibleItemIndex = Snapshot.withoutReadObservation { indexIn(row) })
                        },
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

        Notice(notice)

        menuFor?.let { t ->
            val item = t.primary
            val canWrite = HomeViewModel.key(item.server) in ui.writable
            val entries = CardMenuRules.entries(item, MenuPlace.HOME, canWrite, canFix = fix.canFix(t), canDelete = del.canDelete(t), favorite = favs.state(t))
            val options = menuOptions(entries) { id ->
                menuFor = null
                when (id) {
                    MenuId.RESUME -> onPlay(item, item.resumePositionMs)
                    MenuId.PLAY, MenuId.START -> onPlay(item, 0L)
                    MenuId.DETAILS, MenuId.OPEN -> onOpenDetails(t)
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

/**
 * Settings → Display "Card artwork" (library rows as posters or landscape thumbs) and
 * Settings → Home "Hide watched titles in library rows". Continue Watching / Up Next keep
 * their landscape cards and always show their items.
 */
@Composable
private fun displayRows(rows: List<HomeRow>, art: CardArt, hideWatched: Boolean, pending: Set<String>): List<HomeRow> =
    remember(rows, art, hideWatched, pending) {
        rows.mapNotNull { r ->
            val library = r.kind != HomeRowKind.CONTINUE_WATCHING && r.kind != HomeRowKind.UP_NEXT
            if (!library) return@mapNotNull r
            if (r.key in pending) return@mapNotNull if (art == CardArt.LANDSCAPE) r.copy(style = CardStyle.LANDSCAPE) else r
            val items = if (hideWatched) r.items.filter { !it.primary.played } else r.items
            val style = if (art == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else r.style
            if (items.isEmpty()) null else if (items === r.items && style == r.style) r else r.copy(style = style, items = items)
        }
    }

/** A child recomposition scope: state read inside [content] recomposes only this. */
@Composable
private fun Deferred(content: @Composable () -> Unit) = content()

/** Details block before any card is focused: greeting + status (LumenTV `Feature` empty state). */
@Composable
private fun EmptyDetails(loading: Boolean, offline: Boolean) {
    if (loading) { DetailsSkeleton(); return }
    Column {
        Txt(greeting(), LumenType.HeroTitle.copy(fontSize = 32.sp), Modifier.padding(top = 18.dp))
        val hint = when {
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

/**
 * Skeleton of Home's first three rows: Continue Watching + Up Next (landscape thumbs, the
 * default first two rows), then a library row (posters, or thumbs with Settings → Display →
 * Card artwork = landscape), at CARD_HEIGHT.
 */
@Composable
private fun HomeSkeletonRows(art: CardArt) {
    val styles = List(3) { r -> if (r <= 1 || art == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else CardStyle.PORTRAIT }
    val scale = cardScale()
    val tops = remember(art, scale) { rowTops(styles, scale) }
    styles.forEachIndexed { r, style ->
        val landscape = style == CardStyle.LANDSCAPE
        val h = cardHeight(style, scale)
        SkeletonRail(
            headingW = if (r == 0) 128.dp else 96.dp,
            cardW = if (landscape) h * (16f / 9f) else h * (2f / 3f),
            cardH = h,
            count = if (landscape) 5 else 12,
            startX = Grid.EdgeX,
            // RowHeading sits at the row top; Rail's cards 24 dp below (8 + 16 padding)
            modifier = Modifier.offset(y = ROW_ANCHOR + tops[r].dp),
        )
    }
}

/**
 * A row still loading: focusable at the row's place (so moving onto it works like any row,
 * Up / Down included) until its cards arrive.
 */
@Composable
private fun PendingRowFocus(
    row: HomeRow,
    r: Int,
    top: Dp,
    height: Dp,
    requester: FocusRequester,
    scrollY: Animatable<Float, *>,
    onKey: (KeyEvent, Int, HomeRow) -> Boolean,
    onFocused: (HomeRow) -> Unit,
) {
    Box(
        Modifier
            .offset(y = ROW_ANCHOR + top)
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { translationY = -scrollY.value }
            .onPreviewKeyEvent { e -> onKey(e.nativeKeyEvent, r, row) }
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused(row) }
            .focusable(),
    )
}

/** A loading row's skeleton: exactly HomeSkeletonRows' rail, at the row's own height. */
@Composable
private fun PendingRowSkeleton(row: HomeRow, r: Int, top: Dp, scrollY: Animatable<Float, *>) {
    val landscape = row.style == CardStyle.LANDSCAPE
    val h = cardHeight(row.style, cardScale())
    SkeletonRail(
        headingW = if (r == 0) 128.dp else 96.dp,
        cardW = if (landscape) h * (16f / 9f) else h * (2f / 3f),
        cardH = h,
        count = if (landscape) 5 else 12,
        startX = Grid.EdgeX,
        modifier = Modifier.offset(y = ROW_ANCHOR + top).graphicsLayer { translationY = -scrollY.value },
    )
}

/** One Home row (heading + carousel) in its own recomposition scope. */
@Composable
private fun HomeRowItem(
    row: HomeRow,
    r: Int,
    /** The row's top below the anchor line and its height (poster rows are taller). */
    top: Dp,
    height: Dp,
    /** Reads the row's focused index inside this row's own scope. */
    idxOf: (HomeRow) -> Int,
    active: Boolean,
    loadArt: Boolean,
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
            .offset(y = ROW_ANCHOR + top)
            .fillMaxWidth()
            .height(height)
            .graphicsLayer { translationY = -scrollY.value }
            .onPreviewKeyEvent { e -> onKey(e.nativeKeyEvent, r, row) },
    ) {
        RowHeading(row.title, row.subtitle, active)
        Rail(
            row = row,
            state = state,
            focusedIndex = idxOf(row),
            active = active,
            rowFocus = requester,
            restoreKey = restoreKey,
            enterAnim = enter,
            dimInactive = false, // dimmed per row by the rows layer (see rowDim)
            loadArt = loadArt,
            // cards start a clear gap (plus the zoom's growth) under the heading
            modifier = Modifier.padding(top = railTopPadding(cardHeight(row.style, cardScale()))),
            onFocusIndex = { i, t -> onFocusIndex(r, row, i, t) },
            onColor = onColor,
            onClick = onClick,
            onLongPress = onLongPress,
        )
    }
}
