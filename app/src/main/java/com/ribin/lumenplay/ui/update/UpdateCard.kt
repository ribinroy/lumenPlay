package com.ribin.lumenplay.ui.update

import com.ribin.lumenplay.edition
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ribin.lumenplay.core.music.PlayState
import com.ribin.lumenplay.core.update.UpdateNotice
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.ui.AppShown
import com.ribin.lumenplay.ui.components.BannerBg
import com.ribin.lumenplay.ui.components.BannerButton
import com.ribin.lumenplay.ui.components.HeaderChrome
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.isSelectKey
import com.ribin.lumenplay.ui.components.requestWhenAttached
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.phone.DownloadBar
import com.ribin.lumenplay.ui.phone.TOP_BAR_H
import com.ribin.lumenplay.ui.phone.rememberDims
import com.ribin.lumenplay.ui.screensaver.Idle
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import com.ribin.lumenplay.update.Updater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Home has loaded and settled before anything is asked. */
private const val CHECK_AFTER_MS = 5_000L
private const val LOOK_EVERY_MS = 250L

/** The card's focus: it takes it by itself once ([offer]); after that the header's last stop leads to it. */
@Stable
class UpdateCardState {
    internal var shown by mutableStateOf(false)
    /** It has the focus (TV). */
    internal var held by mutableStateOf(false)
    /** "Update now" was pressed here: the card follows the update from then on. */
    internal var started by mutableStateOf(false)
    /** The version it is about: a failure doesn't always name it. */
    internal var version: String? = null
    private var back: () -> Unit = {}
    /** When it took the focus by itself (0: it was led here). */
    private var tookAt = 0L
    /** The focus goes back to exactly where it was just now: a page doesn't send it to its own first choice. */
    var giving = false
        private set
    /** The version it had the focus for. */
    internal var had by mutableStateOf<String?>(null)

    fun take(back: () -> Unit): Boolean { if (!shown) return false; this.back = back; held = true; tookAt = 0; had = version; return true }
    /** The card offers [version]: it takes the focus if it is time; [focused]: how to give it back to what has it now, null = nothing has. */
    internal fun offer(version: String?, clear: Boolean, sinceKeyMs: Long, now: Long, focused: () -> (() -> Unit)?): Boolean {
        if (held || !shown || !UpdateNotice.takesFocus(version, had, clear, sinceKeyMs)) return false
        if (!take(focused() ?: return false)) return false
        tookAt = now
        return true
    }
    internal fun okCounts(now: Long, repeat: Boolean) = UpdateNotice.okCounts(now - tookAt, repeat)
    internal fun leave() { val b = back; if (held) { drop(); giving = true; runCatching { b() }; giving = false } }
    /** Something else has the focus now. */
    internal fun drop() { held = false; back = {} }
}

/** How to focus again what has the focus in [view] now, whatever page it is on; false = it is gone. */
private fun focusedIn(view: View): (() -> Boolean)? = (view as? RootForTest)?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false)
    ?.firstOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true }?.config?.getOrNull(SemanticsActions.RequestFocus)?.action

val LocalUpdateCard = staticCompositionLocalOf<UpdateCardState?> { null }

/** The header's last stop: Right (and Down from the avatars, it is right under them) goes to the card while there is one. */
fun Modifier.leadsToUpdate(down: Boolean = false): Modifier = composed {
    val card = LocalUpdateCard.current ?: return@composed this
    val me = remember { FocusRequester() }
    focusRequester(me).onKeyEvent { e ->
        val ev = e.nativeKeyEvent
        ev.action == KeyEvent.ACTION_DOWN && (ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || down && ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) &&
            card.take { me.requestFocus() }
    }
}

/** What the card says in [state], and its one or two buttons. */
private class Words(val title: String, val body: String, val main: String, val later: Boolean)

private fun words(s: Updater.State, music: Boolean): Words? = when (s) {
    is Updater.State.Available -> {
        val mb = if (s.release.sizeBytes > 0) "${(s.release.sizeBytes + 524_288) / 1_048_576} MB. " else ""
        Words("${edition.name} ${s.release.versionName} is available", mb + if (music) "The music stops and ${edition.name} closes while it installs." else "${edition.name} closes while it installs.", "Update now", true)
    }
    is Updater.State.Downloading -> Words("Downloading ${s.release.versionName}", "${(s.progress * 100).toInt()} %. You can go on using ${edition.name}.", "Hide", false)
    is Updater.State.Waiting -> Words("${edition.name} ${s.release.versionName} is ready", "It installs when the video ends.", "Hide", false)
    Updater.State.Installing -> Words("Installing…", "Android asks you first. ${edition.name} then closes; open it again after.", "Hide", false)
    is Updater.State.NeedsPermission -> Words("Android needs your OK", "Allow ${edition.name} under “Install unknown apps”, then come back here.", "Open settings", true)
    is Updater.State.Failed -> if (s.message == Updater.CANCELLED) Words(s.message, "Nothing was installed.", "Try again", true) else Words("The update didn't work", s.message, "Try again", true)
    Updater.State.Checking -> Words("Checking…", "Asking for the newest version.", "Hide", false)
    Updater.State.Idle, Updater.State.UpToDate -> null
}

/**
 * "A new version is out", under the header at the right, on the tabs' pages only ([UpdateNotice]): the
 * download, Android's permission and a failure follow in the same card. Made once per layout root, above
 * the pages. TV: it takes the focus when it appears; later: Up to the menu, then Right. [away]: something else has the screen (a phone's sheet).
 * Web port: tv/web/src/ui/updateCard.ts.
 */
@Composable
fun BoxScope.UpdateCard(card: UpdateCardState, graph: AppGraph, route: String?, phone: Boolean, away: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val on = LocalAppSettings.current.display.updateNotice
    val kidsState by graph.kids.state.collectAsState()
    val kids = kidsState?.active != false // (not read yet: as in Kids)
    val state by Updater.state.collectAsState()
    val later by Updater.later.collectAsState()
    val playing by graph.music.player.state.collectAsState()
    val place = route in UpdateNotice.PLACES

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(route) {
        owner.lifecycle.currentStateFlow.collect { Updater.hold.value = !it.isAtLeast(Lifecycle.State.RESUMED) || route == Routes.PLAYER || route == Routes.LIVE_PLAYER }
    }
    LaunchedEffect(Unit) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { delay(4000); Updater.unanswered() } }
    LaunchedEffect(on, kids, place) {
        if (on && !kids && place) owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { delay(CHECK_AFTER_MS); Updater.startCheck(ctx) }
    }
    // back from Android's settings with the permission given: on with it
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val s = Updater.state.value
        if (card.started && s is Updater.State.NeedsPermission && ctx.packageManager.canRequestPackageInstalls()) Updater.launchDownloadAndInstall(ctx, s.release)
    }

    val version = (state as? Updater.State.Available)?.release?.versionName
    val said = later
    val asks = said != null && UpdateNotice.shows(on, kids, route, version, said.version, said.atMs, System.currentTimeMillis())
    val words = words(state, playing == PlayState.PLAYING || playing == PlayState.LOADING)
    val shown = words != null && !away && HeaderChrome.modal == 0 && HeaderChrome.banner == 0 && (asks || card.started && place && !kids)
    SideEffect { card.shown = shown; if (version != null) card.version = version }
    var inside by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (!shown) { if (inside) card.leave() else card.drop() } }
    // another page came by itself (a link): the focus is that page's
    var page by remember { mutableStateOf(route) }
    SideEffect { if (page != route) { page = route; card.drop() } }
    val view = LocalView.current
    val focus = LocalFocusManager.current
    if (!phone) LaunchedEffect(shown, version) {
        while (shown && version != null && card.had != version) {
            val clear = view.hasWindowFocus() && !Idle.asleep.value && !graph.profiles.pickerOpen.value
            val now = SystemClock.uptimeMillis()
            card.offer(version, clear, now - Idle.lastInputAt, now) {
                focusedIn(view)?.let { again -> { if (!again()) { focus.clearFocus(); focus.moveFocus(FocusDirection.Next) } } }
            }
            delay(LOOK_EVERY_MS)
            AppShown.await() // (no window focus there: nothing to offer)
        }
    }
    LaunchedEffect(words == null) { if (words == null) card.started = false }

    val a by animateFloatAsState(if (shown) 1f else 0f, tween(if (shown) 260 else Motion.T_FADE, easing = Motion.EaseOut), label = "updateCard")
    var last by remember { mutableStateOf<Words?>(null) }
    SideEffect { if (shown) last = words }
    val w = (if (shown) words else last) ?: return
    if (!shown && a == 0f) return

    /** "Later", and Back: a version that waits is not offered again for some days; an update under way goes on unseen. */
    fun dismiss() {
        val v = card.version.takeIf { state is Updater.State.Available || state is Updater.State.NeedsPermission || state is Updater.State.Failed }
        card.leave()
        card.started = false
        if (v != null) { card.had = null; scope.launch { Updater.sayLater(ctx, v) } }
    }
    fun main() {
        if (w.main == "Hide") return dismiss()
        card.started = true
        Updater.launchPrimaryAction(ctx)
    }

    val first = remember { FocusRequester() }
    val second = remember { FocusRequester() }
    var onLater by remember { mutableStateOf(false) }
    LaunchedEffect(card.held, w.main) { if (card.held && !first.requestWhenAttached(20)) card.leave() }
    val place0 = if (phone) Modifier.padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TOP_BAR_H + 4.dp, start = rememberDims().gutter, end = rememberDims().gutter).widthIn(max = 380.dp).fillMaxWidth()
    else Modifier.padding(top = 58.dp, end = Grid.HeaderSide).width(276.dp)
    val shape = RoundedCornerShape(if (phone) 18.dp else 14.dp)
    fun size(tv: Float, touch: Float) = (if (phone) touch else tv).sp
    Column(
        Modifier.align(Alignment.TopEnd).then(place0)
            .graphicsLayer { alpha = a; translationY = (a - 1f) * 8.dp.toPx() }
            .background(BannerBg.copy(alpha = 0.97f), shape)
            .border(1.dp, Color.White.copy(alpha = if (card.held) 0.3f else 0.14f), shape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .then(
                if (phone) Modifier else Modifier
                    .onFocusChanged { inside = it.hasFocus }
                    .onPreviewKeyEvent { e ->
                        val ev = e.nativeKeyEvent
                        val out = ev.keyCode == KeyEvent.KEYCODE_DPAD_UP || ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                        // (not a BackHandler: a page opened after the card would answer first)
                        val back = ev.keyCode == KeyEvent.KEYCODE_BACK
                        if (out && ev.action == KeyEvent.ACTION_DOWN) card.leave()
                        if (back && ev.action == KeyEvent.ACTION_UP) dismiss()
                        // from one button to the other; past the last one (not with the key still held) the page goes on
                        val side = ev.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                        if (side && ev.action == KeyEvent.ACTION_DOWN) {
                            val right = ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                            if (w.later && right != onLater) (if (right) second else first).requestFocus() else if (ev.repeatCount == 0) card.leave()
                        }
                        val early = isSelectKey(ev.keyCode) && ev.action == KeyEvent.ACTION_DOWN && !card.okCounts(SystemClock.uptimeMillis(), ev.repeatCount > 0)
                        out || back || side || early
                    }
                    // the page's arrows never come here by themselves, and the page doesn't take it back while it is here (a sheet may)
                    .focusProperties { canFocus = card.held; onExit = { if (card.held && HeaderChrome.modal == 0) cancelFocusChange() } }.focusGroup(),
            )
            .padding(horizontal = if (phone) 16.dp else 14.dp, vertical = if (phone) 14.dp else 11.dp),
    ) {
        Txt(w.title, LumenType.style(size(13f, 16f), FontWeight.Bold, Color.White))
        Txt(w.body, LumenType.style(size(11f, 13.5f), FontWeight.Medium, LumenColors.Muted, lineHeight = size(15f, 19f)), Modifier.padding(top = 2.dp), maxLines = 4)
        (state as? Updater.State.Downloading)?.let { DownloadBar(it.progress) }
        Row(Modifier.padding(top = if (phone) 12.dp else 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            BannerButton(w.main, Modifier.focusRequester(first), phone, null, null, ::main)
            if (w.later) BannerButton("Later", Modifier.focusRequester(second).onFocusChanged { onLater = it.isFocused }, phone, null, null, ::dismiss)
            if (!phone) {
                Spacer(Modifier.weight(1f))
                if (!card.held && card.had != null) Txt("Up, then right", LumenType.style(10.sp, FontWeight.SemiBold, LumenColors.Muted2))
            }
        }
    }
}
