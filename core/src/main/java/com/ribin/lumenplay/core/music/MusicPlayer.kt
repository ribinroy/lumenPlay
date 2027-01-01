package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.playback.ReportEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/** What actually sounds (the app: one Media3 player). It holds the song that plays and the one after it, no more. */
interface MusicOutput {
    /** [stream] as the output knows it; [id] is unique to each play of a song. */
    data class Item(val id: Long, val stream: MusicStream, val track: Track)

    interface Listener {
        fun playing()
        /** Waiting for data. */
        fun waiting()
        /** Not by [pause]: a headset was pulled out, another app took the sound. */
        fun paused()
        /** The song before [id] ended and [id], which was [setNext], goes on without a gap. */
        fun movedOn(id: Long)
        /** The last one it had ended. */
        fun ended()
        fun failed(id: Long)
    }

    fun listen(listener: Listener)
    /** [now] from [atMs] in its stream, [next] behind it; what was there goes. */
    fun open(now: Item, next: Item?, atMs: Long, play: Boolean)
    fun setNext(next: Item?)
    fun play()
    fun pause()
    fun seek(ms: Long)
    val positionMs: Long
    /** Null = not known (yet). */
    val durationMs: Long?
    /** Give up the decoder and the sound; [open] starts anew. */
    fun release()
}

enum class PlayState { IDLE, LOADING, PLAYING, PAUSED, FAILED }

/** The song that plays or waits; [way]: where the last change went (1 = on, -1 = back), for the eye. */
data class NowSong(val entry: QueueEntry, val way: Int) {
    val track: Track get() = entry.track
}

/**
 * The one music player's head: what plays, what follows, what to try when a song can't be played, and
 * what the servers hear of it. Each copy's own file is tried first, then each copy converted by its
 * server; a song nobody can play is passed over, and said ([skipped]). Web port:
 * tv/web/src/music/player.ts (there without the output's gapless join).
 *
 * One thread only (the app's main one).
 */
class MusicPlayer(
    private val scope: CoroutineScope,
    private val output: MusicOutput,
    /** The servers holding a song now, the one to ask first first. */
    private val sources: (Track) -> List<MusicSource>,
    /** Music may not play now (Kids is watching, a video is up, a cast is on). */
    private val blocked: () -> Boolean,
    /** "Sync progress & watched" is on. */
    private val reports: () -> Boolean,
) {
    private class Deck(val entry: QueueEntry, val way: Int, val source: MusicSource, val item: MusicOutput.Item, val session: String) {
        val converted get() = item.stream.converted
        val offsetMs get() = item.stream.offsetMs
    }

    private val _queue = MutableStateFlow(PlayQueue())
    val queue: StateFlow<PlayQueue> = _queue.asStateFlow()
    private val _state = MutableStateFlow(PlayState.IDLE)
    val state: StateFlow<PlayState> = _state.asStateFlow()
    private val _now = MutableStateFlow<NowSong?>(null)
    val now: StateFlow<NowSong?> = _now.asStateFlow()
    /** Goes up when the place in the song jumped. */
    private val _seeks = MutableStateFlow(0)
    val seeks: StateFlow<Int> = _seeks.asStateFlow()
    private val _skipped = MutableSharedFlow<String>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Titles passed over because no server could play them. */
    val skipped: SharedFlow<String> = _skipped.asSharedFlow()

    /** Told when the queue changed in any way (the saved queue). */
    var onQueue: () -> Unit = {}
    private fun setQueue(q: PlayQueue) { _queue.value = q; onQueue() }

    /** Told every few seconds while it plays, and when the place jumps or stands still (the saved queue). */
    var onPlace: () -> Unit = {}

    private var deck: Deck? = null
    private var next: Deck? = null
    private var ids = 0L
    /** Where to go on from when there is no [deck] (a video took over, restored). */
    private var heldMs = 0L
    private var fails = 0
    private var reporting = false
    private var ticker: Job? = null
    /** By queue entry: the first ways that are known not to work. */
    private val attempts = HashMap<Long, Int>()
    private val outbox = Channel<Pair<MusicSource, MusicReport>>(64, BufferOverflow.DROP_OLDEST)

    val track: Track? get() = _queue.value.current?.track
    /** Sounding, or about to. */
    val on: Boolean get() = _state.value == PlayState.PLAYING || _state.value == PlayState.LOADING
    val positionMs: Long get() = deck?.let { it.offsetMs + output.positionMs } ?: heldMs
    val durationMs: Long get() = deck?.takeIf { !it.converted }?.let { output.durationMs } ?: track?.durationMs ?: 0

    /** One of [refs] is what plays, or waits paused: the song's album or artist, or the playlist it came from. */
    fun isFrom(refs: List<MusicRef>): Boolean = isFrom(_queue.value, refs)

    init {
        output.listen(object : MusicOutput.Listener {
            override fun playing() {
                if (deck == null) return
                fails = 0
                become(PlayState.PLAYING)
                report(ReportEvent.START)
            }
            override fun waiting() { if (deck != null && _state.value == PlayState.PLAYING) become(PlayState.LOADING) }
            override fun paused() { if (deck != null && on) { become(PlayState.PAUSED); report(ReportEvent.PROGRESS); onPlace() } }
            override fun movedOn(id: Long) = this@MusicPlayer.movedOn(id)
            override fun ended() = this@MusicPlayer.ended()
            override fun failed(id: Long) = this@MusicPlayer.failed(id)
        })
        scope.launch { for ((to, r) in outbox) withTimeoutOrNull(REPORT_TIMEOUT_MS) { runSuspendCatching { to.report(r) } } }
    }

    private fun become(s: PlayState) {
        _state.value = s
        if (!on) { ticker?.cancel(); ticker = null }
        else if (ticker == null) ticker = scope.launch {
            var n = 0
            while (isActive) {
                delay(TICK_MS)
                onPlace()
                if (++n % 2 == 0) report(ReportEvent.PROGRESS)
            }
        }
    }

    // ---- what to play ----

    fun play(tracks: List<Track>, start: Int?, shuffle: Boolean = _queue.value.shuffle, from: QueueFrom? = null) {
        if (tracks.isEmpty() || blocked()) return
        end()
        attempts.clear()
        fails = 0
        setQueue(_queue.value.load(tracks, start, shuffle, from))
        begin(0, 1)
    }

    fun jump(i: Int, way: Int = if (i < _queue.value.at) -1 else 1) {
        val e = _queue.value.entries.getOrNull(i) ?: return
        if (blocked()) return
        end()
        fails = 0
        attempts.remove(e.id)
        setQueue(_queue.value.copy(at = i))
        begin(0, way)
    }

    fun next() { _queue.value.nextAt(false)?.let { jump(it, 1) } }

    fun prev() {
        val i = if (positionMs > RESTART_MS) null else _queue.value.prevAt()
        if (i == null) seek(0) else jump(i, -1)
    }

    fun add(tracks: List<Track>, next: Boolean) {
        if (tracks.isEmpty() || blocked()) return
        val idle = _queue.value.isEmpty
        change(_queue.value.insert(tracks, next))
        if (idle) begin(0, 1)
    }

    fun remove(i: Int) = change(_queue.value.remove(i))
    /** Another order; what plays isn't touched. */
    fun move(from: Int, to: Int) = change(_queue.value.move(from, to))
    fun setShuffle(on: Boolean) = change(_queue.value.withShuffle(on))
    fun cycleRepeat() = change(_queue.value.cycleRepeat())

    private fun change(q: PlayQueue) {
        if (q === _queue.value) return
        setQueue(q)
        follow()
    }

    fun toggle() { if (on) pause() else resume() }

    fun pause() {
        if (!on) return
        output.pause()
        become(PlayState.PAUSED)
        report(ReportEvent.PROGRESS)
        onPlace()
    }

    fun resume() {
        if (_queue.value.isEmpty || on || blocked()) return
        val d = deck
        if (d == null) { fails = 0; attempts.clear(); begin(heldMs, _now.value?.way ?: 1); return }
        become(PlayState.LOADING)
        output.play()
    }

    fun seek(ms: Long) {
        val at = ms.coerceIn(0, (durationMs - END_MS).coerceAtLeast(0))
        val d = deck
        when {
            d == null -> heldMs = at
            // a converted stream starts where it is asked for
            d.converted -> if (on) begin(at, _now.value?.way ?: 1) else { drop(); heldMs = at }
            else -> output.seek(at)
        }
        _seeks.value++
        report(ReportEvent.PROGRESS)
        onPlace()
    }

    /** A queue from before: there, paused at [fromMs]; no sound and no word to a server until Play. */
    fun restore(q: PlayQueue, fromMs: Long) {
        if (!_queue.value.isEmpty || q.isEmpty || blocked()) return
        setQueue(q)
        heldMs = fromMs
        _now.value = NowSong(q.current ?: return, 1)
        become(PlayState.PAUSED)
    }

    /** Servers went: only songs with a copy [ok] lets through stay. */
    fun restrict(ok: (MusicRef) -> Boolean) {
        val q = _queue.value
        if (q.isEmpty) return
        val k = q.keepOnly(ok) ?: return stop()
        if (k.queue === q) return
        if (k.moved) { end(); become(PlayState.PAUSED) }
        setQueue(k.queue)
        if (k.moved) _now.value = k.queue.current?.let { NowSong(it, 1) } else follow()
    }

    /** Nothing queued any more. */
    fun stop() {
        end()
        attempts.clear()
        setQueue(PlayQueue(shuffle = _queue.value.shuffle, repeat = _queue.value.repeat))
        _now.value = null
        become(PlayState.IDLE)
    }

    /** Something else is about to sound: pause, and give the decoder up too. */
    fun giveWay() {
        pause()
        if (deck == null) return
        val at = positionMs
        end()
        heldMs = at
        onPlace()
    }

    // ---- one song ----

    private fun deck(e: QueueEntry, fromMs: Long, way: Int, attempt: Int = attempts[e.id] ?: 0): Deck? {
        val from = sources(e.track)
        for (i in attempt until from.size * 2) {
            val s = from[i % from.size]
            val session = UUID.randomUUID().toString().replace("-", "")
            val stream = s.stream(e.track, converted = i >= from.size, fromMs = fromMs, session = session) ?: continue
            attempts[e.id] = i
            return Deck(e, way, s, MusicOutput.Item(++ids, stream, e.track), session)
        }
        attempts[e.id] = from.size * 2
        return null
    }

    private fun begin(fromMs: Long, way: Int) {
        val e = _queue.value.current ?: return
        // (only the place in it changed: the song stays the same one for the eye)
        if (_now.value?.entry?.id != e.id) _now.value = NowSong(e, way)
        val again = deck?.entry?.id == e.id
        val d = deck(e, fromMs, way) ?: run { drop(); heldMs = fromMs; return pass() }
        if (!again) reporting = false
        deck = d
        next = null
        heldMs = fromMs
        become(PlayState.LOADING)
        next = following()
        output.open(d.item, next?.item, if (d.converted) 0 else fromMs, play = true)
    }

    private fun following(): Deck? = _queue.value.run { nextAt(true)?.let(entries::getOrNull) }?.let { deck(it, 0, 1) }

    /** The song after this one is another one now, or none. */
    private fun follow() {
        if (deck == null) return
        val want = _queue.value.run { nextAt(true)?.let(entries::getOrNull) }
        if (want?.id == next?.entry?.id) return
        next = following()
        output.setNext(next?.item)
    }

    private fun movedOn(id: Long) {
        val n = next?.takeIf { it.item.id == id } ?: return
        report(ReportEvent.STOP, atMs = durationOf(deck))
        deck = n
        next = null
        heldMs = 0
        fails = 0
        val q = _queue.value
        val at = q.entries.indexOfFirst { it.id == n.entry.id }
        if (at >= 0 && at != q.at) setQueue(q.copy(at = at))
        if (_now.value?.entry?.id != n.entry.id) _now.value = NowSong(n.entry, 1)
        if (_state.value == PlayState.PLAYING) report(ReportEvent.START)
        follow()
        onPlace()
    }

    private fun durationOf(d: Deck?): Long = d?.entry?.track?.durationMs ?: 0

    private fun ended() {
        val q = _queue.value
        report(ReportEvent.STOP, atMs = durationOf(deck))
        drop()
        heldMs = 0
        val i = q.nextAt(true)
        if (i == null) { become(PlayState.PAUSED); _seeks.value++; onPlace(); return } // the end: the last song waits at its start
        setQueue(q.copy(at = i))
        begin(0, 1)
    }

    private fun failed(id: Long) {
        val d = deck ?: return
        val n = next
        if (n != null && n.item.id == id) { // the one after this: another way for it, this one plays on
            attempts[n.entry.id] = (attempts[n.entry.id] ?: 0) + 1
            val at = output.positionMs
            next = following()
            output.open(d.item, next?.item, at, play = on)
            return
        }
        if (d.item.id != id) return
        val at = positionMs
        attempts[d.entry.id] = (attempts[d.entry.id] ?: 0) + 1
        if (on) begin(at, d.way) else { drop(); heldMs = at }
    }

    /** No server can play this one. */
    private fun pass() {
        fails++
        val q = _queue.value
        val i = q.nextAt(false)
        if (fails >= MAX_FAILS || i == null || i == q.at) { become(PlayState.FAILED); return }
        q.current?.let { _skipped.tryEmit(it.track.title) }
        setQueue(q.copy(at = i))
        heldMs = 0
        begin(0, 1)
    }

    private fun drop() {
        if (deck == null) return
        deck = null
        next = null
        output.release()
    }

    private fun end() {
        report(ReportEvent.STOP)
        drop()
        heldMs = 0
    }

    private fun report(e: ReportEvent, atMs: Long = positionMs) {
        val d = deck ?: return
        if (if (e == ReportEvent.START) reporting else !reporting) return
        reporting = e != ReportEvent.STOP
        if (reports()) outbox.trySend(d.source to MusicReport(e, d.entry.track, atMs, !on, d.session, d.converted))
    }

    companion object {
        /** Previous goes back to the start of the song once this much of it has played. */
        const val RESTART_MS = 3_000L
        private const val END_MS = 250L
        private const val MAX_FAILS = 3
        private const val TICK_MS = 5_000L
        private const val REPORT_TIMEOUT_MS = 15_000L

        fun isFrom(q: PlayQueue, refs: List<MusicRef>): Boolean {
            val t = q.current?.track ?: return false
            return listOfNotNull(t.albumRef, t.artistRef, (q.from as? QueueFrom.List)?.ref).any { it in refs }
        }
    }
}
