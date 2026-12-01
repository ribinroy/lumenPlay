package com.ribin.lumenplay.ui.nav

import androidx.compose.runtime.Composable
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
 */
@Composable
fun ConsumeDeepLinks(nav: NavController, serverKeys: Set<String>) {
    val link by DeepLinks.pending.collectAsState()
    LaunchedEffect(link, serverKeys) {
        val r = link ?: return@LaunchedEffect
        DeepLinks.consume()
        val target = DeepLinkTarget.of(r, serverKeys) ?: return@LaunchedEffect
        nav.navigate(target.route()) { popUpTo(0) { inclusive = true } }
    }
}
