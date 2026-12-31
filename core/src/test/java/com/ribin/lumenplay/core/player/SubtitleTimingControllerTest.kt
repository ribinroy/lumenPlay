package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.playback.SubtitleChoice
import com.ribin.lumenplay.core.playback.SubtitleChoiceBook
import com.ribin.lumenplay.core.playback.SubtitleOffset
import com.ribin.lumenplay.core.playback.SubtitleTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Subtitles → Timing: what is applied to the player and what is remembered for the title. */
class SubtitleTimingControllerTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val eng = SubtitleTrack(id = "2", ordinal = 0, codec = "srt", language = "eng")
    private val ger = SubtitleTrack(id = "3", ordinal = 1, codec = "srt", language = "ger")
    private val applied = ArrayList<Int>()
    private val saved = ArrayList<Triple<String, String?, SubtitleChoice>>()
    private val c = SubtitleTimingController(scope, { listOf(eng, ger) }, { applied += it }, { k, s, ch -> saved += Triple(k, s, ch) }, now = { 7L })

    @After fun done() = scope.cancel()

    @Test fun eachTrackHasItsOwnOffset() {
        c.title("t", "a", emptyList(), eng)
        c.set(500)
        c.pick(ger)
        assertEquals(0, c.offsetMs)
        c.set(-200)
        c.pick(eng)
        assertEquals(500, c.offsetMs)
        assertEquals(listOf(0, 500, 0, -200, 500), applied)
        // the pick is the choice, both offsets go with it
        val last = saved.last().third
        assertEquals("2", last.id)
        assertEquals(setOf(500, -200), last.offsets.map { it.ms }.toSet())
    }

    @Test fun offKeepsTheOffsets() {
        c.title("t", "a", emptyList(), eng)
        c.set(500)
        c.pick(null)
        assertTrue(saved.last().third.off)
        c.pick(eng)
        assertEquals(500, c.offsetMs)
    }

    @Test fun aWaitingChangeIsSavedToItsOwnTitle() {
        c.title("t", "a", emptyList(), eng)
        c.set(300)
        assertTrue(saved.isEmpty()) // (a held key doesn't write on every step)
        c.title("u", "b", emptyList(), ger)
        assertEquals("t" to "2", saved.single().let { it.first to it.third.id })
        assertEquals(0, c.offsetMs)
        c.flush()
        assertEquals(1, saved.size) // nothing changed since
    }

    @Test fun flushSavesAfterTheScopeIsGone() {
        c.title("t", "a", emptyList(), eng)
        c.set(300)
        scope.cancel() // (a ViewModel's scope is cancelled before onCleared)
        c.flush()
        assertEquals(300, saved.single().third.offsets.single().ms)
    }

    @Test fun offsetsSurviveStorageAndOldDataReadsWithout() {
        val choice = SubtitleChoice.of(eng, 5).copy(offsets = listOf(SubtitleOffset.of(ger, -400)))
        val book = SubtitleChoiceBook.EMPTY.with("t", "a", choice)
        assertEquals(choice, SubtitleChoiceBook.decode(book.encode()).find("t", "a")!!.choice)
        val old = SubtitleChoiceBook.decode("""{"t|a":{"id":"2","lang":"eng","codec":"srt","at":5}}""").find("t", "a")!!.choice
        assertEquals(SubtitleChoice(id = "2", language = "eng", codec = "srt", at = 5), old)
    }
}
