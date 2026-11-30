package com.ribin.lumenplay.ui.phone

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.playback.Chapter
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.ui.player.PlayerPhase
import com.ribin.lumenplay.ui.player.PlayerViewModel
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay

/** What the touch chrome shows (stateless, so the demo / screenshots can draw it too). */
data class ChromeState(
    val kind: ServerKind,
    val title: String,
    val sub: String?,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val chapters: List<Chapter> = emptyList(),
    val audio: String = "Audio",
    val subtitles: String = "Off",
    val sleep: String = "Sleep",
    val loading: Boolean = false,
)

/**
 * The player on phones: the TV's PlayerViewModel (stream decisions, fallbacks, resume, progress
 * reports, tracks, sleep) and its video layer, under a touch chrome in the web phone mode's
 * style (styles/mobile/player.css): back + source + title on top, −10 / play / +30 in the
 * middle, the chapter scrubber and track pills at the bottom. Tap toggles it; it hides after
 * 3.5 s of playback. Landscape + immersive while open.
 */
@Composable
fun PhonePlayer(vm: PlayerViewModel, onExit: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val host = LocalVideoHost.current
    val player = vm.player
    val ctx = LocalContext.current
    val view = LocalView.current
    ImmersivePlayer()
    DisposableEffect(host) {
        host?.active = true
        onDispose { host?.player = null; host?.active = false }
    }
    LaunchedEffect(host, player) { host?.player = player }
    LaunchedEffect(host, vm.settings.subtitles) { host?.subtitles = vm.settings.subtitles }
    DisposableEffect(Unit) {
        val theme = (ctx.applicationContext as com.ribin.lumenplay.LumenPlayApp).graph.themeMusic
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
    val state = ChromeState(
        kind = item?.server?.kind ?: ServerKind.PLEX,
        title = ui.title,
        sub = ui.subtitle,
        playing = playing,
        positionMs = position,
        durationMs = vm.durationMs(),
        chapters = ui.chapters,
        audio = ui.audio?.let { TrackPicker.audioLabel(it).let { (a, b) -> listOfNotNull(a, b).joinToString(" ") } } ?: "Audio",
        subtitles = ui.subtitleTrack?.let { TrackPicker.subtitleLabel(it).first } ?: "Off",
        sleep = if (ui.sleep == SleepOption.OFF) "Sleep" else ui.sleep.label(item?.type == com.ribin.lumenplay.core.model.MediaType.EPISODE),
        loading = ui.buffering || ui.phase == PlayerPhase.LOADING,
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
            pinned = ui.phase != PlayerPhase.PLAYING || sheet != null,
        )
        when (ui.phase) {
            PlayerPhase.ERROR -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt(ui.error ?: "This video can't be played.", PT.Lead.copy(color = LumenColors.Text), maxLines = 4)
                PillBtn("Back", Modifier.padding(top = 16.dp), onClick = onExit)
            }
            else -> Unit
        }
        PhoneSheet(ui.phase == PlayerPhase.ASK_RESUME && ui.resumeAskMs != null, ui.title, onExit) {
            Txt("Resume from ${clock(ui.resumeAskMs ?: 0L)}?", PT.Lead, Modifier.padding(bottom = 18.dp))
            PillBtn("Resume", Modifier.fillMaxWidth(), primary = true, onClick = { vm.answerResume(true) })
            PillBtn("Start over", Modifier.fillMaxWidth().padding(top = 12.dp), onClick = { vm.answerResume(false) })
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
            SleepOption.entries.forEach { o ->
                OptionRow(o.label(item?.type == com.ribin.lumenplay.core.model.MediaType.EPISODE), null, o == ui.sleep) { vm.setSleep(o); sheet = null }
            }
        }
    }
}

@Composable
private fun OptionRow(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 8.dp).fillMaxWidth().press(0.98f, onClick = onClick).height(54.dp)
            .glass(14.dp, base = if (selected) Color(0x1A8FB9FF) else Color(0x0AFFFFFF)).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(title, PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp))
            detail?.let { Txt(it, PT.Small) }
        }
        if (selected) GlyphIcon(Glyph.CHECK, LumenColors.Accent, size = 18.dp)
    }
}

/**
 * The touch chrome, stateless. [pinned] keeps it up (paused, a sheet, loading); otherwise a tap
 * on the picture toggles it and it fades after 3.5 s.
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
    pinned: Boolean = false,
) {
    var visible by remember { mutableStateOf(true) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    val show = visible || pinned || !s.playing || scrubMs != null
    LaunchedEffect(show, touchedAt, s.playing) {
        if (show && s.playing && !pinned && scrubMs == null) { delay(3500); visible = false }
    }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures(
                onTap = { visible = !visible; touchedAt = System.nanoTime() },
                onDoubleTap = { o ->
                    // double tap: left third −10 s, right third +30 s (the TV remote's steps)
                    val third = size.width / 3f
                    if (o.x < third) onSeek((s.positionMs - 10_000).coerceAtLeast(0)) else if (o.x > 2 * third) onSeek(s.positionMs + 30_000)
                    touchedAt = System.nanoTime()
                },
            )
        },
    ) {
        if (s.loading) Spinner(Modifier.align(Alignment.Center), size = 40.dp)
        AnimatedVisibility(show, enter = fadeIn(tween(160)), exit = fadeOut(tween(220))) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(140.dp).background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent))))
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(170.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))))
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    // top: back · source + title
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircleBtn(onClick = onBack) { GlyphIcon(Glyph.BACK, LumenColors.Text, size = 22.dp) }
                        Column(Modifier.padding(start = 14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ServerMark(s.kind, size = 13.dp)
                                Txt(s.kind.label().uppercase(), PT.Source.copy(fontSize = 12.sp, letterSpacing = 2.sp), Modifier.padding(start = 6.dp))
                            }
                            Txt(s.title, PT.PaneTitle.copy(fontSize = 22.sp))
                            s.sub?.let { Txt(it, PT.Small.copy(fontSize = 14.sp, color = LumenColors.Muted)) }
                        }
                    }
                    // centre: −10 · play/pause · +30
                    Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                        RoundGlyph(Glyph.BACK10, 56.dp) { onSeek((s.positionMs - 10_000).coerceAtLeast(0)); touchedAt = System.nanoTime() }
                        RoundGlyph(if (s.playing) Glyph.PAUSE else Glyph.PLAY, 76.dp, strong = true) { onToggle(); touchedAt = System.nanoTime() }
                        RoundGlyph(Glyph.FWD30, 56.dp) { onSeek(s.positionMs + 30_000); touchedAt = System.nanoTime() }
                    }
                    // bottom: time · scrubber · remaining, then the pills
                    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val shown = scrubMs ?: s.positionMs
                            Txt(clock(shown), TimeStyle, Modifier.width(64.dp))
                            Scrubber(shown, s.durationMs, s.chapters, Modifier.weight(1f).padding(horizontal = 10.dp),
                                onScrub = { scrubMs = it }, onRelease = { ms -> scrubMs = null; onSeek(ms); touchedAt = System.nanoTime() })
                            Txt("−" + clock((s.durationMs - shown).coerceAtLeast(0)), TimeStyle)
                        }
                        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            PillBtn(s.audio, height = 44.dp, style = PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp), leading = { GlyphIcon(Glyph.AUDIO, LumenColors.Text, size = 18.dp) }, onClick = onAudio)
                            PillBtn(s.subtitles, height = 44.dp, style = PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp), leading = { GlyphIcon(Glyph.SUBS, LumenColors.Text, size = 18.dp) }, onClick = onSubtitles)
                            PillBtn(s.sleep, height = 44.dp, style = PT.Button.copy(color = LumenColors.Text, fontSize = 15.sp), onClick = onSleep)
                        }
                    }
                }
            }
        }
    }
}

private val TimeStyle = LumenType.style(15.sp, FontWeight.Bold, Color(0xFFE6EAF2))

@Composable
private fun RoundGlyph(g: Glyph, size: Dp, strong: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.press(0.9f, onClick = onClick).size(size)
            .background(if (strong) Color(0x33FFFFFF) else Color(0x40000000), CircleShape)
            .border(1.5.dp, if (strong) Color(0x40FFFFFF) else Color.Transparent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(g, Color.White, size = size * 0.46f, stroke = 2.4.dp)
        // the seconds inside the arrow, as on the web player's −10 / +30 buttons
        when (g) {
            Glyph.BACK10 -> Txt("10", LumenType.style(9.sp, FontWeight.ExtraBold, Color.White))
            Glyph.FWD30 -> Txt("30", LumenType.style(9.sp, FontWeight.ExtraBold, Color.White))
            else -> Unit
        }
    }
}

/**
 * The chapter scrubber (web `.osd-bar` in phone mode): the track is split into one segment per
 * chapter; drag anywhere to scrub (one real seek on release), tap to jump.
 */
@Composable
private fun Scrubber(posMs: Long, durMs: Long, chapters: List<Chapter>, modifier: Modifier, onScrub: (Long) -> Unit, onRelease: (Long) -> Unit) {
    var last by remember { mutableLongStateOf(0L) }
    fun at(x: Float, w: Int) = if (durMs <= 0 || w <= 0) 0L else ((x / w).coerceIn(0f, 1f) * durMs).toLong().coerceAtMost((durMs - 1000).coerceAtLeast(0))
    Canvas(
        modifier.height(36.dp)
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
        val h = 5.dp.toPx()
        val y = size.height / 2 - h / 2
        val f = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
        val gap = 6.dp.toPx()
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
        val cx = f * size.width
        drawCircle(Color(0x40FFFFFF), 14.dp.toPx(), Offset(cx, size.height / 2))
        drawCircle(Color.White, 9.dp.toPx(), Offset(cx, size.height / 2))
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
