package com.ribin.lumenplay

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.ribin.lumenplay.link.DeepLinks
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.nav.LumenPlayRoot
import com.ribin.lumenplay.ui.screensaver.Idle
import com.ribin.lumenplay.ui.search.VoiceSearch

/** Test-build switches set from launch extras (see MainActivity.onCreate). */
object DevFlags {
    @Volatile var forceOnboarding = false
}

/** Single activity: everything is Compose navigation (see LumenPlayRoot). */
class MainActivity : ComponentActivity() {
    private var lastStepAt = 0L

    /** The remote's mic / search key → platform speech recogniser → Search runs the query. */
    private val voice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        VoiceSearch.queryOf(res)?.let { VoiceSearch.openSearch(it) }
    }

    /** Phones / tablets get the touch layout (ui/phone); TVs keep everything below unchanged. */
    private var phone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // One APK: TV layout on televisions / touchless boxes, touch layout elsewhere (FormFactor).
        phone = com.ribin.lumenplay.ui.phone.FormFactor.of(this, intent, allowOverride = BuildConfig.DEBUG || BuildConfig.DEV_LOGS) ==
            com.ribin.lumenplay.ui.phone.FormFactor.PHONE
        // TV: landscape, as the manifest used to force (phones and tablets rotate freely)
        if (!phone) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        super.onCreate(savedInstanceState)
        val graph = (application as LumenPlayApp).graph
        // debug builds only (README screenshots): fictional in-memory servers, see DemoMode
        com.ribin.lumenplay.data.demo.DemoMode.startIfRequested(graph, intent)
        if (savedInstanceState == null) DeepLinks.handle(intent)
        // test builds: `am start … --ez dev_onboarding true` opens first run over a configured app
        // (screenshots / checks; stored sign-ins untouched, Continue goes Home)
        if ((BuildConfig.DEBUG || BuildConfig.DEV_LOGS) && intent?.getBooleanExtra("dev_onboarding", false) == true) DevFlags.forceOnboarding = true
        if (phone) {
            com.ribin.lumenplay.ui.phone.PhoneWindow.setUp(this)
            // debug demo mode only (screenshots on a test phone): show over the lock screen
            if (BuildConfig.DEMO_MODE && com.ribin.lumenplay.data.demo.DemoMode.active) { setShowWhenLocked(true); setTurnScreenOn(true) }
            setContent { com.ribin.lumenplay.ui.phone.PhoneRoot(graph) }
            devProfilesDemo(intent)
            return
        }
        // debug demo mode only (the TV layout forced on a test phone with --es form tv): over the lock screen
        if (BuildConfig.DEMO_MODE && com.ribin.lumenplay.data.demo.DemoMode.active) { setShowWhenLocked(true); setTurnScreenOn(true) }
        setContent { LumenPlayRoot(graph) }
        devProfilesDemo(intent)
        // The design canvas paints an opaque background on every frame, so the window's own
        // background is pure overdraw (one full-screen fill per frame on a fill-bound GPU).
        window.setBackgroundDrawable(null)
    }

    /** lumenplay:// links while already running (e.g. LumenTV opening another title). */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        DeepLinks.handle(intent)
        devProfilesDemo(intent)
    }

    /**
     * Debug builds: `am start … --ez dev_profiles_demo true` shows "Who's watching?" with
     * made-up profiles (no network, nothing switched) for checking the picker on a one-user setup.
     */
    private fun devProfilesDemo(intent: android.content.Intent?) {
        if ((BuildConfig.DEBUG || BuildConfig.DEV_LOGS) && intent?.getBooleanExtra("dev_profiles_demo", false) == true) {
            (application as LumenPlayApp).graph.profiles.startDemo()
        }
    }

    /** Record real D-pad presses: the nav chime only sounds for user moves. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (phone) return super.dispatchKeyEvent(event)
        // any key wakes the screensaver and is swallowed (never also an action)
        if (Idle.onKey(event)) return true
        if (event.keyCode in VOICE_KEYS && VoiceSearch.keyEnabled) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) startVoiceSearch()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in NavInput.NAV_KEYS) {
            NavInput.lastUserMoveAt = SystemClock.uptimeMillis()
        }
        return super.dispatchKeyEvent(event)
    }

    private fun startVoiceSearch() {
        // no recogniser on this device: the key still opens Search (on-screen keyboard)
        if (!VoiceSearch.available(this) || runCatching { voice.launch(VoiceSearch.intent()) }.isFailure) VoiceSearch.openSearch(null)
    }

    /** Remote scroll wheels / mice: each notch steps the focus like a D-pad press (LumenTV). */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (phone) return super.dispatchGenericMotionEvent(ev)
        if (Idle.asleep.value) { Idle.onInput(); return true }
        Idle.onInput()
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

    private companion object {
        val VOICE_KEYS = setOf(KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST)
    }
}
