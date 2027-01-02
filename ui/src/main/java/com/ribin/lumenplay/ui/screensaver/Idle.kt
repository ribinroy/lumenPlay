package com.ribin.lumenplay.ui.screensaver

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.key
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Idle tracking for the ambient screensaver. MainActivity feeds every key / scroll through
 * [onKey] / [onInput]: input resets the idle clock, and while the screensaver shows, the key
 * that wakes it is swallowed (down, repeats and up) so it never also triggers an action.
 */
object Idle {
    @Volatile var lastInputAt: Long = SystemClock.uptimeMillis()
        private set
    val asleep = MutableStateFlow(false)
    private val swallowing = HashSet<Int>()

    fun onInput() {
        lastInputAt = SystemClock.uptimeMillis()
        asleep.value = false
    }

    /** True = consume [event] (it woke the screensaver, or is the rest of that key press). */
    fun onKey(event: KeyEvent): Boolean {
        lastInputAt = SystemClock.uptimeMillis()
        val code = event.keyCode
        return when {
            event.action == KeyEvent.ACTION_DOWN && asleep.value -> { asleep.value = false; swallowing += code; true }
            event.action == KeyEvent.ACTION_DOWN -> code in swallowing && event.repeatCount > 0
            event.action == KeyEvent.ACTION_UP -> swallowing.remove(code)
            else -> false
        }
    }

    fun wake() { asleep.value = false }

    /** Input that never wakes anything (phone touches / keys): only Home's lazy load reads it. */
    fun noteInput() { lastInputAt = SystemClock.uptimeMillis() }
}
