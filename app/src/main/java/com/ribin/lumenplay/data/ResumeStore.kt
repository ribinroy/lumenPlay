package com.ribin.lumenplay.data

import android.content.Context
import android.util.Log
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.profiles.ProfileScope
import com.ribin.lumenplay.core.resume.ResumeBook
import com.ribin.lumenplay.core.resume.ResumeEntry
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
 * player last saw for each title. Never sent anywhere itself — the servers get their own
 * progress reports separately (when Settings → Servers "Sync progress & watched" is on).
 *
 * Reads are a [StateFlow] (Home / Details overlay it); writes are applied in memory at once
 * and persisted ~1.5 s later (atomic temp-file rename), or immediately via [flush].
 */
class ResumeStore(context: Context, private val scope: CoroutineScope) {
    private val dir: File = context.filesDir
    /** Per profile ("Who's watching?"): the owner keeps resume.json, others resume.<id>.json. */
    @Volatile private var file = File(dir, FILE)
    private val _book = MutableStateFlow(ResumeBook.EMPTY)
    val book: StateFlow<ResumeBook> = _book.asStateFlow()
    @Volatile private var loaded = CompletableDeferred<Unit>()
    private val writeLock = Mutex()
    private var pendingWrite: Job? = null
    private var loadJob: Job? = null

    init { load(file) }

    /** Suspends until the book has been read from disk (the LumenTV Home link reads it cold). */
    suspend fun awaitLoaded() = loaded.await()

    /** Debug demo mode: an empty book that is never loaded from or written to disk. */
    @Volatile private var memoryOnly = false

    fun useInMemory() {
        memoryOnly = true
        loadJob?.cancel()
        pendingWrite?.cancel()
        _book.value = ResumeBook.EMPTY
        loaded.complete(Unit)
    }

    private fun load(from: File) {
        val done = CompletableDeferred<Unit>().also { loaded = it }
        loadJob = scope.launch(Dispatchers.IO) {
            val text = runCatching { if (from.exists()) from.readText() else null }.getOrNull()
            val disk = ResumeBook.decode(text)
            // records made before the file was read are newer: keep them on top
            _book.update { mem -> if (memoryOnly) mem else if (mem.isEmpty) disk else ResumeBook.of(mem.entries + disk.entries.filter { mem[it.key] == null }) }
            done.complete(Unit)
        }
    }

    /**
     * Switch to [profileId]'s resume memory: the current book is written to its own file
     * first, then the other profile's file is loaded (nothing carries over between people).
     */
    suspend fun switchTo(profileId: String) {
        if (memoryOnly) return
        val next = File(dir, ProfileScope.fileName("resume", "json", profileId))
        if (next == file) return
        pendingWrite?.cancel()
        loaded.await()
        write()
        loadJob?.cancel()
        writeLock.withLock {
            file = next
            _book.value = ResumeBook.EMPTY
            load(next)
        }
        loaded.await()
    }

    /** Record where [item] stopped (wall-clock time, comparable to the servers' last-played times). */
    fun record(item: MediaItem, positionMs: Long, durationMs: Long?, ended: Boolean = false) {
        _book.update { it.record(item, positionMs, durationMs, System.currentTimeMillis(), ended) }
        if (BuildConfig.DEV_LOGS) Log.i(TAG, "record ${item.server.kind} ${item.id} pos=$positionMs dur=$durationMs ended=$ended")
        schedule()
    }

    /** Drop the records [drop] matches (the item was just marked watched / unwatched on its server). */
    fun forget(drop: (ResumeEntry) -> Boolean) {
        val before = _book.value
        _book.update { it.removeWhere(drop) }
        if (_book.value !== before) schedule()
    }

    private fun schedule() {
        if (memoryOnly) return
        pendingWrite?.cancel()
        pendingWrite = scope.launch(Dispatchers.IO) { delay(1_500); write() }
    }

    /** Persist now (player exit / app background). */
    fun flush() {
        if (memoryOnly) return
        pendingWrite?.cancel()
        scope.launch(Dispatchers.IO) { write() }
    }

    private suspend fun write() {
        if (memoryOnly) return
        loaded.await()
        writeLock.withLock {
            // a write queued behind switchTo: the next profile's file isn't read yet, so the
            // (empty) book must not overwrite it; writes made after the load cover new records
            if (!loaded.isCompleted) return
            val target = file
            runCatching {
                val tmp = File(target.parentFile, "${target.name}.tmp")
                tmp.writeText(_book.value.encode())
                if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
            }.onFailure { if (BuildConfig.DEV_LOGS) Log.w(TAG, "write failed", it) }
        }
    }

    private companion object {
        const val FILE = "resume.json"
        const val TAG = "LumenResume"
    }
}
