package com.ribin.lumenplay.data

import android.content.Context
import com.ribin.lumenplay.core.library.CacheCodec
import com.ribin.lumenplay.core.library.HomeSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Last Home result on disk, for an instant cold start (rows show immediately, then refresh).
 * Holds titles / artwork paths only — never tokens. Tagged with the configured servers, so
 * a different sign-in never shows another server's rows. Stored as versioned JSON
 * ([CacheCodec]); any read problem (another schema version, corrupt file) just means "no cache".
 */
class HomeCache(context: Context) {
    private val dir = context.applicationContext.filesDir
    private val file = File(dir, "home_snapshot.json")
    /** Java-serialized by older builds (broke whenever R8 renamed a class): removed on first use. */
    private val legacy = File(dir, "home_snapshot.bin")

    /** False in debug demo mode: the cache file is neither read nor written nor deleted. */
    @Volatile var enabled = true

    suspend fun read(serversTag: String): HomeSnapshot? = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext null
        runCatching {
            if (legacy.exists()) legacy.delete()
            if (!file.exists()) return@runCatching null
            CacheCodec.decodeHome(file.readText(), serversTag)
        }.getOrNull()
    }

    suspend fun write(serversTag: String, snapshot: HomeSnapshot) = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext Result.success(Unit)
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(CacheCodec.encodeHome(serversTag, snapshot))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    fun clear() { if (enabled) runCatching { file.delete(); legacy.delete() } }
}
