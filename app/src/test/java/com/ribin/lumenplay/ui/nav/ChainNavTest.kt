package com.ribin.lumenplay.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class ChainNavTest {
    private fun d(id: String, server: String = "PLEX:a") = ChainKey(false, server, id)
    private fun p(id: String, server: String = "PLEX:a") = ChainKey(true, server, id)

    @Test fun newPageIsPushed() =
        assertEquals(ChainPlan.Push(runStart = 1, drop = 0), planChain(listOf(null, d("1")), setOf(p("x"))))

    @Test fun samePersonAlreadyOpenIsPoppedBackTo() {
        // Home → D1 → P1 → D2: P1 again goes back to it
        val stack = listOf(null, d("1"), p("1"), d("2"))
        assertEquals(ChainPlan.PopTo(2), planChain(stack, setOf(p("1"))))
    }

    @Test fun anyVersionOfTheTitleMatches() {
        val stack = listOf(null, d("1", "JELLYFIN:b"), p("1"))
        assertEquals(ChainPlan.PopTo(1), planChain(stack, setOf(d("9"), d("1", "JELLYFIN:b"))))
    }

    @Test fun personAndDetailsWithTheSameIdDiffer() =
        assertEquals(ChainPlan.Push(1, 0), planChain(listOf(null, d("1")), setOf(p("1"))))

    @Test fun topmostMatchWins() =
        assertEquals(ChainPlan.PopTo(3), planChain(listOf(null, d("1"), null, d("1"), p("2")), setOf(d("1"))))

    @Test fun runIsCappedByDroppingItsOldestPages() {
        val run = (1..8).map { if (it % 2 == 0) p("$it") else d("$it") }
        // 8 on top already: the 9th drops the oldest one
        assertEquals(ChainPlan.Push(runStart = 2, drop = 1), planChain(listOf(null, null) + run, setOf(d("new"))))
        assertEquals(ChainPlan.Push(runStart = 2, drop = 0), planChain(listOf(null, null) + run.take(7), setOf(d("new"))))
    }

    @Test fun onlyTheRunOnTopCounts() {
        // a non-chain screen (e.g. a collection) splits the run
        val stack = listOf(null) + (1..5).map { d("a$it") } + null + (1..3).map { p("b$it") }
        assertEquals(ChainPlan.Push(runStart = 7, drop = 0), planChain(stack, setOf(d("new"))))
    }
}
