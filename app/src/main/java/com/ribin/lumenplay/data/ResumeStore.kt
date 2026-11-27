package com.ribin.lumenplay.data

import android.content.Context
import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.resume.ResumeBook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Local resume memory on disk (`files/resume.json`, see core [ResumeBook]): what LumenPlay's
 * player last saw for each title. Never sent anywhere — Plex stays read-only; Jellyfin gets
 * its own progress reports separately (when its sync setting is on).
 *
 * Reads are a [StateFlow] (Home / Details overlay it); writes are applied in memory at once
 * and persisted ~1.5 s later (atomic temp-file rename), or immediately via [flush].
 */
class ResumeStore(context: Context, private val scope: CoroutineScope) {
    private val file = File(context.filesDir, FILE)
    private val _book = MutableStateFlow(ResumeBook.EMPTY)
    val book: StateFlow<ResumeBook> = _book.asStateFlow()
    private val loaded = CompletableDeferred<Unit>()
    private val writeLock = Mutex()
    private var pendingWrite: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            val text = runCatching { if (file.exists()) file.readText() else null }.getOrNull()
            val disk = ResumeBook.decode(text)
            // records made before the file was read are newer: keep them on top
            _book.update { mem -> if (mem.isEmpty) disk else ResumeBook.of(mem.entries + disk.entries.filter { mem[it.key] == null }) }
            loaded.complete(Unit)
        }
    }

    /** Record where [item] stopped (wall-clock time, comparable to the servers' last-played times). */
    fun record(item: MediaItem, positionMs: Long, durationMs: Long?, ended: Boolean = false) {
        _book.update { it.record(item, positionMs, durationMs, System.currentTimeMillis(), ended) }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "record ${item.server.kind} ${item.id} pos=$positionMs dur=$durationMs ended=$ended")
        schedule()
    }

    private fun schedule() {
        pendingWrite?.cancel()
        pendingWrite = scope.launch(Dispatchers.IO) { delay(1_500); write() }
    }

    /** Persist now (player exit / app background). */
    fun flush() {
        pendingWrite?.cancel()
        scope.launch(Dispatchers.IO) { write() }
    }

    private suspend fun write() {
        loaded.await()
        writeLock.withLock {
            runCatching {
                val tmp = File(file.parentFile, "$FILE.tmp")
                tmp.writeText(_book.value.encode())
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            }.onFailure { if (BuildConfig.DEV_LOGS) Log.w(TAG, "write failed", it) }
        }
    }

    private companion object {
        const val FILE = "resume.json"
        const val TAG = "LumenResume"
    }
}
