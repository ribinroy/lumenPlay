package com.ribin.lumenplay.core.identify

import com.ribin.lumenplay.core.net.HttpStatusException

/**
 * A yes/no permission probed once per server session ([MatchService.canEdit]). The server's
 * answer — allowed, or refused with 401 / 403 — is remembered; any other failure (offline,
 * timeout, 5xx) answers "no" for now and is asked again next time, so one bad moment doesn't
 * hide the actions for the life of the app.
 */
internal class CachedCapability(private val probe: suspend () -> Result<Boolean>) {
    @Volatile private var known: Boolean? = null

    suspend fun get(): Boolean {
        known?.let { return it }
        val r = probe()
        val answer = r.getOrNull() ?: (r.exceptionOrNull() as? HttpStatusException)?.takeIf { it.code == 401 || it.code == 403 }?.let { false }
        return answer?.also { known = it } ?: false
    }
}
