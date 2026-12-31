package com.ribin.lumenplay.ui.player.engine

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** Passthrough at 1×, decoded at any other speed when the device can, 1× kept when it can't. */
class SpeedAudioSinkTest {
    /** A sink that bitstreams everything and, like Media3's, drops the speed on a bitstream. */
    private class Fake {
        var params: PlaybackParameters = PlaybackParameters.DEFAULT
        val sent = mutableListOf<Float>()
        val sink = Proxy.newProxyInstance(AudioSink::class.java.classLoader, arrayOf(AudioSink::class.java)) { _, m, a ->
            when (m.name) {
                "supportsFormat" -> true
                "getFormatSupport" -> AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
                "setPlaybackParameters" -> { params = a[0] as PlaybackParameters; sent += params.speed; null }
                "getPlaybackParameters" -> params
                else -> null
            }
        } as AudioSink
    }

    private fun format(mime: String) = Format.Builder().setSampleMimeType(mime).setChannelCount(6).setSampleRate(48_000).build()
    private val eac3 = format(MimeTypes.AUDIO_E_AC3)
    private val trueHd = format(MimeTypes.AUDIO_TRUEHD)
    private val pcm = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setPcmEncoding(C.ENCODING_PCM_16BIT).setChannelCount(6).setSampleRate(48_000).build()
    private fun config(f: Format) = AudioSink.AudioSinkConfig.Builder(f).build()

    private val fake = Fake()
    private val sink = SpeedAudioSink(fake.sink) { it.sampleMimeType == MimeTypes.AUDIO_E_AC3 }

    @Test fun `1x passes everything through`() {
        assertTrue(sink.supportsFormat(eac3))
        assertTrue(sink.supportsFormat(trueHd))
        assertEquals(AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY, sink.getFormatSupport(eac3))
    }

    @Test fun `another speed asks for decoded audio, and waits for it`() {
        sink.configure(config(eac3))
        sink.setPlaybackParameters(PlaybackParameters(1.5f))
        assertFalse(sink.supportsFormat(eac3))
        assertEquals(AudioSink.SINK_FORMAT_UNSUPPORTED, sink.getFormatSupport(eac3))
        assertTrue("decoded audio is always taken", sink.supportsFormat(pcm))
        assertEquals("not given to the bitstream", emptyList<Float>(), fake.sent)
        assertEquals("the player sees the wanted speed", 1.5f, sink.playbackParameters.speed)
        sink.configure(config(pcm))
        assertEquals(listOf(1.5f), fake.sent)
        // faster still: straight to the decoded audio
        sink.setPlaybackParameters(PlaybackParameters(2f))
        assertEquals(listOf(1.5f, 2f), fake.sent)
        // back to normal: the bitstream may return
        sink.setPlaybackParameters(PlaybackParameters.DEFAULT)
        assertTrue(sink.supportsFormat(eac3))
        assertEquals(listOf(1.5f, 2f, 1f), fake.sent)
    }

    @Test fun `changed back before the decoded audio came`() {
        sink.configure(config(eac3))
        sink.setPlaybackParameters(PlaybackParameters(1.5f))
        sink.setPlaybackParameters(PlaybackParameters.DEFAULT)
        assertTrue(sink.supportsFormat(eac3))
        assertEquals(1f, sink.playbackParameters.speed)
        sink.configure(config(pcm))
        assertEquals(listOf(1f), fake.sent)
    }

    @Test fun `a format without a decoder keeps passing through`() {
        sink.configure(config(trueHd))
        sink.setPlaybackParameters(PlaybackParameters(1.5f))
        assertTrue(sink.supportsFormat(trueHd))
        assertEquals("Media3's own fall back to 1x follows", listOf(1.5f), fake.sent)
    }

    @Test fun `switched to an undecodable track while waiting`() {
        sink.configure(config(eac3))
        sink.setPlaybackParameters(PlaybackParameters(1.5f))
        sink.configure(config(trueHd))
        assertEquals(listOf(1.5f), fake.sent)
    }
}
