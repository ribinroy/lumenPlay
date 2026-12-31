package com.ribin.lumenplay.core.livetv

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The guide in memory: loaded in windows ([GuideWindow]) as the view moves, the last
 * [MAX_WINDOWS] kept (web port: tv/web/src/live/guideStore.ts). A new [need] replaces what was
 * still waiting, so racing through 500 channels loads only where the view stops.
 *
 * One thread only ([scope]).
 */
class GuideStore(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    /** Programmes of these channels between two moments, by [LiveChannel.key]; null = no answer. */
    private val load: suspend (List<LiveChannel>, Long, Long) -> Map<String, List<LiveProgram>>?,
) {
    private class Entry(val byChannel: Map<String, List<LiveProgram>>, val at: Long)

    private val _version = MutableStateFlow(0)
    /** Counts up whenever [programs] may answer differently. */
    val version: StateFlow<Int> = _version

    var channels: List<LiveChannel> = emptyList()
        private set
    private val cache = LinkedHashMap<GuideWindow, Entry>(16, 0.75f, true)
    private val failedAt = HashMap<GuideWindow, Long>()
    private var queue: List<GuideWindow> = emptyList()
    private val loading = HashSet<GuideWindow>()
    private var generation = 0

    /** The rows changed: everything keyed by row starts over. */
    fun setChannels(list: List<LiveChannel>) {
        if (list == channels) return
        channels = list
        generation++
        cache.clear(); failedAt.clear(); queue = emptyList(); loading.clear()
        _version.value++
    }

    /** Load what is missing or old of [windows], in this order. */
    fun need(windows: List<GuideWindow>) {
        val now = clock()
        queue = windows.filter { w ->
            val e = cache[w]
            w !in loading && (e == null || now - e.at > FRESH_MS) && now - (failedAt[w] ?: Long.MIN_VALUE / 2) > RETRY_MS
        }
        pump()
    }

    private fun pump() {
        while (loading.size < PARALLEL && queue.isNotEmpty()) {
            val w = queue.first()
            queue = queue.drop(1)
            val rows = channels.drop(w.page * LiveGuide.PAGE_ROWS).take(LiveGuide.PAGE_ROWS)
            if (rows.isEmpty()) continue
            loading += w
            val mine = generation
            scope.launch {
                val got = load(rows, w.block * LiveGuide.BLOCK_MS, (w.block + 1) * LiveGuide.BLOCK_MS)
                if (mine != generation) return@launch
                loading -= w
                if (got == null) failedAt[w] = clock()
                else {
                    failedAt -= w
                    cache[w] = Entry(got, clock())
                    while (cache.size > MAX_WINDOWS) cache.remove(cache.keys.first())
                    _version.value++
                }
                pump()
            }
        }
    }

    /** What is loaded of row [row], in no particular order. */
    fun programs(row: Int): List<LiveProgram> {
        val key = channels.getOrNull(row)?.key ?: return emptyList()
        val page = row / LiveGuide.PAGE_ROWS
        // a programme across two blocks came with both
        return cache.entries.filter { it.key.page == page }.flatMap { it.value.byChannel[key].orEmpty() }.distinctBy { it.id to it.startMs }
    }

    /** Is row [row] known at [ms]? (No: the grid shows it as loading, not as "no information".) */
    fun loaded(row: Int, ms: Long): Boolean = GuideWindow(row / LiveGuide.PAGE_ROWS, Math.floorDiv(ms, LiveGuide.BLOCK_MS)).let { w ->
        cache.entries.any { it.key == w } || w in failedAt
    }

    companion object {
        const val MAX_WINDOWS = 24
        private const val PARALLEL = 2
        private const val FRESH_MS = 15 * 60_000L
        private const val RETRY_MS = 30_000L
    }
}
