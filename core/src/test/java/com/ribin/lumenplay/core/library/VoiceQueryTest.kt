package com.ribin.lumenplay.core.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceQueryTest {

    @Test fun cleansWhitespaceAndTrailingPunctuation() {
        assertEquals("Dune Part Two", VoiceQuery.clean("  Dune   Part\tTwo. "))
        assertEquals("what we do in the shadows", VoiceQuery.clean("what we do in the shadows?"))
    }

    @Test fun dropsSpokenLeadIns() {
        assertEquals("the bear", VoiceQuery.clean("search for the bear"))
        assertEquals("Severance", VoiceQuery.clean("Show me Severance"))
        assertEquals("alien", VoiceQuery.clean("look for alien"))
        // a lead-in alone is a real query, not an empty one
        assertEquals("search", VoiceQuery.clean("search"))
    }

    @Test fun tooShortOrBlankIsNull() {
        assertNull(VoiceQuery.clean(null))
        assertNull(VoiceQuery.clean("   "))
        assertNull(VoiceQuery.clean("a."))
    }

    @Test fun capsLength() {
        val long = "x".repeat(200)
        assertEquals(VoiceQuery.MAX_LEN, VoiceQuery.clean(long)!!.length)
    }

    @Test fun picksFirstUsableResultWithoutScores() {
        assertEquals("Dune", VoiceQuery.pick(listOf("", null, "Dune", "June")))
        assertNull(VoiceQuery.pick(null))
        assertNull(VoiceQuery.pick(listOf(" ", "?")))
    }

    @Test fun picksMostConfidentResultWithScores() {
        assertEquals("June", VoiceQuery.pick(listOf("Dune", "June"), listOf(0.2f, 0.9f)))
        // missing scores count as zero
        assertEquals("Dune", VoiceQuery.pick(listOf("Dune", "June"), listOf(0.5f)))
    }
}
