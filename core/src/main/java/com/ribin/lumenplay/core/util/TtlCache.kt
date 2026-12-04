package com.ribin.lumenplay.core.util

/**
 * Small in-memory cache: entries expire [ttlMs] after they were stored, and the least
 * recently used one is evicted past [maxEntries] (the stick has ~2 GB RAM; metadata
 * listings must not pile up). Only successes are cached — a failure is retried next time.
 * Thread-safe; loads run outside the lock (two concurrent misses may both load — harmless
 * for idempotent GETs, and cheaper than holding callers behind one slow request).
 */
class TtlCache<K : Any, V : Any>(
    private val ttlMs: Long,
    private val maxEntries: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry<V>(val value: V, val storedAt: Long)

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, /* accessOrder = */ true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?) = size > maxEntries
    }

    @Synchronized fun get(key: K): V? {
        val e = map[key] ?: return null
        if (clock() - e.storedAt >= ttlMs) {
            map.remove(key)
            return null
        }
        return e.value
    }

    @Synchronized fun put(key: K, value: V) {
        map[key] = Entry(value, clock())
    }

    @Synchronized fun clear() = map.clear()

    @Synchronized fun remove(key: K) { map.remove(key) }

    @Synchronized fun size(): Int = map.size

    suspend fun getOrLoad(key: K, load: suspend () -> Result<V>): Result<V> {
        get(key)?.let { return Result.success(it) }
        return load().onSuccess { put(key, it) }
    }
}
