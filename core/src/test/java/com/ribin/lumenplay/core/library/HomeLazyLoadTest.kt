package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.Fixtures
import com.ribin.lumenplay.core.model.Library
import com.ribin.lumenplay.core.model.LibraryKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home loads as you go (HomeRepository.loadProgressively with a [HomeLoadGate], [HomeLoadWindow]). */
class HomeLazyLoadTest {
    private val plex = Fixtures.PLEX
    private val libs = (1..8).map { Library(plex, "$it", "L$it", LibraryKind.MOVIES) }
    private val libKeys = libs.map(HomeRowKeys::library)
    private val config = HomeRowsConfig(
        listOf(HomeRowKeys.CONTINUE_WATCHING, HomeRowKeys.UP_NEXT, HomeRowKeys.RECENTLY_ADDED).map { RowSetting(it, true) } +
            libKeys.map { RowSetting(it, true) } +
            listOf(RowSetting(HomeRowKeys.MOVIES, false), RowSetting(HomeRowKeys.SHOWS, false)),
    )

    /** Library "2" is empty; Up Next has nothing. */
    private fun source() = FakeSource(
        plex, libs = libs,
        cw = listOf(item(plex, "cw", resume = 5, lastPlayed = 1)),
        recent = listOf(item(plex, "new", added = 1)),
        items = libs.filter { it.id != "2" }.associate { it.id to listOf(item(plex, "t${it.id}")) },
    )

    private fun FakeSource.rowCalls() = calls.filter { it.startsWith("items:") }.map { it.split(":")[1] }

    private class Run(val steps: MutableList<HomeProgress>, val ready: MutableList<String>, val focus: MutableStateFlow<String?>) {
        var inputAt = 0L
        val last get() = steps.last()
    }

    private fun TestScope.start(src: FakeSource, previous: HomeSnapshot? = null, unknown: Set<String> = emptySet()): Run {
        val run = Run(ArrayList(), ArrayList(), MutableStateFlow(null))
        val gate = HomeLoadGate(run.focus, { HomeLoadWindow.TV_VISIBLE }, { run.inputAt }, { testScheduler.currentTime })
        backgroundScope.launch {
            HomeRepository().loadProgressively(listOf(src), config, previous, gate, unknown) { run.ready += it.key }.collect { run.steps += it }
        }
        runCurrent()
        return run
    }

    @Test fun firstLoadFetchesTheScreenPlusTwoRowsWithTitlesThenTheRestOnIdle() = runTest {
        val src = source()
        val run = start(src)
        // CW, Recent, L1, L3, L4 have titles (Up Next and L2 are empty: they don't count)
        assertEquals(listOf("1", "2", "3", "4"), src.rowCalls())
        assertTrue(run.last.settled)
        assertFalse(run.last.done)
        // the rows below the window are skeleton rows (focus can land there); empty rows are gone
        assertEquals(libKeys.drop(4).toSet(), run.last.pending)
        assertEquals(listOf(HomeRowKeys.CONTINUE_WATCHING, HomeRowKeys.RECENTLY_ADDED) + libKeys.filter { it != libKeys[1] },
            run.last.snapshot.rows.map { it.key })
        // input rests 5 s: the rest, top to bottom, without waiting for their art
        advanceTimeBy(HomeLoadWindow.IDLE_MS + 1)
        runCurrent()
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8"), src.rowCalls())
        assertTrue(run.last.done)
        assertTrue(run.last.pending.isEmpty())
        assertEquals(listOf(HomeRowKeys.CONTINUE_WATCHING, HomeRowKeys.RECENTLY_ADDED) + libKeys.take(4).filter { it != libKeys[1] },
            run.ready)
    }

    @Test fun theWindowFollowsFocusAndKeyPressesPutOffTheRest() = runTest {
        val src = source()
        val run = start(src)
        advanceTimeBy(4_000)
        run.inputAt = testScheduler.currentTime // a key press
        run.focus.value = libKeys[2] // moved down to L3: L3…L7 make the window
        runCurrent()
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7"), src.rowCalls())
        assertEquals(setOf(libKeys[7]), run.last.pending)
        advanceTimeBy(4_000)
        runCurrent()
        assertFalse(run.last.done) // 4 s since the last key press: L8 still waits
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(8, src.rowCalls().size)
        assertTrue(run.last.done)
    }

    @Test fun cachedRowsShowAtOnceAndRefreshInWindowOrder() = runTest {
        val cachedRows = (listOf(HomeRowKeys.CONTINUE_WATCHING, HomeRowKeys.RECENTLY_ADDED) + libKeys).map { k ->
            HomeRow(k, HomeRowKind.LIBRARY, k, null, CardStyle.PORTRAIT, listOf(MergedTitle(item(plex, "old-$k"), listOf(item(plex, "old-$k")))))
        }
        val src = source()
        val run = start(src, previous = HomeSnapshot(cachedRows))
        // CW, Recent, L1, L2 (now empty), L3, L4: the window refreshed; L5… still the cached rows
        assertEquals(listOf("1", "2", "3", "4"), src.rowCalls())
        assertTrue(run.last.pending.isEmpty())
        val shown = run.last.snapshot.rows.associateBy { it.key }
        assertEquals("t4", shown.getValue(libKeys[3]).items.single().primary.id)
        assertEquals("old-${libKeys[4]}", shown.getValue(libKeys[4]).items.single().primary.id)
        assertFalse(libKeys[1] in shown) // L2 turned out empty
        advanceTimeBy(HomeLoadWindow.IDLE_MS + 1)
        runCurrent()
        assertTrue(run.last.done)
        assertEquals("t8", run.last.snapshot.rows.first { it.key == libKeys[7] }.items.single().primary.id)
    }

    @Test fun rowsStillSkeletonsWhenTheLastLoadStoppedStaySkeletons() = runTest {
        val loaded = listOf(HomeRowKeys.CONTINUE_WATCHING, HomeRowKeys.RECENTLY_ADDED).map { k ->
            HomeRow(k, HomeRowKind.LIBRARY, k, null, CardStyle.PORTRAIT, listOf(MergedTitle(item(plex, "old-$k"), listOf(item(plex, "old-$k")))))
        }
        val run = start(source(), previous = HomeSnapshot(loaded), unknown = libKeys.toSet())
        // (without [unknown] they'd be taken for rows known to be empty and stay hidden: no
        // skeleton for focus to move onto)
        assertEquals(libKeys.drop(4).toSet(), run.last.pending)
    }

    @Test fun withoutAGateEveryRowLoadsInOrder() = runTest {
        val src = source()
        val snap = HomeRepository().load(listOf(src), config)
        assertEquals(libs.map { it.id }, src.rowCalls())
        assertEquals(9, snap.rows.size) // Up Next and L2 empty
    }
}
