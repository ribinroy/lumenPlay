package com.ribin.lumenplay.mobile.data

import android.content.Context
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
 * Local resume memory (`files/resume.json`, core [ResumeBook]): where this app's player last
 * stopped each title. It is what makes Plex titles resume (Plex is read-only: LumenPlay never
 * writes progress to it); Jellyfin / Emby also get server-side progress reports.
 *
 * The mobile twin of the TV app's ResumeStore without profiles / demo mode (later slice: move
 * one shared copy into :player). Writes apply in memory at once and hit disk ~1.5 s later
 * (atomic rename), or now via [flush].
 */
class ResumeStore(context: Context, private val scope: CoroutineScope) {
    private val file = File(context.filesDir, "resume.json")
    private val _book = MutableStateFlow(ResumeBook.EMPTY)
    val book: StateFlow<ResumeBook> = _book.asStateFlow()
    private val loaded = CompletableDeferred<Unit>()
    private val writeLock = Mutex()
    private var pending: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            val disk = ResumeBook.decode(runCatching { if (file.exists()) file.readText() else null }.getOrNull())
            // records made before the file was read are newer: keep them on top
            _book.update { mem -> if (mem.isEmpty) disk else ResumeBook.of(mem.entries + disk.entries.filter { mem[it.key] == null }) }
            loaded.complete(Unit)
        }
    }

    fun record(item: MediaItem, positionMs: Long, durationMs: Long?, ended: Boolean = false) {
        _book.update { it.record(item, positionMs, durationMs, System.currentTimeMillis(), ended) }
        pending?.cancel()
        pending = scope.launch(Dispatchers.IO) { delay(1_500); write() }
    }

    fun flush() {
        pending?.cancel()
        scope.launch(Dispatchers.IO) { write() }
    }

    private suspend fun write() {
        loaded.await()
        writeLock.withLock {
            runCatching {
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(_book.value.encode())
                if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            }
        }
    }
}
