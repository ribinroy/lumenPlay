package com.ribin.lumenplay.link

import android.content.Intent
import com.ribin.lumenplay.core.link.DeepLink
import com.ribin.lumenplay.core.link.DeepLinkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hand-off from MainActivity's VIEW intent to the nav graph. Only links that pass the strict
 * [DeepLink.parse] get here; the nav graph additionally requires the server to be configured.
 */
object DeepLinks {
    private val _pending = MutableStateFlow<DeepLinkRequest?>(null)
    val pending: StateFlow<DeepLinkRequest?> = _pending.asStateFlow()

    /** True if [intent] carried a valid lumenplay:// link (now pending). */
    fun handle(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_VIEW) return false
        val req = DeepLink.parse(intent.dataString) ?: return false
        _pending.value = req
        return true
    }

    /** Take the pending request (once). */
    fun consume(): DeepLinkRequest? = _pending.value.also { _pending.value = null }
}
