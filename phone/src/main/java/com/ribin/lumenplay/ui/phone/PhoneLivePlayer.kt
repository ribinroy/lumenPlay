package com.ribin.lumenplay.ui.phone

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.livetv.LiveBuffer
import com.ribin.lumenplay.core.playback.SleepOption
import com.ribin.lumenplay.core.playback.SleepTimer
import com.ribin.lumenplay.core.playback.TrackPicker
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.live.ChannelLogo
import com.ribin.lumenplay.ui.live.LIVE_SLEEP
import com.ribin.lumenplay.ui.live.LiveBarView
import com.ribin.lumenplay.ui.live.LiveCover
import com.ribin.lumenplay.ui.live.LiveLifecycle
import com.ribin.lumenplay.ui.live.LivePhase
import com.ribin.lumenplay.ui.live.LivePlayerViewModel
import com.ribin.lumenplay.ui.live.channelLabel
import com.ribin.lumenplay.ui.live.liveLabel
import com.ribin.lumenplay.ui.live.rememberLiveClock
import com.ribin.lumenplay.ui.live.rememberLivePulse
import com.ribin.lumenplay.ui.player.KeepScreenOn
import com.ribin.lumenplay.ui.player.LocalVideoHost
import com.ribin.lumenplay.ui.player.OsdGlass
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.TextShadowSoft
import kotlinx.coroutines.delay

/**
 * Watching a channel on a phone: the TV's live player for touch. A tap shows / hides the controls,
 * CH + / CH − change the channel, a drag on the bar goes back and forth in what the server kept.
 */
@Composable
fun PhoneLivePlayer(vm: LivePlayerViewModel, onExit: () -> Unit, onHome: () -> Unit) {
    val ui by vm.ui.collectAsState()
    val gone = remember { booleanArrayOf(false) }
    fun leave(how: () -> Unit) { if (!gone[0]) { gone[0] = true; how() } }
    ImmersivePlayer()
    BackHandler { leave(onExit) }
    LiveLifecycle(vm, ui) { leave(onHome) }
    val host = LocalVideoHost.current
    var visible by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val pulse = rememberLivePulse(vm, ui, fast = visible)
    KeepScreenOn(ui.phase == LivePhase.TUNING || (ui.phase == LivePhase.PLAYING && !pulse.paused))
    val pinned = ui.phase != LivePhase.PLAYING || pulse.paused || sheet != null || drag != null
    LaunchedEffect(visible, touched, pinned, ui.channel?.key) { if (visible && !pinned) { delay(4000); visible = false } }
    val shown by animateFloatAsState(if ((visible || pinned) && ui.phase != LivePhase.ERROR) 1f else 0f, tween(200), label = "liveOsd")
    val clock = rememberLiveClock()
    val version by vm.live.guide.version.collectAsState()
    val nn = remember(version, ui.row, pulse.nowMs, ui.phase) { vm.onAir(ui.row, pulse.nowMs) }
    val back = vm.settings.playback.seekBackSec
    val fwd = vm.settings.playback.seekForwardSec
    val narrow = LocalConfiguration.current.screenWidthDp < 600
    fun act(f: () -> Unit): () -> Unit = { f(); visible = true; touched++ }

    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { visible = !visible; touched++ } }) {
        LiveCover(ui)
        if (ui.buffering && ui.phase != LivePhase.ERROR && shown < 0.5f) Spinner(Modifier.align(Alignment.Center), size = 36.dp)
        if (shown > 0.001f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
            Box(Modifier.fillMaxWidth().height(150.dp).background(Brush.verticalGradient(listOf(Color(0xB8000000), Color.Transparent))))
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                ui.channel?.let { c ->
                    Row(Modifier.padding(start = 16.dp, top = 14.dp, end = 80.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChannelLogo(c, 56.dp, 36.dp)
                        Column(Modifier.padding(start = 12.dp)) {
                            Txt(nn.now?.title ?: c.name, LumenType.style(TvScale.sp(16f), FontWeight.ExtraBold, Color.White, shadow = TextShadowSoft))
                            Txt(channelLabel(c), LumenType.style(TvScale.sp(10.5f), FontWeight.SemiBold, Color(0xC7EEF1F6), shadow = TextShadowSoft), Modifier.padding(top = 2.dp))
                        }
                    }
                }
                Txt(clock.time(pulse.nowMs), LumenType.style(TvScale.sp(12f), FontWeight.Medium, LumenColors.Text2, shadow = TextShadowSoft), Modifier.align(Alignment.TopEnd).padding(end = 20.dp, top = 22.dp))

                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (narrow) 22.dp else 36.dp)) {
                    RoundIcon(Glyph.BACK10, "$back", big = false, onClick = act { vm.seekBy(-back * 1000L) })
                    if (ui.buffering) Box(Modifier.size(TvScale.dp(48f)), contentAlignment = Alignment.Center) { Spinner(size = 36.dp) }
                    else RoundIcon(if (pulse.paused) Glyph.PLAY else Glyph.PAUSE, null, big = true, onClick = act(vm::togglePlay))
                    RoundIcon(Glyph.FWD30, "$fwd", big = false, onClick = act { vm.seekBy(fwd * 1000L) })
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp)
                        .background(OsdGlass.Fill, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .border(1.dp, OsdGlass.EdgeRim, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .pointerInput(Unit) { detectTapGestures { touched++ } }
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    var barW by remember { mutableIntStateOf(1) }
                    LiveBarView(
                        pulse,
                        Modifier.fillMaxWidth().height(28.dp).onSizeChanged { barW = it.width.coerceAtLeast(1) }
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures(
                                    onDragStart = { drag = (it.x / barW).coerceIn(0f, 1f) },
                                    onDragEnd = {
                                        val now = System.currentTimeMillis()
                                        drag?.let { f -> vm.seekTo(LiveBuffer.barTarget(vm.onAir(vm.ui.value.row, now).now, f, vm.endMs(), now)) }
                                        pulse.refresh() // (the bar stays under the finger, not back to the old place first)
                                        drag = null; touched++
                                    },
                                    onDragCancel = { drag = null },
                                ) { ch, _ -> ch.consume(); drag = (ch.position.x / barW).coerceIn(0f, 1f) }
                            },
                        at = { drag },
                    )
                    val small = LumenType.style(TvScale.sp(10f), FontWeight.Bold, Color(0xD9EEF1F6))
                    Row(Modifier.fillMaxWidth()) {
                        Txt(nn.now?.let { clock.range(it) } ?: "No programme information", small)
                        nn.next?.let { Txt("Next  ${clock.time(it.startMs)}  ${it.title}", small.copy(color = Color(0xE6AEB6C4)), Modifier.weight(1f).padding(start = 20.dp)) }
                    }
                    Row(Modifier.padding(top = 10.dp).fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiveBtn(liveLabel(pulse), pulse.live, act(vm::toLive))
                        OsdChip(Glyph.CHEVRON_DOWN, "CH −", null, onClick = act { vm.zap(-1) })
                        OsdChip(Glyph.CHEVRON_UP, "CH +", null, onClick = act { vm.zap(1) })
                        if (vm.hasLast) OsdChip(Glyph.REPLAY, "Last channel", null, onClick = act(vm::lastChannel))
                        if ((ui.stream?.audio?.size ?: 0) > 1) ui.audio?.let { t -> TrackPicker.audioLabel(t).let { (a, b) -> OsdChip(Glyph.AUDIO, a, b) { sheet = "audio" } } }
                        if (!ui.stream?.subtitles.isNullOrEmpty()) OsdChip(Glyph.SUBS, ui.subtitle?.let { TrackPicker.subtitleLabel(it).first } ?: "Off", null) { sheet = "subs" }
                        OsdChip(Glyph.MOON, if (ui.sleep == SleepOption.OFF) "Sleep" else SleepTimer.chipLabel(ui.sleep, ui.sleepLeftMs), null, accent = ui.sleep != SleepOption.OFF) { sheet = "sleep" }
                        OsdChip(Glyph.ZOOM, if (host?.zoom == true) "Fill" else "Fit", null, accent = host?.zoom == true, onClick = act { host?.let { it.zoom = !it.zoom } })
                    }
                }
            }
        }
        PhoneNotice(ui.notice, ui.noticeId)
        if (ui.phase == LivePhase.ERROR) Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(ui.channel?.let { "Can't show ${it.name}" } ?: "Can't show this channel", PT.PaneTitle)
            Txt(ui.error.orEmpty(), PT.Lead, Modifier.padding(top = 6.dp), maxLines = 4)
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillBtn("Try again", primary = true, onClick = vm::retry)
                PillBtn("Back") { leave(onExit) }
            }
        }
        PhoneSheet(sheet == "audio", "Audio", { sheet = null }) {
            ui.stream?.audio.orEmpty().forEach { t -> TrackPicker.audioLabel(t).let { (a, b) -> OptionRow(a, b, t.id == ui.audio?.id) { vm.selectAudio(t); sheet = null } } }
        }
        PhoneSheet(sheet == "subs", "Subtitles", { sheet = null }) {
            OptionRow("Off", null, ui.subtitle == null) { vm.selectSubtitle(null); sheet = null }
            ui.stream?.subtitles.orEmpty().forEach { t -> TrackPicker.subtitleLabel(t).let { (a, b) -> OptionRow(a, b, t.id == ui.subtitle?.id) { vm.selectSubtitle(t); sheet = null } } }
        }
        PhoneSheet(sheet == "sleep", "Sleep timer", { sheet = null }) {
            LIVE_SLEEP.forEach { o -> OptionRow(o.label(false), null, o == ui.sleep) { vm.setSleep(o); sheet = null } }
        }
    }
}

@Composable
private fun LiveBtn(label: String, live: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(TvScale.dp(15f))
    Row(
        Modifier.press(0.95f, onClick = onClick).height(TvScale.dp(30f)).background(LumenColors.Fill, shape).border(1.dp, LumenColors.Border, shape).padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(8.dp).background(if (live) LumenColors.Danger else LumenColors.Muted2, CircleShape))
        Txt(label, LumenType.style(TvScale.sp(10.5f), FontWeight.Bold, LumenColors.Text2))
    }
}
