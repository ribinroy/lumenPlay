package com.ribin.lumenplay

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.nav.LumenPlayRoot

/** Single activity: everything is Compose navigation (see LumenPlayRoot). */
class MainActivity : ComponentActivity() {
    private var lastStepAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as LumenPlayApp).graph
        setContent { LumenPlayRoot(graph) }
        // The design canvas paints an opaque background on every frame, so the window's own
        // background is pure overdraw (one full-screen fill per frame on a fill-bound GPU).
        window.setBackgroundDrawable(null)
    }

    /** Record real D-pad presses: the nav chime only sounds for user moves. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in NavInput.NAV_KEYS) {
            NavInput.lastUserMoveAt = SystemClock.uptimeMillis()
        }
        return super.dispatchKeyEvent(event)
    }

    /** Remote scroll wheels / mice: each notch steps the focus like a D-pad press (LumenTV). */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_SCROLL) {
            val v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val h = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val d = if (kotlin.math.abs(h) > kotlin.math.abs(v)) h else -v
            if (d != 0f) {
                val now = SystemClock.uptimeMillis()
                if (now - lastStepAt >= 110L) {
                    lastStepAt = now
                    NavInput.lastUserMoveAt = now
                    val code = if (d > 0f) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    super.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    super.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
                return true
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }
}
