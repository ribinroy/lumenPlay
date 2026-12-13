package com.ribin.lumenplay.core.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BufferSizeTest {
    @Test fun largeIsCappedToAThirdOfTheHeap() {
        assertEquals(64, BufferSize.effectiveMb(BufferSize.LARGE, 192))
        assertEquals(100, BufferSize.effectiveMb(BufferSize.LARGE, 512))
        assertEquals(42, BufferSize.effectiveMb(BufferSize.NORMAL, 128))
        assertEquals(32, BufferSize.effectiveMb(BufferSize.SMALL, 256))
    }

    @Test fun unknownHeapKeepsTheChoice() = assertEquals(100, BufferSize.effectiveMb(BufferSize.LARGE, 0))

    @Test fun noteSaysWhenCapped() {
        assertEquals("Up to 64 MB of memory.", BufferSize.memoryNote(BufferSize.NORMAL, 256))
        assertTrue(BufferSize.memoryNote(BufferSize.LARGE, 192).startsWith("Up to 64 MB of memory on this device"))
    }
}
