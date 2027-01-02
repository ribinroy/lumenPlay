package com.ribin.lumenplay.link

import android.app.Activity
import android.content.Intent
import com.ribin.lumenplay.core.link.DeepLink
import com.ribin.lumenplay.core.link.DeepLinkRequest
import com.ribin.lumenplay.core.link.LinkContract
import com.ribin.lumenplay.core.link.LinkTrust
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hand-off from MainActivity's VIEW intent to the nav graph. Only links that pass the strict
 * [DeepLink.parse] get here; the nav graph additionally requires the server to be configured.
 * A play link plays at once only when LumenTV sent it ([trusted]); from any other app it asks
 * first ([ask] → "Play <title>?" → [answer]).
 */
object DeepLinks {
    /** A validated link waiting for the nav graph; [trusted] = sent by LumenTV (see [LinkCaller]). */
    data class Pending(val request: DeepLinkRequest, val trusted: Boolean)

    /** A play link from another app, waiting for the user; [title] once it is known. */
    data class PlayAsk(val request: DeepLinkRequest, val title: String? = null)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    private val _ask = MutableStateFlow<PlayAsk?>(null)
    val ask: StateFlow<PlayAsk?> = _ask.asStateFlow()

    /** True if [intent] carried a valid lumenplay:// link (now pending). */
    fun handle(intent: Intent?, trusted: Boolean): Boolean {
        if (intent?.action != Intent.ACTION_VIEW) return false
        val req = DeepLink.parse(intent.dataString) ?: return false
        _pending.value = Pending(req, trusted)
        return true
    }

    /** Take the pending request (once). */
    fun consume(): Pending? = _pending.value.also { _pending.value = null }

    /** Ask the user before playing [r] (a newer link replaces an open question). */
    fun ask(r: DeepLinkRequest) { _ask.value = PlayAsk(r) }

    /** The asked title's name arrived. */
    fun titled(r: DeepLinkRequest, title: String) { _ask.value = _ask.value?.takeIf { it.request == r }?.copy(title = title) }

    /** The user's answer: Play queues the link again as approved; Cancel drops it. */
    fun answer(play: Boolean) {
        val a = _ask.value ?: return
        _ask.value = null
        if (play) _pending.value = Pending(a.request, trusted = true)
    }
}

/**
 * Who sent a lumenplay:// link. Android 11 hands an activity the launching package
 * ([Activity.getReferrer]) checked against the caller's UID; the only way to fake it is the
 * EXTRA_REFERRER / EXTRA_REFERRER_NAME extras, so a link carrying either is never trusted.
 * [Activity.getCallingPackage] (set for startActivityForResult) is used first when present, but only
 * for the intent that started the activity: it stays the same when another app sends a later one.
 * Trusted = exactly LumenTV signed with the certificate pinned for the server link ([LinkTrust]).
 */
object LinkCaller {
    /** The sending package, or null when unknown or possibly forged. Pure: JVM-tested. */
    fun callerPackage(callingPackage: String?, referrerScheme: String?, referrerHost: String?, referrerExtra: Boolean): String? = when {
        !callingPackage.isNullOrBlank() -> callingPackage
        referrerExtra -> null
        referrerScheme == "android-app" && !referrerHost.isNullOrBlank() -> referrerHost
        else -> null
    }

    /** [newIntent]: [intent] came to the running activity (onNewIntent). */
    fun isLumenTv(activity: Activity, intent: Intent?, newIntent: Boolean = false): Boolean = runCatching {
        // (getReferrer reads the extras of activity.intent: check that one as well as [intent])
        val extra = listOfNotNull(intent, activity.intent).any { it.hasExtra(Intent.EXTRA_REFERRER) || it.hasExtra(Intent.EXTRA_REFERRER_NAME) }
        val ref = activity.referrer
        val pkg = callerPackage(activity.callingPackage.takeUnless { newIntent }, ref?.scheme, ref?.host, extra) ?: return false
        if (pkg != LinkContract.LUMENTV_PACKAGE) return false
        val certs = ServerLinkProvider.signerDigests(activity.packageManager, pkg)
        LinkTrust.isTrusted(listOf(pkg), certs, LinkContract.LUMENTV_PACKAGE, LinkContract.LUMENTV_CERT_SHA256)
    }.getOrDefault(false) // an unreadable (malformed) extra: not trusted
}
