package com.ribin.lumenplay.core.music

import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/** Small texts that outlive the app: the queue, where it is in it (written often, so apart), and which songs Shuffle all has played. */
interface QueueMemory {
    enum class Part { QUEUE, PLACE, MIX }

    suspend fun read(part: Part): String?
    /** Null deletes it. */
    suspend fun write(part: Part, text: String?)
}

/**
 * Keeps the queue over a restart ([SavedQueue]: what is kept). Stop forgets it; [suspendQueue] only puts
 * it away. Main thread only; the writing itself is done behind, one after the other, the newest text of
 * each part alone. Web port: tv/web/src/music/keeper.ts.
 */
class QueueKeeper(
    private val scope: CoroutineScope, private val player: MusicPlayer, private val memory: QueueMemory,
    private val owners: () -> List<MusicOwner>,
    /** Where texts are made and written. */
    private val behind: CoroutineContext = Dispatchers.Default,
) {
    private var stamp = ""
    private var written: PlayQueue? = null
    /** Places in the saved queue are this much off the live one's (it was cut). */
    private var cut = 0
    /** The app itself puts the queue away or brings it back: nothing to write. */
    private var quiet = false
    private val waiting = HashMap<QueueMemory.Part, () -> String?>()
    private val work = Channel<Unit>(Channel.CONFLATED)

    init {
        player.onPlace = ::place
        player.onQueue = ::changed
        scope.launch {
            for (x in work) for (part in QueueMemory.Part.entries) {
                val text = waiting.remove(part) ?: continue
                withContext(behind) { runSuspendCatching { memory.write(part, text()) } }
            }
        }
    }

    private fun put(part: QueueMemory.Part, text: () -> String?) { waiting[part] = text; work.trySend(Unit) }

    private fun changed() {
        if (quiet) return
        val q = player.queue.value
        if (q.isEmpty) return forget()
        val w = written
        if (w != null && w.entries === q.entries && w.order === q.order && w.shuffle == q.shuffle && w.repeat == q.repeat && w.feed === q.feed) place() else save()
    }

    private fun save() {
        val q = player.queue.value
        val id = UUID.randomUUID().toString()
        val at = player.positionMs
        val own = owners()
        stamp = id
        written = q
        cut = -SavedQueue.start(q)
        put(QueueMemory.Part.QUEUE) { SavedQueue.write(q, at, id, own) }
        put(QueueMemory.Part.PLACE) { null }
    }

    /** Where it is now. */
    fun place() {
        val q = player.queue.value
        if (quiet || q.isEmpty) return
        val at = q.at + cut
        if (written == null || at < 0 || at >= SavedQueue.MAX_SONGS) return save() // (played past what was kept)
        val text = SavedQueue.writePlace(stamp, at, player.positionMs)
        put(QueueMemory.Part.PLACE) { text }
    }

    private fun forget() {
        written = null
        listOf(QueueMemory.Part.QUEUE, QueueMemory.Part.PLACE).forEach { p -> put(p) { null } }
    }

    /** Put the queue away without forgetting it (Kids came, its server is away). */
    fun suspendQueue() {
        place()
        quietly { player.stop() }
        written = null
    }

    private inline fun quietly(block: () -> Unit) {
        quiet = true
        try { block() } finally { quiet = false }
    }

    /** Bring it back, paused, if [ready] says its song can be played now. Never starts a sound, asks no server. */
    suspend fun restore(ready: (Track) -> Boolean): Boolean {
        if (!player.queue.value.isEmpty) return false
        val own = owners()
        val r = withContext(behind) { runSuspendCatching { SavedQueue.read(memory.read(QueueMemory.Part.QUEUE), memory.read(QueueMemory.Part.PLACE), own) }.getOrNull() } ?: return false
        if (!player.queue.value.isEmpty || !ready(r.queue.current?.track ?: return false)) return false
        quietly { player.restore(r.queue, r.positionMs) }
        return !player.queue.value.isEmpty
    }

    /** A server was signed out or hidden, or someone else signed in: what was theirs goes from the saved queue too. */
    suspend fun prune() {
        val own = owners()
        withContext(behind) {
            runSuspendCatching {
                val text = memory.read(QueueMemory.Part.QUEUE) ?: return@runSuspendCatching
                val r = SavedQueue.read(text, memory.read(QueueMemory.Part.PLACE), own)
                if (r != null && !r.dropped) return@runSuspendCatching
                memory.write(QueueMemory.Part.QUEUE, r?.let { SavedQueue.write(it.queue, it.positionMs, UUID.randomUUID().toString(), own) })
                memory.write(QueueMemory.Part.PLACE, null)
            }
        }
    }
}
