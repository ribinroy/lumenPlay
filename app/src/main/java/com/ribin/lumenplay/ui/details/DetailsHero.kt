package com.ribin.lumenplay.ui.details

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.link.YoutubeTrailer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.ribin.lumenplay.core.library.HomeRowsBuilder
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.ButtonIcon
import com.ribin.lumenplay.ui.components.Dot
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalServerMarks
import com.ribin.lumenplay.ui.components.LumenButton
import com.ribin.lumenplay.ui.components.ReadOnlyHint
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.TechChip
import com.ribin.lumenplay.ui.components.TitleOrLogo
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.WatchedBadge
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.core.watch.WatchTogether
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.util.Locale
import com.ribin.lumenplay.core.net.runSuspendCatching

/** A downscaled backdrop (no runtime blur), cropped to fill. */
@Composable
internal fun Backdrop(item: MediaItem?, crossfading: MutableState<Boolean>, modifier: Modifier) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val art = item?.backdrop ?: item?.poster
    val request = remember(item?.server, art) { item?.let { resolver.coil(ctx, it.server, art, 1280, 720) } }
    val sw = LocalSwitch.current
    val light = LocalLightweight.current
    // Version switch: the new backdrop is loaded first (no blank frame), then the old one fades
    // and zooms out slightly while the new one fades in with a gentle 1.04 → 1.0 settle. Data
    // arriving without a switch swaps in place. Both layers are plain images driven by one
    // Animatable read in graphicsLayer (no recomposition per frame).
    var shown by remember { mutableStateOf(request) }
    var previous by remember { mutableStateOf<ImageRequest?>(null) }
    val t = remember { Animatable(1f) }
    val seq = remember { intArrayOf(sw.seq) }
    LaunchedEffect(request) {
        if (request == shown) return@LaunchedEffect
        val switched = sw.seq != seq[0]
        seq[0] = sw.seq
        if (!switched || shown == null || request == null) { shown = request; return@LaunchedEffect }
        runSuspendCatching { SingletonImageLoader.get(ctx).execute(request) } // into the memory cache
        previous = shown
        shown = request
        crossfading.value = true
        try {
            t.snapTo(0f)
            t.animateTo(1f, tween(if (light) 160 else 380, easing = Motion.EaseOut))
        } finally {
            previous = null
            crossfading.value = false
        }
    }
    Box(modifier) {
        previous?.let { old ->
            AsyncImage(old, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = 1f - t.value
                if (!light) { val sc = 1f + 0.02f * t.value; scaleX = sc; scaleY = sc }
            })
        }
        shown?.let { cur ->
            AsyncImage(cur, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer {
                alpha = t.value
                if (!light) { val sc = 1.04f - 0.04f * t.value; scaleX = sc; scaleY = sc }
            })
        }
    }
}

/** The servers with this title, the shown copy's first (Details' meta line ends with their marks). */
internal fun serverKinds(ui: DetailsUiState): List<ServerKind> {
    val item = ui.item ?: return emptyList()
    return (listOf(item.server.kind) + ui.versions.map { it.server.kind }).distinct()
}

/**
 * The title set like the mock's "DUNE / PART TWO": the main part large and letter-spaced,
 * the part after ':' (or the episode line) small-caps underneath. Long titles step down in
 * size so they never overflow the 480 dp column.
 */
@Composable
internal fun TitleBlock(item: MediaItem, versions: List<MediaItem>, modifier: Modifier = Modifier) {
    val (main, sub) = when (item.type) {
        MediaType.EPISODE -> (item.seriesTitle ?: item.title) to listOfNotNull(Format.episodeCode(item), item.title).joinToString(" · ") // evenly spaced: "S2 · E4 · TITLE" (web)
        else -> {
            val i = item.title.indexOf(": ")
            if (i > 0) item.title.substring(0, i) to item.title.substring(i + 2) else item.title to null
        }
    }
    val upper = main.uppercase(Locale.getDefault())
    val (size, spacing) = when {
        upper.length <= 6 -> 50.sp to 13.sp
        upper.length <= 10 -> 42.sp to 6.sp
        upper.length <= 16 -> 34.sp to 2.sp
        else -> 28.sp to 0.sp
    }
    val shadow = Shadow(Color(0x73000000), Offset(0f, 4f), 30f)
    Column(modifier) {
        // a copy whose server names the title differently swaps it like the other fields
        // the title's logo (the shown copy's, else another copy's) replaces the name once loaded;
        // the name's box keeps the layout (Home's details block does the same)
        TitleOrLogo(
            versions = remember(item, versions) { listOf(item) + versions.filter { it !== item } },
            name = main, maxWidth = 480.dp, lineHeight = with(LocalDensity.current) { size.toDp() },
        ) {
            Swap(upper, line = 1) { Txt(it, LumenType.style(size, FontWeight.ExtraBold, Color.White, letterSpacing = spacing, shadow = shadow, lineHeight = size * 0.95f), maxLines = 2) }
        }
        if (!sub.isNullOrBlank()) {
            // the mock's wide 9 sp tracking suits short subtitles ("PART TWO"); longer ones tighten
            val track = when { sub.length <= 12 -> 9.sp; sub.length <= 24 -> 4.sp; else -> 1.5.sp }
            Swap(sub.uppercase(Locale.getDefault()), line = 1, Modifier.padding(top = 8.dp, start = 3.dp)) {
                Txt(it, LumenType.style(12.sp, FontWeight.Bold, Color(0xFFF3E3CC), letterSpacing = track, shadow = shadow))
            }
        }
    }
}

@Composable
internal fun Meta(item: MediaItem, kinds: List<ServerKind>, modifier: Modifier) {
    val parts = buildList {
        item.year?.let { add(it.toString()) }
        Format.runtime(item.durationMs)?.let(::add)
        item.contentRating?.let(::add)
        Format.score(item)?.let(::add)
        item.genres.take(2).takeIf { it.isNotEmpty() }?.let { add(it.joinToString(", ")) }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // each field animates on its own when a version switch changes it (unchanged ones stay still)
        parts.forEachIndexed { i, p -> if (i > 0) Dot(); Swap(p, line = 2) { Txt(it, LumenType.Meta) } }
        // · the servers' marks (after the genre: the title keeps the top line's room)
        if (kinds.isNotEmpty() && LocalServerMarks.current) Swap(kinds, line = 2) { ks ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (parts.isNotEmpty()) Dot()
                ks.forEachIndexed { i, k -> ServerMark(k, Modifier.padding(start = if (i > 0) 5.dp else 0.dp), size = 11.dp) }
            }
        }
        val chips = Format.chips(item.versions.firstOrNull()).ifEmpty { listOfNotNull(item.versions.firstOrNull()?.resolution) }
        Spacer(Modifier.width(4.dp))
        SwapChips(chips) { c -> TechChip(c, Modifier.padding(start = 6.dp)) }
    }
}

/** "✓ Watched on Plex · Jellyfin" under the meta line (marks + names, alphabetical). */
@Composable
internal fun WatchedOnLine(kinds: List<ServerKind>, modifier: Modifier) {
    Swap(kinds, line = 3) { ks ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            WatchedBadge(watched = true, unwatched = null, size = 13.dp)
            val st = LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Muted, letterSpacing = 0.2.sp)
            // one server: just "Watched" (where is evident)
            if (!LocalServerMarks.current) Txt("Watched", st, Modifier.padding(start = 7.dp))
            else {
                Txt("Watched on", st, Modifier.padding(start = 7.dp))
                ks.forEachIndexed { i, k ->
                    if (i > 0) Txt("·", st, Modifier.padding(start = 6.dp))
                    ServerMark(k, Modifier.padding(start = 6.dp, end = 4.dp), size = 10.dp)
                    Txt(k.label(), st)
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Actions(
    ui: DetailsUiState,
    primaryFocus: FocusRequester,
    onPlay: (MediaItem, Long) -> Unit,
    modifier: Modifier,
    /** Opens the Fix Match menu; null = no server lets the user change this title's match. */
    more: (() -> Unit)?,
    moreFocus: FocusRequester,
    /** The title's ♡ (null = no button: favorites off / not a movie or show). */
    favorite: Boolean? = null,
    onFavorite: () -> Unit = {},
    /** Watch together (Jellyfin); null = no button: not a title / user / server that can. */
    together: (() -> Unit)? = null,
    togetherFocus: FocusRequester = FocusRequester.Default,
) {
    val item = ui.item ?: return
    // a Watchlist title none of the user's servers has: nothing to play
    if (!item.inLibrary) { ReadOnlyHint(Format.NOT_IN_LIBRARY, "On your Plex Watchlist", modifier); return }
    val target = ui.playTarget ?: return
    val resumable = HomeRowsBuilder.isInProgress(target)
    // Left / Right never leave the buttons (Right on the last one jumped to a version chip; web stays)
    Row(
        modifier
            .focusProperties { exit = { d -> if (d == FocusDirection.Left || d == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default } }
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val playLabel = when {
            resumable -> "Resume"
            item.type == MediaType.SERIES && target.type == MediaType.EPISODE -> "Play ${Format.episodeCode(target) ?: ""}".trim()
            else -> "Play"
        }
        // one gap between every button: the primary's focus zoom grows at most 4 dp into it, the
        // reveal buttons don't zoom (their label slides out and moves the rest along)
        // a fixed label: the time left sits by the progress bar
        LumenButton(playLabel, ButtonIcon.PLAY, Modifier.focusRequester(primaryFocus), maxGrow = 4.dp) {
            onPlay(ui.toPlay(target), if (resumable) target.resumePositionMs else 0L)
        }
        Spacer(Modifier.width(ActionGap))
        if (resumable) {
            LumenButton("Play from start", ButtonIcon.RESTART, reveal = true) { onPlay(ui.toPlay(target), 0L) }
            Spacer(Modifier.width(ActionGap))
        }
        // the best trailer, icon only (after Play from start, before ♡): the server's own in our
        // player, else the best YouTube one in the YouTube app (none if nothing can open it)
        val ctx = LocalContext.current
        val youtube = remember(ui.trailerId, ui.youtubeTrailerId) {
            if (ui.trailerId == null) ui.youtubeTrailerId?.let { YoutubeTrailer.intent(ctx, it) } else null
        }
        val playTrailer: (() -> Unit)? = ui.trailerId?.let { tid -> { onPlay(item.copy(id = tid, type = MediaType.OTHER), 0L) } }
            ?: youtube?.let { intent -> { YoutubeTrailer.open(ctx, intent); Unit } }
        if (playTrailer != null) {
            LumenButton("Trailer", ButtonIcon.TRAILER, reveal = true, onClick = playTrailer)
            Spacer(Modifier.width(ActionGap))
        }
        if (together != null) {
            LumenButton(WatchTogether.TITLE, ButtonIcon.PEOPLE, Modifier.focusRequester(togetherFocus), reveal = true, onClick = together)
            Spacer(Modifier.width(ActionGap))
        }
        if (favorite != null) {
            LumenButton(if (favorite) "Favorited" else "Favorite", if (favorite) ButtonIcon.HEART_ON else ButtonIcon.HEART, reveal = true, onClick = onFavorite)
            Spacer(Modifier.width(ActionGap))
        }
        if (more != null) LumenButton("More", ButtonIcon.MORE, Modifier.focusRequester(moreFocus), reveal = true, onClick = more)
    }
}

/** The gap between Details' action buttons (web `.det-actions`: 28 px). */
private val ActionGap = 14.dp
