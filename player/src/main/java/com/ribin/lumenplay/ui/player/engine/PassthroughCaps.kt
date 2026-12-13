package com.ribin.lumenplay.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi

/**
 * Which encodings the audio sink may bitstream (HDMI passthrough), from Settings → Audio and
 * what the device reports. Pure (no Android calls), so it is unit-tested.
 */
@OptIn(UnstableApi::class)
object PassthroughCaps {
    /** Settings id → Media3 encodings it covers. */
    val ENCODINGS: Map<String, IntArray> = linkedMapOf(
        "ac3" to intArrayOf(C.ENCODING_AC3),
        "eac3" to intArrayOf(C.ENCODING_E_AC3, C.ENCODING_E_AC3_JOC),
        "dts" to intArrayOf(C.ENCODING_DTS),
        "dtshd" to intArrayOf(C.ENCODING_DTS_HD),
        "truehd" to intArrayOf(C.ENCODING_DOLBY_TRUEHD),
    )

    /**
     * The encodings the sink may use (PCM 16-bit + the allowed bitstream formats the device
     * supports), or null when the user's choices allow every known format the device takes —
     * then the device's own (hot-plug tracked) capabilities are used as they are.
     *
     * @param off Settings → Audio → Passthrough = Off (decode everything).
     * @param passthrough the allowed formats by Settings id ("ac3", "eac3", "dts", "dtshd", "truehd").
     */
    fun allowedEncodings(off: Boolean, passthrough: Set<String>, deviceSupports: (Int) -> Boolean): IntArray? {
        val device = ENCODINGS.values.flatMap { it.asList() }.filter(deviceSupports)
        val allowed = if (off) emptyList() else ENCODINGS.filterKeys { it in passthrough }.values.flatMap { it.asList() }.filter(deviceSupports)
        if (allowed.containsAll(device)) return null
        return (listOf(C.ENCODING_PCM_16BIT) + allowed).toIntArray()
    }
}
