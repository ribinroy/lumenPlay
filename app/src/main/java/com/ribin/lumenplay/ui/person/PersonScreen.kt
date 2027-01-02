package com.ribin.lumenplay.ui.person

import com.ribin.lumenplay.ui.home.Deferred
import com.ribin.lumenplay.ui.components.LocalServerMarks
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderTabs
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.Rail
import com.ribin.lumenplay.ui.components.RowHeading
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.components.railRowPitch
import com.ribin.lumenplay.ui.components.railTopPadding
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.util.Locale

/**
 * A cast / crew member: Collection's language — ambient glow, the person's block (face, name,
 * born / died, biography, IMDb · TMDb) and their titles on every server as Home rails
 * (Movies, then Shows). Down on Shows the page slides up one row. OK opens a title's Details.
 */
@Composable
fun PersonScreen(vm: PersonViewModel, onOpenDetails: (MergedTitle) -> Unit) {
    val ui by vm.state.collectAsState()
    val posterH = cardHeight(CardStyle.PORTRAIT, cardScale())
    val pitch = railRowPitch(posterH)
    val rows = remember(ui.movies, ui.shows, ui.name) {
        listOfNotNull(
            ui.movies.takeIf { it.isNotEmpty() }?.let { HomeRow("person:movies", HomeRowKind.LIBRARY, "Movies", null, CardStyle.PORTRAIT, it) },
            ui.shows.takeIf { it.isNotEmpty() }?.let { HomeRow("person:shows", HomeRowKind.LIBRARY, "Shows", null, CardStyle.PORTRAIT, it) },
        )
    }
    var activeRow by rememberSaveable { mutableIntStateOf(0) }
    var ambient by remember { mutableStateOf(LumenColors.DefaultAmbient) }
    val focusers = remember { List(2) { FocusRequester() } }
    val lists = remember { List(2) { LazyListState() } }
    val focusedIndex = remember { mutableStateListOf(0, 0) }
    val shift = animateDpAsState(if (activeRow > 0) -pitch else 0.dp, tween(Motion.T_UI, easing = Motion.EaseOut), label = "personShift")
    val headAlpha by animateFloatAsState(if (activeRow > 0) 0f else 1f, tween(Motion.T_UI), label = "personHead")

    // focus the first row once the titles are there
    LaunchedEffect(rows.isNotEmpty()) {
        if (rows.isEmpty()) return@LaunchedEffect
        focusers[activeRow.coerceIn(0, rows.lastIndex)].requestWhenAttached()
    }

    Box(Modifier.fillMaxSize()) {
        Deferred { AmbientGlow(ambient, Modifier.fillMaxSize()) }
        HeaderLogo()
        // search · settings, left of the status cluster: Up from the first rail; Down returns to it
        HeaderTabs(downTo = focusers[activeRow.coerceIn(0, 1)].takeIf { rows.isNotEmpty() })
        // unbounded height: the rails keep their full pitch below the block (bounded to the
        // screen, the second rail — Shows — was squashed to what was left, its cards ~67 dp tall)
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).offset { IntOffset(0, shift.value.roundToPx()) }) {
            PersonBlock(ui, Modifier.padding(start = Grid.EdgeX, top = 68.dp).graphicsLayer { alpha = headAlpha })
            Column(Modifier.padding(top = 14.dp).fillMaxWidth()) {
                if (rows.isEmpty()) {
                    val msg = when {
                        ui.loading -> "Finding their titles…"
                        ui.error -> "Couldn't load their titles"
                        else -> "No titles with ${ui.name.ifEmpty { "them" }} on your servers"
                    }
                    Txt(msg, LumenType.Meta, Modifier.padding(start = Grid.EdgeX, top = 18.dp))
                }
                rows.forEachIndexed { i, row ->
                    Column(Modifier.height(pitch + 12.dp).onFocusChanged { if (it.hasFocus && activeRow != i) activeRow = i }) {
                        RowHeading(row.title, "${row.items.size}", active = activeRow == i)
                        Rail(
                            row = row,
                            state = lists[i],
                            focusedIndex = focusedIndex[i],
                            active = activeRow == i,
                            rowFocus = focusers[i],
                            restoreKey = null,
                            enterAnim = true,
                            modifier = Modifier.padding(top = railTopPadding(posterH)),
                            onFocusIndex = { idx, t ->
                                focusedIndex[i] = idx
                                CardColors.get(t.key)?.let { ambient = it }
                            },
                            onColor = { _, c -> ambient = c },
                            onClick = { t -> TitleIndex.put(t); onOpenDetails(t) },
                            onLongPress = { t -> TitleIndex.put(t); onOpenDetails(t) },
                        )
                    }
                }
            }
        }
    }
}

/** Face (rounded like the cards), role + server marks, name, life line, biography, links. */
@Composable
private fun PersonBlock(ui: PersonUiState, modifier: Modifier) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val page = ui.page
    val ref = ui.ref
    val request = remember(page?.photoUrl, page?.photo, ref) {
        val url = page?.photoUrl ?: ref?.photoUrl
        val art = page?.photo ?: ref?.photo
        val server = page?.photoServer ?: ref?.server
        resolver.public(ctx, url, 320) ?: if (art != null && server != null) resolver.coil(ctx, server, art, 320, 320) else null
    }
    val shape = RoundedCornerShape(12.dp)
    Row(modifier) {
        Box(
            Modifier.size(132.dp).clip(shape)
                .background(Brush.linearGradient(listOf(Color(0xFF2A3348), Color(0xFF161B26)))),
            contentAlignment = Alignment.Center,
        ) {
            Txt(ui.name.take(1).uppercase(Locale.getDefault()), LumenType.style(44.sp, FontWeight.ExtraBold, Color(0x99FFFFFF)))
            if (request != null) AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            Box(Modifier.matchParentSize().border(1.dp, LumenColors.Border, shape))
        }
        Column(Modifier.padding(start = 22.dp).width(600.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(roleLabel(ref), LumenType.Source)
                if (LocalServerMarks.current) (page?.servers ?: listOfNotNull(ref?.server)).map { it.kind }.distinct().forEach {
                    ServerMark(it, Modifier.padding(start = 6.dp), size = 9.dp)
                }
            }
            Txt(ui.name, LumenType.HeroTitle, Modifier.padding(top = 4.dp))
            ui.lifeLine()?.let { Txt(it, LumenType.Meta, Modifier.padding(top = 4.dp)) }
            val bio = page?.overview
            when {
                bio != null -> Txt(bio, LumenType.Overview, Modifier.padding(top = 8.dp), maxLines = 4)
                ui.loading -> Txt("Loading…", LumenType.Overview, Modifier.padding(top = 8.dp))
            }
            page?.links?.takeIf { it.isNotEmpty() }?.let { links ->
                Txt(links.joinToString("  ·  ") { it.label }, LumenType.style(10.sp, FontWeight.Bold, LumenColors.Muted2), Modifier.padding(top = 8.dp))
            }
        }
    }
}
