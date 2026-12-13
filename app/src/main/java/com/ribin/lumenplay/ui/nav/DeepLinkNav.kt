package com.ribin.lumenplay.ui.nav

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.data.AppGraph
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.settings.PillButton
import com.ribin.lumenplay.ui.settings.SideSheet
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavController
import com.ribin.lumenplay.core.link.DeepLinkRequest
import com.ribin.lumenplay.link.DeepLinks

/** Where a validated lumenplay:// link lands. */
sealed interface DeepLinkTarget {
    val serverKey: String
    val itemId: String

    /** Play from [positionMs] ([Routes.POS_AUTO]: saved position + the Resume setting). */
    data class Player(override val serverKey: String, override val itemId: String, val positionMs: Long) : DeepLinkTarget
    data class Details(override val serverKey: String, override val itemId: String) : DeepLinkTarget

    companion object {
        /**
         * The target for [r], or null when its server isn't one of the configured [serverKeys]
         * (a link never signs in or adds anything). Pure: JVM-tested.
         */
        /**
         * A play link from anyone but LumenTV ([trustedCaller] false) asks "Play <title>?"
         * first; opening Details never needs asking. Pure: JVM-tested.
         */
        fun needsConfirm(r: DeepLinkRequest, trustedCaller: Boolean): Boolean =
            r.action == DeepLinkRequest.Action.PLAY && !trustedCaller

        fun of(r: DeepLinkRequest, serverKeys: Set<String>): DeepLinkTarget? {
            if (r.serverKey !in serverKeys) return null
            return when (r.action) {
                DeepLinkRequest.Action.PLAY -> Player(r.serverKey, r.itemId, r.positionMs ?: Routes.POS_AUTO)
                DeepLinkRequest.Action.DETAILS -> Details(r.serverKey, r.itemId)
            }
        }
    }
}

/** The nav route for this target. */
fun DeepLinkTarget.route(): String = when (this) {
    is DeepLinkTarget.Player -> Routes.player(serverKey, itemId, positionMs)
    is DeepLinkTarget.Details -> Routes.details(serverKey, itemId)
}

/**
 * Consumes pending lumenplay:// links (LumenTV's cards; queued by MainActivity) for [nav] —
 * shared by the TV root and the phone root. Acts only for a configured server; the target
 * becomes the ONLY back-stack entry, so Back returns straight to the app that sent the link.
 * A play link from another app waits for the user's answer ([PlayLinkAsk] / [DeepLinks.answer]).
 */
@Composable
fun ConsumeDeepLinks(nav: NavController, serverKeys: Set<String>) {
    val link by DeepLinks.pending.collectAsState()
    LaunchedEffect(link, serverKeys) {
        val p = link ?: return@LaunchedEffect
        DeepLinks.consume()
        val r = p.request
        val target = DeepLinkTarget.of(r, serverKeys) ?: return@LaunchedEffect
        if (DeepLinkTarget.needsConfirm(r, p.trusted)) { DeepLinks.ask(r); return@LaunchedEffect }
        nav.navigate(target.route()) { popUpTo(0) { inclusive = true } }
    }
}

/**
 * The asked title's name ("Show · S1 E2" / the movie), from its server; null when it can't be
 * loaded (the question then says "this title"). Shared by the TV and phone confirm.
 */
suspend fun playLinkTitle(graph: AppGraph, r: DeepLinkRequest): String? = runCatching {
    val source = graph.sources(graph.serverStore.read()).firstOrNull { Routes.serverKey(it.server) == r.serverKey } ?: return null
    source.details(r.itemId).getOrNull()?.let(Format::cardTitle)
}.getOrNull()

/** "Play <title>?" (or "Play this title?" until / unless the name is known). */
fun playLinkQuestion(title: String?): String = if (title.isNullOrBlank()) "Play this title?" else "Play $title?"

/** Under the question: why LumenPlay asks. */
const val PLAY_LINK_WHY = "Another app asked LumenPlay to play this."

/**
 * TV: the "Play <title>?" side sheet for a play link from another app (Play is focused; Back
 * or Cancel drops the link). Put it last in the design canvas.
 */
@Composable
fun BoxScope.PlayLinkAsk(graph: AppGraph) {
    val ask by DeepLinks.ask.collectAsState()
    val a = ask ?: return
    LaunchedEffect(a.request) { playLinkTitle(graph, a.request)?.let { DeepLinks.titled(a.request, it) } }
    val play = remember(a.request) { FocusRequester() }
    LaunchedEffect(a.request) { runCatching { play.requestFocus() } }
    SideSheet(playLinkQuestion(a.title), PLAY_LINK_WHY, onClose = { DeepLinks.answer(false) }, width = 400.dp) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            PillButton("Cancel", onClick = { DeepLinks.answer(false) })
            PillButton("Play", Modifier.focusRequester(play), primary = true, onClick = { DeepLinks.answer(true) })
        }
    }
}
