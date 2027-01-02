package com.ribin.lumenplay.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * Is the app on the screen (an activity is started)? A loop that only moves what is seen waits in
 * [await] after its delay. Without it the loop goes on with the screen off: only the frame clock
 * stops with the activity, and while music plays the wake lock keeps the CPU up to run it.
 *
 * True until the first [stopped], so nothing waits before there is an activity.
 * Main thread only for [started] / [stopped].
 */
object AppShown {
    private val shown = MutableStateFlow(true)
    private var activities = 0

    val now: Boolean get() = shown.value

    fun started() {
        activities++
        shown.value = true
    }

    /** (Counted: a second activity may have started before the first stops.) */
    fun stopped() {
        activities = (activities - 1).coerceAtLeast(0)
        shown.value = activities > 0
    }

    /** As before the first activity (tests: they share this object). */
    internal fun reset() {
        activities = 0
        shown.value = true
    }

    /** Returns at once while the app is on the screen, else when it is back. */
    suspend fun await() {
        shown.first { it }
    }
}
