package com.ribin.lumenplay.core.net

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** The sign-in code ran out (its time passed, or the server no longer knows it): a new code is the way on. */
class CodeExpiredException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/**
 * Polling a sign-in code until it is approved (Plex PIN, Jellyfin Quick Connect). Pure rules +
 * one loop; the web onboarding's `signInPoll.ts` is its port.
 *
 * A poll that fails transiently — no answer (Wi-Fi blip, a server restarting) or a 5xx / 408 /
 * 429 — is ridden out, up to [MAX_FAILURES] in a row; a 404 / 410 means the code is gone
 * ([CodeExpiredException], as when the deadline passes); anything else (401, 403, a garbled
 * answer) ends the poll at once.
 */
object SignInPoll {
    /** Transient failures in a row that are ridden out; one more ends the poll. */
    const val MAX_FAILURES = 5

    enum class Verdict { TRANSIENT, EXPIRED, FATAL }

    fun verdict(e: Throwable): Verdict = when {
        e is HttpStatusException && (e.code == 404 || e.code == 410) -> Verdict.EXPIRED
        e is HttpStatusException -> if (e.code >= 500 || e.code == 408 || e.code == 429) Verdict.TRANSIENT else Verdict.FATAL
        e is IOException -> Verdict.TRANSIENT
        else -> Verdict.FATAL
    }

    /**
     * Calls [check] every [intervalMs] until it returns a value; [CodeExpiredException]
     * ([expiredMessage]) once [timeoutMs] has passed or the server says the code is gone.
     */
    suspend fun <T : Any> until(
        timeoutMs: Long,
        intervalMs: Long,
        expiredMessage: String,
        now: () -> Long = System::currentTimeMillis,
        check: suspend () -> T?,
    ): T {
        val deadline = now() + timeoutMs
        var failures = 0
        while (true) {
            val got = try {
                check().also { failures = 0 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                currentCoroutineContext().ensureActive() // a cancelled call's IOException is the cancellation
                when (verdict(e)) {
                    Verdict.EXPIRED -> throw CodeExpiredException(expiredMessage, e)
                    Verdict.FATAL -> throw e
                    Verdict.TRANSIENT -> if (++failures > MAX_FAILURES) throw e else null
                }
            }
            if (got != null) return got
            if (now() >= deadline) throw CodeExpiredException(expiredMessage)
            delay(intervalMs)
        }
    }
}
