package com.ribin.lumenplay.data

import android.content.Context
import com.ribin.lumenplay.core.library.HomeSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream

/**
 * Last Home result on disk, for an instant cold start (rows show immediately, then refresh).
 * Holds titles / artwork paths only — never tokens. Tagged with the configured servers, so
 * a different sign-in never shows another server's rows. Any read problem (other app
 * version, corrupt file) just means "no cache".
 */
class HomeCache(context: Context) {
    private val file = File(context.applicationContext.filesDir, "home_snapshot.bin")

    /** False in debug demo mode: the cache file is neither read nor written nor deleted. */
    @Volatile var enabled = true

    suspend fun read(serversTag: String): HomeSnapshot? = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext null
        runCatching {
            if (!file.exists()) return@runCatching null
            ObjectInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != FORMAT) return@use null
                if (input.readUTF() != serversTag) return@use null
                input.readObject() as? HomeSnapshot
            }
        }.getOrNull()
    }

    suspend fun write(serversTag: String, snapshot: HomeSnapshot) = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext Result.success(Unit)
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            ObjectOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(FORMAT)
                out.writeUTF(serversTag)
                out.writeObject(snapshot)
            }
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    fun clear() { if (enabled) runCatching { file.delete() } }

    private companion object {
        const val FORMAT = 2
    }
}
