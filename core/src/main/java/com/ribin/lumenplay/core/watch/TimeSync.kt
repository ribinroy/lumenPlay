package com.ribin.lumenplay.core.watch

import kotlin.math.max
import kotlin.math.roundToLong

/**
 * The server's clock (web src/watchTogether/timeSync.ts; jellyfin-web's TimeSync.js): NTP's four
 * timestamps per GET /GetUtcTime, the best (shortest round trip) of the last 8 wins. Pure.
 */
class TimeSync {
    private class Trip(val offset: Double, val delay: Double)

    private val all = ArrayDeque<Trip>()
    private var pings = 0

    /** A round trip: sent and answered on our clock, received and transmitted on the server's. */
    fun add(sent: Double, received: Double, transmitted: Double, answered: Double) {
        all.addLast(Trip((received - sent + (transmitted - answered)) / 2, max(0.0, answered - sent - (transmitted - received))))
        if (all.size > TRACKED) all.removeFirst()
        pings++
    }

    private val best: Trip? get() = all.minByOrNull { it.delay }
    val ready: Boolean get() = all.isNotEmpty()

    /** Server clock − our clock. */
    val offset: Double get() = best?.offset ?: 0.0

    /** One way, ms: what the server is told (it starts everyone after twice the slowest). */
    val ping: Long get() = best?.let { (it.delay / 2).roundToLong() } ?: 0

    /** Until the next round trip: a few quick ones, then one a minute. */
    val nextMs: Long get() = if (pings <= EAGER_PINGS) EAGER_MS else RELAXED_MS

    /** The connection is new: measure quickly again (the old measurements still count). */
    fun restart() { pings = 0 }

    companion object {
        const val TRACKED = 8
        const val EAGER_MS = 1000L
        const val EAGER_PINGS = 3
        const val RELAXED_MS = 60_000L
    }
}
