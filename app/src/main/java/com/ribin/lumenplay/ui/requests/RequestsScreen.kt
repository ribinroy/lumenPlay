package com.ribin.lumenplay.ui.requests

import com.ribin.lumenplay.ui.components.NoArtBrush
import com.ribin.lumenplay.ui.music.barRoom
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.RequestState
import com.ribin.lumenplay.core.requests.MyRequest
import com.ribin.lumenplay.core.requests.RequestRules
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderTabs
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.Notice
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.OptionSheet
import com.ribin.lumenplay.ui.settings.RowText
import com.ribin.lumenplay.ui.settings.SheetOption
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import kotlinx.coroutines.delay

/** "My requests": each with its state, newest first. OK opens the title, or offers to cancel. */
@Composable
fun RequestsScreen(vm: RequestsViewModel, onOpen: (MediaItem) -> Unit) {
    val ui by vm.state.collectAsState()
    val notice by vm.notice.collectAsState()
    LaunchedEffect(notice) { if (notice != null) { delay(4500); vm.notice.value = null } }
    var chosen by remember { mutableStateOf<MyRequest?>(null) }
    val focus = remember { FocusRequester() }
    val target = ui.requests.firstOrNull { it.id == vm.focusedId } ?: ui.requests.firstOrNull()
    Box(Modifier.fillMaxSize()) {
        AmbientGlow(LumenColors.DefaultAmbient, Modifier.fillMaxSize())
        HeaderLogo()
        HeaderTabs(downTo = focus.takeIf { ui.requests.isNotEmpty() })
        Txt("My requests", LumenType.HeroTitle, Modifier.offset(Grid.EdgeX, 66.dp))
        Txt(listOfNotNull(ui.name?.let { "On $it" }, ui.quotas).joinToString(" · "), LumenType.Meta, Modifier.offset(Grid.EdgeX, 106.dp))
        if (ui.requests.isEmpty()) {
            val (a, b) = emptyText(ui)
            Txt(a, LumenType.style(16.sp, FontWeight.ExtraBold, LumenColors.Text), Modifier.offset(Grid.EdgeX, 150.dp))
            b?.let { Txt(it, LumenType.Meta, Modifier.offset(Grid.EdgeX, 176.dp)) }
        }
        LazyColumn(
            Modifier.padding(start = Grid.EdgeX - 6.dp, top = 134.dp).width(700.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 6.dp, end = 6.dp, top = 4.dp, bottom = 40.dp + barRoom()),
        ) {
            items(ui.requests, key = { it.id }) { r ->
                GlassRow(
                    if (r.id == target?.id) Modifier.focusRequester(focus) else Modifier, minHeight = 64.dp,
                    onFocus = { if (it) vm.focusedId = r.id },
                    onClick = { if (r.cancellable) chosen = r else onOpen(r.item) },
                ) {
                    Poster(r.item)
                    Row(Modifier.weight(1f).padding(start = 14.dp)) { RowText(r.item.title, requestSub(r)) }
                    StatePill(r.state)
                }
            }
        }
        Notice(notice)
        chosen?.let { r ->
            OptionSheet(r.item.title, requestSub(r), requestOptions(), emptyList(), onPick = { if (it == CANCEL) vm.cancel(r) else onOpen(r.item) }, onClose = { chosen = null })
        }
    }
    BackHandler(enabled = chosen != null) { chosen = null }
    LaunchedEffect(target?.id, chosen == null) { if (target != null && chosen == null) focus.requestWhenAttached() }
}

internal const val CANCEL = "cancel"
internal fun requestOptions() = listOf(SheetOption("open", "Open"), SheetOption(CANCEL, "Cancel request", "The server forgets this request."))

internal fun emptyText(ui: RequestsUi): Pair<String, String?> = when {
    ui.error != null -> "Couldn't load your requests" to ui.error
    ui.loading -> "Loading your requests…" to null
    else -> "No requests yet" to "Search for a title you don't have and choose Request."
}

@Composable
private fun Poster(item: MediaItem) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val (w, h) = with(LocalDensity.current) { 34.dp.roundToPx() to 51.dp.roundToPx() }
    val req = remember(item.key) { resolver.coil(ctx, item.server, item.poster, w, h) }
    Box(Modifier.size(34.dp, 51.dp).clip(RoundedCornerShape(6.dp)).background(LumenColors.CardBase).background(NoArtBrush)) {
        if (req != null) AsyncImage(req, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun StatePill(s: RequestState) {
    Row(Modifier.background(Color14, RoundedCornerShape(9.dp)).padding(horizontal = 11.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(stateColor(s), CircleShape))
        Txt(RequestRules.label(s) ?: "Removed", LumenType.style(11.5.sp, FontWeight.Bold, LumenColors.Text), Modifier.padding(start = 7.dp))
    }
}

private val Color14 = androidx.compose.ui.graphics.Color(0x14FFFFFF)
