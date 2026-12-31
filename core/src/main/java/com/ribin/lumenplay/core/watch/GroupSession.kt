package com.ribin.lumenplay.core.watch

import com.ribin.lumenplay.core.watch.DriftMonitor.Companion.jsRound
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * What the player is doing, as the group's session needs it.
 *
 * [itemId] = the server's id of the title open in the player (null: no player); [durationMs] 0 =
 * unknown; [playing] = not paused (it may still wait for data); [ready] = frames are there:
 * opened, not seeking, not waiting for data; [canRate] = the speed can change by a few percent
 * (not with audio passthrough).
 */
data class PlayerView(
    val itemId: String? = null,
    val posMs: Double = 0.0,
    val durationMs: Double = 0.0,
    val playing: Boolean = false,
    val ready: Boolean = false,
    val canRate: Boolean = false,
)

sealed interface GroupEffect {
    data class Open(val itemId: String, val startMs: Double) : GroupEffect
    data object Play : GroupEffect
    data object Pause : GroupEffect
    data class Seek(val posMs: Double) : GroupEffect
    data class Rate(val rate: Double) : GroupEffect
    data class Ready(val posMs: Double, val playing: Boolean, val playlistItemId: String) : GroupEffect
    data class Buffering(val posMs: Double, val playing: Boolean, val playlistItemId: String) : GroupEffect

    /** The player was paused / started by something else (headphones, another app): so is the group. */
    data class Ask(val pause: Boolean) : GroupEffect
    data object Close : GroupEffect
    data class Notice(val text: String) : GroupEffect
}

/**
 * One player in a SyncPlay group (web src/watchTogether/session.ts, the same
 * spec/cases/watch-together.json). Fed with the server's messages and, every 200 ms (and at
 * [wakeAt]), with what the player is doing; answers with what to do. No clock, player or network
 * of its own: `now` is always this device's clock (ms), the server's is `now + offset`.
 *
 * The group's timeline is one of: standing at P, or "P at server time T, running". See [Phase].
 */
class GroupSession {
    enum class Phase {
        /** Nothing in the queue. */
        IDLE,

        /** The queue's title is being opened. */
        OPEN,

        /** Pausing at P; once there the server hears Ready (if it waits for us). */
        SETTLE,

        /** Standing at P until the group starts. */
        HOLD,

        /** Everyone starts at T. */
        START,

        /** Running; [DriftMonitor] keeps us on the timeline. */
        PLAY,

        /** The player waits for data and the group was told. */
        STALLED,

        /** Data is back and we run again; the group follows (the timeline is asked for). */
        CATCH_UP,
    }

    var info: GroupInfo? = null
        private set
    var state: GroupState = GroupState.Idle
        private set
    var queue: GroupQueue? = null
        private set
    var phase: Phase = Phase.IDLE
        private set
    val drift = DriftMonitor()

    /** Server clock − our clock ([TimeSync]). */
    var offset = 0.0

    private var joinedAt = 0.0
    private var posMs = 0.0
    private var running = false

    /** Server time the timeline runs from / the pause applies at. */
    private var at = 0.0

    /** The server waits for our Ready. */
    private var owes = false
    private var opened = false
    private var rate = 1.0
    private var seekAt: Double? = null
    private var seekTries = 0
    private var pausedAt = -1e9
    private var stallSince: Double? = null
    private var outsideSince: Double? = null
    private var seenPlaying = false
    private var startedAt = 0.0
    private var timelineAsked = false
    private val own = HashMap<Asked, Double>()
    private var out = ArrayList<GroupEffect>()

    val current: GroupQueueItem? get() = queue?.let { it.items.getOrNull(it.index) }
    val next: GroupQueueItem? get() = queue?.let { if (it.index >= 0) it.items.getOrNull(it.index + 1) else null }

    /** Where the group is now. */
    fun expected(now: Double): Double = if (running) posMs + max(0.0, now + offset - at) else posMs

    enum class Asked { Pause, Unpause, Seek, Next }

    /** The user asked for [what] here: its echo is no news, and no outside pause. */
    fun asked(what: Asked, now: Double) { own[what] = now; outsideSince = null }
    private fun mine(what: Asked, now: Double): Boolean = own[what]?.let { now - it < OWN_MS } == true
    private fun notice(text: String) { out += GroupEffect.Notice(text) }

    /** The connection was lost: what the server says next starts over (joined again). */
    fun lost() { joinedAt = Double.POSITIVE_INFINITY }

    // ── messages ─────────────────────────────────────────────────────────────────────────
    fun message(m: GroupMessage, now: Double) {
        when (m) {
            is GroupMessage.Joined -> {
                info = m.info
                state = m.info.state
                joinedAt = m.info.updatedAt
                queue = null // sent next, whatever we had
            }
            is GroupMessage.UserJoined -> {
                info = info?.let { it.copy(people = it.people + m.user) }
                notice("${m.user} joined")
            }
            is GroupMessage.UserLeft -> {
                info = info?.let { it.copy(people = it.people - m.user) }
                notice("${m.user} left")
            }
            is GroupMessage.State -> stateChange(m.state, m.reason, now)
            is GroupMessage.Queue -> queueChange(m.queue, now)
            is GroupMessage.Command -> command(m.command, now)
            is GroupMessage.KeepAlive, GroupMessage.Left, is GroupMessage.Error -> Unit
        }
    }

    private fun stateChange(to: GroupState, reason: String, now: Double) {
        state = to
        if (to == GroupState.Paused && reason == "Pause" && !mine(Asked.Pause, now)) notice(PAUSED)
        if ((to == GroupState.Playing || to == GroupState.Waiting) && reason == "Unpause" && !mine(Asked.Unpause, now)) notice(RESUMED)
        if (to == GroupState.Waiting && reason == "Buffer" && phase != Phase.STALLED) notice(WAITING)
    }

    private fun queueChange(q: GroupQueue, now: Double) {
        val old = queue
        if (old != null && q.updatedAt < old.updatedAt) return
        val was = current
        queue = q
        val cur = current
        if (cur == null) {
            if (phase != Phase.IDLE) out += GroupEffect.Close
            phase = Phase.IDLE
            return
        }
        if (was != null && was.playlistItemId == cur.playlistItemId && q.reason !in RESTARTS) return
        if (was != null && was.itemId != cur.itemId && !mine(Asked.Next, now)) notice(NEXT)
        running = false
        posMs = q.startMs
        owes = true
        opened = false
        phase = Phase.OPEN
        normalRate()
    }

    private fun command(c: GroupCommand, now: Double) {
        if (info != null && c.groupId != info?.id) return
        if (c.emittedAt < joinedAt) return // from before we (re)joined
        if (c.name == CommandName.Stop) {
            if (phase != Phase.IDLE) out += GroupEffect.Close
            phase = Phase.IDLE
            owes = false
            return
        }
        val cur = current
        if (cur == null || c.playlistItemId != cur.playlistItemId) return
        val same = running && c.name == CommandName.Unpause && c.whenMs == at && c.posMs == posMs
        running = c.name == CommandName.Unpause
        posMs = c.posMs
        at = c.whenMs
        if (c.name == CommandName.Seek) {
            owes = true
            if (!mine(Asked.Seek, now)) notice("Jumped to ${clockText(c.posMs)}")
        }
        if (phase == Phase.OPEN || phase == Phase.IDLE) return // once it's open: there
        if (running) {
            owes = false // the group doesn't wait (any more)
            if (same && phase == Phase.PLAY) return
            go(Phase.START)
        } else {
            settle()
        }
    }

    private fun go(to: Phase) { phase = to; seekAt = null; seekTries = 0; stallSince = null; outsideSince = null }
    private fun settle() { normalRate(); go(Phase.SETTLE) }
    private fun normalRate() { if (rate != 1.0) { rate = 1.0; out += GroupEffect.Rate(1.0) } }

    // ── the player ───────────────────────────────────────────────────────────────────────
    /** What the messages and [v] ask for, in order. */
    fun step(v: PlayerView, now: Double): List<GroupEffect> {
        look(v, now)
        return out.also { out = ArrayList() }
    }

    /**
     * When [step] must run next at the latest (a scheduled start / pause, the end of a speed
     * change); null = the usual 200 ms (a time gone by means nothing).
     */
    fun wakeAt(): Double? = when {
        phase == Phase.START -> at - offset - drift.startLeadMs
        phase == Phase.SETTLE && !owes -> at - offset
        phase == Phase.PLAY -> drift.rateUntil
        else -> null
    }

    private fun pause(now: Double) { out += GroupEffect.Pause; pausedAt = now }
    private fun seek(to: Double, now: Double) { out += GroupEffect.Seek(jsRound(to)); seekAt = now; seekTries++ }
    private fun near(v: PlayerView): Double = if (v.canRate) 40.0 else 300.0

    private fun look(v: PlayerView, now: Double) {
        val cur = current ?: return
        if (phase == Phase.IDLE) return
        if (phase == Phase.OPEN) {
            if (v.itemId != cur.itemId) {
                if (!opened) { opened = true; out += GroupEffect.Open(cur.itemId, jsRound(expected(now))) }
                return
            }
            opened = true
            if (!v.ready) return
            if (running) go(Phase.START) else settle()
        } else if (v.itemId != cur.itemId) {
            return // the player is between titles
        }

        if (phase == Phase.SETTLE) lookSettle(v, now, cur) else if (phase == Phase.HOLD) lookHold(v, now)
        when (phase) {
            Phase.START -> lookStart(v, now)
            Phase.PLAY -> lookPlay(v, now, cur)
            Phase.STALLED -> {
                if (!v.ready) return
                if (!v.playing) out += GroupEffect.Play
                owes = false
                timelineAsked = false
                go(Phase.CATCH_UP)
                startedAt = now
                out += GroupEffect.Ready(jsRound(v.posMs), true, cur.playlistItemId)
            }
            Phase.CATCH_UP -> {
                if (stall(v, now, cur)) return
                // the group runs again but only the others heard from when: ask (a Ready while it plays is answered with it)
                if (state == GroupState.Playing && !timelineAsked && now - startedAt >= 300) {
                    timelineAsked = true
                    out += GroupEffect.Ready(jsRound(v.posMs), true, cur.playlistItemId)
                }
            }
            else -> Unit
        }
    }

    private fun lookSettle(v: PlayerView, now: Double, cur: GroupQueueItem) {
        // "pause when you get there": run on until then
        if (!owes && v.playing && at - offset > now && v.posMs < posMs) return
        if (v.playing) pause(now)
        val since = seekAt
        if (since == null) {
            if (abs(v.posMs - posMs) > near(v)) { seek(posMs, now); return }
        } else if (!v.ready) {
            if (now - since >= SEEK_RETRY_MS && seekTries < SEEK_TRIES) seek(posMs, now)
            return
        } else if (now - since < 50) {
            return // the player hasn't begun it yet
        } else if (abs(v.posMs - posMs) > LANDED_MS && seekTries < SEEK_TRIES) {
            seek(posMs, now)
            return
        }
        if (!v.ready || v.playing) return
        if (owes) {
            owes = false
            val pos = if (abs(v.posMs - posMs) <= LANDED_MS) posMs else v.posMs
            out += GroupEffect.Ready(jsRound(pos), false, cur.playlistItemId)
        }
        go(Phase.HOLD)
    }

    private fun lookHold(v: PlayerView, now: Double) {
        if (!v.ready) pausedAt = now // another audio track, a burned-in subtitle: the stream reopens, and plays by itself
        if (!v.playing || !v.ready) { outsideSince = null; return }
        val since = outsideSince
        if (since == null) { outsideSince = now; return }
        if (now - since < OUTSIDE_MS) return
        outsideSince = null
        // the player started by itself (a late autoplay after opening / seeking), or someone pressed play elsewhere
        if (now - pausedAt < 2000 || mine(Asked.Unpause, now)) {
            pause(now)
        } else {
            asked(Asked.Unpause, now)
            out += GroupEffect.Ask(pause = false)
        }
    }

    private fun lookStart(v: PlayerView, now: Double) {
        val t = at - offset // on our clock
        if (now < t - drift.startLeadMs) {
            if (v.playing) {
                if (v.ready && abs(v.posMs + (t - now) - posMs) <= START_NEAR_MS) { run(now, false); return }
                pause(now)
            }
            if (seekAt == null && abs(v.posMs - posMs) > near(v)) seek(posMs, now)
            return
        }
        val late = now - t
        val off = expected(now) - v.posMs
        if (v.playing && abs(off) <= START_NEAR_MS) { run(now, false); return }
        val jump = abs(off) > START_NEAR_MS + (if (v.canRate) 0 else 150)
        if (jump) { seek(expected(now) + drift.leadMs, now); drift.seeked() }
        if (!v.playing) out += GroupEffect.Play
        run(now, !jump && late < 100 && v.ready)
    }

    private fun run(now: Double, clean: Boolean) {
        go(Phase.PLAY)
        startedAt = now
        seenPlaying = false
        drift.restart(now)
        if (clean) drift.started()
    }

    /** Waiting for data for long: tell the group (true: told). */
    private fun stall(v: PlayerView, now: Double, cur: GroupQueueItem): Boolean {
        if (v.ready && (v.playing || seenPlaying)) { stallSince = null; return false }
        val since = stallSince ?: now.also { stallSince = it }
        if (now - since < STALL_MS) return false
        normalRate()
        go(Phase.STALLED)
        owes = true
        out += GroupEffect.Buffering(jsRound(v.posMs), v.playing, cur.playlistItemId)
        return true
    }

    private fun lookPlay(v: PlayerView, now: Double, cur: GroupQueueItem) {
        if (v.playing && v.ready) seenPlaying = true
        val end = v.durationMs > 0 && max(v.posMs, expected(now)) > v.durationMs - 1500
        if (end) { normalRate(); return } // the last moments: the player ends by itself
        if (stall(v, now, cur)) return
        if (!v.ready) { normalRate(); drift.restart(now); return }
        if (!v.playing) {
            if (!seenPlaying) return
            normalRate()
            drift.restart(now)
            val since = outsideSince ?: now.also { outsideSince = it }
            if (now - since < OUTSIDE_MS || mine(Asked.Pause, now)) return
            asked(Asked.Pause, now)
            out += GroupEffect.Ask(pause = true)
            return
        }
        outsideSince = null
        if (drift.rateOver(now)) { normalRate(); return }
        if (now + offset < at) return // running up to the start
        when (val c = drift.sample(now, expected(now) - v.posMs, v.canRate)) {
            is DriftMonitor.Correction.Rate -> { rate = c.rate; out += GroupEffect.Rate(c.rate) }
            is DriftMonitor.Correction.Seek -> seek(expected(now) + c.leadMs, now)
            null -> Unit
        }
    }

    companion object {
        /** Waiting for data this long is a stall the group hears about. */
        const val STALL_MS = 2500.0

        /** Our own request's echo ("Paused") isn't news. */
        private const val OWN_MS = 2500.0
        private const val OUTSIDE_MS = 500.0
        private const val SEEK_RETRY_MS = 15_000.0
        private const val SEEK_TRIES = 3

        /** Landed this near the asked position (keyframe seeks): as good as there. */
        private const val LANDED_MS = 2000.0
        private const val START_NEAR_MS = 250.0
        private val RESTARTS = setOf("NewPlaylist", "SetCurrentItem", "NextItem", "PreviousItem")

        const val PAUSED = "Paused for everyone"
        const val RESUMED = "Playing for everyone"
        const val WAITING = "Waiting for someone to catch up"
        const val NEXT = "Next title for everyone"

        /** 3725000 → "1:02:05". */
        fun clockText(ms: Double): String {
            val s = floor(ms / 1000).toLong().coerceAtLeast(0)
            fun p(n: Long) = n.toString().padStart(2, '0')
            return if (s >= 3600) "${s / 3600}:${p(s / 60 % 60)}:${p(s % 60)}" else "${s / 60}:${p(s % 60)}"
        }
    }
}
