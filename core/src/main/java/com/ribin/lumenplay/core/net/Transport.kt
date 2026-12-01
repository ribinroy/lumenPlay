package com.ribin.lumenplay.core.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/*
 * Shared suspend transport for every core HTTP client.
 *
 * Why not `withContext(IO) { runCatching { call.execute() } }` (what the clients used to do):
 *  - a blocking execute() ignores coroutine cancellation — leaving Home or a screen kept the
 *    socket (and an IO thread) busy until the call timed out, up to 15 s per request;
 *  - runCatching swallowed the CancellationException, so a cancelled caller carried on as if
 *    the server had failed (counted errors, logged warnings, fell back to other servers).
 * Here the call is enqueued and cancelled with the coroutine, and [runSuspendCatching] lets
 * cancellation propagate.
 */

/** A non-2xx answer. Keeps the status for callers that branch on it (401 vs 500…). */
class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

/** One finished exchange: status + the (size-capped) body text. */
class HttpText(val code: Int, val text: String) {
    val isSuccessful: Boolean get() = code in 200..299
}

/**
 * Suspends until [this] call answers; cancelling the coroutine cancels the call (closing its
 * socket). The caller owns the returned [Response] and must close it — prefer [exchange],
 * which also reads the body inside the cancellable window.
 */
suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        // resuming an already-cancelled continuation is a no-op, so no isActive checks needed
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/**
 * Runs [request] and reads at most [maxBytes] of its body as text, on OkHttp's dispatcher
 * thread. The body is read inside the callback on purpose: a cancel during a slow body read
 * then aborts the read too (the socket is closed), not only the wait for headers.
 */
suspend fun OkHttpClient.exchange(request: Request, maxBytes: Long = Http.MAX_JSON_BYTES): HttpText =
    suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                cont.resumeWith(runCatching { response.use { HttpText(it.code, it.limitedBody(maxBytes)) } })
            }
        })
    }

/**
 * [exchange] + status check + [parse] off the caller's thread (JSON parsing of a 2 MB
 * listing is CPU work, so it runs on [Dispatchers.Default], never on Main).
 */
suspend fun <T> OkHttpClient.fetch(request: Request, maxBytes: Long = Http.MAX_JSON_BYTES, parse: (String) -> T): T {
    val r = exchange(request, maxBytes)
    if (!r.isSuccessful) throw HttpStatusException(r.code, "${request.method} ${request.url.encodedPath} failed: HTTP ${r.code}")
    return withContext(Dispatchers.Default) { parse(r.text) }
}

/**
 * [runCatching] for suspend code: a [CancellationException] is rethrown instead of becoming a
 * failure, and a failure that surfaces after the caller was cancelled (e.g. the IOException a
 * cancelled call throws) is reported as the cancellation it really is.
 */
suspend inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    currentCoroutineContext().ensureActive()
    Result.failure(e)
}

/** [Result.mapCatching] counterpart of [runSuspendCatching]. */
suspend inline fun <T, R> Result<T>.mapSuspendCatching(transform: (T) -> R): Result<R> =
    fold(onSuccess = { v -> runSuspendCatching { transform(v) } }, onFailure = { Result.failure(it) })
