package com.ribin.lumenplay

import com.ribin.lumenplay.core.music.MusicPlayer
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.ribin.lumenplay.cast.CastHub
import com.ribin.lumenplay.data.BuildConfig
import com.ribin.lumenplay.data.demo.DemoMode
import com.ribin.lumenplay.link.DeepLinks
import com.ribin.lumenplay.link.LinkCaller
import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.components.NavInput
import com.ribin.lumenplay.ui.nav.LumenPlayRoot
import com.ribin.lumenplay.ui.phone.FormFactor
import com.ribin.lumenplay.ui.phone.MusicAppRoot
import com.ribin.lumenplay.ui.phone.PhoneRoot
import com.ribin.lumenplay.ui.phone.PhoneWindow
import com.ribin.lumenplay.ui.screensaver.Idle
import com.ribin.lumenplay.ui.search.VoiceSearch
import kotlin.math.abs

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
        phone = Edition.MUSIC_ONLY || FormFactor.of(this, intent, allowOverride = isDevLaunch(intent)) ==
            FormFactor.PHONE
        // TV: landscape, as the manifest used to force (phones and tablets rotate freely)
        if (!phone) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        super.onCreate(savedInstanceState)
        val graph = (application as LumenPlayApp).graph
        // debug builds only (README screenshots): fictional in-memory servers, see DemoMode
        if (isDevLaunch(intent)) DemoMode.startIfRequested(graph, intent)
        if (savedInstanceState == null && !Edition.MUSIC_ONLY) DeepLinks.handle(intent, LinkCaller.isLumenTv(this, intent))
        // test builds: `am start … --ez dev_onboarding true` opens first run over a configured app
        // (screenshots / checks; stored sign-ins untouched, Continue goes Home)
        if (isDevLaunch(intent) && intent?.getBooleanExtra("dev_onboarding", false) == true) DevFlags.forceOnboarding = true
        if (Edition.MUSIC_ONLY) {
            PhoneWindow.setUp(this)
            setContent { MusicAppRoot(graph) }
            devProfilesDemo(intent)
            return
        }
        if (phone) {
            PhoneWindow.setUp(this)
            // Google Cast (touch layout only; nothing without Google Play services): cast/CastHub.
            // Debug demo mode: `--es demo_cast devices|playing` fakes devices / a title on one instead.
            val demoCast = if (DemoMode.active) intent?.getStringExtra("demo_cast") else null
            if (demoCast != null) CastHub.startDemo(demoCast, DemoMode.castItem())
            else CastHub.init(this, graph, phoneLayout = true)
            // debug demo mode only (screenshots on a test phone): show over the lock screen
            if (DemoMode.active) { setShowWhenLocked(true); setTurnScreenOn(true) }
            setContent { PhoneRoot(graph) }
            devProfilesDemo(intent)
            return
        }
        // debug demo mode only (the TV layout forced on a test phone with --es form tv): over the lock screen
        if (DemoMode.active) { setShowWhenLocked(true); setTurnScreenOn(true) }
        setContent { LumenPlayRoot(graph) }
        devProfilesDemo(intent)
        // The design canvas paints an opaque background on every frame, so the window's own
        // background is pure overdraw (one full-screen fill per frame on a fill-bound GPU).
        window.setBackgroundDrawable(null)
    }

    /** Cast devices are looked for only while LumenPlay is on screen (phones; a no-op elsewhere). */
    override fun onStart() {
        AppShown.started() // (first: what waited for it is up to date by the first frame)
        super.onStart()
        if (phone && !Edition.MUSIC_ONLY) CastHub.startDiscovery()
    }

    override fun onStop() {
        (application as LumenPlayApp).graph.musicIfMade?.leaving()
        AppShown.stopped()
        if (phone && !Edition.MUSIC_ONLY) CastHub.stopDiscovery()
        super.onStop()
    }

    /** lumenplay:// links while already running (e.g. LumenTV opening another title). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // (the referrer check reads this activity's intent: it must be the new one)
        setIntent(intent)
        if (!Edition.MUSIC_ONLY) DeepLinks.handle(intent, LinkCaller.isLumenTv(this, intent, newIntent = true))
        devProfilesDemo(intent)
    }

    /**
     * Debug builds: `am start … --ez dev_profiles_demo true` shows "Who's watching?" with
     * made-up profiles (no network, nothing switched) for checking the picker on a one-user setup.
     */
    private fun devProfilesDemo(intent: Intent?) {
        if (isDevLaunch(intent) && intent?.getBooleanExtra("dev_profiles_demo", false) == true) {
            (application as LumenPlayApp).graph.profiles.startDemo()
        }
    }

    /**
     * Test extras (demo, dev_onboarding, dev_profiles_demo, form) count only in test builds and
     * only when launched through the `.DevLaunch` alias, which requires DUMP: adb shell can
     * start it, other apps can't (MainActivity itself is exported for the launcher and
     * lumenplay:// links, so any app could add these extras to a plain launch).
     */
    private fun isDevLaunch(intent: Intent?): Boolean =
        (BuildConfig.DEBUG || BuildConfig.DEV_LOGS) && intent?.component?.className == DEV_LAUNCH

    /** Record real D-pad presses: the nav chime only sounds for user moves. */
    // (RestrictedApi: a false positive — Activity.dispatchKeyEvent is public API; androidx.core's
    // ComponentActivity override is what carries the library-group restriction)
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (phone) { Idle.noteInput(); return musicKey(event) || super.dispatchKeyEvent(event) }
        // any key wakes the screensaver and is swallowed (never also an action)
        if (Idle.onKey(event)) return true
        if (event.keyCode in VOICE_KEYS && VoiceSearch.keyEnabled) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) startVoiceSearch()
            return true
        }
        if (musicKey(event)) return true
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in NavInput.NAV_KEYS) {
            NavInput.lastUserMoveAt = SystemClock.uptimeMillis()
        }
        return super.dispatchKeyEvent(event)
    }

    /** The remote's playback keys are music's while it has songs, except under a video (that screen's own). */
    private fun musicKey(ev: KeyEvent): Boolean {
        if (ev.keyCode !in MUSIC_KEYS) return false
        val music = (application as LumenPlayApp).graph.musicIfMade ?: return false
        if (!music.active.value || music.videoShowing) return false
        val p = music.player
        val key = music.playKey
        val toggles = ev.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || ev.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
        if (p.track == null && !(toggles && key != null)) return false
        if (ev.action != KeyEvent.ACTION_DOWN) return true
        val first = ev.repeatCount == 0
        when (ev.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> if (first) key?.invoke() ?: if (ev.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) p.resume() else p.toggle()
            KeyEvent.KEYCODE_MEDIA_PAUSE -> if (first) p.pause()
            KeyEvent.KEYCODE_MEDIA_STOP -> if (first) music.stop()
            KeyEvent.KEYCODE_MEDIA_NEXT -> if (first) p.next()
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> if (first) p.prev()
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> p.step(MusicPlayer.SEEK_MS)
            KeyEvent.KEYCODE_MEDIA_REWIND -> p.step(-MusicPlayer.SEEK_MS)
        }
        return true
    }

    /** Touches count as input: Home loads its rows outside the screen only once input rests. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        Idle.noteInput()
        return super.dispatchTouchEvent(ev)
    }

    private fun startVoiceSearch() {
        // no recogniser on this device: the key still opens Search (on-screen keyboard)
        if (!VoiceSearch.available(this) || runCatching { voice.launch(VoiceSearch.intent()) }.isFailure) VoiceSearch.openSearch(null)
    }

    /** Remote scroll wheels / mice: each notch steps the focus like a D-pad press (LumenTV). */
    @SuppressLint("RestrictedApi") // (see dispatchKeyEvent)
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (phone) return super.dispatchGenericMotionEvent(ev)
        if (Idle.asleep.value) { Idle.onInput(); return true }
        Idle.onInput()
        if (ev.action == MotionEvent.ACTION_SCROLL) {
            val v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL)
            val h = ev.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val d = if (abs(h) > abs(v)) h else -v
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
        /** (A class name: the same in both apps, whatever their package.) */
        const val DEV_LAUNCH = "com.ribin.lumenplay.DevLaunch"
        val MUSIC_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND,
        )
        val VOICE_KEYS = setOf(KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST)
    }
}
