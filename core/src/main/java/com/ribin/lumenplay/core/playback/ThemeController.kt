package com.ribin.lumenplay.core.playback

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What plays a theme (Android: a small audio-only Media3 player; tests: a fake). */
interface ThemeOutput {
    /** Start [url] (the theme of [item]) at volume 0; false = it could not. */
    suspend fun start(item: MediaItem, url: String): Boolean
    var volume: Float
    /** Time left until the theme's natural end; null = not known yet (still loading / a stream). */
    val remainingMs: Long?
    /** Stop and free the player (no-op when nothing plays). */
    fun release()
}

/**
 * Theme music (Settings → Display → Theme music): when it starts, fades and stops — UI-free so
 * Details, Home and the web port (tv/web/src/themeMusic.ts) share one tested behaviour.
 *
 *  - A page [want]s a title's theme: Details after [SETTLE_MS], Home's focused card after
 *    [HOME_DWELL_MS] (focus must rest there; each move restarts the wait — the debounce).
 *  - The same key (a show and its seasons / episodes, [ThemeSongs.key]) keeps playing, no restart:
 *    card → card of one show, Home → that title's Details.
 *  - The song's natural end fades out over its last [END_FADE_MS] (never a hard cut).
 *  - Another key fades the current theme out ([FADE_OUT_MS]) while the new one waits.
 *  - [leave]: the page went away — fade out after [LEAVE_GRACE_MS] (the next page may be the same show).
 *  - [stopForPlayback]: the player opens — a quick fade; blocked until [unblock].
 *  - Lookups: cached per key, "no theme" included ([CACHE_SIZE] keys, least recently used out);
 *    network failures are not cached. One at a time: a new want cancels the pending one (its
 *    request is cancelled with it), so scrolling never queues lookups.
 *
 * Call from one thread (Android: the main thread; [scope] runs there).
 */
class ThemeController(
    private val scope: CoroutineScope,
    private val resolve: suspend (MediaItem) -> String?,
    private val output: ThemeOutput,
) {
    private var key: String? = null
    /** The key of what the output plays (may differ from [key] while it fades out). */
    private var playingKey: String? = null
    private var startJob: Job? = null
    private var fadeJob: Job? = null
    private var leaveJob: Job? = null
    private var endJob: Job? = null
    /** The song's own end is fading it out: a want of the same show doesn't fade it back up. */
    private var ending = false
    private var blocked = false
    /** A page that wanted its theme while the player was up (retried on [unblock]). */
    private var pending: Want? = null
    /** The volume the current page wants ([TARGET_VOLUME] on Details, [HOME_VOLUME] on Home). */
    private var volume = TARGET_VOLUME
    private val cache = object : LinkedHashMap<String, String?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>?) = size > CACHE_SIZE
    }

    val isPlaying: Boolean get() = playingKey != null
    val currentKey: String? get() = key

    /**
     * A page shows [item]: play (or keep playing) its theme at [volume], starting after [delayMs].
     * The same show on another page keeps playing and only glides to that page's volume.
     */
    fun want(item: MediaItem, delayMs: Long = SETTLE_MS, volume: Float = TARGET_VOLUME) {
        if (blocked) { pending = Want(item, delayMs, volume); return }
        pending = null
        this.volume = volume
        val k = ThemeSongs.key(item)
        leaveJob?.cancel()
        if (k == key) {
            // same show: keep going (fade back up if a leave had started fading it)
            if (playingKey == k && !ending) fadeTo(volume, FADE_IN_MS / 2)
            return
        }
        startJob?.cancel()
        key = k
        if (playingKey == k) { if (!ending) fadeTo(volume, FADE_IN_MS / 2); return } // back to the one fading out
        if (playingKey != null) fadeTo(0f, FADE_OUT_MS) { if (playingKey != key) releaseOutput() }
        startJob = scope.launch {
            delay(delayMs) // focus rests / the page settles first
            val url = lookup(k, item) ?: return@launch
            if (key != k || blocked) return@launch
            releaseOutput() // whatever still fades out
            if (!output.start(item, url) || key != k) { output.release(); return@launch }
            playingKey = k
            fadeTo(this@ThemeController.volume, FADE_IN_MS)
            watchEnd(k)
        }
    }

    /** The page showing [item] went away: fade out after a short grace (the next page may be the same show). */
    fun leave(item: MediaItem) {
        val k = ThemeSongs.key(item)
        if (pending?.item?.let(ThemeSongs::key) == k) pending = null
        if (k != key) return
        leaveJob?.cancel()
        leaveJob = scope.launch {
            delay(LEAVE_GRACE_MS)
            startJob?.cancel()
            fadeTo(0f, FADE_OUT_MS)?.join()
            stopNow()
        }
    }

    /** Playback is starting: fade out quickly. With [block] (the player is up) stay silent until [unblock]. */
    fun stopForPlayback(block: Boolean) {
        if (block) blocked = true
        pending = null
        leaveJob?.cancel()
        startJob?.cancel()
        if (playingKey == null) { stopNow(); return }
        leaveJob = scope.launch {
            fadeTo(0f, FADE_PLAYBACK_MS)?.join()
            stopNow()
        }
    }

    fun unblock() {
        blocked = false
        pending?.let { w -> pending = null; want(w.item, w.delayMs, w.volume) }
    }

    /** The output finished (no loop) or failed: the key stays, so the same show doesn't restart it. */
    fun ended() {
        fadeJob?.cancel()
        releaseOutput()
    }

    /** Silent at once, everything forgotten but the lookup cache. */
    fun stopNow() {
        startJob?.cancel(); startJob = null
        fadeJob?.cancel(); fadeJob = null
        releaseOutput()
        key = null
    }

    private fun releaseOutput() {
        endJob?.cancel(); endJob = null
        ending = false
        if (playingKey != null) output.release()
        playingKey = null
    }

    /** Fade the song out over its last [END_FADE_MS]; [ended] then frees the output. */
    private fun watchEnd(k: String) {
        endJob?.cancel()
        endJob = scope.launch {
            while (playingKey == k) {
                val left = output.remainingMs
                if (left != null && left <= END_FADE_MS) {
                    ending = true
                    leaveJob?.isActive?.let { if (it) return@launch } // a leave / playback fade owns the volume
                    fadeTo(0f, left.coerceAtLeast(STEP_MS))
                    return@launch
                }
                delay(END_POLL_MS)
            }
        }
    }

    private suspend fun lookup(k: String, item: MediaItem): String? {
        if (cache.containsKey(k)) return cache[k]
        val r = runSuspendCatching { resolve(item) }
        if (r.isFailure) return null // network: ask again next time
        return r.getOrNull().also { cache[k] = it }
    }

    /** Ease-in-out volume ramp in 40 ms steps; null = nothing plays. [then] runs at its end (not when replaced). */
    private fun fadeTo(target: Float, ms: Long, then: (() -> Unit)? = null): Job? {
        if (playingKey == null) return null
        fadeJob?.cancel()
        return scope.launch {
            val from = output.volume
            val steps = (ms / STEP_MS).coerceAtLeast(1L)
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val e = t * t * (3f - 2f * t)
                output.volume = (from + (target - from) * e).coerceIn(0f, 1f)
                delay(STEP_MS)
            }
            output.volume = target
            then?.invoke()
        }.also { fadeJob = it }
    }

    companion object {
        /** Details' theme volume. */
        const val TARGET_VOLUME = 0.35f
        /** Home's (the focused card) theme volume: quieter while browsing. */
        const val HOME_VOLUME = 0.10f
        const val SETTLE_MS = 900L
        const val HOME_DWELL_MS = 1000L
        const val FADE_IN_MS = 1500L
        const val FADE_OUT_MS = 900L
        const val FADE_PLAYBACK_MS = 250L
        const val END_FADE_MS = 3000L
        const val END_POLL_MS = 200L
        const val LEAVE_GRACE_MS = 450L
        const val STEP_MS = 40L
        const val CACHE_SIZE = 200
    }
}

/** A page's request for its title's theme, kept while the player blocks themes. */
private data class Want(val item: MediaItem, val delayMs: Long, val volume: Float)
