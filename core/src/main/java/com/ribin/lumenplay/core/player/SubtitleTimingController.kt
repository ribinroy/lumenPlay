package com.ribin.lumenplay.core.player

import com.ribin.lumenplay.core.playback.SubtitleChoice
import com.ribin.lumenplay.core.playback.SubtitleOffset
import com.ribin.lumenplay.core.playback.SubtitleTiming
import com.ribin.lumenplay.core.playback.SubtitleTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The playing title's subtitle offsets, one per track: applied to the player at once ([apply]),
 * saved shortly after the last change ([save]). Shifting a subtitle also remembers it as the
 * title's subtitle, so the title opens again with that track, in sync. Main thread only.
 */
class SubtitleTimingController(
    private val scope: CoroutineScope,
    /** The playing version's subtitles. */
    private val tracks: () -> List<SubtitleTrack>,
    private val apply: (offsetMs: Int) -> Unit,
    private val save: (itemKey: String, sourceId: String?, choice: SubtitleChoice) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var itemKey: String? = null
    private var sourceId: String? = null
    private var offsets: List<SubtitleOffset> = emptyList()
    private var track: SubtitleTrack? = null
    private var pending: Job? = null
    private var dirty = false

    var offsetMs = 0
        private set

    /** A title opens with [track]; [saved] = its remembered offsets. */
    fun title(itemKey: String, sourceId: String?, saved: List<SubtitleOffset>, track: SubtitleTrack?) {
        flush()
        this.itemKey = itemKey
        this.sourceId = sourceId
        offsets = saved
        show(track)
    }

    /** Another subtitle (null = off): its own offset applies. */
    private fun show(t: SubtitleTrack?) {
        track = t
        offsetMs = SubtitleOffset.find(offsets, t, tracks())
        apply(offsetMs)
    }

    /**
     * The user picks [t] (null = off): its own offset applies, and the pick is remembered for the
     * title along with every track's offset.
     */
    fun pick(t: SubtitleTrack?) {
        show(t)
        write()
    }

    fun set(ms: Int) {
        val t = track ?: return
        offsetMs = SubtitleTiming.clamp(ms)
        offsets = SubtitleOffset.with(offsets, t, offsetMs, tracks())
        apply(offsetMs)
        dirty = true
        pending?.cancel()
        pending = scope.launch { delay(SAVE_AFTER_MS); flush() }
    }

    /** Save a change still waiting (the title or the player closes). */
    fun flush() { if (dirty) write() }

    private fun write() {
        dirty = false
        pending?.cancel()
        pending = null
        save(itemKey ?: return, sourceId, SubtitleChoice.of(track, now()).copy(offsets = offsets))
    }

    private companion object { const val SAVE_AFTER_MS = 600L }
}
