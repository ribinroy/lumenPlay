package com.ribin.lumenplay.ui.collection

import com.ribin.lumenplay.ui.home.Deferred
import com.ribin.lumenplay.ui.components.LocalServerMarks
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRow
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.data.TitleIndex
import com.ribin.lumenplay.ui.components.AmbientGlow
import com.ribin.lumenplay.ui.components.CardColors
import com.ribin.lumenplay.ui.components.DetailsBlock
import com.ribin.lumenplay.ui.components.HeaderLogo
import com.ribin.lumenplay.ui.components.HeaderTabs
import com.ribin.lumenplay.ui.components.Rail
import com.ribin.lumenplay.ui.components.RowHeading
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Travel
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.components.railRowPitch
import com.ribin.lumenplay.ui.components.railTopPadding
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.components.requestWhenAttached

/**
 * A collection (Plex collection / Jellyfin box set): Home's language on one row — ambient
 * glow from the focused poster, the details block following focus, and a left-anchored
 * poster rail of the collection's titles (release order, merged across servers). Before a
 * card is focused, the block shows the collection itself. OK opens a title's Details.
 */
@Composable
fun CollectionScreen(vm: CollectionViewModel, onOpenDetails: (MergedTitle) -> Unit) {
    val ui by vm.state.collectAsState()
    val collection = ui.collection
    val row = remember(ui.titles, collection?.key) {
        HomeRow("collection", HomeRowKind.COLLECTIONS, collection?.primary?.title.orEmpty(), null, CardStyle.PORTRAIT, ui.titles)
    }
    var focusedIndex by remember { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf<MergedTitle?>(null) }
    var travel by remember { mutableStateOf(Travel.NONE) }
    var ambient by remember { mutableStateOf(LumenColors.DefaultAmbient) }
    val listState = remember { LazyListState() }
    val rowFocus = remember { FocusRequester() }
    val posterH = cardHeight(CardStyle.PORTRAIT, cardScale())

    // focus the first title once the list is there
    LaunchedEffect(ui.titles.isNotEmpty()) {
        if (ui.titles.isEmpty()) return@LaunchedEffect
        rowFocus.requestWhenAttached()
    }

    Box(Modifier.fillMaxSize()) {
        Deferred { AmbientGlow(ambient, Modifier.fillMaxSize()) }
        HeaderLogo()
        // search · settings, left of the status cluster: Up from the rail; Down returns to it
        HeaderTabs(downTo = rowFocus.takeIf { ui.titles.isNotEmpty() })

        // the collection itself until a title is focused, then the focused title
        DetailsBlock(
            title = focused ?: collection,
            travel = travel,
            modifier = Modifier.padding(start = Grid.EdgeX, top = 68.dp).width(600.dp),
            placeholder = {},
        )

        Column(
            Modifier
                .padding(top = 192.dp)
                .fillMaxWidth()
                // heading, gap, the posters and room under them (Home's row geometry)
                .height(railRowPitch(posterH) + 33.dp)
                // left-edge fade (Home's x 14 → 36 dp), cards slide off under it
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val w = 36.dp.toPx()
                    val left = Brush.horizontalGradient(
                        0f to Color.Transparent, (14f / 36f) to Color.Transparent, (26f / 36f) to Color(0x59000000), 1f to Color.Black,
                        startX = 0f, endX = w,
                    )
                    val sz = Size(w, size.height)
                    onDrawWithContent { drawContent(); drawRect(left, size = sz, blendMode = BlendMode.DstIn) }
                },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RowHeading(collection?.primary?.title.orEmpty(), collectionSubtitle(ui, LocalServerMarks.current), active = true)
                if (LocalServerMarks.current) collection?.versions?.map { it.server.kind }?.distinct()?.forEach {
                    ServerMark(it, Modifier.padding(start = 6.dp), size = 9.dp)
                }
            }
            if (ui.titles.isNotEmpty()) {
                Rail(
                    row = row,
                    state = listState,
                    focusedIndex = focusedIndex,
                    active = true,
                    rowFocus = rowFocus,
                    restoreKey = null,
                    enterAnim = true,
                    modifier = Modifier.padding(top = railTopPadding(posterH)),
                    onFocusIndex = { i, t ->
                        travel = if (focused == null || i == focusedIndex) Travel.NONE else Travel(if (i > focusedIndex) 1 else -1, 0)
                        focusedIndex = i
                        focused = t
                        CardColors.get(t.key)?.let { ambient = it }
                    },
                    onColor = { k, c -> if (k == focused?.key) ambient = c },
                    onClick = { t -> TitleIndex.put(t); onOpenDetails(t) },
                    onLongPress = { t -> TitleIndex.put(t); onOpenDetails(t) },
                )
            } else {
                val msg = when {
                    ui.loading -> "Loading the collection…"
                    ui.error -> "Couldn't load this collection"
                    else -> "This collection is empty"
                }
                Txt(msg, LumenType.Meta, Modifier.padding(start = Grid.EdgeX, top = 24.dp))
            }
        }
    }
}

/** "4 titles · Plex + Jellyfin" ([named] false — one server connected: just "4 titles"). */
internal fun collectionSubtitle(ui: CollectionUiState, named: Boolean = true): String? {
    val c = ui.collection ?: return null
    val n = ui.titles.size.takeIf { it > 0 } ?: c.primary.childCount
    val count = n?.let { if (it == 1) "1 title" else "$it titles" }
    val servers = c.versions.map { it.server.kind.label() }.distinct().joinToString(" + ").ifEmpty { null }?.takeIf { named }
    return listOfNotNull(count, servers).joinToString(" · ").ifEmpty { null }
}
