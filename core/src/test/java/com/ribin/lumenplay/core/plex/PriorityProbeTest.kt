package com.ribin.lumenplay.core.plex

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PriorityProbeTest {
    /** candidate → (answer delay ms, reachable). Candidates are listed best-first. */
    private fun probe(plan: Map<String, Pair<Long, Boolean>>): suspend (String) -> Boolean = { c ->
        val (ms, ok) = plan.getValue(c)
        delay(ms)
        ok
    }

    @Test fun probesRunInParallelNotOneByOne() = runTest {
        val plan = mapOf("lan" to (3_000L to false), "direct" to (3_000L to false), "relay" to (3_000L to true))
        assertEquals("relay", pickByPriority(plan.keys.toList(), 500, probe(plan)))
        assertEquals(3_000L, currentTime) // serially this took 9 s
    }

    @Test fun aRelayAnsweringFirstWaitsTheGraceForTheLanAddress() = runTest {
        val plan = mapOf("lan" to (200L to true), "relay" to (10L to true))
        assertEquals("lan", pickByPriority(plan.keys.toList(), 500, probe(plan)))
        assertEquals(200L, currentTime) // decided the moment the LAN answered
    }

    @Test fun graceIsBoundedWhenTheBetterAddressIsDead() = runTest {
        val plan = mapOf("lan" to (6_000L to true), "relay" to (10L to true)) // LAN only answers after 6 s
        assertEquals("relay", pickByPriority(plan.keys.toList(), 500, probe(plan)))
        assertEquals(510L, currentTime)
    }

    @Test fun bestAnswersFirstReturnsImmediately() = runTest {
        var cancelled = false
        val p: suspend (String) -> Boolean = { c ->
            if (c == "lan") true else try { awaitCancellation() } finally { cancelled = true }
        }
        assertEquals("lan", pickByPriority(listOf("lan", "direct", "relay"), 500, p))
        assertEquals(0L, currentTime)
        assertTrue("slower probes are cancelled", cancelled)
    }

    @Test fun failedBetterAddressesDontWaitForGrace() = runTest {
        val plan = mapOf("lan" to (50L to false), "direct" to (100L to true), "relay" to (5L to true))
        assertEquals("direct", pickByPriority(plan.keys.toList(), 500, probe(plan)))
        assertEquals(100L, currentTime)
    }

    @Test fun nothingReachableIsNull() = runTest {
        val p: suspend (String) -> Boolean = { if (it == "b") throw IllegalStateException("boom") else false }
        assertNull(pickByPriority(listOf("a", "b"), 500, p))
        assertNull(pickByPriority(emptyList<String>(), 500, p))
    }
}
