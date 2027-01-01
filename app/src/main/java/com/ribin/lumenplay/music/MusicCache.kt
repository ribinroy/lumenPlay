package com.ribin.lumenplay.music

import com.ribin.lumenplay.core.music.Lyrics
import com.ribin.lumenplay.core.music.MusicHits
import com.ribin.lumenplay.core.music.MusicMerge
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.core.net.runSuspendCatching
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** The last few searches and lyrics, for going back and forth (web port: tv/web/src/music/search.ts, words.ts). */
internal class MusicCache(private val music: Music, private val now: () -> Long = System::currentTimeMillis) {
    private class Hits(val hits: MusicHits, /** A server failed: asked again after this. */ val until: Long)

    private val searches = lru<String, Hits>(24)
    private val words = lru<String, Lyrics?>(20)

    fun clear() { searches.clear(); words.clear() }

    fun found(text: String): MusicHits? = searches[MusicMerge.plainName(text)]?.takeIf { it.until > now() }?.hits

    /** Ask every server with music at once. One that fails is left out. */
    suspend fun search(text: String): MusicHits? {
        val from = music.sources
        if (from.isEmpty()) return null
        found(text)?.let { return it }
        val parts = coroutineScope { from.map { s -> async { runSuspendCatching { s.search(text, EACH) }.getOrNull() } }.awaitAll() }
        if (from != music.sources) return null // (Kids, or another server, meanwhile)
        val got = parts.filterNotNull()
        val hits = MusicHits(
            MusicMerge.into(emptyList(), MusicMerge.inTurns(got.map { it.artists })), MusicMerge.into(emptyList(), MusicMerge.inTurns(got.map { it.albums })),
            MusicMerge.songs(MusicMerge.inTurns(got.map { it.songs })), MusicMerge.inTurns(got.map { it.playlists }),
        )
        searches[MusicMerge.plainName(text)] = Hits(hits, if (got.size < parts.size) now() + AGAIN_MS else Long.MAX_VALUE)
        return hits
    }

    /** [t]'s lyrics from its servers, timed ones before plain; null = none. Only kept when every server answered. */
    suspend fun lyrics(t: Track): Lyrics? {
        val key = t.refs.joinToString(" ") { it.key }
        if (key in words) return words[key]
        var failed = false
        var found: Lyrics? = null
        for (r in t.refs) {
            if (found?.timed == true) break
            val s = music.source(r)
            if (s == null) { failed = true; continue }
            runSuspendCatching { s.lyrics(t) }.onFailure { failed = true }.onSuccess { l -> if (l != null && (found == null || l.timed)) found = l }
        }
        if (!failed) words[key] = found
        return found
    }

    private fun <K, V> lru(max: Int) = object : LinkedHashMap<K, V>(max, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
    }

    private companion object {
        const val EACH = 20
        const val AGAIN_MS = 30_000L
    }
}
