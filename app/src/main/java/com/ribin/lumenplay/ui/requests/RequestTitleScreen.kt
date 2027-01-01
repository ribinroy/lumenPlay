package com.ribin.lumenplay.ui.requests

import com.ribin.lumenplay.ui.music.barRoom
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestTitle
import com.ribin.lumenplay.ui.components.ButtonIcon
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderTabs
import com.ribin.lumenplay.ui.components.LumenButton
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.details.Backdrop
import com.ribin.lumenplay.ui.details.Cast
import com.ribin.lumenplay.ui.details.Meta
import com.ribin.lumenplay.ui.details.ScrimBottom
import com.ribin.lumenplay.ui.details.ScrimLeft
import com.ribin.lumenplay.ui.details.TitleBlock
import com.ribin.lumenplay.ui.details.onlyIfNeeded
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.PillButton
import com.ribin.lumenplay.ui.settings.RowText
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.SideSheet
import com.ribin.lumenplay.ui.settings.Toggle
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * A title from the request server, in Details' look: backdrop, title, meta, overview, where a
 * request for it stands, the buttons (Request · Request in 4K · Open in library · My requests ·
 * Cancel request) and the cast. A movie is asked for with one press; a show asks which seasons.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun RequestTitleScreen(vm: RequestTitleViewModel, onOpenOwned: (MergedTitle) -> Unit, onOpenRequests: () -> Unit) {
    val ui by vm.state.collectAsState()
    val notice by vm.notice.collectAsState()
    LaunchedEffect(notice) { if (notice != null) { delay(4500); vm.notice.value = null } }
    val light = LocalLightweight.current
    val primary = remember { FocusRequester() }
    val mine = remember { FocusRequester() }
    /** The season sheet is open: false = HD, true = 4K. */
    var picking by remember { mutableStateOf<Boolean?>(null) }
    var sheetCancelled by remember { mutableStateOf(false) }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) { enter.animateTo(1f, tween(if (light) 150 else 260, easing = Motion.EaseOut)) }
    var buttonsFocused by remember { mutableStateOf(false) }
    val crossfading = remember { mutableStateOf(false) }
    val item = ui.item

    Box(Modifier.fillMaxSize()) {
        if (LocalAppSettings.current.display.backdrops) Backdrop(item, crossfading, Modifier.fillMaxSize().graphicsLayer { alpha = enter.value })
        Box(Modifier.fillMaxSize().background(ScrimLeft))
        Box(Modifier.fillMaxSize().background(ScrimBottom))
        HeaderLogo()
        HeaderTabs(downTo = primary)
        val density = LocalDensity.current
        val rowsSpec = LocalBringIntoViewSpec.current
        val foot = 24.dp + barRoom()
        val spec = remember(density, foot) { with(density) { onlyIfNeeded(top = 76.dp.toPx(), bottom = foot.toPx()) } }
        if (item == null) {
            Txt(if (ui.loading) "Loading…" else ui.error ?: "Couldn't load this title", LumenType.Meta, Modifier.align(Alignment.Center))
        } else CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            Column(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = 0.4f + 0.6f * enter.value; translationY = (1f - enter.value) * 16.dp.toPx() }
                    .verticalScroll(rememberScrollState())
                    .padding(top = 66.dp, bottom = foot),
            ) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides rowsSpec) {
                    Column(Modifier.padding(start = Grid.EdgeX).widthIn(max = 480.dp)) {
                        TitleBlock(item, listOf(item))
                        Meta(item, emptyList(), Modifier.padding(top = 12.dp))
                        item.overview?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            Txt(it, LumenType.style(12.sp, FontWeight.Medium, Color(0xDBD6DCE6), lineHeight = 18.6.sp), Modifier.padding(top = 8.dp).widthIn(max = 450.dp), maxLines = 3)
                        }
                        ui.title?.let { t -> States(t) }
                    }
                    // fixed order; Left / Right stay in the row
                    Row(
                        Modifier.padding(start = Grid.EdgeX, top = 18.dp)
                            .onFocusChanged { buttonsFocused = it.hasFocus }
                            .focusProperties { exit = { d -> if (d == FocusDirection.Left || d == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default } }
                            .focusGroup(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        var first = true
                        fun Modifier.lead() = if (first) { first = false; focusRequester(primary) } else this
                        val t = ui.title
                        ui.owned?.let { own -> LumenButton("Open in library", ButtonIcon.PLAY, Modifier.lead(), maxGrow = 4.dp) { onOpenOwned(own) } }
                        if (t != null) for (is4k in listOf(false, true)) if (ui.offers(is4k)) {
                            LumenButton(requestLabel(t, is4k, ui.busy), null, Modifier.lead(), maxGrow = 4.dp) {
                                if (!ui.busy) { if (t.ref.isTv) picking = is4k else vm.request(emptyList(), is4k) }
                            }
                        }
                        LumenButton("My requests", null, Modifier.lead().focusRequester(mine), maxGrow = 4.dp, onClick = onOpenRequests)
                        ui.cancellable?.let { id -> CancelButton(ui.busy) { vm.cancel(id) } }
                        if (t == null && !ui.loading) LumenButton("Try again", ButtonIcon.RESTART, maxGrow = 4.dp) { vm.load() }
                    }
                    (ui.error?.takeIf { ui.title == null } ?: ui.hint)?.let { Txt(it, LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.padding(start = Grid.EdgeX, top = 11.dp)) }
                    val cast = item.people.take(16)
                    if (cast.isNotEmpty()) Cast(item, cast, null, remember { FocusRequester() }, { _, _ -> }, Modifier.padding(top = 18.dp))
                }
            }
        }
        Notice(notice)
        val t = ui.title
        val q = picking
        if (t != null && q != null) SeasonSheet(t, q, ui.connection?.info?.partialRequests != false, onClose = { sheetCancelled = true; picking = null }) { seasons -> picking = null; vm.request(seasons, q) }
    }
    BackHandler(enabled = picking != null) { sheetCancelled = true; picking = null }

    // focus: the first button once the page knows them; a button that went away (requested,
    // cancelled) hands it to "My requests" — never to "Cancel request", a second press would undo
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(ui.title != null, item != null, ui.loading) {
        if (item == null || placed) return@LaunchedEffect
        if (ui.title != null || !ui.loading) placed = true
        primary.requestWhenAttached()
    }
    LaunchedEffect(ui.title, ui.busy, picking) {
        if (!placed || picking != null) return@LaunchedEffect
        delay(60)
        if (sheetCancelled) { sheetCancelled = false; primary.requestWhenAttached() }
        else if (!buttonsFocused) mine.requestWhenAttached()
    }
}

/** "Request", "Request seasons", "Request in 4K". */
internal fun requestLabel(t: RequestTitle, is4k: Boolean, busy: Boolean): String = when {
    busy -> "One moment…"
    is4k -> "Request in 4K"
    t.ref.isTv && t.seasons.any { !RequestRules.open(it.stateOf(false)) } -> "Request more seasons"
    t.ref.isTv -> "Request seasons"
    else -> "Request"
}

/** Cancelling asks for a second press. */
@Composable
private fun CancelButton(busy: Boolean, onCancel: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { delay(4000); armed = false } }
    LumenButton(if (armed) "Press again to cancel" else "Cancel request", null, maxGrow = 4.dp) {
        if (!busy) { if (armed) { armed = false; onCancel() } else armed = true }
    }
}

/** ● Requested  Waiting for the server's admin to approve it. (and the 4K one, if it has its own) */
@Composable
private fun States(t: RequestTitle) {
    for ((label, s) in listOf("" to t.state, "4K: " to t.state4k)) {
        val text = RequestRules.label(s) ?: continue
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(stateColor(s), CircleShape))
            Txt(label + text, LumenType.style(12.sp, FontWeight.ExtraBold, LumenColors.Text), Modifier.padding(start = 8.dp))
            RequestRules.explain(s)?.let { Txt(it, LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.padding(start = 9.dp)) }
        }
    }
    if (t.state == RequestState.NONE && t.state4k == RequestState.NONE) {
        Txt(RequestRules.NOT_IN_LIBRARY, LumenType.style(12.sp, FontWeight.Bold, LumenColors.Muted), Modifier.padding(top = 10.dp))
    }
}

/**
 * Which seasons? "All seasons" first, then each with its state; nothing is sent until the button
 * is pressed. A server that only takes whole shows ([partial] false) has everything missing ticked.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun BoxScope.SeasonSheet(t: RequestTitle, is4k: Boolean, partial: Boolean, onClose: () -> Unit, onRequest: (List<Int>) -> Unit) {
    val open = remember(t, is4k) { RequestRules.openSeasons(t, is4k).map { it.number } }
    var picked by remember { mutableStateOf(if (partial) emptySet() else open.toSet()) }
    val firstRow = remember { FocusRequester() }
    val send = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstRow.requestWhenAttached() }
    SideSheet(
        if (is4k) "Request in 4K" else "Request seasons",
        if (partial) "${t.item.title}. The server may start downloading them." else "${t.item.title}. This server takes everything that's missing at once.",
        onClose, width = 380.dp,
    ) {
        Column(Modifier.focusGroup()) {
            Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("Cancel", onClick = onClose)
                PillButton(RequestRules.pickLabel(picked, open), Modifier.focusRequester(send), primary = picked.isNotEmpty()) {
                    if (picked.isNotEmpty()) onRequest(picked.sorted())
                }
            }
            LazyColumn(
                Modifier.fillMaxWidth().focusProperties { exit = { d -> if (d == FocusDirection.Up || d == FocusDirection.Right) send else FocusRequester.Default } }.focusGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp),
            ) {
                item(key = "all") {
                    GlassRow(Modifier.focusRequester(firstRow), minHeight = 40.dp, onClick = { if (partial) picked = RequestRules.pick(picked, open, null) }) {
                        RowText("All seasons", if (open.size == t.seasons.size) null else "All that aren't there or requested yet")
                        Toggle(picked.containsAll(open), partial)
                    }
                }
                items(t.seasons, key = { it.number }) { s ->
                    val can = s.number in open
                    GlassRow(minHeight = 40.dp, onClick = { if (can && partial) picked = RequestRules.pick(picked, open, s.number) }) {
                        RowText(s.name, listOfNotNull(if (s.episodes == 1) "1 episode" else "${s.episodes} episodes", s.year?.toString()).joinToString(" · "), enabled = can)
                        if (can) Toggle(s.number in picked, partial)
                        else Txt(RequestRules.label(s.stateOf(is4k)).orEmpty(), SK.Value.copy(color = LumenColors.Muted))
                    }
                }
            }
        }
    }
}
