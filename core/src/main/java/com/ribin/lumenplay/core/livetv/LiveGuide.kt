package com.ribin.lumenplay.core.livetv

/** A stretch of one channel's row; [program] null = nothing known (a gap, or not loaded yet). */
data class GuideCell(val startMs: Long, val endMs: Long, val program: LiveProgram?)

data class NowNext(val now: LiveProgram?, val next: LiveProgram?)

/** One guide request: [LiveGuide.PAGE_ROWS] channels × [LiveGuide.BLOCK_MS]. */
data class GuideWindow(val page: Int, val block: Long)

/** The guide's focus: a channel row, a moment in it, and the time at the left edge of the view. */
data class GuideFocus(val row: Int, val anchorMs: Long, val viewMs: Long)

enum class GuideMove { LEFT, RIGHT, UP, DOWN }

/**
 * The guide's rules, without any UI (web port: tv/web/src/live/guide.ts; shared cases:
 * spec/cases/live-guide.json). Everything is computed on instants: a DST change only shows in
 * the labels, never as a missing or doubled hour in the grid.
 */
object LiveGuide {
    const val STEP_MS = 30 * 60_000L
    /** How far the view moves when the focus runs out of it. */
    const val PAGE_MS = 3 * STEP_MS
    const val BLOCK_MS = 6 * STEP_MS
    const val PAGE_ROWS = 20

    /** Favourites first, then by number ("2" < "12" < "12.1"), then by name. */
    fun sortChannels(channels: List<LiveChannel>): List<LiveChannel> = channels.sortedWith(
        compareBy<LiveChannel> { !it.favorite }.thenComparator { a, b -> compareNumbers(a.number, b.number) }.thenBy { it.name.lowercase() },
    )

    private fun compareNumbers(a: String?, b: String?): Int {
        val x = parts(a)
        val y = parts(b)
        if (x.isEmpty() || y.isEmpty()) return y.size.coerceAtMost(1) - x.size.coerceAtMost(1)
        for (i in 0 until maxOf(x.size, y.size)) {
            val c = (x.getOrNull(i) ?: -1L).compareTo(y.getOrNull(i) ?: -1L)
            if (c != 0) return c
        }
        return 0
    }

    private val NOT_DIGITS = Regex("[^0-9]+")
    private fun parts(n: String?): List<Long> = n.orEmpty().split(NOT_DIGITS).mapNotNull { it.toLongOrNull() }

    /** In order, without empty entries; where two overlap the later one starts on time and cuts the earlier. */
    fun clean(programs: List<LiveProgram>): List<LiveProgram> {
        val sorted = programs.filter { it.endMs > it.startMs }.sortedWith(compareBy({ it.startMs }, { it.endMs }))
        return sorted.mapIndexedNotNull { i, p ->
            val end = minOf(p.endMs, sorted.getOrNull(i + 1)?.startMs ?: Long.MAX_VALUE)
            if (end <= p.startMs) null else if (end == p.endMs) p else p.copy(endMs = end)
        }
    }

    /** What's on at [nowMs] and what follows it. */
    fun nowNext(programs: List<LiveProgram>, nowMs: Long): NowNext {
        val list = clean(programs)
        return NowNext(list.firstOrNull { nowMs >= it.startMs && nowMs < it.endMs }, list.firstOrNull { it.startMs > nowMs })
    }

    fun progress(p: LiveProgram, nowMs: Long): Float =
        if (p.endMs <= p.startMs) 0f else ((nowMs - p.startMs).toDouble() / (p.endMs - p.startMs)).toFloat().coerceIn(0f, 1f)

    /** A row from [fromMs] to [toMs] without holes: programmes clipped to it, gaps as empty cells. */
    fun cells(programs: List<LiveProgram>, fromMs: Long, toMs: Long): List<GuideCell> = buildList {
        var at = fromMs
        for (p in clean(programs)) {
            if (p.endMs <= at) continue
            if (p.startMs >= toMs) break
            val start = maxOf(p.startMs, at)
            if (start > at) add(GuideCell(at, start, null))
            at = minOf(p.endMs, toMs)
            add(GuideCell(start, at, p))
        }
        if (at < toMs) add(GuideCell(at, toMs, null))
    }

    fun cellAt(cells: List<GuideCell>, ms: Long): GuideCell? = cells.firstOrNull { ms >= it.startMs && ms < it.endMs }

    /** The half hour [ms] is in, on the local clock ([offsetMs] = the zone's offset then: +5:45 counts too). */
    fun floorStep(ms: Long, offsetMs: Long): Long = Math.floorDiv(ms + offsetMs, STEP_MS) * STEP_MS - offsetMs

    /**
     * The requests a view needs: what it shows first, then the channels and the hours next to it.
     * [toMs] is exclusive.
     */
    fun windows(firstRow: Int, lastRow: Int, fromMs: Long, toMs: Long, rows: Int): List<GuideWindow> {
        if (rows <= 0 || toMs <= fromMs) return emptyList()
        val lastPage = (rows - 1) / PAGE_ROWS
        val pages = (firstRow.coerceIn(0, rows - 1) / PAGE_ROWS)..(lastRow.coerceIn(0, rows - 1) / PAGE_ROWS)
        val blocks = Math.floorDiv(fromMs, BLOCK_MS)..Math.floorDiv(toMs - 1, BLOCK_MS)
        val out = LinkedHashSet<GuideWindow>()
        for (p in pages) for (b in blocks) out += GuideWindow(p, b)
        for (p in pages) out += GuideWindow(p, blocks.last + 1)
        if (pages.last < lastPage) for (b in blocks) out += GuideWindow(pages.last + 1, b)
        if (pages.first > 0) for (b in blocks) out += GuideWindow(pages.first - 1, b)
        return out.toList()
    }

    /**
     * Where [move] takes the focus; null = it runs into the edge of the guide. Left / Right go
     * from programme to programme and move the view when the next one isn't in it (a programme
     * longer than the view is scrolled through); Up / Down keep the moment. The guide runs from
     * [minMs] (now, on the half hour) to [maxMs], [spanMs] of it are visible.
     */
    fun move(move: GuideMove, f: GuideFocus, cellsOf: (Int) -> List<GuideCell>, rows: Int, minMs: Long, maxMs: Long, spanMs: Long): GuideFocus? {
        if (move == GuideMove.UP) return if (f.row <= 0) null else f.copy(row = f.row - 1)
        if (move == GuideMove.DOWN) return if (f.row >= rows - 1) null else f.copy(row = f.row + 1)
        val cells = cellsOf(f.row)
        val cell = cellAt(cells, f.anchorMs) ?: return null
        if (move == GuideMove.RIGHT) {
            if (cell.endMs + STEP_MS <= f.viewMs + spanMs && cell.endMs < maxMs) return f.copy(anchorMs = cell.endMs)
            val view = minOf(f.viewMs + PAGE_MS, maxOf(minMs, maxMs - spanMs)).coerceAtLeast(f.viewMs)
            val anchor = if (cell.endMs < view + spanMs && cell.endMs < maxMs) cell.endMs else maxOf(f.anchorMs, view)
            return f.copy(anchorMs = anchor, viewMs = view).takeIf { it != f }
        }
        val before = cellAt(cells, cell.startMs - 1)
        if (cell.startMs > f.viewMs && before != null) return f.copy(anchorMs = maxOf(before.startMs, f.viewMs))
        if (f.viewMs <= minMs) return null
        val view = maxOf(minMs, f.viewMs - PAGE_MS)
        return f.copy(anchorMs = if (cell.startMs > view && before != null) maxOf(before.startMs, view) else view, viewMs = view)
    }

    /** The first row shown so that [row] is in view with one row to spare on either side. */
    fun topRow(row: Int, top: Int, visible: Int, rows: Int): Int {
        val t = if (row < top + 1) row - 1 else if (row > top + visible - 2) row - visible + 2 else top
        return t.coerceIn(0, maxOf(0, rows - visible))
    }

    /** The channel [step] places from [index], around the ends (CH + / CH −); −1 with no channels. */
    fun zap(index: Int, step: Int, rows: Int): Int = if (rows <= 0) -1 else Math.floorMod(maxOf(index, 0) + step, rows)
}

/**
 * Pause and rewind in a live stream: the server keeps everything since tuning in, so a position
 * runs from 0 (tune-in) to [endMs] (the newest second it has). Shared cases: spec/cases/live-guide.json.
 */
object LiveBuffer {
    /** Playing starts / returns this far behind the newest second (three HLS segments). */
    const val EDGE_MS = 9_000L
    /** Within this of the newest second counts as live. */
    const val LIVE_MS = 25_000L

    fun isLive(positionMs: Long, endMs: Long): Boolean = endMs - positionMs <= LIVE_MS

    /** Where a seek by [deltaMs] lands: never before tuning in, never past the live edge. */
    fun seek(positionMs: Long, deltaMs: Long, endMs: Long): Long = clamp(positionMs + deltaMs, endMs)

    fun clamp(targetMs: Long, endMs: Long): Long = targetMs.coerceIn(0L, maxOf(0L, endMs - EDGE_MS))

    /** The moment [positionMs] was on air (for "what am I watching" after a pause). */
    fun airedAt(positionMs: Long, endMs: Long, nowMs: Long): Long = nowMs - (endMs - positionMs).coerceAtLeast(0L).let { if (it <= LIVE_MS) 0L else it }

    /**
     * The player's bar: the programme on air at the position from its start to its end, or, with
     * nothing in the guide, everything since tuning in.
     */
    fun bar(p: LiveProgram?, positionMs: Long, endMs: Long, nowMs: Long): LiveBar {
        val end = maxOf(endMs, 1L)
        if (p == null || p.endMs <= p.startMs) return LiveBar(0f, (positionMs.toDouble() / end).toFloat().coerceIn(0f, 1f), 1f)
        fun at(ms: Long) = ((ms - p.startMs).toDouble() / (p.endMs - p.startMs)).toFloat().coerceIn(0f, 1f)
        return LiveBar(at(nowMs - endMs), at(airedAt(positionMs, endMs, nowMs)), at(nowMs))
    }

    /** Where a touch at [fraction] of [bar] seeks to. */
    fun barTarget(p: LiveProgram?, fraction: Float, endMs: Long, nowMs: Long): Long {
        if (p == null || p.endMs <= p.startMs) return clamp((fraction.toDouble() * endMs).toLong(), endMs)
        val moment = p.startMs + (fraction.toDouble() * (p.endMs - p.startMs)).toLong()
        return clamp(endMs - (nowMs - moment), endMs)
    }
}

/** Fractions of the player's bar: where the kept stream begins, the position, and the live edge. */
data class LiveBar(val from: Float, val position: Float, val live: Float)
