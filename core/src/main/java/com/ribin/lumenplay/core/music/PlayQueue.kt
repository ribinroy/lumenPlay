package com.ribin.lumenplay.core.music

import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

enum class Repeat { OFF, ALL, ONE }

/** [id] tells the same song queued twice apart. */
data class QueueEntry(
    val id: Long,
    val track: Track,
    /** Put there by the queue's [Feed], not by someone: its place in the list, -1 = a random one. */
    val fed: Int? = null,
)

enum class SongOrder { TITLE, ARTIST, ALBUM, ADDED }

/** A queue without an end: more songs follow as it plays ([SongFeed]), from the long list of songs or at random. */
data class Feed(
    /** Random songs of all libraries; else [shelf] in [order]. */
    val mix: Boolean,
    val shelf: MusicRef? = null,
    val order: SongOrder = SongOrder.TITLE,
    /** The place in the list to go on from; -1 = behind the playing song, wherever that is. */
    val next: Int = -1,
    /** Shuffle was switched: what follows is still of the other kind. */
    val stale: Boolean = false,
)

/** What a queue was started from, where no song tells: a playlist, or the favorites. */
sealed interface QueueFrom {
    data class List(val ref: MusicRef) : QueueFrom
    data object Favorites : QueueFrom
}

/**
 * The play queue: what plays, what follows, shuffle and repeat. Immutable: every change gives a new
 * queue. Web port: tv/web/src/music/queue.ts; shared cases: spec/cases/music-queue.json.
 */
data class PlayQueue(
    /** In play order. */
    val entries: List<QueueEntry> = emptyList(),
    /** The playing one; -1 = nothing. */
    val at: Int = -1,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
    /** The order before shuffling, by entry id. */
    val order: List<Long> = emptyList(),
    val from: QueueFrom? = null,
    val feed: Feed? = null,
) {
    val current: QueueEntry? get() = entries.getOrNull(at)
    val isEmpty: Boolean get() = at < 0

    /** Play [tracks] from [start]. Shuffled, [start] plays first and the rest follow mixed; null = any first. */
    fun load(tracks: List<Track>, start: Int?, shuffle: Boolean = this.shuffle, from: QueueFrom? = null, rnd: () -> Double = RANDOM): PlayQueue {
        if (tracks.isEmpty()) return PlayQueue(shuffle = shuffle, repeat = repeat)
        val all = tracks.map { QueueEntry(newId(), it) }
        val order = all.map { it.id }
        if (!shuffle) return PlayQueue(all, (start ?: 0).coerceIn(all.indices), false, repeat, order, from)
        val first = start?.coerceIn(all.indices) ?: (rnd() * all.size).toInt()
        return PlayQueue(listOf(all[first]) + mixed(all.filterIndexed { i, _ -> i != first }, rnd), 0, true, repeat, order, from)
    }

    /** On: what follows is mixed, the song plays on. Off: back to the list's own order, same song playing. */
    fun withShuffle(on: Boolean, rnd: () -> Double = RANDOM): PlayQueue {
        if (shuffle == on) return this
        if (feed != null) {
            val last = if (feed.mix) null else entries.take(at + 1).lastOrNull { (it.fed ?: -1) >= 0 }?.fed
            return copy(shuffle = on, feed = feed.copy(mix = on, next = last?.plus(1) ?: feed.next, stale = true))
        }
        val now = current ?: return copy(shuffle = on)
        if (on) return copy(entries = listOf(now) + mixed(entries.filter { it.id != now.id }, rnd), at = 0, shuffle = true)
        val place = HashMap<Long, Int>(order.size * 2).apply { order.forEachIndexed { i, id -> put(id, i) } }
        val back = entries.sortedBy { place[it.id] ?: -1 }
        return copy(entries = back, at = back.indexOfFirst { it.id == now.id }, shuffle = false)
    }

    fun cycleRepeat(): PlayQueue = copy(repeat = when (repeat) { Repeat.OFF -> Repeat.ALL; Repeat.ALL -> Repeat.ONE; Repeat.ONE -> Repeat.OFF })

    /** Where it goes next. [ended]: by itself (repeat one plays it again); else the user asked. Null = it ends. */
    fun nextAt(ended: Boolean): Int? = when {
        at < 0 -> null
        ended && repeat == Repeat.ONE -> at
        at + 1 < entries.size -> at + 1
        else -> if (repeat != Repeat.OFF) 0 else null
    }

    fun prevAt(): Int? = when {
        at < 0 -> null
        at > 0 -> at - 1
        else -> if (repeat != Repeat.OFF) entries.lastIndex else null
    }

    /** [tracks] right after the playing one ("Play next"), or at the end ("Add to queue"). */
    fun insert(tracks: List<Track>, next: Boolean): PlayQueue {
        val now = current ?: return load(tracks, 0, false)
        val add = tracks.map { QueueEntry(newId(), it) }
        // an endless queue has no end to add to: behind what was added before
        val i = if (next) at + 1 else if (feed != null) (at + 1 until entries.size).firstOrNull { entries[it].fed != null } ?: entries.size else entries.size
        val o = if (next) order.indexOf(now.id) + 1 else order.size
        return copy(entries = entries.take(i) + add + entries.drop(i), order = order.take(o) + add.map { it.id } + order.drop(o))
    }

    /**
     * The entry at [from] moved to place [to] (its place afterwards); the same song keeps playing, also
     * when it is the one that moves. Shuffled: only the mixed order changes, so shuffle off still gives
     * back the list's own order.
     */
    fun move(from: Int, to: Int): PlayQueue {
        val e = entries.getOrNull(from) ?: return this
        val t = to.coerceIn(entries.indices)
        if (t == from) return this
        val now = current
        val list = entries.toMutableList().apply { removeAt(from); add(t, if (feed != null) e.copy(fed = null) else e) } // (someone wants it there)
        return copy(entries = list, at = if (now == null) -1 else list.indexOfFirst { it.id == now.id }, order = if (shuffle) order else list.map { it.id })
    }

    /** Drop the entry at [i]; the playing one stays. */
    fun remove(i: Int): PlayQueue {
        val e = entries.getOrNull(i) ?: return this
        if (i == at) return this
        return copy(entries = entries.filterIndexed { j, _ -> j != i }, at = if (i < at) at - 1 else at, order = order - e.id)
    }

    /** Where the entry at [i] has to go to play next. */
    fun afterCurrent(i: Int): Int = if (i < at) at else at + 1

    /** [moved]: the playing song went too, another one stands there now. */
    data class Kept(val queue: PlayQueue, val moved: Boolean)

    /** Only the copies [ok] lets through; songs without one go. Null = nothing left. */
    fun keepOnly(ok: (MusicRef) -> Boolean): Kept? {
        if (entries.all { e -> e.track.refs.all(ok) }) return Kept(this, false)
        val now = current
        val left = entries.mapNotNull { e ->
            val refs = e.track.refs.filter(ok)
            if (refs.isEmpty()) null else if (refs.size == e.track.refs.size) e else e.copy(track = e.track.copy(refs = refs))
        }
        if (left.isEmpty()) return null
        val ids = left.map { it.id }
        val there = ids.toHashSet()
        val next = if (now == null) null else entries.drop(at).firstOrNull { it.id in there }
        return Kept(
            copy(entries = left, at = if (now == null) -1 else next?.let { ids.indexOf(it.id) } ?: 0, order = order.filter { it in there }),
            moved = now != null && next?.id != now.id,
        )
    }

    /** [tracks] follow in an endless queue. After a switch of shuffle they stand in for what was there, except what someone put there. */
    fun topUp(tracks: List<Track>, feed: Feed, place: Int = -1): PlayQueue {
        val stale = this.feed?.stale == true
        val cut = (at - BEHIND).coerceAtLeast(0)
        val all = entries.filterIndexed { i, e -> i >= cut && (i <= at || !stale || e.fed == null) } + fed(tracks, place)
        return copy(entries = all, at = at - cut, order = all.map { it.id }, feed = feed.copy(stale = false))
    }

    /** An endless queue: [tracks] from [start], the first one standing at [place] of the list (-1: random songs). */
    fun loadFed(tracks: List<Track>, start: Int, feed: Feed, place: Int = -1): PlayQueue {
        val all = fed(tracks, place)
        return PlayQueue(all, start, feed.mix, repeat, all.map { it.id }, feed = feed)
    }

    private fun fed(tracks: List<Track>, place: Int) = tracks.mapIndexed { i, t -> QueueEntry(newId(), t, if (place < 0) -1 else place + i) }

    companion object {
        /** Already played songs an endless queue keeps. */
        const val BEHIND = 50
        private val ids = AtomicLong(1)
        private val RANDOM: () -> Double = { Random.nextDouble() }

        fun newId(): Long = ids.getAndIncrement()

        /** Fisher–Yates with [rnd] (0 ≤ x < 1). */
        fun <T> mixed(list: List<T>, rnd: () -> Double): List<T> {
            val out = list.toMutableList()
            for (i in out.lastIndex downTo 1) { val j = (rnd() * (i + 1)).toInt(); val t = out[i]; out[i] = out[j]; out[j] = t }
            return out
        }
    }
}
