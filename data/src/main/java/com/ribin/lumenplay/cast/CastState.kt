package com.ribin.lumenplay.cast

import com.ribin.lumenplay.core.model.ServerKind

/** A Cast device found on the network. */
data class CastTarget(val id: String, val name: String, val detail: String? = null)

/** What plays on the receiver (for the mini controller). */
data class CastNowPlaying(
    val title: String,
    val subtitle: String?,
    val kind: ServerKind?,
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    val buffering: Boolean,
)

/**
 * Everything the Cast UI shows: devices found, the connection, what plays. One immutable value
 * (a StateFlow in [CastHub]); the demo fills it by hand.
 */
data class CastUiState(
    /** Cast works here (phone layout, Google Play services, CastContext up). */
    val supported: Boolean = false,
    val devices: List<CastTarget> = emptyList(),
    val connecting: Boolean = false,
    /** The connected receiver's name (null = not connected). */
    val connectedTo: String? = null,
    val now: CastNowPlaying? = null,
    /** "Couldn't cast …" (shown once). */
    val error: String? = null,
) {
    val connected: Boolean get() = connectedTo != null

    /** The Cast button shows only where Cast works and a device is there (or a session runs). */
    val buttonVisible: Boolean get() = supported && (devices.isNotEmpty() || connected || connecting)
}

/**
 * Where Cast is offered. Only the touch layout: on a TV the TV is the screen (the TV layout,
 * Android TV sticks, LG / Samsung TVs never show it). Only with Google Play services: devices
 * without them (some TV sticks, de-Googled phones) simply get no button.
 */
object CastGate {
    fun enabled(phoneLayout: Boolean, playServicesOk: Boolean): Boolean = phoneLayout && playServicesOk

    /**
     * Start the Cast SDK ([init]: CastContext.getSharedInstance). Any failure — no / outdated
     * Google Play services, a missing module — means "no Cast", never a crash.
     */
    fun <T : Any> start(phoneLayout: Boolean, playServicesOk: () -> Boolean, init: () -> T): T? {
        if (!phoneLayout) return null
        val ok = runCatching { playServicesOk() }.getOrDefault(false)
        if (!enabled(phoneLayout, ok)) return null
        return try {
            init()
        } catch (e: Exception) {
            null
        } catch (e: LinkageError) {
            null
        }
    }
}
