package com.ribin.lumenplay.ui.phone

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.prefs.Languages
import com.ribin.lumenplay.core.subtitles.OnlineSubtitle
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.player.SubtitleSearchUi
import com.ribin.lumenplay.ui.player.Thumbnails
import com.ribin.lumenplay.ui.player.UpNextUi
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.util.Locale

/*
 * The touch player's overlays: what the TV player shows over the picture (Skip intro, Up Next,
 * notices, Reconnecting…, the scrub preview, the online subtitle search) at phone scale, and
 * the feedback for the touch gestures (double-tap skip, volume / brightness, 2× speed).
 */

/** The TV's small dark pill (notice / Reconnecting…) look. */
private val PillShape = RoundedCornerShape(TvScale.dp(14f))
private fun Modifier.osdPill() = this.background(Color(0xB30A0C12), PillShape).border(1.dp, LumenColors.CardFocus, PillShape)
private val PillText = LumenType.style(TvScale.sp(11f), FontWeight.SemiBold, LumenColors.Text2)

// ── gesture feedback ──────────────────────────────────────────────────────────────────

/** A double-tap skip on [side] (-1 / +1), [totalSec] so far, landing at [targetMs]. */
data class SkipFlash(val side: Int, val totalSec: Int, val targetMs: Long, val at: Long)

/** The double-tap ripple: a soft light from that edge with the skip glyph and "+30 s". */
@Composable
fun BoxScope.SkipFlashOverlay(flash: SkipFlash?, onDone: () -> Unit) {
    val a = remember { Animatable(0f) }
    val held = remember { arrayOfNulls<SkipFlash>(1) }
    if (flash != null) held[0] = flash
    LaunchedEffect(flash) {
        if (flash == null) return@LaunchedEffect
        a.animateTo(1f, tween(Motion.T_FAST))
        delay(650)
        a.animateTo(0f, tween(Motion.T_DIM, easing = Motion.EaseIn))
        onDone()
    }
    val f = held[0] ?: return
    if (a.value <= 0.001f) return
    val left = f.side < 0
    Box(
        Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.36f)
            .graphicsLayer { alpha = a.value }
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        0f to Color(0x2EFFFFFF), 0.6f to Color(0x14FFFFFF), 1f to Color.Transparent,
                        center = Offset(if (left) 0f else size.width, size.height / 2f), radius = size.height * 0.75f,
                    ),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            GlyphIcon(if (left) Glyph.BACK10 else Glyph.FWD30, Color.White, size = 34.dp, stroke = 2.4.dp)
            Txt(PlayerGestures.skipLabel(f.side, f.totalSec), LumenType.style(TvScale.sp(12f), FontWeight.ExtraBold, Color.White, shadow = TextShadowSoft), Modifier.padding(top = 6.dp))
        }
    }
}

/** Volume / brightness while swiping: the TV notice pill with an icon and a level bar. */
@Composable
fun BoxScope.LevelPill(level: Pair<PlayerGestures.Drag, Float>?) {
    val a by animateFloatAsState(if (level != null) 1f else 0f, tween(if (level != null) Motion.T_FAST else Motion.T_DIM), label = "levelA")
    val held = remember { arrayOfNulls<Pair<PlayerGestures.Drag, Float>>(1) }
    if (level != null) held[0] = level
    val (kind, v) = held[0] ?: return
    if (a <= 0.001f) return
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = 28.dp).graphicsLayer { alpha = a }.osdPill().padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (kind == PlayerGestures.Drag.VOLUME) GlyphIcon(Glyph.AUDIO, LumenColors.Text2, size = 16.dp, stroke = 2.dp)
        else Canvas(Modifier.size(16.dp)) {
            val c = center
            val st = 1.8.dp.toPx()
            drawCircle(LumenColors.Text2, size.width * 0.2f, c)
            for (i in 0 until 8) {
                val ang = Math.toRadians(i * 45.0)
                val dx = kotlin.math.cos(ang).toFloat(); val dy = kotlin.math.sin(ang).toFloat()
                drawLine(LumenColors.Text2, c + Offset(dx, dy) * (size.width * 0.34f), c + Offset(dx, dy) * (size.width * 0.48f), st, StrokeCap.Round)
            }
        }
        Box(Modifier.width(120.dp).height(4.dp).background(Color(0x33FFFFFF), RoundedCornerShape(2.dp))) {
            Box(Modifier.fillMaxWidth(v.coerceIn(0f, 1f)).height(4.dp).background(Color.White, RoundedCornerShape(2.dp)))
        }
        Txt("${(v * 100).toInt()} %", PillText.copy(fontFeatureSettings = "tnum"), Modifier.width(40.dp))
    }
}

/** "2× speed" while a long press holds it. */
@Composable
fun BoxScope.SpeedPill(on: Boolean) {
    val a by animateFloatAsState(if (on) 1f else 0f, tween(Motion.T_FAST), label = "speedA")
    if (a <= 0.001f) return
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = 28.dp).graphicsLayer { alpha = a }.osdPill().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.PLAY, LumenColors.Text2, size = 11.dp)
        GlyphIcon(Glyph.PLAY, LumenColors.Text2, Modifier.offset(x = (-3).dp), size = 11.dp)
        Txt("2× speed", PillText, Modifier.padding(start = 4.dp))
    }
}

/** Volume (music stream) and this window's brightness for the vertical swipes. */
class Levels(private val activity: Activity?, private val audio: AudioManager?) {
    private val maxVolume get() = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0

    fun volume(): Float {
        val a = audio ?: return 0f
        val max = maxVolume
        return if (max > 0) a.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max else 0f
    }

    fun setVolume(v: Float) {
        // (Do Not Disturb can refuse volume changes)
        runCatching { audio?.setStreamVolume(AudioManager.STREAM_MUSIC, PlayerGestures.volumeStep(v, maxVolume), 0) }
    }

    fun brightness(): Float {
        val w = activity?.window ?: return 0.5f
        val b = w.attributes.screenBrightness
        if (b >= 0f) return b
        return runCatching { Settings.System.getInt(activity!!.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
    }

    fun setBrightness(v: Float) {
        val w = activity?.window ?: return
        w.attributes = w.attributes.apply { screenBrightness = v.coerceIn(0.01f, 1f) }
    }

    /** Back to the system brightness (leaving the player). */
    fun reset() {
        val w = activity?.window ?: return
        w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }
}

@Composable
fun rememberLevels(): Levels {
    val ctx = LocalContext.current
    val levels = remember(ctx) { Levels(ctx as? Activity, ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager) }
    DisposableEffect(levels) { onDispose { levels.reset() } }
    return levels
}

// ── scrub preview ─────────────────────────────────────────────────────────────────────

/**
 * The TV's seek preview for touch: the trick-play frame (when the title has previews) with the
 * time and chapter, over the scrub point, just above the control panel ([panelH] px tall).
 */
@Composable
fun BoxScope.ScrubPreview(scrubMs: Long?, durationMs: Long, chapters: List<Chapter>, thumbnails: Thumbnails?, panelH: Int) {
    val a by animateFloatAsState(if (scrubMs != null) 1f else 0f, tween(Motion.T_FAST), label = "previewA")
    val lastPos = remember { longArrayOf(0L) }
    scrubMs?.let { lastPos[0] = it }
    val pos = scrubMs ?: lastPos[0]
    val posNow by rememberUpdatedState(scrubMs)
    // ask for the exact frame at most every 120 ms while dragging (always the latest position)
    LaunchedEffect(thumbnails) {
        if (thumbnails == null) return@LaunchedEffect
        var lastAt = 0L
        snapshotFlow { posNow }.collectLatest { p ->
            if (p == null) return@collectLatest
            val wait = 120L - (SystemClock.uptimeMillis() - lastAt)
            if (wait > 0) delay(wait)
            lastAt = SystemClock.uptimeMillis()
            thumbnails.request(p)
        }
    }
    val version = thumbnails?.loaded?.collectAsState()?.value ?: 0
    val last = remember(thumbnails) { arrayOfNulls<ImageBitmap>(1) }
    val key = thumbnails?.keyFor(pos)
    val bmp = remember(thumbnails, key, version) { thumbnails?.nearest(pos) } ?: last[0]
    if (bmp != null) last[0] = bmp
    if (a <= 0.001f) return
    val density = LocalDensity.current
    val w = TvScale.dp(150f)
    BoxWithConstraints(Modifier.matchParentSize()) {
        val frac = if (durationMs > 0) (pos.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
        val x = (maxWidth * frac - w / 2).coerceIn(12.dp, (maxWidth - w - 12.dp).coerceAtLeast(12.dp))
        Column(
            Modifier.align(Alignment.BottomStart).width(w)
                .offset { IntOffset(x.roundToPx(), -(panelH + with(density) { 10.dp.roundToPx() })) }
                .graphicsLayer { alpha = a },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (thumbnails != null) {
                val shape = RoundedCornerShape(10.dp)
                Box(Modifier.size(w, w * 9f / 16f).clip(shape).background(LumenColors.CardBase).border(1.5.dp, LumenColors.Rim, shape)) {
                    bmp?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                }
            }
            Txt(clock(pos), LumenType.style(TvScale.sp(13f), FontWeight.ExtraBold, Color.White, shadow = TextShadowSoft).copy(fontFeatureSettings = "tnum", textAlign = TextAlign.Center), Modifier.padding(top = 7.dp))
            chapterAt(chapters, pos)?.let {
                Txt(it, LumenType.style(TvScale.sp(10f), FontWeight.SemiBold, Color(0xCCEEF1F6), shadow = TextShadowSoft).copy(textAlign = TextAlign.Center), Modifier.padding(top = 1.dp))
            }
        }
    }
}

private fun chapterAt(chapters: List<Chapter>, pos: Long): String? {
    if (chapters.size < 2) return null
    val i = chapters.indexOfLast { it.startMs <= pos }.takeIf { it >= 0 } ?: return null
    return chapters[i].title?.takeIf { it.isNotBlank() } ?: "Chapter ${i + 1}"
}

// ── Skip / Up Next / notices ─────────────────────────────────────────────────────────

/** "Skip intro ›": the TV's pill, lit (it is the one action on screen); [lift] above the panel. */
@Composable
fun BoxScope.PhoneSkipButton(label: String?, lift: Dp, onSkip: () -> Unit) {
    val held = remember { arrayOf("") }
    if (label != null) held[0] = label
    AnimatedVisibility(
        label != null, Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = lift),
        enter = fadeIn(tween(200)), exit = fadeOut(tween(260)),
    ) {
        val shape = RoundedCornerShape(TvScale.dp(10f))
        // the 44 dp pill sits in a 48 dp touch area
        Box(Modifier.press(0.96f, onClick = onSkip).padding(vertical = 2.dp)) {
            Row(
                Modifier.height(TvScale.dp(36f)).background(Color.White, shape).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Txt(held[0], PT.Button.copy(color = LumenColors.OnLight))
                GlyphIcon(Glyph.CHEVRON, LumenColors.OnLight, size = 14.dp, stroke = 2.4.dp)
            }
        }
    }
}

/** The TV's Up Next card at phone scale: tap plays now, ✕ dismisses. */
@Composable
fun BoxScope.PhoneUpNextCard(next: UpNextUi?, lift: Dp, onPlay: () -> Unit, onDismiss: () -> Unit) {
    val slidePx = with(LocalDensity.current) { 16.dp.roundToPx() }
    AnimatedVisibility(
        visible = next != null,
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = lift),
        enter = fadeIn(tween(220)) + slideInHorizontally(tween(260, easing = Motion.EaseOut)) { slidePx },
        exit = fadeOut(tween(Motion.T_DIM)) + slideOutHorizontally(tween(Motion.T_UI, easing = Motion.EaseIn)) { slidePx },
    ) {
        val n = remember { arrayOfNulls<UpNextUi>(1) }
        if (next != null) n[0] = next
        val u = n[0] ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(TvScale.dp(12f))
        Box {
            Column(
                Modifier.width(TvScale.dp(236f)).press(0.97f, onClick = onPlay)
                    .background(Color(0xB30A0C12), shape).border(1.dp, LumenColors.Border, shape).clip(shape),
            ) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(TvScale.dp(82f), TvScale.dp(46f)).clip(RoundedCornerShape(8.dp))) {
                        PhoneArt(u.item, u.item.still ?: u.item.backdrop ?: u.item.poster, TvScale.dp(82f), TvScale.dp(46f), Modifier.fillMaxSize())
                    }
                    Column(Modifier.padding(start = 10.dp, end = 18.dp)) {
                        Txt("UP NEXT", PT.Label.copy(color = LumenColors.Accent))
                        Txt(u.item.title, PT.CardTitle.copy(color = Color.White), Modifier.padding(top = 2.dp))
                        val left = ((u.remainingMs + 999) / 1000).coerceAtLeast(0)
                        val line = listOfNotNull(Format.episodeCode(u.item), if (u.counting) "Playing in $left s" else "Tap to play").joinToString(" · ")
                        Txt(line, PT.Small.copy(color = LumenColors.Muted), Modifier.padding(top = 1.dp))
                    }
                }
                if (u.counting && u.totalMs > 0) {
                    val frac by animateFloatAsState(1f - u.remainingMs.toFloat() / u.totalMs, tween(260), label = "nextP")
                    Box(Modifier.fillMaxWidth().height(2.dp).background(LumenColors.CardFocus)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0f, 1f)).background(LumenColors.ProgressBrush))
                    }
                }
            }
            // ✕: a 22 dp disc in a 48 dp touch area on the card's corner
            Box(
                Modifier.align(Alignment.TopEnd).offset(x = 14.dp, y = (-14).dp).size(48.dp).press(0.9f, onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(22.dp).background(Color(0xE60B0E15), CircleShape).border(1.dp, LumenColors.Border, CircleShape), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.CLOSE, LumenColors.Text2, size = 11.dp, stroke = 2.dp)
                }
            }
        }
    }
}

/** One-line transient message (auto-skip, fallback, "Subtitles added"), top-centre, 2.4 s. */
@Composable
fun BoxScope.PhoneNotice(text: String?, id: Int) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(id) {
        if (text == null || id == 0) return@LaunchedEffect
        a.animateTo(1f, tween(Motion.T_DIM))
        delay(2400)
        a.animateTo(0f, tween(300, easing = Motion.EaseIn))
    }
    if (a.value <= 0.001f || text == null) return
    Box(Modifier.align(Alignment.TopCenter).padding(top = 28.dp).graphicsLayer { alpha = a.value }.osdPill().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Txt(text, PillText)
    }
}

/** "Reconnecting…" while the stream rides out a network drop (after 600 ms, as on the TV). */
@Composable
fun BoxScope.PhoneReconnecting(show: Boolean) {
    val a by animateFloatAsState(if (show) 1f else 0f, tween(if (show) 260 else 220, delayMillis = if (show) 600 else 0), label = "recoA")
    if (a <= 0.001f) return
    Row(
        Modifier.align(Alignment.TopCenter).padding(top = 28.dp).graphicsLayer { alpha = a }.osdPill().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(6.dp).background(Color(0xFFE5B45C), CircleShape))
        Txt("Reconnecting…", PillText)
    }
}

// ── online subtitles ──────────────────────────────────────────────────────────────────

/** Subtitles → Search online… : the TV's OpenSubtitles results as a bottom sheet. */
@Composable
fun PhoneSubtitleSearch(state: SubtitleSearchUi?, onRetry: () -> Unit, onPick: (OnlineSubtitle) -> Unit, onClose: () -> Unit) {
    val held = remember { arrayOfNulls<SubtitleSearchUi>(1) }
    if (state != null) held[0] = state
    val s = held[0]
    PhoneSheet(state != null, "Find subtitles", onClose) {
        if (s == null) return@PhoneSheet
        Txt(s.header, PT.Small, Modifier.padding(bottom = 4.dp))
        s.downloadError?.let { Txt(it, PT.Body.copy(color = LumenColors.Danger), Modifier.padding(top = 6.dp), maxLines = 2) }
        when {
            s.loading -> Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Spinner(size = 18.dp)
                Txt("Searching…", PT.Waiting, Modifier.padding(start = 12.dp))
            }
            s.results.isEmpty() -> {
                Txt(
                    if (s.needsKey) "Add your OpenSubtitles API key in Settings → Subtitles → Online subtitles to search from here." else s.error ?: "Nothing found.",
                    PT.Body, Modifier.padding(top = 10.dp), maxLines = 4,
                )
                PillBtn(if (s.needsKey) "Close" else "Search again", Modifier.padding(top = 16.dp).fillMaxWidth(), onClick = if (s.needsKey) onClose else onRetry)
            }
            else -> s.results.forEach { r ->
                val busy = s.downloading == r.key
                Row(
                    Modifier.padding(top = 8.dp).fillMaxWidth().press(0.98f, enabled = s.downloading == null) { onPick(r) }
                        .glass(12.dp, base = LumenColors.Glass).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Txt(r.language?.let { Languages.name(it) } ?: r.languageCode, PT.Button.copy(color = LumenColors.Text))
                        Txt(if (busy) "Downloading…" else resultTags(r), PT.Small.copy(color = if (busy) LumenColors.Accent else LumenColors.Muted2), Modifier.padding(top = 2.dp))
                        Txt(r.release, PT.Small.copy(color = LumenTokens.Colors.CardSub), Modifier.padding(top = 2.dp), maxLines = 2)
                    }
                    if (busy) Spinner(Modifier.padding(start = 10.dp), size = 16.dp)
                }
            }
        }
    }
}

private fun resultTags(r: OnlineSubtitle): String = listOfNotNull(
    r.provider,
    "Matches this file".takeIf { r.hashMatch },
    "SDH".takeIf { r.hearingImpaired },
    "Foreign parts".takeIf { r.foreignPartsOnly },
    "AI translated".takeIf { r.machineTranslated },
    "Trusted".takeIf { r.trusted },
    r.fps?.let { "%.3f fps".format(Locale.US, it).replace(".000", "") },
    "${compact(r.downloads)} downloads".takeIf { r.serverId == null || r.downloads > 0 },
).joinToString(" · ")

private fun compact(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(Locale.US, n / 1_000_000f).replace(".0M", "M")
    n >= 1_000 -> "%.1fk".format(Locale.US, n / 1_000f).replace(".0k", "k")
    else -> n.toString()
}
