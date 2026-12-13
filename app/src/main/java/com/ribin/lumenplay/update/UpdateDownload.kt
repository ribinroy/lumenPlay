package com.ribin.lumenplay.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/**
 * Streams [request]'s body into [out], at most [maxBytes] (whatever Content-Length or
 * [sizeHint] claim). [onProgress] gets whole percents when the size is known.
 *
 * Cancellable: cancelling the coroutine cancels the OkHttp call, which closes the socket and
 * aborts a blocking body read at once, instead of the read running on after the caller gave
 * up. A partial [out] is deleted on any failure or cancellation.
 */
internal suspend fun downloadTo(
    client: OkHttpClient,
    request: Request,
    out: File,
    maxBytes: Long,
    sizeHint: Long = -1L,
    onProgress: (Float) -> Unit = {},
): Unit = withContext(Dispatchers.IO) {
    val call = client.newCall(request)
    try {
        coroutineScope {
            // a cancel of this scope runs the finally on another thread, while this one blocks in read()
            val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val body = resp.body ?: error("empty body")
                    val total = body.contentLength().takeIf { it > 0 } ?: sizeHint
                    if (total > maxBytes) error("APK too large")
                    body.byteStream().use { input ->
                        out.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                done += n
                                // Content-Length / the release's size can be missing or wrong (chunked
                                // response): cap what actually arrives, so it can't fill the cache.
                                if (done > maxBytes) error("APK too large")
                                output.write(buf, 0, n)
                                if (total > 0) {
                                    val pct = (done * 100 / total).toInt()
                                    if (pct != lastPct) { lastPct = pct; onProgress(pct / 100f) }
                                }
                            }
                        }
                    }
                }
            } finally {
                watcher.cancel()
            }
        }
    } catch (t: Throwable) {
        out.delete()
        coroutineContext.ensureActive() // a cancel that surfaced as the read's IOException is still a cancel
        throw t
    }
}

/**
 * Whether a downloaded update APK in the cache can go: it was installed (its versionCode
 * [fileCode] is no longer above the [installedCode]) or isn't a readable APK (null).
 */
internal fun isStaleUpdateApk(fileCode: Long?, installedCode: Long): Boolean =
    fileCode == null || fileCode <= installedCode
