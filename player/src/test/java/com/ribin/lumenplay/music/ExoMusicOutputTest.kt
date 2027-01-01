package com.ribin.lumenplay.music

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What counts as "can't be played", and what as "can't be reached". */
class ExoMusicOutputTest {
    @Test fun aSoundWithoutADecoderIsNotPlayedInSilence() {
        assertTrue("its sound, or just a cover, unselected", soundless(listOf(false, false)))
        assertFalse(soundless(listOf(false, true)))
        assertFalse("nothing is known yet", soundless(emptyList()))
    }

    @Test fun anOutageIsNotABrokenSong() {
        val status = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        val got = listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED to null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT to null, status to 503,
            status to 404, status to 500, PlaybackException.ERROR_CODE_DECODING_FAILED to null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED to null,
        ).map { (code, http) -> isConnection(code, http) }
        assertEquals(listOf(true, true, true, false, false, false, false), got)
    }
}
