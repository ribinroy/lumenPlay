package com.ribin.lumenplay.ui.player

import com.ribin.lumenplay.core.playback.PlaybackSpeed
import com.ribin.lumenplay.core.player.PlayerUi
import com.ribin.lumenplay.core.player.PlayerPhase
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos
import com.ribin.lumenplay.core.playback.SeekRamp
import com.ribin.lumenplay.core.playback.SubtitleTrack
import com.ribin.lumenplay.core.playback.TimingHold
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.together.TogetherRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The player's remote: one deterministic key handler (split out of PlayerScreen.kt; the key map is
// documented on [PlayerScreen]).

/**
 * After a seek-key press is released, the video seeks this late (another press meanwhile adds
 * its step to the same scrub target and waits again: quick presses land as one seek).
 */
private const val TAP_COMMIT_MS = 700L

/** After a real (key-repeat) hold is released, the video seeks this soon. */
private const val RELEASE_COMMIT_MS = 120L

/** While gliding, time labels and the preview picture refresh at most this often (the knob every frame). */
private const val LABEL_EVERY_MS = 50L

/** The single key handler (see [PlayerScreen] for the map). Returns true when consumed. */
internal class KeyHandler(
    private val vm: PlayerViewModel,
    private val uiNow: () -> PlayerUi,
    private val osd: OsdState,
    private val playWhenReadyNow: () -> Boolean,
    private val chime: () -> Unit,
    private val exit: () -> Unit,
    private val scope: CoroutineScope,
    private val audioList: LazyListState,
    private val subList: LazyListState,
    private val searchList: LazyListState,
    private val languageList: LazyListState,
    private val togetherRows: () -> List<TogetherRow>,
) {
    // (read at each key: the handler outlives recompositions)
    private val ui get() = uiNow()
    private val playWhenReady get() = playWhenReadyNow()

    private val skipVisible get() = ui.phase == PlayerPhase.PLAYING && ui.skip != null && (ui.skipInWindow || osd.visible)
    private val upNextVisible get() = ui.phase == PlayerPhase.PLAYING && ui.upNext != null

    fun handle(e: KeyEvent): Boolean {
        speedStep(e)?.let { dir ->
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && ui.phase == PlayerPhase.PLAYING) vm.stepSpeed(dir)
            return true
        }
        val code = keyboardAlias(e) ?: e.keyCode
        // any key but a seek key ends a rapid-tap streak (a Left / Right that moves along the
        // controls row ends it too: the next seek needs Up first)
        if (e.action == KeyEvent.ACTION_DOWN && code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT &&
            code != KeyEvent.KEYCODE_MEDIA_FAST_FORWARD && code != KeyEvent.KEYCODE_MEDIA_REWIND) osd.tapStreak.reset()
        // a held Space / K plays or pauses once (J / L do glide, as a held ⏪ / ⏩)
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && e.keyCode != code && e.repeatCount > 0) return true
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            if (e.action == KeyEvent.ACTION_UP) back()
            return true
        }
        if (isSelectKey(code)) {
            when (e.action) {
                KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0) osd.pressed = pressedTarget()
                KeyEvent.ACTION_UP -> { osd.pressed = null; select() }
            }
            return true
        }
        if (e.action == KeyEvent.ACTION_UP) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
                osd.lastSeekUpAt = SystemClock.uptimeMillis()
                osd.seekHold.keyUp() // the acceleration ends with the release
                // a real hold ends with this release: stop gliding and land quickly
                scheduleCommit(if (osd.motorJob?.isActive == true) RELEASE_COMMIT_MS else TAP_COMMIT_MS)
            }
            return code in NavInput.NAV_KEYS
        }
        if (e.action != KeyEvent.ACTION_DOWN) return false
        if (ui.phase == PlayerPhase.STILL_WATCHING) when (code) { // Play / Next go on
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_NEXT -> { vm.keepWatching(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND -> return true
        }
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { toggle(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (!playWhenReady) toggle(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (playWhenReady) toggle(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { osd.show(Slot.SCRUB); osd.slot = Slot.SCRUB; step(+1, e); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { osd.show(Slot.SCRUB); osd.slot = Slot.SCRUB; step(-1, e); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { vm.playNext(); return true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { exit(); return true }
        }
        if (code !in NavInput.NAV_KEYS) return false
        when (ui.phase) {
            PlayerPhase.ASK_RESUME, PlayerPhase.STILL_WATCHING -> {
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    val n = if (code == KeyEvent.KEYCODE_DPAD_UP) 0 else 1
                    if (n != osd.promptRow) { osd.promptRow = n; chime() }
                }
                return true
            }
            PlayerPhase.ERROR, PlayerPhase.ENDED -> return true
            else -> Unit
        }
        osd.languageRow?.let { r -> languageKey(code, r); return true }
        osd.searchRow?.let { r -> searchKey(code, r); return true }
        osd.timingRow?.let { r -> timingKey(code, r, e); return true }
        osd.panel?.let { col -> panelKey(code, col); return true }
        osd.sleepRow?.let { r ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (r > 0) { osd.sleepRow = r - 1; chime() }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (r < SLEEP_OPTIONS.lastIndex) { osd.sleepRow = r + 1; chime() }
            }
            return true
        }
        osd.togetherRow?.let { r ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (r > 0) { osd.togetherRow = r - 1; chime() }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (r < togetherActions().lastIndex) { osd.togetherRow = r + 1; chime() }
            }
            return true
        }
        osd.speedRow?.let { r ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (r > 0) { osd.speedRow = r - 1; chime() }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (r < PlaybackSpeed.OPTIONS.lastIndex) { osd.speedRow = r + 1; chime() }
            }
            return true
        }
        osd.qualityRow?.let { r ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (r > 0) { osd.qualityRow = r - 1; chime() }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (r < (ui.quality?.rows?.lastIndex ?: 0)) { osd.qualityRow = r + 1; chime() }
            }
            return true
        }
        osd.shelf?.let { i -> shelfKey(code, i); return true }
        if (!osd.visible) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    osd.show(Slot.SCRUB); osd.slot = Slot.SCRUB
                    step(if (code == KeyEvent.KEYCODE_DPAD_RIGHT) +1 else -1, e)
                }
                else -> osd.show(Slot.PLAY)
            }
            return true
        }
        osd.touch()
        when (osd.slot) {
            Slot.SCRUB -> when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> step(-1, e)
                KeyEvent.KEYCODE_DPAD_RIGHT -> step(+1, e)
                KeyEvent.KEYCODE_DPAD_DOWN -> move(Slot.PLAY)
                KeyEvent.KEYCODE_DPAD_UP -> when {
                    skipVisible -> move(Slot.SKIP)
                    upNextVisible -> move(Slot.UPNEXT)
                    else -> hide()
                }
            }
            Slot.SKIP -> when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> move(Slot.SCRUB)
                KeyEvent.KEYCODE_DPAD_UP -> if (upNextVisible) move(Slot.UPNEXT) else hide()
            }
            Slot.UPNEXT -> when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> move(if (skipVisible) Slot.SKIP else Slot.SCRUB)
                KeyEvent.KEYCODE_DPAD_UP -> hide()
            }
            else -> {
                val row = listOfNotNull(Slot.SLEEP, Slot.SPEED.takeIf { ui.speedOffered }, Slot.QUALITY.takeIf { ui.quality != null }, Slot.TOGETHER.takeIf { togetherRows().isNotEmpty() }, Slot.BACK, Slot.PLAY, Slot.FWD, Slot.AUDIO.takeIf { ui.audioTracks.isNotEmpty() }, Slot.SUBS)
                val i = row.indexOf(osd.slot).coerceAtLeast(0)
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (i > 0) move(row[i - 1])
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (i < row.lastIndex) move(row[i + 1])
                    KeyEvent.KEYCODE_DPAD_UP -> move(Slot.SCRUB)
                    KeyEvent.KEYCODE_DPAD_DOWN -> openShelf()
                }
            }
        }
        return true
    }

    /** The Together sheet's focusable rows (people are none). */
    private fun togetherActions() = togetherRows().filter { it.pick != null }

    // ── episode shelf (episodes only: a movie's Down does nothing, as before) ────────────

    private fun openShelf() {
        if (vm.shelf.value == null) return
        vm.loadShelf()
        osd.shelf = ShelfKeys.start(vm.shelf.value)
        osd.touch()
        chime()
    }

    private fun closeShelf() {
        osd.shelf = null
        osd.touch()
    }

    private fun shelfKey(code: Int, i: Int) {
        osd.touch()
        when (val to = ShelfKeys.move(code, i, vm.shelf.value?.cards?.size ?: 1)) {
            null -> Unit
            ShelfKeys.CLOSE -> { closeShelf(); chime() }
            else -> { osd.shelf = to; chime() }
        }
    }

    /**
     * YouTube-style: Up with nothing further up hides the OSD (normal fade-out). A pending
     * scrub still commits; playback is untouched.
     */
    private fun hide() {
        osd.clearPreview()
        osd.visible = false
    }

    private fun move(to: Slot) {
        if (to == osd.slot) return
        osd.slot = to
        chime()
    }

    private fun pressedTarget(): Slot? = when {
        ui.phase != PlayerPhase.PLAYING -> Slot.PLAY
        osd.panel != null || osd.sleepRow != null || osd.speedRow != null || osd.qualityRow != null || osd.togetherRow != null || osd.searchRow != null || osd.timingRow != null -> Slot.PLAY
        osd.visible -> osd.slot
        else -> null
    }

    /**
     * Seek keys. Every press (repeatCount 0) moves the scrub target by the user's step (the bar
     * glides there); rapid taps go further ([TapStreak]: the step doubles every 4 presses — 5–8
     * twice it, 9–12 four times, … up to 5 min — while presses come ≤ 600 ms apart). A hold (key repeats,
     * [SeekHold]) runs a per-frame motor ([SeekRamp.speed]): steady for the first
     * [SeekRamp.RAMP_AFTER_MS], then ramping up; the bar, times and preview move continuously.
     * The video seeks on release.
     */
    private fun step(dir: Int, e: KeyEvent) {
        val now = SystemClock.uptimeMillis()
        val holding = osd.seekHold.keyDown(dir, e.repeatCount > 0, now)
        osd.lastSeekDownAt = now
        osd.commitJob?.cancel() // still scrubbing: the commit waits for the real release
        osd.clearPreview()
        osd.touch()
        if (!holding) {
            stopMotor()
            val base = osd.tapStreak.step(dir, now, baseStep(dir))
            val dur = vm.durationMs()
            val from = osd.scrubMs ?: osd.settleMs ?: vm.mediaPositionMs()
            osd.scrubMs = clampScrub(from + dir * base, dur)
            return
        }
        osd.tapStreak.reset() // a hold is not a tap: the next press starts a new streak
        if (osd.motorJob?.isActive != true) startMotor(dir)
    }

    private fun baseStep(dir: Int) = 1000L * (if (dir > 0) vm.settings.playback.seekForwardSec else vm.settings.playback.seekBackSec)

    private fun clampScrub(t: Long, dur: Long) = if (dur > 0) t.coerceIn(0L, (dur - 1_000L).coerceAtLeast(0L)) else t.coerceAtLeast(0L)

    private fun startMotor(dir: Int) {
        osd.scrubLive = true
        osd.motorJob = scope.launch {
            val base = baseStep(dir)
            var pos = (osd.scrubMs ?: osd.settleMs ?: vm.mediaPositionMs()).toDouble()
            var last = withFrameNanos { it }
            var labelAt = 0L
            while (true) {
                val frame = withFrameNanos { it }
                val dt = ((frame - last) / 1_000_000.0).coerceIn(0.0, 50.0) // a dropped frame never leaps
                last = frame
                val now = SystemClock.uptimeMillis()
                if (osd.lastSeekUpAt > osd.lastSeekDownAt) break // released: stop at once
                val dur = vm.durationMs()
                val v = SeekRamp.speed(base, osd.seekHold.heldMs(now), dur)
                pos += dir * v * dt
                val clamped = clampScrub(pos.toLong(), dur)
                pos = clamped.toDouble()
                // (no touch(): auto-hide already waits while scrubbing)
                val label = now - labelAt >= LABEL_EVERY_MS
                if (label) labelAt = now
                osd.glide(clamped, label)
            }
            osd.scrubMs?.let { osd.scrubMs = it } // labels land exactly where it stopped
            osd.scrubLive = false
        }
    }

    private fun stopMotor() {
        osd.motorJob?.cancel()
        osd.motorJob = null
        osd.scrubLive = false
    }

    /**
     * The video seeks only once scrubbing has stopped: [TAP_COMMIT_MS] after the last press's
     * release (quick presses add their steps to one target, then seek once), or
     * [RELEASE_COMMIT_MS] after a hold's.
     */
    private fun scheduleCommit(delayMs: Long = TAP_COMMIT_MS) {
        if (osd.scrubMs == null) return
        osd.commitJob?.cancel()
        osd.commitJob = scope.launch {
            delay(delayMs)
            osd.motorJob?.join() // the motor stops on its next frame: land where it stops
            osd.scrubMs?.let { commit(it) }
        }
    }

    private fun commit(target: Long) {
        stopMotor()
        osd.commitJob?.cancel()
        osd.settleMs = target
        osd.settleSince = SystemClock.uptimeMillis()
        vm.seekTo(target)
        // keep the preview up a moment after the seek commits
        osd.clearPreview()
        osd.previewMs = target
        osd.previewJob = scope.launch {
            delay(1200)
            osd.previewMs = null
        }
        osd.scrubMs = null
        osd.touch()
    }

    private fun toggle() {
        val pausing = playWhenReady
        vm.togglePlay()
        if (!osd.visible) osd.pulse++
        if (pausing) osd.show(Slot.PLAY) else osd.touch()
    }

    private fun select() {
        when (ui.phase) {
            PlayerPhase.ASK_RESUME -> { vm.answerResume(osd.promptRow == 0); return }
            PlayerPhase.STILL_WATCHING -> { if (osd.promptRow == 0) vm.keepWatching() else exit(); return }
            PlayerPhase.ERROR, PlayerPhase.ENDED -> { exit(); return }
            PlayerPhase.LOADING -> return
            PlayerPhase.PLAYING -> Unit
        }
        osd.languageRow?.let { r -> languageSelect(r); return }
        osd.searchRow?.let { r -> searchSelect(r); return }
        osd.timingRow?.let { r -> if (r == TimingKeys.RESET) vm.setSubtitleOffset(0) else { osd.timingRow = null; osd.show(Slot.SUBS) }; return }
        osd.panel?.let { col -> panelSelect(col); return }
        osd.sleepRow?.let { r ->
            vm.setSleep(SLEEP_OPTIONS[r])
            scope.launch { delay(320); osd.sleepRow = null; osd.touch() }
            return
        }
        osd.togetherRow?.let { r ->
            val pick = togetherActions().getOrNull(r)?.pick
            osd.togetherRow = null
            osd.touch()
            pick?.invoke()
            return
        }
        osd.speedRow?.let { r ->
            vm.setSpeed(PlaybackSpeed.OPTIONS[r])
            scope.launch { delay(320); osd.speedRow = null; osd.touch() }
            return
        }
        osd.qualityRow?.let { r ->
            vm.setQuality(r)
            osd.qualityRow = null
            osd.touch()
            return
        }
        osd.shelf?.let { i ->
            val e = ShelfKeys.choose(vm.shelf.value, i)
            closeShelf()
            if (e != null) vm.playEpisode(e)
            return
        }
        if (!osd.visible) {
            when {
                skipVisible && ui.upNext == null -> vm.skipMarker()
                upNextVisible -> vm.playNext()
                skipVisible -> vm.skipMarker()
                else -> toggle()
            }
            return
        }
        osd.touch()
        when (osd.slot) {
            Slot.SCRUB -> { val t = osd.scrubMs; if (t != null) commit(t) else toggle() }
            Slot.SKIP -> { vm.skipMarker(); osd.slot = Slot.SCRUB }
            Slot.UPNEXT -> vm.playNext()
            Slot.AUDIO -> openPanel(0)
            Slot.SUBS -> openPanel(1)
            Slot.SLEEP -> { osd.sleepRow = SLEEP_OPTIONS.indexOf(ui.sleep).coerceAtLeast(0); chime() }
            Slot.TOGETHER -> { osd.togetherRow = 0; scope.launch { vm.together.refresh() }; chime() }
            Slot.SPEED -> if (!vm.speedRefused()) { osd.speedRow = PlaybackSpeed.OPTIONS.indexOf(ui.speed).coerceAtLeast(0); chime() }
            Slot.QUALITY -> ui.quality?.let { osd.qualityRow = it.selected; chime() }
            Slot.PLAY -> toggle()
            Slot.BACK, Slot.FWD -> {
                val sec = if (osd.slot == Slot.FWD) vm.settings.playback.seekForwardSec else -vm.settings.playback.seekBackSec
                val dur = vm.durationMs()
                val to = ((osd.scrubMs ?: osd.settleMs ?: vm.mediaPositionMs()) + sec * 1000L).let { if (dur > 0) it.coerceIn(0L, dur - 1_000L) else it.coerceAtLeast(0L) }
                osd.scrubMs = to
                scheduleCommit()
            }
        }
    }

    /** A hardware keyboard's < / >: -1 / +1 (null = another key). */
    private fun speedStep(e: KeyEvent): Int? = when {
        osd.searchRow != null || !e.isShiftPressed || e.isCtrlPressed || e.isMetaPressed || e.isAltPressed -> null
        e.keyCode == KeyEvent.KEYCODE_COMMA -> -1
        e.keyCode == KeyEvent.KEYCODE_PERIOD -> 1
        else -> null
    }

    /**
     * A hardware keyboard's player shortcuts, as the web app's (tv/web platform.ts playerKeyAction):
     * Space / K play / pause, J / L back / forward a step (hold: glide), Shift+N the next episode,
     * < / > (Shift+, / Shift+.) playback speed down / up ([speedStep]).
     * Not while typing in the subtitle search, nor with Ctrl / Meta / Alt.
     */
    private fun keyboardAlias(e: KeyEvent): Int? {
        if (osd.searchRow != null || e.isCtrlPressed || e.isMetaPressed || e.isAltPressed) return null
        return when (e.keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_K -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            KeyEvent.KEYCODE_J -> KeyEvent.KEYCODE_MEDIA_REWIND
            KeyEvent.KEYCODE_L -> KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
            KeyEvent.KEYCODE_N -> if (e.isShiftPressed) KeyEvent.KEYCODE_MEDIA_NEXT else null
            else -> null
        }
    }

    fun back() {
        when {
            ui.phase == PlayerPhase.ASK_RESUME || ui.phase == PlayerPhase.STILL_WATCHING || ui.phase == PlayerPhase.ERROR || ui.phase == PlayerPhase.ENDED -> exit()
            osd.languageRow != null -> { osd.languageRow = null; osd.searchRow = LANGUAGE_CONTROL }
            osd.searchRow != null -> closeSearch()
            osd.timingRow != null -> closeTiming()
            osd.panel != null -> { osd.panel = null; osd.touch() }
            osd.sleepRow != null -> { osd.sleepRow = null; osd.touch() }
            osd.togetherRow != null -> { osd.togetherRow = null; osd.touch() }
            osd.speedRow != null -> { osd.speedRow = null; osd.touch() }
            osd.qualityRow != null -> { osd.qualityRow = null; osd.touch() }
            osd.shelf != null -> closeShelf()
            osd.scrubMs != null -> { stopMotor(); osd.commitJob?.cancel(); osd.scrubMs = null; osd.clearPreview(); osd.touch() }
            // Back cancels Up Next first (even with the controls up): no auto-play into the next episode
            ui.upNext != null -> vm.dismissUpNext()
            osd.visible && ui.phase == PlayerPhase.PLAYING -> { osd.clearPreview(); osd.visible = false }
            else -> exit()
        }
    }

    // ── track sheet ───────────────────────────────────────────────────────────────────

    /** Subtitles: "Off", the tracks, "Timing" (with a subtitle on), then "Search online…". */
    private fun rows(col: Int) = if (col == 0) ui.audioTracks.size else searchOnlineRow + 1

    private val timingSheetRow get() = if (ui.subtitleTrack != null) ui.subtitleTracks.size + 1 else -1
    private val searchOnlineRow get() = ui.subtitleTracks.size + 1 + (if (timingSheetRow > 0) 1 else 0)

    private fun selectedRow(col: Int) =
        if (col == 0) ui.audioTracks.indexOfFirst { it.id == ui.audio?.id }.coerceAtLeast(0)
        else ui.subtitleTrack?.let { s -> 1 + ui.subtitleTracks.indexOfFirst { it.id == s.id } }?.coerceAtLeast(0) ?: 0

    private fun openPanel(col: Int) {
        val c = if (col == 0 && ui.audioTracks.isEmpty()) 1 else col
        osd.panel = c
        osd.panelRow = selectedRow(c)
        scroll(c, osd.panelRow, animate = false)
        chime()
    }

    private fun panelKey(code: Int, col: Int) {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (osd.panelRow > 0) { osd.panelRow--; chime(); scroll(col, osd.panelRow) }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (osd.panelRow < rows(col) - 1) { osd.panelRow++; chime(); scroll(col, osd.panelRow) }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val other = if (code == KeyEvent.KEYCODE_DPAD_LEFT) 0 else 1
                if (other != col && rows(other) > 0) {
                    osd.panel = other
                    osd.panelRow = selectedRow(other)
                    scroll(other, osd.panelRow, animate = false)
                    chime()
                }
            }
        }
    }

    private fun panelSelect(col: Int) {
        if (col == 0) ui.audioTracks.getOrNull(osd.panelRow)?.let(vm::selectAudio)
        else if (osd.panelRow == searchOnlineRow) {
            vm.openSubtitleSearch()
            osd.panel = null
            osd.searchRow = 0
            scope.launch { searchList.scrollToItem(0) }
            chime()
            return
        } else if (osd.panelRow == timingSheetRow) {
            openTiming()
            return
        } else {
            val t: SubtitleTrack? = if (osd.panelRow == 0) null else ui.subtitleTracks.getOrNull(osd.panelRow - 1)
            vm.selectSubtitle(t)
        }
        // let the check mark animate, then close
        scope.launch { delay(320); osd.panel = null; osd.touch() }
    }

    // ── subtitle timing (SubtitleTimingPanel.kt) ──────────────────────────────────────

    private val timingHold = TimingHold()

    private fun openTiming() {
        if (timingRow(ui)?.enabled != true) return
        osd.panel = null
        osd.visible = false // its control takes the controls' place, the subtitle just above
        osd.timingRow = TimingKeys.STEPPER
        chime()
    }

    private fun timingKey(code: Int, r: Int, e: KeyEvent) {
        if (r == TimingKeys.STEPPER) TimingKeys.shifted(code, e.repeatCount > 0, e.eventTime, ui.subtitleOffsetMs, timingHold)?.let(vm::setSubtitleOffset)
        val to = TimingKeys.move(code, r)
        if (to != r) { osd.timingRow = to; chime() }
    }

    /** Back from Timing: to the track sheet, on its row. */
    private fun closeTiming() {
        osd.timingRow = null
        osd.show(Slot.SUBS)
        osd.panel = 1
        osd.panelRow = timingSheetRow.coerceAtLeast(0)
        scroll(1, osd.panelRow, animate = false)
    }

    // ── subtitle search sheet ─────────────────────────────────────────────────────────

    private fun searchKey(code: Int, r: Int) {
        val n = ui.subSearch?.results?.size ?: 0
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (r > LANGUAGE_CONTROL) {
                osd.searchRow = r - 1
                if (ui.subSearch?.loading != true) chime() // (while searching the focus is on the control already)
                scrollSearch((r - 1).coerceAtLeast(0))
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (r == LANGUAGE_CONTROL) { osd.searchRow = 0; if (ui.subSearch?.loading != true) chime() } else if (r < n - 1) { osd.searchRow = r + 1; chime(); scrollSearch(r + 1) }
        }
    }

    private fun searchSelect(r: Int) {
        val s = ui.subSearch ?: return
        when {
            s.loading || r == LANGUAGE_CONTROL -> if (s.downloading == null) openLanguages(s.choice.selectedRow)
            s.results.isEmpty() -> vm.openSubtitleSearch()
            else -> s.results.getOrNull(r)?.let(vm::downloadSubtitle)
        }
    }

    // the search's language list: a pick searches again at once, Back returns to the search

    private fun openLanguages(row: Int) {
        osd.languageRow = row
        scope.launch { languageList.scrollToItem((row - LANGUAGE_ROWS + 1).coerceAtLeast(0)) }
        chime()
    }

    private fun languageKey(code: Int, r: Int) {
        val to = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> r - 1
            KeyEvent.KEYCODE_DPAD_DOWN -> r + 1
            else -> return
        }
        if (to < 0 || to > (ui.subSearch?.choice?.choices?.size ?: 0)) return
        osd.languageRow = to
        chime()
        scope.launch {
            val first = languageList.firstVisibleItemIndex
            if (to < first) languageList.animateScrollToItem(to)
            else if (to >= first + LANGUAGE_ROWS) languageList.animateScrollToItem(to - LANGUAGE_ROWS + 1)
        }
    }

    private fun languageSelect(r: Int) {
        val choice = ui.subSearch?.choice ?: return
        osd.languageRow = null
        osd.searchRow = 0
        scope.launch { searchList.scrollToItem(0) }
        vm.searchSubtitlesIn(choice.at(r))
    }

    /** Back from the search: to the track sheet, on "Search online…". */
    private fun closeSearch() {
        vm.closeSubtitleSearch()
        osd.searchRow = null
        osd.panel = 1
        osd.panelRow = searchOnlineRow
        scroll(1, osd.panelRow, animate = false)
        osd.touch()
    }

    private fun scrollSearch(row: Int) {
        scope.launch {
            val first = searchList.firstVisibleItemIndex
            val visible = 5
            val target = when {
                row < first -> row
                row >= first + visible -> row - visible + 1
                else -> return@launch
            }
            searchList.animateScrollToItem(target)
        }
    }

    private fun scroll(col: Int, row: Int, animate: Boolean = true) {
        val state = if (col == 0) audioList else subList
        scope.launch {
            val first = state.firstVisibleItemIndex
            val visible = 6
            val target = when {
                row < first -> row
                row >= first + visible -> row - visible + 1
                else -> return@launch
            }
            if (animate) state.animateScrollToItem(target) else state.scrollToItem(target)
        }
    }
}
