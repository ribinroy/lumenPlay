package com.ribin.lumenplay.ui.components

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester

/**
 * Focus a target that may not be attached yet (just composed, a list or sheet still
 * settling): wait a frame, then request focus — up to [frames] times, until a request goes
 * through (a requester throws while its node isn't attached) and [until] holds.
 * Returns whether it did.
 */
suspend fun FocusRequester.requestWhenAttached(frames: Int = 10, until: () -> Boolean = { true }): Boolean {
    repeat(frames) {
        withFrameNanos { }
        if (runCatching { requestFocus() }.isSuccess && until()) return true
    }
    return false
}

/**
 * Keep focus on a target that can move or compose late (a row, a grid cell): each frame, up
 * to [frames] times, stop once [focused] holds, else [request] focus again (failures are
 * ignored). Returns [focused] at the end.
 */
suspend fun refocusEachFrame(frames: Int, focused: () -> Boolean, request: () -> Unit): Boolean {
    repeat(frames) {
        withFrameNanos { }
        if (focused()) return true
        runCatching { request() }
    }
    return focused()
}
