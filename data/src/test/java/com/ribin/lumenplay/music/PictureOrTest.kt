package com.ribin.lumenplay.music

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The picture in the music notification and on the lock screen (web: keys.ts, placeholders.test.ts). */
class PictureOrTest {
    private suspend fun of(pic: String?, loads: Boolean) = pictureOr(pic, { "note" }) { if (loads) it else null }

    @Test fun `the song's own picture`() = runTest { assertEquals("cover", of("cover", true)) }

    @Test fun `without one, or when it can't be read, the note`() = runTest {
        assertEquals("note", of(null, true))
        assertEquals("note", of("cover", false))
    }
}
