package com.ribin.lumenplay.data

import androidx.collection.LruCache
import com.ribin.lumenplay.core.library.MergedTitle

/**
 * Merged titles opened from the Movies / Shows grids and Search (which aren't in Home's
 * snapshot), so Details can show their other versions instantly. Indexed by every version's
 * key. In memory only; holds titles / artwork paths, never tokens.
 */
object TitleIndex {
    private val cache = LruCache<String, MergedTitle>(400)

    fun put(title: MergedTitle) {
        title.versions.forEach { cache.put(it.key, title) }
    }

    fun find(key: String): MergedTitle? = cache[key]

    /** Forget everything (a server was hidden: its versions must not come back via Details). */
    fun clear() = cache.evictAll()
}
