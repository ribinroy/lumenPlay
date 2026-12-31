package com.ribin.lumenplay.core.livetv

import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.core.model.ServerKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The guide's window cache (web: tv/web/test/live.test.ts has the same cases). */
@OptIn(ExperimentalCoroutinesApi::class)
class GuideStoreTest {
    private val asked = mutableListOf<String>()
    private var answers = true
    private fun channels(n: Int) = (0 until n).map { LiveChannel(Server(ServerKind.JELLYFIN, "s", "S"), "c$it", "C$it") }

    private fun TestScope.store() = GuideStore(this, { currentTime }) { list, from, to ->
        asked += "${list.first().id}+${list.size}@${from / LiveGuide.BLOCK_MS}"
        delay(100)
        // one programme per channel, running past the end of the block
        if (!answers) null else list.associate { it.key to listOf(LiveProgram("p$from", it.id, "T", from, to + 60_000L)) }
    }

    @Test fun loadsWindowsOnceAndMergesThem() = runTest {
        val s = store(); s.setChannels(channels(25))
        s.need(listOf(GuideWindow(0, 0), GuideWindow(0, 1), GuideWindow(1, 0), GuideWindow(2, 0)))
        assertFalse(s.loaded(3, 0))
        advanceUntilIdle()
        assertEquals("page 2 has no channels", listOf("c0+20@0", "c0+20@1", "c20+5@0"), asked)
        assertEquals(2, s.programs(3).size)
        assertTrue(s.loaded(3, 0) && s.loaded(24, 0) && !s.loaded(24, LiveGuide.BLOCK_MS))
        val v = s.version.value
        s.need(listOf(GuideWindow(0, 0))); advanceUntilIdle()
        assertEquals("cached" to v, (if (asked.size == 3) "cached" else "asked again") to s.version.value)
    }

    @Test fun racingPastLoadsOnlyWhereItStops() = runTest {
        val s = store(); s.setChannels(channels(400))
        for (p in 0..15) s.need(listOf(GuideWindow(p, 0)))
        advanceUntilIdle()
        assertEquals("the two under way, then the last", listOf("c0+20@0", "c20+20@0", "c300+20@0"), asked)
    }

    @Test fun keepsTheLastWindows() = runTest {
        val s = store(); s.setChannels(channels(20))
        s.need((0L..GuideStore.MAX_WINDOWS).map { GuideWindow(0, it) }); advanceUntilIdle()
        assertEquals(GuideStore.MAX_WINDOWS, s.programs(0).size)
        assertFalse(s.loaded(0, 0))
    }

    @Test fun aFailedWindowIsAskedAgainLater() = runTest {
        val s = store(); s.setChannels(channels(5)); answers = false
        advanceTimeBy(1_000_000)
        s.need(listOf(GuideWindow(0, 0))); advanceUntilIdle()
        s.need(listOf(GuideWindow(0, 0))); advanceUntilIdle()
        assertEquals(1, asked.size)
        answers = true; advanceTimeBy(31_000); s.need(listOf(GuideWindow(0, 0))); advanceUntilIdle()
        assertEquals(2 to 1, asked.size to s.programs(0).size)
    }

    @Test fun newChannelsDropAnswersForTheOldOnes() = runTest {
        val s = store(); s.setChannels(channels(20)); s.need(listOf(GuideWindow(0, 0))); runCurrent()
        s.setChannels(channels(10)); advanceUntilIdle()
        assertTrue(s.programs(0).isEmpty())
    }
}
