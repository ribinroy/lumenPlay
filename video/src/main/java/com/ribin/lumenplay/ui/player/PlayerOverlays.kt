package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.ui.components.NoArtBrush
import com.ribin.lumenplay.core.playback.SubtitleTiming
import com.ribin.lumenplay.core.player.UpNextUi
import com.ribin.lumenplay.core.player.SubtitleSearchUi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.StillWatching
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.showing
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.util.Locale
import kotlinx.coroutines.delay

/** Every sheet over the video wears the control panel's glass ([OsdGlass]). */
private val SheetBrush = OsdGlass.Fill
private val SheetShape = OsdGlass.Shape

/** Backdrop + black, shown until the first video frame renders, then faded out (§7 Details → Player). */
@Composable
fun BoxScope.Cover(item: MediaItem?, show: Boolean) {
    val alphaState = animateFloatAsState(if (show) 1f else 0f, tween(if (show) 1 else 320, easing = Motion.EaseOut), label = "cover")
    val alpha by alphaState
    if (!alphaState.showing()) return
    Box(Modifier.matchParentSize().graphicsLayer { this.alpha = alpha }.background(Color.Black)) {
        val ctx = LocalContext.current
        val resolver = LocalArtwork.current
        val art = item?.backdrop ?: item?.still
        val req = remember(item?.key, art) { item?.let { resolver.coil(ctx, it.server, art, 1280, 720) } }
        if (req != null) {
            AsyncImage(req, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize().graphicsLayer { this.alpha = 0.38f })
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color(0x66000000), Color(0xCC000000)))))
        }
    }
}

/** Single-arc spinner (900 ms linear rotation — cheap), shown after a short delay. */
@Composable
fun BoxScope.Spinner(show: Boolean) {
    val aState = animateFloatAsState(if (show) 1f else 0f, tween(if (show) 300 else 180, delayMillis = if (show) 350 else 0), label = "spin")
    val a by aState
    if (!aState.showing()) return
    val t = rememberInfiniteTransition(label = "spinT")
    val rot by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "rot")
    Canvas(Modifier.align(Alignment.Center).size(30.dp).graphicsLayer { alpha = a; rotationZ = rot }) {
        drawArc(Color.White.copy(alpha = 0.9f), 0f, 270f, false, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Centred play/pause glyph that pulses once (scale 0.9 → 1.15, alpha 0.8 → 0, 450 ms) — §9. */
@Composable
fun BoxScope.PulseGlyph(trigger: Int, playing: Boolean) {
    if (trigger == 0) return
    val light = LocalLightweight.current
    val p = remember { Animatable(1f) }
    LaunchedEffect(trigger) { p.snapTo(0f); p.animateTo(1f, tween(if (light) 250 else 450, easing = Motion.EaseOut)) }
    // (the pulse itself is read in the layer only: no recomposition per frame)
    val running by remember { derivedStateOf { p.value < 1f } }
    if (!running) return
    Box(
        Modifier.align(Alignment.Center).size(84.dp).graphicsLayer {
            val v = p.value
            val scale = if (light) 1f else 0.9f + 0.25f * v
            scaleX = scale; scaleY = scale; alpha = 0.8f * (1f - v)
        }
            .background(Color(0x59000000), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(34.dp)) { drawGlyph(if (playing) PlayerGlyph.PLAY else PlayerGlyph.PAUSE, Color.White) }
    }
}

/** "Skip intro" pill. [armed] = the one OK acts on (focused look). Rises above the scrubber with the OSD. */
@Composable
fun BoxScope.SkipButton(label: String?, armed: Boolean, osdVisible: Boolean) {
    val shownState = animateFloatAsState(if (label != null) 1f else 0f, tween(if (label != null) 200 else 260), label = "skipA")
    val shown by shownState
    val y by animateFloatAsState(if (osdVisible) PANEL_TOP - 48f else 466f, Motion.springRow(), label = "skipY")
    val f by animateFloatAsState(if (armed) 1f else 0f, tween(Motion.T_QUICK), label = "skipF")
    val scale by animateFloatAsState(if (armed) 1.06f else 1f, Motion.springPress(), label = "skipS")
    if (!shownState.showing()) return
    val text = remember { mutableLabel() }
    if (label != null) text.value = label
    val fg = lerp(LumenTokens.Colors.Button, LumenColors.OnLight, f)
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.align(Alignment.TopEnd).padding(end = 48.dp).offset { IntOffset(0, y.dp.roundToPx()) }
            .graphicsLayer { alpha = shown; scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(1f, 0.5f) }
            .height(36.dp)
            .background(lerp(Color(0x29000000), Color.White, f), shape)
            .border(1.dp, lerp(Color(0x40FFFFFF), Color.White, f), shape)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Txt(text.value, LumenType.Button.copy(color = fg, fontSize = 13.sp))
        Canvas(Modifier.size(12.dp)) { drawGlyph(PlayerGlyph.NEXT, fg) }
    }
}

/** The Skip pill's height (36 dp) + a 10 dp gap. */
private const val UP_NEXT_ABOVE_SKIP = 46f

private class LabelHolder(var value: String)
private fun mutableLabel() = LabelHolder("")

/**
 * Up Next card (mock `.next`): still, "UP NEXT", episode, countdown + thin progress line.
 * Bottom right, in the Skip pill's corner: its bottom on the pill's (502 dp), lifted above the
 * pill when that shows too (Up from Skip reaches it) and above the panel with the OSD up.
 */
@Composable
fun BoxScope.UpNextCard(next: UpNextUi?, focused: Boolean, osdVisible: Boolean, skipShown: Boolean) {
    val slidePx = with(LocalDensity.current) { 16.dp.roundToPx() }
    val lift by animateFloatAsState((if (osdVisible) 466f - (PANEL_TOP - 48f) else 0f) + (if (skipShown) UP_NEXT_ABOVE_SKIP else 0f), Motion.springRow(), label = "nextY")
    AnimatedVisibility(
        visible = next != null,
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 38.dp).offset { IntOffset(0, -(lift * density).roundToInt()) },
        enter = fadeIn(tween(220)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { slidePx },
        exit = fadeOut(tween(Motion.T_DIM)) + slideOutHorizontally(tween(Motion.T_UI, easing = Motion.EaseIn)) { slidePx },
    ) {
        val n = remember { arrayOfNulls<UpNextUi>(1) }
        if (next != null) n[0] = next
        val u = n[0] ?: return@AnimatedVisibility
        val scale by animateFloatAsState(if (focused) 1.03f else 1f, Motion.springPress(), label = "nextS")
        val rim by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST), label = "nextR")
        val shape = RoundedCornerShape(12.dp)
        Column(
            Modifier.width(220.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(1f, 1f) }
                .background(Color(0x8C0A0C12), shape)
                .border((1f + 0.5f * rim).dp, lerp(LumenColors.Border, LumenColors.Rim, rim), shape)
                .clip(shape),
        ) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val ctx = LocalContext.current
                val resolver = LocalArtwork.current
                val art = u.item.still ?: u.item.backdrop ?: u.item.poster
                val req = remember(u.item.key) { resolver.coil(ctx, u.item.server, art, 164, 92) }
                Box(Modifier.size(82.dp, 46.dp).clip(RoundedCornerShape(7.dp)).background(LumenColors.CardBase).background(NoArtBrush)) {
                    if (req != null) AsyncImage(req, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                }
                Column(Modifier.padding(start = 10.dp)) {
                    Txt("UP NEXT", LumenType.style(8.5.sp, FontWeight.Bold, LumenColors.Accent, letterSpacing = 1.sp))
                    Txt(u.item.title, LumenType.style(11.sp, FontWeight.Bold, Color.White), Modifier.padding(top = 2.dp))
                    val code = Format.episodeCode(u.item)
                    val left = ((u.remainingMs + 999) / 1000).coerceAtLeast(0)
                    val line = listOfNotNull(code, if (u.counting) "Playing in $left s" else "Press OK to play").joinToString(" · ")
                    Txt(line, LumenType.style(9.5.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.padding(top = 1.dp))
                }
            }
            if (u.counting && u.totalMs > 0) {
                val frac by animateFloatAsState(1f - u.remainingMs.toFloat() / u.totalMs, tween(260, easing = LinearEasing), label = "nextP")
                Box(Modifier.fillMaxWidth().height(2.dp).background(LumenColors.CardFocus)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0f, 1f)).background(LumenColors.ProgressBrush))
                }
            }
        }
    }
}

/** One-line transient message (auto-skip, fallback switch), top-centre, 2.4 s. */
@Composable
fun BoxScope.NoticeToast(text: String?, id: Int) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(id) {
        if (text == null || id == 0) return@LaunchedEffect
        a.animateTo(1f, tween(Motion.T_DIM))
        delay(2400)
        a.animateTo(0f, tween(300, easing = Motion.EaseIn))
    }
    if (!a.asState().showing() || text == null) return
    Box(
        Modifier.align(Alignment.TopCenter).padding(top = 30.dp).graphicsLayer { alpha = a.value }
            .background(Color(0xB30A0C12), RoundedCornerShape(14.dp)).border(1.dp, LumenColors.CardFocus, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) { Txt(text, LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Text2)) }
}

/** A row in a sheet, styled like the controls' chips: focused → the white pill + near-black bold text. */
@Composable
fun SheetRow(
    label: String,
    tag: String? = null,
    focused: Boolean,
    selected: Boolean? = null,
    pressed: Boolean = false,
    modifier: Modifier = Modifier,
    glyph: PlayerGlyph? = null,
) {
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "rowBg")
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springPress(), label = "rowP")
    val fg by animateColorAsState(if (focused) LumenColors.OnLight else LumenTokens.Colors.Button, tween(Motion.T_QUICK), label = "rowFg")
    val shape = OsdGlass.PillShape
    Row(
        modifier.fillMaxWidth().height(36.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(Color.White.copy(alpha = bg), shape).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected != null) {
            val check by animateFloatAsState(if (selected) 1f else 0f, Motion.springPress(), label = "check")
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                if (check > 0.001f) Box(
                    Modifier.size(16.dp).graphicsLayer { scaleX = check; scaleY = check }
                        .background(if (focused) LumenColors.OnLight else LumenColors.Accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Canvas(Modifier.size(9.dp)) { drawGlyph(PlayerGlyph.CHECK, if (focused) Color.White else LumenColors.OnLight) } }
            }
            Spacer(Modifier.width(10.dp))
        } else if (glyph != null) {
            Canvas(Modifier.size(16.dp)) { drawGlyph(glyph, fg) }
            Spacer(Modifier.width(10.dp))
        }
        Txt(label, LumenType.style(12.sp, FontWeight.Bold, fg))
        // the tag in the chips' muted grey (dark on the white pill)
        if (tag != null) Txt("  $tag", LumenType.style(11.sp, FontWeight.SemiBold, lerp(Color(0xF2AEB6C4), Color(0xB30A0E16), bg)))
    }
}

/** Track picker sheet (§9): Audio | Subtitles columns, slides up 24 dp + fades in over a 60 % scrim. */
@Composable
fun BoxScope.TrackPanel(
    open: Boolean,
    audioRows: List<Pair<String, String?>>,
    subtitleRows: List<Pair<String, String?>>,
    selectedAudio: Int,
    selectedSubtitle: Int,
    column: Int,
    row: Int,
    pressed: Boolean,
    audioList: LazyListState,
    subtitleList: LazyListState,
    /** The "Search online…" row's tag: the playing version's server ("Plex", "Jellyfin", "Emby"). */
    searchVia: String = "",
    /** The "Timing" row before it (null: subtitles are off). */
    timing: TimingRow? = null,
) {
    val pState = animateFloatAsState(if (open) 1f else 0f, tween(if (open) 200 else 160, easing = if (open) Motion.EaseOut else Motion.EaseIn), label = "panel")
    val p by pState
    if (!pState.showing()) return
    Box(Modifier.matchParentSize().graphicsLayer { alpha = p }.background(OsdGlass.Scrim))
    Row(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp).width(640.dp).height(300.dp)
            .graphicsLayer { alpha = p; translationY = (1f - p) * 24.dp.toPx() }
            .background(SheetBrush, SheetShape).border(1.dp, OsdGlass.Rim, SheetShape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        TrackColumn("Audio", audioRows, selectedAudio, if (column == 0) row else -1, pressed && column == 0, audioList, Modifier.weight(1f))
        Box(Modifier.width(1.dp).fillMaxHeight().background(LumenColors.Fill))
        TrackColumn("Subtitles", subtitleRows, selectedSubtitle, if (column == 1) row else -1, pressed && column == 1, subtitleList, Modifier.weight(1f), footer = "Search online…", footerTag = searchVia, timing = timing)
    }
}

@Composable
private fun TrackColumn(
    title: String, rows: List<Pair<String, String?>>, selected: Int, focusedRow: Int, pressed: Boolean,
    state: LazyListState, modifier: Modifier,
    /** An action row after the tracks (Subtitles → "Search online…"); focused as row [rows].size. */
    footer: String? = null,
    footerTag: String? = null,
    /** Subtitles → "Timing", between the tracks and [footer]. */
    timing: TimingRow? = null,
) {
    Column(modifier) {
        Txt(title.uppercase(), LumenType.Label, Modifier.padding(start = 8.dp, bottom = 10.dp))
        if (rows.isEmpty()) {
            Txt("None in this file", LumenType.style(12.sp, FontWeight.Medium, LumenColors.Muted2), Modifier.padding(start = 8.dp))
        }
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(2.dp), userScrollEnabled = false) {
            itemsIndexed(rows) { i, r ->
                SheetRow(r.first, r.second, focused = i == focusedRow, selected = i == selected, pressed = pressed && i == focusedRow)
            }
            if (timing != null) item {
                val i = rows.size
                SheetRow(
                    SubtitleTiming.ROW, timing.tag, focused = i == focusedRow, pressed = pressed && timing.enabled && i == focusedRow, glyph = PlayerGlyph.CLOCK,
                    modifier = Modifier.graphicsLayer { alpha = if (timing.enabled) 1f else 0.5f },
                )
            }
            if (footer != null) item {
                val i = rows.size + (if (timing != null) 1 else 0)
                SheetRow(footer, footerTag, focused = i == focusedRow, pressed = pressed && i == focusedRow, glyph = PlayerGlyph.SEARCH)
            }
        }
    }
}

/** Resume prompt (Settings → Resume = Ask): "Resume from 37:57" / "Start from the beginning". */
@Composable
fun BoxScope.ResumePrompt(title: String, resumeMs: Long?, row: Int, pressed: Boolean) =
    Prompt(resumeMs, { title }, { "You were part-way through" }, { listOf("Resume from ${clockTime(it)}", "Start from the beginning") }, row, pressed)

/** "Still watching?" before [next] would start by itself: Continue / Stop. */
@Composable
fun BoxScope.StillWatchingPrompt(next: MediaItem?, row: Int, pressed: Boolean) =
    Prompt(next, { StillWatching.TITLE }, { stillNextLine(it) }, { listOf(StillWatching.CONTINUE, StillWatching.STOP) }, row, pressed)

/** "Next: S1 · E5 · Low Tide". */
fun stillNextLine(next: MediaItem): String = "Next: ${PlayerText.subtitle(next) ?: next.title}"

/** A question in the middle of the screen while [about] is set (its last value draws the fade-out). */
@Composable
private fun <T : Any> BoxScope.Prompt(about: T?, title: (T) -> String, sub: (T) -> String, answers: (T) -> List<String>, row: Int, pressed: Boolean) {
    val pState = animateFloatAsState(if (about != null) 1f else 0f, tween(Motion.T_UI, easing = Motion.EaseOut), label = "prompt")
    val p by pState
    if (!pState.showing()) return
    val last = remember { arrayOfNulls<Any>(1) }
    if (about != null) last[0] = about
    @Suppress("UNCHECKED_CAST") val t = last[0] as T? ?: return
    Column(
        Modifier.align(Alignment.Center).width(320.dp)
            .graphicsLayer { alpha = p; val s = 0.96f + 0.04f * p; scaleX = s; scaleY = s }
            .background(SheetBrush, SheetShape).border(1.dp, OsdGlass.Rim, SheetShape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Txt(title(t), LumenType.style(15.sp, FontWeight.ExtraBold, Color.White), Modifier.padding(start = 8.dp, bottom = 2.dp))
        Txt(sub(t), LumenType.style(11.sp, FontWeight.Medium, Color(0xFF9AA3B2)), Modifier.padding(start = 8.dp, bottom = 12.dp))
        answers(t).forEachIndexed { i, a -> SheetRow(a, focused = row == i, pressed = pressed && row == i) }
    }
}

/** Never a crash: a clear message and a way back. */
@Composable
fun BoxScope.ErrorCard(message: String?, pressed: Boolean) {
    val pState = animateFloatAsState(if (message != null) 1f else 0f, tween(220, easing = Motion.EaseOut), label = "err")
    val p by pState
    if (!pState.showing()) return
    val m = remember { arrayOf("") }
    if (message != null) m[0] = message
    Column(
        Modifier.align(Alignment.Center).width(360.dp)
            .graphicsLayer { alpha = p; val s = 0.96f + 0.04f * p; scaleX = s; scaleY = s }
            .background(SheetBrush, SheetShape).border(1.dp, OsdGlass.Rim, SheetShape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Txt("Can't play this", LumenType.style(15.sp, FontWeight.ExtraBold, Color.White), Modifier.padding(start = 8.dp, bottom = 4.dp))
        Txt(m[0], LumenType.style(11.5.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 16.sp), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 14.dp), maxLines = 4)
        SheetRow("Back", focused = true, pressed = pressed)
    }
}

/** "31:12" / "1:04:22". */
fun clockTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * "Reconnecting…" while the stream rides out a network drop: a small glass pill, top-centre,
 * with a softly breathing dot. Appears after 600 ms (a blip never flashes it), fades out on
 * recovery.
 */
@Composable
fun BoxScope.ReconnectingPill(show: Boolean) {
    val light = LocalLightweight.current
    val aState = animateFloatAsState(if (show) 1f else 0f, tween(if (show) 260 else 220, delayMillis = if (show) 600 else 0, easing = Motion.EaseOut), label = "recoA")
    val a by aState
    if (!aState.showing()) return
    val t = rememberInfiniteTransition(label = "recoT")
    val pulse by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900, easing = Motion.EaseOut), RepeatMode.Reverse), label = "recoP")
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = 30.dp).graphicsLayer { alpha = a; translationY = (1f - a) * -6.dp.toPx() }
            .background(Color(0xB30A0C12), shape).border(1.dp, LumenColors.CardFocus, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).graphicsLayer { alpha = if (light) 1f else pulse }.background(Color(0xFFE5B45C), CircleShape))
        Txt("Reconnecting…", LumenType.style(11.sp, FontWeight.SemiBold, LumenColors.Text2))
    }
}

/** Sleep timer sheet (OSD → Sleep), and the speeds / qualities (OSD → Speed, Quality) under their [title], [notes] below the rows: same glass sheet + rows as the track picker, rising from the chip row. */
@Composable
fun BoxScope.SleepPanel(open: Boolean, rows: List<String>, selected: Int, row: Int, pressed: Boolean, title: String = "SLEEP TIMER", tags: List<String?> = emptyList(), notes: List<String> = emptyList()) {
    val pState = animateFloatAsState(if (open) 1f else 0f, tween(if (open) 200 else 160, easing = if (open) Motion.EaseOut else Motion.EaseIn), label = "sleepPanel")
    val p by pState
    if (!pState.showing()) return
    Box(Modifier.matchParentSize().graphicsLayer { alpha = p }.background(OsdGlass.Scrim))
    Column(
        Modifier.align(Alignment.BottomStart).padding(start = 48.dp, bottom = 84.dp).width(260.dp)
            .graphicsLayer { alpha = p; translationY = (1f - p) * 24.dp.toPx() }
            .background(SheetBrush, SheetShape).border(1.dp, OsdGlass.Rim, SheetShape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Txt(title, LumenType.Label, Modifier.padding(start = 8.dp, bottom = 8.dp))
        rows.forEachIndexed { i, label ->
            SheetRow(label, tags.getOrNull(i), focused = i == row, selected = i == selected, pressed = pressed && i == row)
        }
        notes.forEachIndexed { i, n -> Txt(n, LumenType.style(10.sp, FontWeight.Medium, LumenColors.Muted), Modifier.padding(start = 8.dp, top = if (i == 0) 8.dp else 0.dp)) }
    }
}

/** [SubtitleSearchPanel]'s row for the language control in its header (the results are 0…). */
internal const val LANGUAGE_CONTROL = -1

/**
 * Subtitles → "Search online…" (the playing version's server): the track sheet's glass, same place and size.
 * Results show language + tags on top, the release name below (to match the file's version).
 * [row] = focused result (or the single action row when there are none), or [LANGUAGE_CONTROL]
 * (the only one while searching).
 */
@Composable
fun BoxScope.SubtitleSearchPanel(state: SubtitleSearchUi?, row: Int, pressed: Boolean, list: LazyListState) {
    val pState = animateFloatAsState(if (state != null) 1f else 0f, tween(if (state != null) 200 else 160, easing = if (state != null) Motion.EaseOut else Motion.EaseIn), label = "subSearch")
    val p by pState
    if (!pState.showing()) return
    val held = remember { arrayOfNulls<SubtitleSearchUi>(1) }
    if (state != null) held[0] = state
    val s = held[0] ?: return
    Box(Modifier.matchParentSize().graphicsLayer { alpha = p }.background(OsdGlass.Scrim))
    Column(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp).width(640.dp).height(300.dp)
            .graphicsLayer { alpha = p; translationY = (1f - p) * 24.dp.toPx() }
            .background(SheetBrush, SheetShape).border(1.dp, OsdGlass.Rim, SheetShape)
            .padding(horizontal = 14.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("FIND SUBTITLES", LumenType.Label)
            Row(Modifier.weight(1f).padding(start = 10.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Txt(s.source, LumenType.style(10.5.sp, FontWeight.SemiBold, LumenColors.Muted2), Modifier.padding(end = 10.dp))
                val on = s.loading || row == LANGUAGE_CONTROL
                SearchLanguageChip(s.languages, focused = on, pressed = pressed && on, Modifier.weight(1f, fill = false))
            }
        }
        s.downloadError?.let {
            Txt(it, LumenType.style(11.sp, FontWeight.SemiBold, Color(0xFFE5866B)), Modifier.padding(start = 8.dp, bottom = 8.dp), maxLines = 2)
        }
        when {
            s.loading -> Row(Modifier.padding(start = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val t = rememberInfiniteTransition(label = "ssT")
                val rot by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "ssR")
                Canvas(Modifier.size(14.dp).graphicsLayer { rotationZ = rot }) {
                    drawArc(Color.White.copy(alpha = 0.8f), 0f, 270f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                }
                Spacer(Modifier.width(10.dp))
                Txt("Searching…", LumenType.style(12.sp, FontWeight.SemiBold, LumenColors.Text2))
            }
            s.results.isEmpty() -> {
                Txt(
                    s.error ?: "Nothing found.",
                    LumenType.style(12.sp, FontWeight.Medium, LumenColors.Muted, lineHeight = 17.sp),
                    Modifier.padding(start = 8.dp, end = 8.dp, top = 5.dp, bottom = 14.dp), maxLines = 3,
                )
                SheetRow("Search again", focused = row >= 0, pressed = pressed && row >= 0)
            }
            else -> LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(2.dp), userScrollEnabled = false) {
                itemsIndexed(s.results, key = { _, r -> r.key }) { i, r ->
                    ResultRow(r, focused = i == row, pressed = pressed && i == row, downloading = s.downloading == r.key)
                }
            }
        }
    }
}

@Composable
private fun ResultRow(r: OnlineSubtitle, focused: Boolean, pressed: Boolean, downloading: Boolean) {
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "resBg")
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springPress(), label = "resP")
    val fg by animateColorAsState(if (focused) LumenColors.OnLight else LumenTokens.Colors.Button, tween(Motion.T_QUICK), label = "resFg")
    val shape = RoundedCornerShape(11.dp)
    val lang = r.language?.let { Languages.name(it) } ?: r.languageCode
    val tags = if (downloading) "Downloading…" else onlineSubtitleTags(r)
    Column(
        Modifier.fillMaxWidth().height(46.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(Color.White.copy(alpha = 0.92f * bg), shape).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(lang, LumenType.style(12.5.sp, FontWeight.SemiBold, fg))
            Txt("  $tags", LumenType.style(11.sp, FontWeight.Medium, fg.copy(alpha = fg.alpha * 0.62f)))
        }
        Txt(r.release, LumenType.style(10.5.sp, FontWeight.Medium, fg.copy(alpha = fg.alpha * 0.7f)), Modifier.padding(top = 1.dp))
    }
}

/** A found subtitle's second line (TV and phone): "Open Subtitles · SDH · 23.976 fps · 1.2k downloads". */
fun onlineSubtitleTags(r: OnlineSubtitle): String = listOfNotNull(
    r.provider,
    "Matches this file".takeIf { r.hashMatch },
    "SDH".takeIf { r.hearingImpaired },
    "Foreign parts".takeIf { r.foreignPartsOnly },
    "AI translated".takeIf { r.machineTranslated },
    r.fps?.let { "%.3f fps".format(Locale.US, it).replace(".000", "") },
    "${compactCount(r.downloads)} downloads".takeIf { r.downloads > 0 },
).joinToString(" · ")

/** 1234 → "1.2k". */
private fun compactCount(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(Locale.US, n / 1_000_000f).replace(".0M", "M")
    n >= 1_000 -> "%.1fk".format(Locale.US, n / 1_000f).replace(".0k", "k")
    else -> n.toString()
}
