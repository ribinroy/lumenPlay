package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.LumenPlayApp
import androidx.compose.runtime.mutableIntStateOf
import android.text.format.DateFormat
import android.view.KeyEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.PlayMethod
import com.ribin.lumenplay.core.playback.TechLine
import com.ribin.lumenplay.data.demo.DemoCatalog
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.theme.Motion
import java.util.Date
import androidx.compose.runtime.mutableLongStateOf
import com.ribin.lumenplay.ui.together.TogetherRules
import com.ribin.lumenplay.ui.together.rememberTogether
import kotlinx.coroutines.delay

/**
 * Debug demo mode only (nothing plays there): the TV player's OSD over the title's backdrop, with
 * the episode shelf working as in [PlayerScreen] (same composables and [ShelfKeys]) — screenshots
 * and a look at the shelf on an emulator without a server.
 */
@Composable
fun DemoTvPlayer(serverKey: String, id: String, onExit: () -> Unit, together: Boolean = false) {
    val graph = (LocalContext.current.applicationContext as LumenPlayApp).graph
    var item by remember { mutableStateOf<MediaItem?>(DemoCatalog.playable(serverKey, id)?.takeIf { graph.kids.gateNow()?.allows(it) != false }) }
    val m = item
    val scope = rememberCoroutineScope()
    val loader = remember { EpisodeShelfLoader(scope) }
    LaunchedEffect(m?.key) { loader.reset(m, prefetchMs = 600L) { m?.let(DemoCatalog::showEpisodes) } }
    val shelf by loader.state.collectAsState()
    // loaded while open: the focus follows the playing card (as PlayerScreen)
    var shelfPlaying by remember { mutableIntStateOf(0) }
    var slot by remember { mutableStateOf(Slot.PLAY) }
    var shelfAt by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(shelf?.playing) {
        shelfAt = ShelfKeys.follow(shelfAt, shelfPlaying, shelf)
        shelfPlaying = shelf?.playing ?: 0
    }
    var visible by remember { mutableStateOf(true) }
    var playing by remember { mutableStateOf(true) }
    val sound = LocalNavSound.current
    // Watch together: a fictional group drives a pretend player (chip, sheet, notices)
    val hub = rememberTogether().hub
    val group by hub.state.collectAsState()
    var notice by remember { mutableStateOf<String?>(null) }
    var noticeId by remember { mutableIntStateOf(0) }
    val port = rememberDemoPort(m, together, { playing = it }, { notice = it; noticeId++ }, onExit)
    LaunchedEffect(Unit) { hub.refresh() }
    val groupRows = TogetherRules.rows(group, m, hub, port::positionMs)
    var groupAt by remember { mutableStateOf<Int?>(null) }
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(group.active) { while (group.active) { tick = System.currentTimeMillis(); delay(250) } }
    val shelfA = remember { Animatable(0f) }
    LaunchedEffect(shelfAt != null) { shelfA.animateTo(if (shelfAt != null) 1f else 0f, Motion.springRow()) }
    val shelfDrawn by remember { derivedStateOf { shelfA.value > 0.001f } }
    val ctx = LocalContext.current
    val timeFmt = remember { DateFormat.getTimeFormat(ctx) }
    fun at(): Long { tick; return if (group.active) port.positionMs() else m?.resumePositionMs ?: 0L }
    val dur = m?.durationMs ?: 0L
    val frame = remember(m?.key, playing, group, groupRows.size) {
        OsdFrame(
            kind = m?.server?.kind,
            title = m?.let { PlayerText.title(it) } ?: "Demo",
            subtitle = m?.let { PlayerText.subtitle(it) },
            clock = { timeFmt.format(Date()) },
            endsAt = { timeFmt.format(Date(System.currentTimeMillis() + (dur - at()).coerceAtLeast(0L))) },
            positionMs = { at() }, bufferedMs = { (at() + dur / 25).coerceAtMost(dur) }, durationMs = { dur },
            scrubMs = { null }, previewMs = { null },
            chapters = emptyList(), playing = playing,
            audioLabel = "English 5.1" to "AC3", subtitleLabel = "Off" to null,
            tech = TechLine(m?.server?.kind?.label() ?: "Plex", PlayMethod.DIRECT_PLAY, "1080p H.264", null),
            stats = null, seekBackSec = 10, seekFwdSec = 10, sleepLabel = "Sleep", sleepOn = false,
            together = TogetherRules.chip(group).takeIf { groupRows.isNotEmpty() }, togetherOn = group.active, speedBlocked = group.active, quality = "1080p",
        )
    }
    val row = listOfNotNull(Slot.SLEEP, Slot.SPEED, Slot.QUALITY, Slot.TOGETHER.takeIf { groupRows.isNotEmpty() }, Slot.BACK, Slot.PLAY, Slot.FWD, Slot.AUDIO, Slot.SUBS)
    fun key(code: Int) {
        groupAt?.let { g ->
            val acts = groupRows.filter { it.pick != null }
            when {
                isSelectKey(code) -> { groupAt = null; acts.getOrNull(g)?.pick?.invoke() }
                code == KeyEvent.KEYCODE_DPAD_UP && g > 0 -> { groupAt = g - 1; sound.play() }
                code == KeyEvent.KEYCODE_DPAD_DOWN && g < acts.lastIndex -> { groupAt = g + 1; sound.play() }
            }
            return
        }
        val at = shelfAt
        if (at != null) {
            if (isSelectKey(code)) {
                shelfAt = null
                ShelfKeys.choose(shelf, at)?.let { item = it; slot = Slot.PLAY }
                return
            }
            when (val to = ShelfKeys.move(code, at, shelf?.cards?.size ?: 1)) {
                null -> Unit
                ShelfKeys.CLOSE -> { shelfAt = null; sound.play() }
                else -> { shelfAt = to; sound.play() }
            }
            return
        }
        if (!visible) { visible = true; return }
        if (isSelectKey(code)) {
            if (slot == Slot.TOGETHER) { groupAt = 0; sound.play() }
            else if (slot == Slot.PLAY && !hub.toggle()) playing = !playing
            return
        }
        val i = row.indexOf(slot)
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (i > 0) { slot = row[i - 1]; sound.play() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (i in 0 until row.lastIndex) { slot = row[i + 1]; sound.play() }
            KeyEvent.KEYCODE_DPAD_UP -> if (slot == Slot.SCRUB) visible = false else { slot = Slot.SCRUB; sound.play() }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                slot == Slot.SCRUB -> { slot = Slot.PLAY; sound.play() }
                shelf != null -> { loader.ensure(); shelfAt = ShelfKeys.start(shelf); sound.play() }
            }
        }
    }
    fun back() = when {
        groupAt != null -> groupAt = null
        shelfAt != null -> shelfAt = null
        visible -> visible = false
        else -> onExit()
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().focusRequester(focus).onPreviewKeyEvent { ev ->
            val e = ev.nativeKeyEvent
            when {
                e.keyCode == KeyEvent.KEYCODE_BACK || e.keyCode == KeyEvent.KEYCODE_ESCAPE -> { if (e.action == KeyEvent.ACTION_UP) back(); true }
                e.action == KeyEvent.ACTION_DOWN -> { key(e.keyCode); true }
                else -> true
            }
        }.focusable(),
    ) {
        Cover(m, show = true)
        if (visible) {
            val shown = remember { { 1f } }
            val shelfOf = remember { { shelfA.value } }
            val rise = remember { { -shelfA.value * ShelfDims.LIFT } }
            Osd(frame, shown, rise, slot.takeIf { shelfAt == null && groupAt == null }, null, null)
            shelf?.let { sh ->
                EpisodesHint(shown, rise, shelfOf)
                if (shelfDrawn) EpisodeShelfTv(sh, shelfAt != null, shelfAt ?: 0, { at() }, shown, shelfOf)
            }
        }
        NoticeToast(notice, noticeId)
        TogetherPanel(groupAt != null, groupRows, groupAt ?: 0, pressed = false)
    }
}
