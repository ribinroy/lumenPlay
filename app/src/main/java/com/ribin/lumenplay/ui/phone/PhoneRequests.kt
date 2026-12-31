package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.requests.MyRequest
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.core.requests.RequestTitle
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.requests.CANCEL
import com.ribin.lumenplay.ui.requests.RequestTitleUi
import com.ribin.lumenplay.ui.requests.RequestTitleViewModel
import com.ribin.lumenplay.ui.requests.RequestsViewModel
import com.ribin.lumenplay.ui.requests.emptyText
import com.ribin.lumenplay.ui.requests.requestLabel
import com.ribin.lumenplay.ui.requests.requestOptions
import com.ribin.lumenplay.ui.requests.requestSub
import com.ribin.lumenplay.ui.requests.stateColor
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import kotlinx.coroutines.delay

/** A title from the request server on phones: Details' layout with Request in Play's place (TV: RequestTitleScreen). */
@Composable
fun PhoneRequestTitle(vm: RequestTitleViewModel, onOpenOwned: (MergedTitle) -> Unit, onOpenRequests: () -> Unit) {
    val ui by vm.state.collectAsState()
    val notice by vm.notice.collectAsState()
    LaunchedEffect(notice) { if (notice != null) { delay(4500); vm.notice.value = null } }
    var picking by remember { mutableStateOf<Boolean?>(null) }
    val dims = rememberDims()
    val item = ui.item
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                if (item == null) {
                    if (ui.loading) Spinner(Modifier.align(Alignment.Center), size = 28.dp)
                    else Txt(ui.error ?: "Couldn't load this title", PT.Body, Modifier.align(Alignment.Center))
                } else {
                    if (dims.landscape) Box(Modifier.align(Alignment.TopEnd).fillMaxHeight().fillMaxWidth(0.62f)) {
                        PhoneArt(item, item.backdrop ?: item.poster, 960.dp, 540.dp, Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to LumenColors.Bg, 0.45f to Color(0x8005070D), 1f to Color.Transparent)))
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to LumenColors.Bg)))
                    }
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                        item(key = "top") {
                            if (dims.landscape) Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = 56.dp)) { RequestHead(item, ui.title, dims) }
                            else Box {
                                Box(Modifier.fillMaxWidth().height(dims.backdropH)) {
                                    PhoneArt(item, item.backdrop ?: item.poster, 960.dp, 540.dp, Modifier.fillMaxSize())
                                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x8005070D), 0.25f to Color.Transparent, 0.6f to Color(0x6605070D), 1f to LumenColors.Bg)))
                                }
                                Box(Modifier.padding(top = dims.backdropH * 0.62f)) { RequestHead(item, ui.title, dims) }
                            }
                        }
                        item(key = "actions") { RequestActions(ui, dims, vm, onOpenOwned, onOpenRequests) { picking = it } }
                        if (item.people.isNotEmpty()) item(key = "cast") { Cast(item.people, item, dims) {} }
                        item(key = "bottom") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
                    }
                }
            }
            PhoneHeaderTabs()
            PhoneSeasonSheet(ui, picking, onClose = { picking = null }) { seasons, is4k -> picking = null; vm.request(seasons, is4k) }
            PhoneNotice(notice)
        }
    }
}

@Composable
private fun RequestHead(item: MediaItem, t: RequestTitle?, dims: Dims) {
    Column {
        Head(com.ribin.lumenplay.ui.details.DetailsUiState(versions = listOf(item)), item, dims)
        if (t == null) return@Column
        Column(Modifier.padding(horizontal = dims.gutter).widthIn(max = 560.dp)) {
            for ((label, s) in listOf("" to t.state, "4K: " to t.state4k)) {
                val text = RequestRules.label(s) ?: continue
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(stateColor(s), CircleShape))
                    Txt(label + text, PT.Button.copy(color = LumenColors.Text), Modifier.padding(start = 9.dp))
                }
                RequestRules.explain(s)?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(start = 17.dp, top = 2.dp), maxLines = 2) }
            }
            if (t.state == RequestState.NONE && t.state4k == RequestState.NONE) {
                Txt(RequestRules.NOT_IN_LIBRARY, PT.Button.copy(color = LumenColors.Muted), Modifier.padding(top = 12.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequestActions(
    ui: RequestTitleUi, dims: Dims, vm: RequestTitleViewModel,
    onOpenOwned: (MergedTitle) -> Unit, onOpenRequests: () -> Unit, onPick: (Boolean) -> Unit,
) {
    val t = ui.title
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) { if (armed) { delay(4000); armed = false } }
    FlowRow(
        Modifier.padding(horizontal = dims.gutter).padding(top = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ui.owned?.let { own -> PillBtn("Open in library", primary = true) { onOpenOwned(own) } }
        if (t != null) for (is4k in listOf(false, true)) if (ui.offers(is4k)) {
            PillBtn(requestLabel(t, is4k, ui.busy), primary = !is4k && ui.owned == null, enabled = !ui.busy) {
                if (t.ref.isTv) onPick(is4k) else vm.request(emptyList(), is4k)
            }
        }
        PillBtn("My requests", onClick = onOpenRequests)
        ui.cancellable?.let { id ->
            PillBtn(if (armed) "Tap again to cancel" else "Cancel request", enabled = !ui.busy) { if (armed) { armed = false; vm.cancel(id) } else armed = true }
        }
        if (t == null && !ui.loading) PillBtn("Try again") { vm.load() }
    }
    (ui.error?.takeIf { t == null } ?: ui.hint)?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(horizontal = dims.gutter).padding(top = 12.dp), maxLines = 3) }
}

/** The TV's season sheet for touch: "All seasons", each season with its state, Cancel | Request. */
@Composable
private fun PhoneSeasonSheet(ui: RequestTitleUi, is4k: Boolean?, onClose: () -> Unit, onRequest: (List<Int>, Boolean) -> Unit) {
    val t = ui.title ?: return
    val quality = remember { mutableStateOf(false) }
    if (is4k != null) quality.value = is4k // (kept while the sheet slides away)
    val q = quality.value
    val partial = ui.connection?.info?.partialRequests != false
    val open = remember(t, q) { RequestRules.openSeasons(t, q).map { it.number } }
    var picked by remember(is4k != null, open) { mutableStateOf(if (partial) emptySet() else open.toSet()) }
    PhoneSheet(is4k != null, if (q) "Request in 4K" else "Request seasons", onClose) {
        Txt(
            if (partial) "${t.item.title}. The server may start downloading them." else "${t.item.title}. This server takes everything that's missing at once.",
            PT.Body, Modifier.padding(bottom = 6.dp), maxLines = 3,
        )
        @Composable
        fun row(name: String, sub: String?, on: Boolean?, state: String?, tap: () -> Unit) {
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().press(0.98f, enabled = on != null && partial, onClick = tap).glass(12.dp, base = LumenColors.Glass).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Txt(name, PT.Button.copy(color = if (on != null) LumenColors.Text else LumenColors.Muted, fontWeight = FontWeight.SemiBold))
                    sub?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted)) }
                }
                if (on != null) BigToggle(on, partial) else state?.let { Txt(it, PT.Small.copy(color = LumenColors.Muted)) }
            }
        }
        row("All seasons", if (open.size == t.seasons.size) null else "All that aren't there or requested yet", picked.containsAll(open), null) { picked = RequestRules.pick(picked, open, null) }
        t.seasons.forEach { s ->
            val can = s.number in open
            row(
                s.name, listOfNotNull(if (s.episodes == 1) "1 episode" else "${s.episodes} episodes", s.year?.toString()).joinToString(" · "),
                if (can) s.number in picked else null, RequestRules.label(s.stateOf(q)),
            ) { picked = RequestRules.pick(picked, open, s.number) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PillBtn("Cancel", Modifier.weight(1f), onClick = onClose)
            PillBtn(RequestRules.pickLabel(picked, open), Modifier.weight(1.6f), primary = true, enabled = picked.isNotEmpty() && is4k != null) { onRequest(picked.sorted(), q) }
        }
    }
}

/** "My requests" on phones: tap opens the title, or offers to cancel where that is allowed. */
@Composable
fun PhoneRequests(vm: RequestsViewModel, onOpen: (MediaItem) -> Unit) {
    val ui by vm.state.collectAsState()
    val notice by vm.notice.collectAsState()
    LaunchedEffect(notice) { if (notice != null) { delay(4500); vm.notice.value = null } }
    var chosen by remember { mutableStateOf<MyRequest?>(null) }
    val dims = rememberDims()
    val amb = rememberBackdrop()
    val page = rememberBackdrop()
    Box(Modifier.fillMaxSize().background(LumenColors.Bg)) {
        CompositionLocalProvider(LocalPageBackdrop provides amb, LocalScreenBackdrop provides page) {
            Box(Modifier.fillMaxSize().backdropSource(page)) {
                PhoneAmbient(LumenColors.DefaultAmbient, Modifier.backdropSource(amb))
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = dims.gutter, end = dims.gutter, bottom = 24.dp)) {
                    item(key = "head") {
                        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(top = TOP_BAR_H, bottom = 8.dp)) {
                            Txt("My requests", PT.H2)
                            Txt(listOfNotNull(ui.name?.let { "On $it" }, ui.quotas).joinToString(" · "), PT.HeroMeta, Modifier.padding(top = 4.dp), maxLines = 3)
                            if (ui.requests.isEmpty()) {
                                val (a, b) = emptyText(ui)
                                Txt(a, PT.RowHead, Modifier.padding(top = 26.dp))
                                b?.let { Txt(it, PT.Body, Modifier.padding(top = 6.dp), maxLines = 3) }
                            }
                        }
                    }
                    items(ui.requests, key = { it.id }) { r ->
                        Row(
                            Modifier.padding(top = 10.dp).widthIn(max = 720.dp).fillMaxWidth().press(0.985f) { if (r.cancellable) chosen = r else onOpen(r.item) }
                                .glass(14.dp, base = LumenColors.Glass).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PhoneArt(r.item, r.item.poster, 46.dp, 69.dp, Modifier.size(46.dp, 69.dp).clip(RoundedCornerShape(8.dp)))
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Txt(r.item.title, PT.Button.copy(color = LumenColors.Text, fontWeight = FontWeight.SemiBold), maxLines = 2)
                                Txt(requestSub(r), PT.Small.copy(color = LumenColors.Muted), Modifier.padding(top = 2.dp), maxLines = 2)
                                Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(7.dp).background(stateColor(r.state), CircleShape))
                                    Txt(RequestRules.label(r.state) ?: "Removed", PT.Small.copy(color = LumenColors.Text2), Modifier.padding(start = 7.dp))
                                }
                            }
                        }
                    }
                    item(key = "bottom") { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
                }
            }
            PhoneHeaderTabs()
            RequestMenu(chosen, onClose = { chosen = null }) { r, id -> if (id == CANCEL) vm.cancel(r) else onOpen(r.item) }
            PhoneNotice(notice)
        }
    }
}

@Composable
private fun RequestMenu(chosen: MyRequest?, onClose: () -> Unit, onPick: (MyRequest, String) -> Unit) {
    val last = remember { mutableStateOf(chosen) }
    if (chosen != null) last.value = chosen
    PhoneSheet(chosen != null, last.value?.item?.title.orEmpty(), onClose) {
        last.value?.let { r ->
            requestOptions().forEach { o -> SheetOption(o.label, o.sub, selected = false) { onClose(); onPick(r, o.id) } }
        }
    }
}
