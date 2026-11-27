package com.ribin.lumenplay.core.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

class NetworkRetryTest {
    @Test fun connectionFailuresAreTransientEvenWhenWrapped() {
        assertTrue(NetworkRetry.isTransient(null, SocketTimeoutException()))
        assertTrue(NetworkRetry.isTransient(null, IOException("open failed", ConnectException("refused"))))
        assertFalse(NetworkRetry.isTransient(null, FileNotFoundException()))
        assertFalse(NetworkRetry.isTransient(null, IllegalStateException()))
        assertFalse(NetworkRetry.isTransient(null, null))
    }

    @Test fun serverStatusesSplitIntoRetryAndFatal() {
        assertTrue(NetworkRetry.isTransient(503, null))
        assertTrue(NetworkRetry.isTransient(500, null))
        assertTrue(NetworkRetry.isTransient(429, null))
        assertFalse(NetworkRetry.isTransient(404, SocketTimeoutException())) // status wins
        assertFalse(NetworkRetry.isTransient(401, null))
    }

    @Test fun backoffGrowsThenCapsAndGivesUpAfterTheWindow() {
        assertEquals(500L, NetworkRetry.delayMs(1, 0))
        assertEquals(1_000L, NetworkRetry.delayMs(2, 600))
        assertEquals(8_000L, NetworkRetry.delayMs(20, 10_000))
        // never sleeps past the window
        assertEquals(1_000L, NetworkRetry.delayMs(20, 59_000))
        assertNull(NetworkRetry.delayMs(3, 60_000))
        assertNull(NetworkRetry.delayMs(3, 41_000, windowMs = NetworkRetry.LOADER_WINDOW_MS))
    }
}
