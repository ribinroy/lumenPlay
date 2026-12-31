package com.ribin.lumenplay.core.watch

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Keeping this player on the group's timeline (web src/watchTogether/drift.ts, the same
 * spec/cases/watch-together.json). A sample is how far behind (+) or ahead (−) of the group we
 * are, ms. The middle of the last five decides, so one odd reading never moves the picture:
 * up to 50 ms is in sync; more is made up by playing up to 8 % faster / slower; from 600 ms a
 * seek, which also learns how long a seek takes here. Where the speed can't change (audio
 * passthrough, Samsung's AVPlay — or a device that ignores it, found out by trying) only a seek
 * helps, from 400 ms.
 * On some devices every speed change itself throws the position back a little: that cost is learnt
 * and made up along with the gap (and up to 100 ms is let be there, as each try costs again). Two
 * tries that didn't help: no speed changes for five minutes, not for good. Pure.
 */
class DriftMonitor {
    sealed interface Correction {
        data class Rate(val rate: Double) : Correction
        data class Seek(val leadMs: Double) : Correction
    }

    private val samples = ArrayDeque<Double>()
    private var holdUntil = 0.0

    /** A speed change runs until then. */
    var rateUntil: Double? = null
        private set
    private var rateFrom: Double? = null
    private var rateFailures = 0

    /** How far behind a speed change throws this device (learnt; 0 = it doesn't). */
    var rateCostMs = 0.0
        private set
    private var rateRestUntil = 0.0
    private var seekMeasured = true
    private var seeks = 0
    private var lastSeek = 0.0

    /** How long this device takes to play on after a seek (learnt): seeks aim that much ahead. */
    var leadMs = 0.0
        private set

    /** How late play() really starts here (learnt): a scheduled start calls it that much earlier. */
    var startLeadMs = 0.0
        private set
    private var startMeasured = true

    /** A new start / command: old samples mean nothing; nothing is measured for [holdMs]. */
    fun restart(now: Double, holdMs: Double = SETTLE_MS) {
        samples.clear()
        holdUntil = now + holdMs
        rateUntil = null
        rateFrom = null
    }

    /** The speed didn't help here (tried twice, the gap stayed): left alone for a while. */
    fun rateResting(now: Double): Boolean = now < rateRestUntil

    /** The speed change ran its time: back to normal. */
    fun rateOver(now: Double): Boolean {
        val until = rateUntil
        if (until == null || now < until) return false
        val from = rateFrom
        restart(now, 500.0)
        rateFrom = from
        return true
    }

    fun sample(now: Double, behindMs: Double, canRate: Boolean): Correction? {
        if (now < holdUntil || rateUntil != null) return null
        samples.addLast(behindMs)
        if (samples.size > SAMPLES) samples.removeFirst()
        if (samples.size < SAMPLES) return null
        val mid = samples.sorted()[SAMPLES / 2]
        val gap = abs(mid)
        if (!seekMeasured) {
            seekMeasured = true
            leadMs = jsRound(leadMs + mid).coerceIn(0.0, LEAD_MAX_MS)
        }
        if (!startMeasured) {
            startMeasured = true
            startLeadMs = jsRound(startLeadMs + mid).coerceIn(0.0, START_LEAD_MAX_MS)
        }
        rateFrom?.let {
            rateFailures = if (gap > abs(it) * 0.7) rateFailures + 1 else 0
            rateFrom = null
            if (rateFailures >= 2) {
                rateFailures = 0
                rateCostMs = 0.0
                rateRestUntil = now + RATE_REST_MS
            } else if (gap > IN_SYNC_MS) rateCostMs = jsRound(rateCostMs + mid).coerceIn(0.0, RATE_COST_MAX_MS)
        }
        val rate = canRate && !rateResting(now)
        if (gap <= (if (rate && rateCostMs > 0) RATE_COST_SYNC_MS else IN_SYNC_MS)) { seeks = 0; return null }
        if (gap >= (if (rate) SPEED_MAX_MS else SKIP_MS)) {
            if (seeks >= SEEK_TRIES) {
                if (now - lastSeek < SEEK_REST_MS) return null // it doesn't help here: leave the picture alone for a while
                seeks = 0
            }
            seeks++
            lastSeek = now
            restart(now)
            seekMeasured = false
            return Correction.Seek(leadMs)
        }
        if (!rate) return null
        val aim = mid + rateCostMs
        val by = max(RATE_MIN, min(RATE_MAX, abs(aim) / SPEED_OVER_MS))
        val r = jsRound((1 + (if (aim < 0) -by else by)) * 1000) / 1000
        restart(now, 0.0)
        rateFrom = mid
        rateUntil = now + jsRound(abs(aim) / abs(r - 1))
        return Correction.Rate(r)
    }

    /** We seeked for the group itself (joined late): its cost counts as measured by the next samples. */
    fun seeked() { seekMeasured = false; startMeasured = true }

    /** We started from a standstill, in time: the next samples say how late play() is here. */
    fun started() { startMeasured = false; seekMeasured = true }

    companion object {
        const val IN_SYNC_MS = 50.0
        const val SPEED_MAX_MS = 600.0
        const val SKIP_MS = 400.0
        const val RATE_MAX = 0.08
        private const val SPEED_OVER_MS = 3000.0
        private const val SAMPLES = 5
        private const val LEAD_MAX_MS = 4000.0
        private const val START_LEAD_MAX_MS = 500.0
        private const val SEEK_TRIES = 3
        private const val SEEK_REST_MS = 30_000.0
        private const val RATE_MIN = 0.005
        private const val RATE_COST_MAX_MS = 300.0
        private const val RATE_COST_SYNC_MS = 100.0
        const val RATE_REST_MS = 5 * 60_000.0

        /** After any correction / start: let the player settle before measuring. */
        const val SETTLE_MS = 1000.0

        /** Math.round (halves go up), so both sides give the same numbers. */
        internal fun jsRound(x: Double): Double = floor(x + 0.5)
    }
}
