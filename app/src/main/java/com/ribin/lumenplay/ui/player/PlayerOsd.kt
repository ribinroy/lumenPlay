package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.ui.components.LocalServerMarks
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.IntOffset
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.library.label
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.ui.theme.LumenTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowSoft

/** Focus targets of the OSD (driven by one key handler, see PlayerScreen). */
enum class Slot { SKIP, UPNEXT, SCRUB, AUDIO, SUBS, SLEEP, SPEED, TOGETHER, BACK, PLAY, FWD }

/**
 * Bottom control panel (960 × 540 dp canvas): a dark-glass sheet attached to the bottom edge —
 * rounded top corners, square bottom, no bottom border — holding the scrubber, the times and
 * the controls. It slides up from below with the OSD.
 */
const val PANEL_TOP = 414f
private const val PANEL_X = 24f
private const val PANEL_W = 912f   // 960 - 2 × 24
private const val TRACK_W = 864f   // 960 - 2 × 48
private const val TRACK_X = 48f
private const val TRACK_Y = PANEL_TOP + 26f
private const val TIMES_Y = TRACK_Y + 10f
private const val CONTROLS_Y = TIMES_Y + 18f
private val TextMain = LumenTokens.Colors.Button

/**
 * The player's dark glass: the control panel and every sheet over the video (tracks, sleep,
 * subtitle search, resume, errors) share it, so they read as one set of controls. The video is
 * a hardware layer (no real blur): a deep tint + a lit top rim. The web app mirrors these
 * values (styles.css `--osd-glass`, `.osd-panel`, `.ptrack`).
 */
object OsdGlass {
    val Fill = Brush.verticalGradient(listOf(Color(0xC20B0E15), Color(0xEB06080D)))
    /** The control panel's rim: lit at the top, gone towards the bottom edge of the screen. */
    val EdgeRim = Brush.verticalGradient(0f to Color(0x2EFFFFFF), 0.45f to LumenColors.Glass, 0.8f to Color.Transparent)
    /** A floating sheet's rim: lit at the top, faint (not gone) along the bottom. */
    val Rim = Brush.verticalGradient(0f to Color(0x2EFFFFFF), 0.45f to LumenColors.Glass, 1f to Color(0x0FFFFFFF))
    val Shape = RoundedCornerShape(20.dp)
    /** Behind a sheet: a light dim, so the film stays visible as under the controls. */
    val Scrim = Color(0x59000000)
    /** A chip's / a sheet row's pill (Chip: 15 dp). */
    val PillShape = RoundedCornerShape(15.dp)
}
private val TitleShadow = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 2f), 14f)

/**
 * Everything the OSD draws. Values that move while it shows (clock, position, buffer, scrub)
 * are lambdas read by the small pieces that draw them, so a tick re-runs just those pieces —
 * not the screen or the whole OSD. The screen remembers one instance per change of the plain
 * values, so the OSD skips when nothing it draws has changed.
 */
@Stable
class OsdFrame(
    val kind: ServerKind?,
    val title: String,
    val subtitle: String?,
    val clock: () -> String,
    val endsAt: () -> String?,
    val positionMs: () -> Long,
    val bufferedMs: () -> Long,
    /** (not snapshot state: re-read by the pieces that already re-run with the position) */
    val durationMs: () -> Long,
    /** Scrub target (read lazily: only the pieces that draw it re-run while it moves). */
    val scrubMs: () -> Long?,
    /** A held key is gliding the scrub target every frame: follow it directly (no spring). */
    val scrubLive: Boolean = false,
    /** Where the trick-play preview points: the scrub target, then the committed seek for ~1.2 s. */
    val previewMs: () -> Long?,
    /** The scrub target for labels (throttled while gliding) and the exact one for positions. */
    val scrubLabelMs: () -> Long? = scrubMs,
    val previewExactMs: () -> Long? = previewMs,
    val chapters: List<Chapter>,
    val playing: Boolean,
    val audioLabel: Pair<String, String?>?,
    val subtitleLabel: Pair<String, String?>,
    val tech: TechLine?,
    val stats: String?,
    val seekBackSec: Int,
    val seekFwdSec: Int,
    /** Sleep chip value ("Off", "End", "28 min"); highlighted when a timer runs. */
    val sleepLabel: String,
    val sleepOn: Boolean,
    /** Speed chip (highlighted when not 1×); null = none (trailers). [speedBlocked]: dimmed, the audio can't change speed. */
    val speed: Float? = PlaybackSpeed.NORMAL,
    val speedBlocked: Boolean = false,
    /** Watch together chip ("Together", "3 watching"); null = none. Highlighted in a group. */
    val together: String? = null,
    val togetherOn: Boolean = false,
)

/**
 * The OSD (mock/player.png + motion §9): top + bottom gradients, title block, clock with
 * "ends at", chaptered scrubber (buffered / played, knob + trick-play thumbnail when focused),
 * times, audio / subtitle chips, transport, and the "Playing from …" tech line.
 * [shown] 0..1 drives the fade; [rise] the 12 dp rise of the bottom controls. Both are read
 * in graphicsLayer blocks only — they change every frame of a fade, which must not recompose
 * anything; the caller leaves the OSD out of composition once [shown] reaches 0.
 */
@Composable
fun BoxScope.Osd(f: OsdFrame, shown: () -> Float, rise: () -> Float, slot: Slot?, pressed: Slot?, thumbnails: Thumbnails?) {
    // gradients
    Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(150.dp).graphicsLayer { alpha = shown() }
        .background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent))))
    // short + light: the control panel carries the contrast, and subtitles lifted above it stay crisp
    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(170.dp).graphicsLayer { alpha = shown() }
        .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0x8C000000))))

    // title block (48, 28): no server label — the tech line under the clock carries the server mark
    Column(Modifier.offset(x = 48.dp, y = 28.dp).width(560.dp).graphicsLayer { alpha = shown() }) {
        Txt(f.title, LumenType.style(22.sp, FontWeight.ExtraBold, Color.White, letterSpacing = (-0.2).sp, shadow = TitleShadow))
        f.subtitle?.let { Txt(it, LumenType.style(12.sp, FontWeight.SemiBold, Color(0xC7EEF1F6), shadow = TextShadowSoft), Modifier.padding(top = 3.dp)) }
        f.stats?.let { Txt(it, LumenType.style(9.5.sp, FontWeight.Medium, LumenTokens.Colors.Label, shadow = TextShadowSoft), Modifier.padding(top = 8.dp), maxLines = 2) }
    }

    // clock · ends at (right 36, top 22, height 26), the tech line right under it
    Column(Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = 22.dp).graphicsLayer { alpha = shown() }, horizontalAlignment = Alignment.End) {
        ClockRow(f, Modifier.height(26.dp))
        f.tech?.let { Tech(it, f.kind) }
    }

    val bottom = Modifier.graphicsLayer { alpha = shown(); translationY = rise() * density }
    val scrubFocused = slot == Slot.SCRUB

    // the control panel: dark glass rising from the bottom edge (the video is a separate
    // hardware layer, so a real blur of it isn't possible — a deep tint + a lit top rim);
    // its rim fades out down the sides, so there is no edge along the bottom of the screen
    val glass = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
    Box(
        Modifier.offset(x = PANEL_X.dp, y = PANEL_TOP.dp).size(PANEL_W.dp, (540f - PANEL_TOP + 24f).dp).then(bottom)
            .background(OsdGlass.Fill, glass)
            .border(1.dp, OsdGlass.EdgeRim, glass),
    )
    Scrubber(f, scrubFocused, bottom)
    Thumbnail(f, scrubFocused, thumbnails, bottom)
    Times(f, bottom)


    // controls row: sleep + speed + watch together | transport (always centred) | audio + subtitles — equal side
    // zones, so long chip labels shorten instead of running into the transport. The remote's
    // Left / Right walk them in this order (PlayerScreen, DemoTvPlayer: the row list).
    Row(
        Modifier.offset(x = TRACK_X.dp, y = CONTROLS_Y.dp).width(TRACK_W.dp).height(44.dp).then(bottom),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(PlayerGlyph.MOON, if (f.sleepOn) f.sleepLabel else "Sleep", null, slot == Slot.SLEEP, pressed == Slot.SLEEP, accent = f.sleepOn)
            f.speed?.let {
                Box(Modifier.graphicsLayer { alpha = if (f.speedBlocked) 0.45f else 1f }) {
                    Chip(PlayerGlyph.SPEED, PlaybackSpeed.label(it), null, slot == Slot.SPEED, pressed == Slot.SPEED, accent = it != PlaybackSpeed.NORMAL)
                }
            }
            f.together?.let { Chip(PlayerGlyph.PEOPLE, it, null, slot == Slot.TOGETHER, pressed == Slot.TOGETHER, accent = f.togetherOn) }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(PlayerGlyph.SKIP_BACK, f.seekBackSec.toString(), big = false, focused = slot == Slot.BACK, pressed = pressed == Slot.BACK)
            RoundIcon(if (f.playing) PlayerGlyph.PAUSE else PlayerGlyph.PLAY, null, big = true, focused = slot == Slot.PLAY, pressed = pressed == Slot.PLAY)
            RoundIcon(PlayerGlyph.SKIP_FWD, f.seekFwdSec.toString(), big = false, focused = slot == Slot.FWD, pressed = pressed == Slot.FWD)
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            f.audioLabel?.let { Chip(PlayerGlyph.AUDIO, it.first, it.second, slot == Slot.AUDIO, pressed == Slot.AUDIO) }
            Chip(PlayerGlyph.SUBTITLES, f.subtitleLabel.first, f.subtitleLabel.second, slot == Slot.SUBS, pressed == Slot.SUBS)
        }
    }
}

/** Clock · "ends at" (its own scope: the 1 s clock and the position re-run only this). */
@Composable
private fun ClockRow(f: OsdFrame, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Txt(f.clock(), LumenType.Clock)
        f.endsAt()?.let { Txt("  · ends $it", LumenType.style(12.sp, FontWeight.Medium, LumenColors.Text2.copy(alpha = 0.6f), shadow = TextShadowSoft)) }
    }
}

/** Elapsed / remaining under the scrubber (its own scope: re-runs per scrub frame / position tick, alone). */
@Composable
private fun Times(f: OsdFrame, layer: Modifier) {
    val shownPos = f.scrubLabelMs() ?: f.positionMs()
    Row(Modifier.offset(x = TRACK_X.dp, y = TIMES_Y.dp).width(TRACK_W.dp).then(layer), horizontalArrangement = Arrangement.SpaceBetween) {
        val st = LumenType.style(11.sp, FontWeight.Bold, Color(0xD9EEF1F6)).copy(fontFeatureSettings = "tnum")
        Txt(clockTime(shownPos), st)
        Txt("−" + clockTime((f.durationMs() - shownPos).coerceAtLeast(0L)), st.copy(color = Color(0xE6AEB6C4)))
    }
}

/** Segmented (chapters) scrubber with buffered / played fill; focus grows the track 4 → 6 dp and the knob 0 → 16 dp. */
@Composable
private fun Scrubber(f: OsdFrame, focused: Boolean, layer: Modifier) {
    val light = LocalLightweight.current
    val grow by animateFloatAsState(if (focused) 1f else 0f, Motion.springPress(), label = "scrubGrow")
    val frame by rememberUpdatedState(f)
    val knob = remember { Animatable(((f.scrubMs() ?: f.positionMs()).toFloat() / f.durationMs().coerceAtLeast(1L)).coerceIn(0f, 1f)) }
    // taps glide (spring); a held key's motor already moves every frame — follow it exactly.
    // Read in a snapshotFlow (not composition), and drawn from knob.value in the draw phase,
    // so scrubbing redraws the bar without recomposing anything.
    LaunchedEffect(light) {
        snapshotFlow {
            val fr = frame
            ((fr.scrubMs() ?: fr.positionMs()).toFloat() / fr.durationMs().coerceAtLeast(1L)).coerceIn(0f, 1f) to fr.scrubLive
        }.collectLatest { (t, live) -> if (light || live) knob.snapTo(t) else knob.animateTo(t, Motion.springRow()) }
    }
    // segments per (chapters, duration), recomputed in the draw phase only when those change
    val segCache = remember(f.chapters) { arrayOfNulls<Pair<Long, List<Pair<Float, Float>>>>(1) }
    Canvas(Modifier.offset(x = TRACK_X.dp, y = (TRACK_Y - 5f).dp).size(TRACK_W.dp, 16.dp).then(layer)) {
        // position / buffer ticks redraw this canvas only (read here, in the draw phase)
        val d = f.durationMs().coerceAtLeast(1L)
        val segs = segCache[0]?.takeIf { it.first == d }?.second ?: segments(f.chapters, d).also { segCache[0] = d to it }
        val w = size.width
        val h = (4f + 2f * grow).dp.toPx()
        val cy = size.height / 2f
        val gap = 2.dp.toPx()
        val played = knob.value
        val buffered = (f.bufferedMs().toFloat() / d).coerceIn(0f, 1f)
        val r = CornerRadius(h / 2f)
        segs.forEachIndexed { i, (a, b) ->
            val x0 = a * w + if (i > 0) gap else 0f
            val x1 = b * w - if (i < segs.lastIndex) gap else 0f
            if (x1 <= x0) return@forEachIndexed
            val top = cy - h / 2f
            drawRoundRect(Color(0x33FFFFFF), Offset(x0, top), Size(x1 - x0, h), r)
            val bx = (buffered * w).coerceIn(x0, x1)
            if (bx > x0) drawRoundRect(Color(0x52FFFFFF), Offset(x0, top), Size(bx - x0, h), r)
            val px = (played * w).coerceIn(x0, x1)
            if (px > x0) drawRoundRect(Color.White, Offset(x0, top), Size(px - x0, h), r)
        }
        if (grow > 0.01f) {
            val kx = played * w
            val kr = 8.dp.toPx() * grow
            drawCircle(Color(0x59000000), kr + 2.dp.toPx(), Offset(kx, cy + 1.dp.toPx()))
            drawCircle(Color(0x2EFFFFFF), kr + 4.dp.toPx() * grow, Offset(kx, cy))
            drawCircle(Color.White, kr, Offset(kx, cy))
        }
    }
}

private fun segments(chapters: List<Chapter>, d: Long): List<Pair<Float, Float>> {
    if (chapters.size < 2) return listOf(0f to 1f)
    return chapters.map { (it.startMs.toFloat() / d).coerceIn(0f, 1f) to (it.endMs.toFloat() / d).coerceIn(0f, 1f) }
        .filter { it.second > it.first }
        .ifEmpty { listOf(0f to 1f) }
}

/**
 * Trick-play preview above the knob (fades in 120 ms, follows the knob with springRow).
 * Shows the exact frame when decoded, else the nearest decoded one (never an empty box once
 * anything is cached), and asks [Thumbnails] for the exact frame; the fetch itself lives in
 * [Thumbnails], so scrubbing on never cancels it.
 */
@Composable
private fun Thumbnail(f: OsdFrame, scrubFocused: Boolean, thumbnails: Thumbnails?, layer: Modifier) {
    val light = LocalLightweight.current
    val preview = f.previewMs()
    val visible = scrubFocused && preview != null
    val a by animateFloatAsState(if (visible) 1f else 0f, tween(Motion.T_FAST), label = "thumbA")
    // while fading out keep pointing where the preview was (not back at the playhead)
    val lastPos = remember { longArrayOf(f.positionMs()) }
    preview?.let { lastPos[0] = it }
    val pos = preview ?: if (a > 0.001f) lastPos[0] else f.positionMs()
    val d = f.durationMs().coerceAtLeast(1L)
    fun xFor(p: Long, dur: Long) = (TRACK_X + TRACK_W * (p.toFloat() / dur.coerceAtLeast(1L)).coerceIn(0f, 1f) - 75f).coerceIn(24f, 960f - 24f - 150f)
    val x = remember { Animatable(xFor(pos, d)) }
    // follows the knob from a snapshotFlow and is applied in the layout phase (offset lambda),
    // so a held key's glide moves it without recomposing
    val frame by rememberUpdatedState(f)
    val shownA by rememberUpdatedState(a)
    LaunchedEffect(light) {
        snapshotFlow { val fr = frame; xFor(fr.previewExactMs() ?: lastPos[0], fr.durationMs()) to fr.scrubLive }
            .collectLatest { (tx, live) -> if (light || live || shownA < 0.01f) x.snapTo(tx) else x.animateTo(tx, Motion.springRow()) }
    }
    val key = thumbnails?.keyFor(pos)
    // ask for the exact frame at most every 120 ms while gliding (always the latest position):
    // a request per drawn frame meant a range read + JPEG decode per frame on the stick
    LaunchedEffect(thumbnails, visible) {
        if (!visible || thumbnails == null) return@LaunchedEffect
        var lastAt = 0L
        snapshotFlow { frame.previewMs() }.collectLatest { p ->
            if (p == null) return@collectLatest
            val wait = 120L - (SystemClock.uptimeMillis() - lastAt)
            if (wait > 0) delay(wait)
            lastAt = SystemClock.uptimeMillis()
            thumbnails.request(p)
        }
    }
    val version = thumbnails?.loaded?.collectAsState()?.value ?: 0
    // last picture shown (plain holder: written during composition, never observed)
    val last = remember(thumbnails) { arrayOfNulls<ImageBitmap>(1) }
    val bmp = remember(thumbnails, key, version) { thumbnails?.nearest(pos) } ?: last[0]
    if (bmp != null) last[0] = bmp
    if (BuildConfig.DEV_LOGS) {
        val exact = bmp != null && thumbnails?.cached(pos) === bmp
        LaunchedEffect(visible, key, bmp) {
            Log.i("LumenThumbs", "preview visible=$visible pos=${pos}ms key=$key picture=${if (bmp == null) "none" else if (exact) "exact" else "nearest"}")
        }
    }
    if (a <= 0.001f) return
    val chapter = chapterLabel(f.chapters, pos)
    Column(
        Modifier.offset { IntOffset(x.value.dp.roundToPx(), (PANEL_TOP - if (thumbnails != null) 128f else 44f).dp.roundToPx()) }
            .width(150.dp).then(layer).graphicsLayer { alpha = a },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (thumbnails != null) {
            val shape = RoundedCornerShape(8.dp)
            Box(Modifier.size(150.dp, 84.dp).clip(shape).background(LumenColors.CardBase).border(1.5.dp, LumenColors.Rim, shape)) {
                bmp?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
            }
        }
        Txt(clockTime(pos), LumenType.style(13.sp, FontWeight.ExtraBold, Color.White, shadow = TextShadowSoft).copy(fontFeatureSettings = "tnum", textAlign = TextAlign.Center), Modifier.padding(top = 7.dp))
        chapter?.let { Txt(it, LumenType.style(10.sp, FontWeight.SemiBold, Color(0xCCEEF1F6), shadow = TextShadowSoft).copy(textAlign = TextAlign.Center), Modifier.padding(top = 1.dp)) }
    }
}

private fun chapterLabel(chapters: List<Chapter>, pos: Long): String? {
    if (chapters.size < 2) return null
    val i = chapters.indexOfLast { it.startMs <= pos }.takeIf { it >= 0 } ?: return null
    val name = chapters[i].title?.trim()?.takeIf { it.isNotEmpty() && !it.matches(Regex("(?i)chapter\\s*\\d+")) }
    return listOfNotNull("Chapter ${i + 1}", name).joinToString(" · ")
}

/** Audio / subtitle chip (`.pc`): focus → 1.06 (springPress), fill → white, text → near-black (110 ms). */
@Composable
private fun Chip(glyph: PlayerGlyph, label: String, tag: String?, focused: Boolean, pressed: Boolean, accent: Boolean = false) {
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "chipF")
    val scale by animateFloatAsState(if (pressed) 0.96f else if (focused) 1.06f else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springPress(), label = "chipS")
    val fg = lerp(if (accent) LumenColors.Accent else TextMain, LumenColors.OnLight, fill)
    val shape = RoundedCornerShape(15.dp)
    Row(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, 0.5f) }
            .height(30.dp)
            .background(lerp(LumenColors.Fill, Color.White, fill), shape)
            .border(1.dp, lerp(LumenColors.Border, Color.White, fill), shape)
            .padding(start = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Canvas(Modifier.size(13.dp).graphicsLayer { alpha = 0.85f }) { drawGlyph(glyph, fg) }
        Txt(label, LumenType.style(11.sp, FontWeight.Bold, fg), Modifier.widthIn(max = 92.dp))
        if (tag != null) Txt(tag, LumenType.style(11.sp, FontWeight.SemiBold, lerp(Color(0xF2AEB6C4), Color(0xB30A0E16), fill)))
    }
}

/** Transport button (`.ib` / `.ib.big`). */
@Composable
private fun RoundIcon(glyph: PlayerGlyph, number: String?, big: Boolean, focused: Boolean, pressed: Boolean) {
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_QUICK), label = "ibF")
    val scale by animateFloatAsState(if (pressed) 0.96f else if (focused) 1.06f else 1f, if (pressed) tween(Motion.T_PRESS) else Motion.springPress(), label = "ibS")
    val size = if (big) 44.dp else 36.dp
    val restBg = if (big) LumenColors.CardFocus else Color.Transparent
    val fg = lerp(if (big) Color.White else Color(0xE0FFFFFF), LumenColors.OnLight, fill)
    Box(
        Modifier.size(size).graphicsLayer { scaleX = scale; scaleY = scale }
            .background(lerp(restBg, Color.White, fill), CircleShape)
            .then(if (big) Modifier.border(1.dp, lerp(LumenColors.Edge, Color.White, fill), CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        // play/pause morph: cross-fade + 90° rotate (160 ms) — §9
        if (glyph == PlayerGlyph.PLAY || glyph == PlayerGlyph.PAUSE) {
            val isPause = glyph == PlayerGlyph.PAUSE
            val m by animateFloatAsState(if (isPause) 1f else 0f, tween(Motion.T_FADE), label = "ppMorph")
            Canvas(Modifier.size(18.dp).graphicsLayer { rotationZ = 90f * (1f - m); alpha = m }) { drawGlyph(PlayerGlyph.PAUSE, fg) }
            Canvas(Modifier.size(18.dp).graphicsLayer { rotationZ = -90f * m; alpha = 1f - m }) { drawGlyph(PlayerGlyph.PLAY, fg) }
        } else {
            Canvas(Modifier.size(20.dp)) { drawGlyph(glyph, fg) }
            if (number != null) Txt(
                number,
                LumenType.style(6.sp, FontWeight.ExtraBold, fg).copy(textAlign = TextAlign.Center),
                Modifier.offset(y = 0.8.dp),
            )
        }
    }
}

/** "[server mark] Direct Play · 4K HEVC · HDR10": the server only as its mark (the top bar names it). */
@Composable
private fun Tech(t: TechLine, kind: ServerKind?) {
    val muted = LumenType.style(9.sp, FontWeight.SemiBold, Color(0xE6AEB6C4), shadow = TextShadowSoft)
    Row(Modifier.height(16.dp), verticalAlignment = Alignment.CenterVertically) {
        // one server connected: no mark / name at all (the source is evident)
        if (!LocalServerMarks.current) Unit
        else if (kind != null) { ServerMark(kind, size = 9.dp); Box(Modifier.width(6.dp)) }
        else { Txt(t.server, muted.copy(color = TextMain, fontWeight = FontWeight.Bold)); Txt("  ·  ", muted) }
        val methodColor = when (t.method) {
            PlayMethod.DIRECT_PLAY -> LumenColors.On
            PlayMethod.DIRECT_STREAM -> LumenColors.Accent
            PlayMethod.TRANSCODE -> Color(0xFFE5B45C)
        }
        Txt(t.method.label, muted.copy(color = methodColor, fontWeight = FontWeight.Bold))
        listOfNotNull(t.video, t.hdr).forEach { Txt(" · $it", muted) }
    }
}

