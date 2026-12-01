package com.ribin.lumenplay.ui.phone

import android.app.Activity
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.ui.player.PlayerPhase
import com.ribin.lumenplay.ui.player.PlayerViewModel
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenTokens
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import java.util.Date
import kotlinx.coroutines.delay

/** What the touch OSD shows (stateless, so the demo / screenshots can draw it too). */
data class ChromeState(
    val kind: ServerKind,
    val title: String,
    val sub: String?,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val chapters: List<Chapter> = emptyList(),
    val audio: Pair<String, String?>? = null,
    val subtitles: Pair<String, String?> = "Off" to null,
    val sleep: String? = null,
    val tech: TechLine? = null,
    val loading: Boolean = false,
    val zoom: Boolean = false,
)

/**
 * The player on phones: the TV's PlayerViewModel and video layer under the TV's OSD adapted to
 * touch (ui/player/PlayerOsd): title block top left with Back, clock · "ends at" top right,
 * and the dark glass control panel rising from the bottom — chaptered scrubber, times, the
 * audio / subtitle / sleep chips, the transport in the middle, the "Playing from …" line.
 * Tap toggles it (hides after 3.5 s of playback); double-tap left / right skips; drag the
 * scrubber; pinch out / in (or the Zoom chip) fills the screen / fits the whole picture.
 */
@Composable
fun PhonePlayer(vm: PlayerViewModel, onExit: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val host = LocalVideoHost.current
    val player = vm.player
    val ctx = LocalContext.current
    val view = LocalView.current
    ImmersivePlayer()
    // phones: no on-screen Back; the system Back gesture leaves the player the same way
    BackHandler(onBack = onExit)
    DisposableEffect(host) {
        host?.active = true
        onDispose { host?.player = null; host?.active = false; host?.zoom = false }
    }
    LaunchedEffect(host, player) { host?.player = player }
    LaunchedEffect(host, vm.settings.subtitles) { host?.subtitles = vm.settings.subtitles }
    DisposableEffect(Unit) {
        val theme = (ctx.applicationContext as LumenPlayApp).graph.themeMusic
        theme.stopForPlayback(block = true)
        onDispose { theme.unblock() }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> vm.onPause()
                Lifecycle.Event.ON_STOP -> vm.onStop()
                Lifecycle.Event.ON_START -> vm.onStart()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        val l = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying } }
        p.addListener(l)
        playing = p.isPlaying
        try { while (true) { position = vm.mediaPositionMs(); delay(250) } } finally { p.removeListener(l) }
    }
    DisposableEffect(playing) { view.keepScreenOn = playing; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(ui.phase) { if (ui.phase == PlayerPhase.ENDED) onExit() }

    var sheet by remember { mutableStateOf<String?>(null) }
    val item = ui.item
    val episode = item?.type == MediaType.EPISODE
    val state = ChromeState(
        kind = item?.server?.kind ?: ServerKind.PLEX,
        title = ui.title,
        sub = ui.subtitle,
        playing = playing,
        positionMs = position,
        durationMs = vm.durationMs(),
        chapters = ui.chapters,
        audio = ui.audio?.let { TrackPicker.audioLabel(it) },
        subtitles = ui.subtitleTrack?.let { TrackPicker.subtitleLabel(it) } ?: ("Off" to null),
        sleep = if (ui.sleep == SleepOption.OFF) null else ui.sleep.label(episode),
        tech = ui.tech,
        loading = ui.buffering || ui.phase == PlayerPhase.LOADING,
        zoom = host?.zoom == true,
    )
    Box(Modifier.fillMaxSize()) {
        PlayerChrome(
            state,
            onBack = onExit,
            onToggle = vm::togglePlay,
            onSeek = vm::seekTo,
            onAudio = { sheet = "audio" },
            onSubtitles = { sheet = "subs" },
            onSleep = { sheet = "sleep" },
            onZoom = { z -> host?.zoom = z },
            pinned = ui.phase != PlayerPhase.PLAYING || sheet != null,
        )
        if (ui.phase == PlayerPhase.ERROR) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(ui.error ?: "This video can't be played.", PT.Lead.copy(color = LumenColors.Text), maxLines = 4)
            PillBtn("Back", Modifier.padding(top = 16.dp), onClick = onExit)
        }
        PhoneSheet(ui.phase == PlayerPhase.ASK_RESUME && ui.resumeAskMs != null, ui.title, onExit) {
            Txt("Resume from ${clock(ui.resumeAskMs ?: 0L)}", PT.Lead, Modifier.padding(bottom = 18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillBtn("Resume", primary = true, onClick = { vm.answerResume(true) })
                PillBtn("Start from the beginning", onClick = { vm.answerResume(false) })
            }
        }
        PhoneSheet(sheet == "audio", "Audio", { sheet = null }) {
            ui.audioTracks.forEach { t ->
                val (a, b) = TrackPicker.audioLabel(t)
                OptionRow(a, b, t.id == ui.audio?.id) { vm.selectAudio(t); sheet = null }
            }
        }
        PhoneSheet(sheet == "subs", "Subtitles", { sheet = null }) {
            OptionRow("Off", null, ui.subtitleTrack == null) { vm.selectSubtitle(null); sheet = null }
            ui.subtitleTracks.forEach { t ->
                val (a, b) = TrackPicker.subtitleLabel(t)
                OptionRow(a, b, t.id == ui.subtitleTrack?.id) { vm.selectSubtitle(t); sheet = null }
            }
        }
        PhoneSheet(sheet == "sleep", "Sleep timer", { sheet = null }) {
            SleepOption.entries.forEach { o -> OptionRow(o.label(episode), null, o == ui.sleep) { vm.setSleep(o); sheet = null } }
        }
    }
}

@Composable
private fun OptionRow(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 8.dp).fillMaxWidth().press(0.98f, onClick = onClick).height(TvScale.dp(42f))
            .glass(12.dp, base = if (selected) Color(0x1A8FB9FF) else LumenColors.Glass).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, PT.Button.copy(color = LumenColors.Text))
            detail?.let { Txt(it, PT.Small) }
        }
        if (selected) GlyphIcon(Glyph.CHECK, LumenColors.Accent, size = 18.dp)
    }
}

private val TitleShadow = Shadow(Color(0x99000000), Offset(0f, 2f), 18f)
private val TimeStyle = LumenType.style(TvScale.sp(11f), FontWeight.Bold, LumenTokens.Colors.Button, shadow = TextShadowSoft)

/**
 * The TV OSD for touch, stateless. [pinned] keeps it up (paused, a sheet, loading); otherwise a
 * tap on the picture toggles it and it fades after 3.5 s; the panel rises 12 dp as it appears.
 */
@Composable
fun PlayerChrome(
    s: ChromeState,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onAudio: () -> Unit,
    onSubtitles: () -> Unit,
    onSleep: () -> Unit,
    onZoom: (Boolean) -> Unit = {},
    pinned: Boolean = false,
) {
    var visible by remember { mutableStateOf(true) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    val show = visible || pinned || !s.playing || scrubMs != null
    LaunchedEffect(show, touchedAt, s.playing) {
        if (show && s.playing && !pinned && scrubMs == null) { delay(3500); visible = false }
    }
    val shown by animateFloatAsState(if (show) 1f else 0f, tween(if (show) 160 else 220), label = "osd")
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000L - now % 1000L) } }
    val ctx = LocalContext.current
    val timeFmt = remember(ctx) { DateFormat.getTimeFormat(ctx) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { visible = !visible; touchedAt = System.nanoTime() },
                    onDoubleTap = { o ->
                        val third = size.width / 3f
                        if (o.x < third) onSeek((s.positionMs - 10_000).coerceAtLeast(0)) else if (o.x > 2 * third) onSeek(s.positionMs + 30_000)
                        touchedAt = System.nanoTime()
                    },
                )
            }
            .pointerInput(s.zoom) {
                // pinch: out = fill the screen, in = the whole picture
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom > 1.08f && !s.zoom) onZoom(true) else if (zoom < 0.92f && s.zoom) onZoom(false)
                }
            },
    ) {
        // centred in the same safe area as the play button (landscape: the camera cutout makes the
        // side insets uneven, so the screen's centre isn't the button's)
        if (s.loading) Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Spinner(Modifier.align(Alignment.Center), size = 36.dp)
        }
        if (shown > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
            // TV gradients: top 150, bottom 170 (canvas dp)
            Box(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent))))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(190.dp).background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0x8C000000))))
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                // title block (TV: source mark + label, 22 sp ExtraBold title, 12 sp subtitle) with Back
                Row(Modifier.padding(start = 16.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                    Column(Modifier.padding(top = 2.dp).widthIn(max = 560.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ServerMark(s.kind, size = 11.dp)
                            Txt(s.kind.label().uppercase(), PT.Source, Modifier.padding(start = 6.dp))
                        }
                        Txt(s.title, LumenType.style(TvScale.sp(19f), FontWeight.ExtraBold, Color.White, letterSpacing = (-0.2).sp, shadow = TitleShadow), Modifier.padding(top = 3.dp))
                        s.sub?.let { Txt(it, LumenType.style(TvScale.sp(10.5f), FontWeight.SemiBold, Color(0xC7EEF1F6), shadow = TextShadowSoft), Modifier.padding(top = 2.dp)) }
                    }
                }
                // clock · ends at (TV top right)
                Row(Modifier.align(Alignment.TopEnd).padding(end = 20.dp, top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Txt(timeFmt.format(Date(now)), LumenType.style(TvScale.sp(12f), FontWeight.Medium, LumenColors.Text2, shadow = TextShadowSoft))
                    if (s.durationMs > 0) Txt(
                        "  · ends ${timeFmt.format(java.util.Date(now + (s.durationMs - s.positionMs).coerceAtLeast(0)))}",
                        LumenType.style(TvScale.sp(10f), FontWeight.Medium, LumenColors.Text2.copy(alpha = 0.6f), shadow = TextShadowSoft),
                    )
                }
                // the transport in the middle of the picture on a phone (thumb reach), over a soft
                // radial darkening so it reads on a bright frame (the video can't be blurred: it is
                // a separate hardware surface)
                Box(
                    Modifier.align(Alignment.Center).size(560.dp, 360.dp).drawBehind {
                        // an elliptical falloff that reaches transparent well inside the box (no edges)
                        val r = size.height / 2f
                        scale(size.width / size.height, 1f) {
                            drawCircle(
                                Brush.radialGradient(
                                    0f to Color(0x80000000), 0.4f to Color(0x59000000), 0.75f to Color(0x1A000000), 1f to Color.Transparent,
                                    center = center, radius = r,
                                ),
                                radius = r, center = center,
                            )
                        }
                    },
                )
                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                    RoundIcon(Glyph.BACK10, "10", big = false) { onSeek((s.positionMs - 10_000).coerceAtLeast(0)); touchedAt = System.nanoTime() }
                    RoundIcon(if (s.playing) Glyph.PAUSE else Glyph.PLAY, null, big = true) { onToggle(); touchedAt = System.nanoTime() }
                    RoundIcon(Glyph.FWD30, "30", big = false) { onSeek(s.positionMs + 30_000); touchedAt = System.nanoTime() }
                }
                // the TV control panel: dark glass rising from the bottom edge
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp)
                        .graphicsLayer { translationY = (1f - shown) * 12.dp.toPx() }
                        .background(Brush.verticalGradient(listOf(Color(0xC20B0E15), Color(0xEB06080D))), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .border(1.dp, Brush.verticalGradient(0f to Color(0x2EFFFFFF), 0.45f to LumenColors.Glass, 0.8f to Color.Transparent), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
                ) {
                    val shownMs = scrubMs ?: s.positionMs
                    Scrubber(shownMs, s.durationMs, s.chapters, Modifier.fillMaxWidth(),
                        onScrub = { scrubMs = it }, onRelease = { ms -> scrubMs = null; onSeek(ms); touchedAt = System.nanoTime() })
                    Row(Modifier.fillMaxWidth()) {
                        Txt(clock(shownMs), TimeStyle)
                        Box(Modifier.weight(1f))
                        Txt("−" + clock((s.durationMs - shownMs).coerceAtLeast(0)), TimeStyle)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.audio?.let { OsdChip(Glyph.AUDIO, it.first, it.second, onClick = onAudio) }
                        OsdChip(Glyph.SUBS, s.subtitles.first, s.subtitles.second, onClick = onSubtitles)
                        OsdChip(Glyph.MOON, s.sleep ?: "Sleep", null, accent = s.sleep != null, onClick = onSleep)
                        OsdChip(Glyph.ZOOM, if (s.zoom) "Fill" else "Fit", null, accent = s.zoom) { onZoom(!s.zoom) }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { s.tech?.let { Tech(it, s.kind) } }
                    }
                }
            }
        }
    }
}

/** TV `.pc` chip: 30 dp glass pill, glyph + label (+ a muted tag), at phone scale. */
@Composable
private fun OsdChip(glyph: Glyph, label: String, tag: String?, accent: Boolean = false, onClick: () -> Unit) {
    val fg = if (accent) LumenColors.Accent else LumenColors.Text2
    val shape = RoundedCornerShape(TvScale.dp(15f))
    Row(
        Modifier.press(0.95f, onClick = onClick).height(TvScale.dp(30f)).background(LumenColors.Fill, shape).border(1.dp, LumenColors.Border, shape)
            .padding(start = 11.dp, end = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        GlyphIcon(glyph, fg.copy(alpha = 0.85f), size = TvScale.dp(13f), stroke = 1.8.dp)
        Txt(label, LumenType.style(TvScale.sp(10.5f), FontWeight.Bold, fg), Modifier.widthIn(max = 120.dp))
        if (tag != null) Txt(tag, LumenType.style(TvScale.sp(10.5f), FontWeight.SemiBold, Color(0xF2AEB6C4)))
    }
}

/** TV transport button (`.ib` / `.ib.big`: 36 / 44 dp) at phone scale; the big one is glass. */
@Composable
private fun RoundIcon(g: Glyph, number: String?, big: Boolean, onClick: () -> Unit) {
    val size: Dp = TvScale.dp(if (big) 48f else 40f)
    // dark glass discs (55–62 % black) with the TV's fine light rim and a soft drop shadow, so
    // they read over a bright frame; play / pause is the bigger, brighter-rimmed one
    Box(
        Modifier.press(0.9f, onClick = onClick).size(size)
            .shadow(if (big) 14.dp else 10.dp, CircleShape, ambientColor = Color.Black, spotColor = Color.Black)
            .background(if (big) Color(0x9E000000) else Color(0x8C000000), CircleShape)
            .border(if (big) 1.5.dp else 1.dp, if (big) Color(0x66FFFFFF) else Color(0x33FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        // crisp white icon on a subtle shadow
        GlyphIcon(g, Color(0x4D000000), Modifier.offset(y = 1.dp), size = size * 0.46f, stroke = 2.2.dp)
        GlyphIcon(g, Color.White, size = size * 0.46f, stroke = 2.2.dp)
        if (number != null) Txt(number, LumenType.style(8.sp, FontWeight.ExtraBold, Color.White, shadow = TextShadowSoft))
    }
}

/** "Playing from Plex · Direct Play · 4K HEVC · HDR10" (the TV's tech line). */
@Composable
private fun Tech(t: TechLine, kind: ServerKind) {
    val muted = LumenType.style(TvScale.sp(9.5f), FontWeight.SemiBold, Color(0xE6AEB6C4))
    Row(verticalAlignment = Alignment.CenterVertically) {
        ServerMark(kind, size = 11.dp)
        Txt("  Playing from ", muted)
        Txt(t.server, muted.copy(color = LumenColors.Text2, fontWeight = FontWeight.Bold))
        Txt("  ·  ", muted)
        val methodColor = when (t.method) {
            PlayMethod.DIRECT_PLAY -> LumenColors.On
            PlayMethod.DIRECT_STREAM -> LumenColors.Accent
            PlayMethod.TRANSCODE -> Color(0xFFE5B45C)
        }
        Txt(t.method.label, muted.copy(color = methodColor, fontWeight = FontWeight.Bold))
        listOfNotNull(t.video, t.hdr).forEach { Txt(" · $it", muted) }
    }
}

/** The TV's chaptered scrubber (played white, track 25 % white, knob): drag to scrub, tap to jump. */
@Composable
private fun Scrubber(posMs: Long, durMs: Long, chapters: List<Chapter>, modifier: Modifier, onScrub: (Long) -> Unit, onRelease: (Long) -> Unit) {
    var last by remember { mutableLongStateOf(0L) }
    fun at(x: Float, w: Int) = if (durMs <= 0 || w <= 0) 0L else ((x / w).coerceIn(0f, 1f) * durMs).toLong().coerceAtMost((durMs - 1000).coerceAtLeast(0))
    Canvas(
        modifier.height(30.dp)
            .pointerInput(durMs) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> last = at(o.x, size.width); onScrub(last) },
                    onDragEnd = { onRelease(last) },
                    onDragCancel = { onRelease(last) },
                    onHorizontalDrag = { c, _ -> last = at(c.position.x, size.width); onScrub(last) },
                )
            }
            .pointerInput(durMs) { detectTapGestures { o -> onRelease(at(o.x, size.width)) } },
    ) {
        val h = 4.dp.toPx()
        val y = size.height / 2 - h / 2
        val f = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
        val gap = 4.dp.toPx()
        val bounds = chapters.filter { durMs > 0 && it.startMs in 1 until durMs }.map { it.startMs.toFloat() / durMs }
        val edges = (listOf(0f) + bounds + listOf(1f)).distinct().sorted()
        for (i in 0 until edges.size - 1) {
            val x0 = edges[i] * size.width + if (i > 0) gap / 2 else 0f
            val x1 = edges[i + 1] * size.width - if (i < edges.size - 2) gap / 2 else 0f
            if (x1 <= x0) continue
            drawRoundRect(Color(0x40FFFFFF), Offset(x0, y), Size(x1 - x0, h), CornerRadius(h / 2))
            val fx = f * size.width
            if (fx > x0) drawRoundRect(Color.White, Offset(x0, y), Size(minOf(fx, x1) - x0, h), CornerRadius(h / 2))
        }
        drawCircle(Color.White, 7.dp.toPx(), Offset(f * size.width, size.height / 2))
    }
}

fun clock(ms: Long): String {
    val s = (ms.coerceAtLeast(0) / 1000).toInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Landscape + hidden system bars while the player is open; restored on exit. */
@Composable
private fun ImmersivePlayer() {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(activity) {
        PhoneWindow.player(activity, true)
        onDispose { PhoneWindow.player(activity, false) }
    }
}
