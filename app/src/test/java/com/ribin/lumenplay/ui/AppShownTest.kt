package com.ribin.lumenplay.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** A loop that only moves what is seen rests while the app isn't on the screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppShownTest {
    @Before fun noneStarted() { AppShown.stopped() } // (takes back what [back] counted after another test)
    @After fun back() { AppShown.started() }

    @Test fun aLoopRestsInTheBackgroundAndCatchesUpAtOnce() = runTest {
        var ticks = 0
        val loop = backgroundScope.launch { while (true) { ticks++; delay(250); AppShown.await() } }
        runCurrent()
        assertEquals(1, ticks) // (before any activity: runs)
        AppShown.started()
        advanceTimeBy(1_001)
        assertEquals(5, ticks)
        AppShown.stopped()
        advanceTimeBy(3_600_000)
        assertEquals(5, ticks)
        AppShown.started()
        runCurrent() // no wait for the next round
        assertEquals(6, ticks)
        advanceTimeBy(251)
        assertEquals(7, ticks)
        AppShown.stopped()
        loop.cancel()
    }

    @Test fun aSecondActivityKeepsItShown() = runTest {
        AppShown.started()
        AppShown.started() // the next one starts before the first stops
        AppShown.stopped()
        var through = false
        backgroundScope.launch { AppShown.await(); through = true }
        runCurrent()
        assertEquals(true, through)
        AppShown.stopped()
    }
}
