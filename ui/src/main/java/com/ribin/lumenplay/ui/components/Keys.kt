package com.ribin.lumenplay.ui.components

import android.os.SystemClock
import android.view.KeyEvent

/** When the user last pressed a direction — gates the nav chime (never on programmatic focus). */
object NavInput {
    @Volatile var lastUserMoveAt = 0L

    fun isUserMove(windowMs: Long = 400L) = SystemClock.uptimeMillis() - lastUserMoveAt < windowMs

    val NAV_KEYS = setOf(
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
    )
}

fun isSelectKey(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER ||
    code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

const val LONG_PRESS_MS = 450L

/**
 * Manual OK handling (combinedClickable's long-press is hijacked by the system on the
 * stick): short press → [onClick] on key-up; held ≥ 450 ms → [onLongPress] (fires while
 * still held). Consumes select keys. A [SelectKeyState] whose down didn't land here (e.g.
 * the press that closed a menu) ignores the up, so nothing clicks by accident.
 */
class SelectKeyState {
    var downAt = -1L
        private set

    /** Pressed-and-held progress, for the 300 ms "charge" cue (0 when not held). */
    fun heldMs(): Long = if (downAt < 0) 0L else SystemClock.uptimeMillis() - downAt

    fun handle(ev: KeyEvent, onClick: () -> Unit, onLongPress: (() -> Unit)? = null, onPressChange: (Boolean) -> Unit = {}): Boolean {
        if (!isSelectKey(ev.keyCode)) return false
        when (ev.action) {
            KeyEvent.ACTION_DOWN -> when {
                ev.repeatCount == 0 -> { downAt = SystemClock.uptimeMillis(); onPressChange(true) }
                onLongPress != null && downAt >= 0 &&
                    (ev.isLongPress || SystemClock.uptimeMillis() - downAt >= LONG_PRESS_MS) -> {
                    downAt = -1L
                    onPressChange(false)
                    onLongPress()
                }
            }
            KeyEvent.ACTION_UP -> if (downAt >= 0) {
                val held = SystemClock.uptimeMillis() - downAt
                downAt = -1L
                onPressChange(false)
                if (onLongPress != null && held >= LONG_PRESS_MS) onLongPress() else onClick()
            }
        }
        return true
    }
}
