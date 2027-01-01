package com.ribin.lumenplay.ui.components

import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.model.Server
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion

/**
 * The words for a signed-out server (core ServerAuthState: it refuses our sign-in). The web app
 * says the same (tv/web serverAuth.ts / home.ts). Pure.
 */
object SignedOutText {
    /** Home's banner: "Media Room: sign in again" ("A and B: …" for two). */
    fun title(names: List<String>): String = names.joinToString(" and ") + ": sign in again"
    const val BODY = "Its titles are hidden until you do."
    const val BUTTON = "Sign in"
    /** Settings → Servers status pill / tab line, and the card's first button. */
    const val STATUS = "Signed out — sign in again"
    const val TAB = "Signed out"
    const val SIGN_IN_AGAIN = "Sign in again"
    /** Player / Details Play on a signed-out server. */
    fun play(name: String): String = "$name: sign in again in Settings → Servers."
}

/** Signed-out servers (resolved from the configured ones), provided by the roots: header avatar mark + Home banner. */
val LocalSignedOutServers = compositionLocalOf<List<Server>> { emptyList() }

/**
 * Home's "sign in again" notice (one for every signed-out server): a dark glass card with an
 * amber rim, a "!" mark, the title + one line, and a "Sign in" pill — focusable on TV (OK opens
 * Settings → Servers on the first server, its sign-in started), tappable on phones ([touch]).
 * [buttonModifier] carries the TV focus wiring (requester, up / down). The web draws the same.
 */
@Composable
fun SignedOutBanner(
    servers: List<Server>,
    onSignIn: (Server) -> Unit,
    modifier: Modifier = Modifier,
    buttonModifier: Modifier = Modifier,
    touch: Boolean = false,
    onUp: (() -> Boolean)? = null,
    onDown: (() -> Boolean)? = null,
) {
    if (servers.isEmpty()) return
    val title = SignedOutText.title(servers.map { it.name.ifBlank { it.kind.label() } })
    HomeBanner(title, SignedOutText.BODY, SignedOutText.BUTTON, mark = "!", modifier, buttonModifier, touch, onUp, onDown) { onSignIn(servers.first()) }
}

/**
 * A notice at Home's top right with one button: the signed-out one (amber rim + "!" [mark]), and
 * Watch together's (no [mark]: a neutral rim and the two-people glyph, ui/together).
 */
@Composable
fun HomeBanner(
    title: String,
    body: String,
    button: String,
    mark: String?,
    modifier: Modifier = Modifier,
    buttonModifier: Modifier = Modifier,
    touch: Boolean = false,
    onUp: (() -> Boolean)? = null,
    onDown: (() -> Boolean)? = null,
    onClick: () -> Unit,
) {
    DisposableEffect(Unit) { HeaderChrome.banner++; onDispose { HeaderChrome.banner-- } }
    Row(
        modifier
            .widthIn(max = if (touch) Dp.Unspecified else 460.dp)
            .background(BannerBg, RoundedCornerShape(14.dp))
            .border(1.dp, if (mark != null) LumenColors.Wait.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics(mergeDescendants = false) { contentDescription = title },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mark != null) Box(Modifier.size(18.dp).background(LumenColors.Wait, CircleShape), contentAlignment = Alignment.Center) {
            Txt(mark, LumenType.style(11.sp, FontWeight.ExtraBold, LumenColors.OnLight))
        } else Box(Modifier.size(22.dp).background(Color.White.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(13.dp)) { drawIcon(ButtonIcon.PEOPLE, LumenColors.Accent) }
        }
        Column((if (touch) Modifier.weight(1f) else Modifier.weight(1f, fill = false)).padding(start = 11.dp, end = 12.dp)) {
            Txt(title, LumenType.style(13.sp, FontWeight.SemiBold, Color.White))
            Txt(body, LumenType.style(11.sp, FontWeight.Medium, LumenColors.Muted2), Modifier.padding(top = 1.dp))
        }
        BannerButton(button, buttonModifier, touch, onUp, onDown, onClick)
    }
}

@Composable
internal fun BannerButton(text: String, modifier: Modifier, touch: Boolean, onUp: (() -> Boolean)?, onDown: (() -> Boolean)?, onClick: () -> Unit) {
    val sound = LocalNavSound.current
    var focused by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val fill by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "bannerFill")
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, Motion.springPress(), label = "bannerScale")
    val fg by animateColorAsState(if (focused) LumenColors.OnLight else Color.White, tween(110), label = "bannerFg")
    val base = if (touch) modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
    else modifier
        .onFocusChanged { val f = it.isFocused; if (f && !focused) sound.play(); focused = f }
        .onKeyEvent { e ->
            val ev = e.nativeKeyEvent
            when {
                ev.action == KeyEvent.ACTION_DOWN && ev.keyCode == KeyEvent.KEYCODE_DPAD_UP && onUp != null -> onUp()
                ev.action == KeyEvent.ACTION_DOWN && ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && onDown != null -> onDown()
                else -> keys.handle(ev, onClick)
            }
        }
        .focusable()
    Box(
        base
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .background(Color.White.copy(alpha = 0.12f + (0.94f - 0.12f) * fill), RoundedCornerShape(99.dp))
            .height(28.dp)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Txt(text, LumenType.style(12.sp, FontWeight.SemiBold, fg)) }
}

/** Dark glass behind the banner (readable over a bright backdrop): rgba(11, 15, 24, .85). */
internal val BannerBg = Color(0xD90B0F18)

private fun com.ribin.lumenplay.core.model.ServerKind.label(): String = when (this) {
    com.ribin.lumenplay.core.model.ServerKind.PLEX -> "Plex"
    com.ribin.lumenplay.core.model.ServerKind.JELLYFIN -> "Jellyfin"
    com.ribin.lumenplay.core.model.ServerKind.EMBY -> "Emby"
}
