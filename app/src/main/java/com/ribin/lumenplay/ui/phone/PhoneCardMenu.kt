package com.ribin.lumenplay.ui.phone

import com.ribin.lumenplay.ui.components.LocalFavorites
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.LumenPlayApp
import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.MenuPlace
import com.ribin.lumenplay.ui.components.SourceBadge
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.rememberNotice
import com.ribin.lumenplay.ui.delete.rememberDelete
import com.ribin.lumenplay.ui.identify.rememberFixMatch
import com.ribin.lumenplay.ui.nav.Routes
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.core.requests.fromRequests
import com.ribin.lumenplay.ui.theme.Motion

/*
 * The card menu on phones: a long-press on a card (haptic tick) opens a phone bottom sheet with
 * the same entries as the TV card menu (CardMenuRules — so a rule change applies to both), and
 * Identify / Refresh / Unmatch run the shared Fix Match flow (every server that has the title)
 * as phone sheets.
 */

/** What a picked card-menu entry does, before the screen runs it (pure: unit-tested). */
sealed interface CardMenuAction {
    data class Play(val item: MediaItem, val positionMs: Long) : CardMenuAction
    data object Open : CardMenuAction
    /** Choose version… (Details' episode cards). */
    data object Version : CardMenuAction
    data class SetWatched(val item: MediaItem, val played: Boolean) : CardMenuAction
    /** ♡ on / off (every participating server that has the title). */
    data class SetFavorite(val on: Boolean) : CardMenuAction
    data class Fix(val action: MatchAction) : CardMenuAction
    /** Delete… / Delete season…: the shared delete flow (pick servers → hold to delete). */
    data object Delete : CardMenuAction

    companion object {
        /** [id] picked on [item]'s card menu → the action (the TV screens' `when`, in one place). */
        fun of(id: MenuId, item: MediaItem): CardMenuAction = when (id) {
            MenuId.RESUME -> Play(item, item.resumePositionMs)
            MenuId.PLAY, MenuId.START -> Play(item, 0L)
            MenuId.DETAILS, MenuId.OPEN -> Open
            MenuId.VERSION -> Version
            MenuId.WATCHED -> SetWatched(item, true)
            MenuId.UNWATCHED -> SetWatched(item, false)
            MenuId.FAVORITE -> SetFavorite(true)
            MenuId.UNFAVORITE -> SetFavorite(false)
            MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH -> Fix(requireNotNull(id.matchAction))
            MenuId.DELETE, MenuId.DELETE_SEASON -> Delete
        }
    }
}

/** Which card's menu is open on a screen. */
@Stable
class PhoneCardMenuState {
    var title: MergedTitle? by mutableStateOf(null)
        private set

    /** The latest title shown — the sheet keeps drawing it while it slides away. */
    var shown: MergedTitle? by mutableStateOf(null)
        private set

    fun open(t: MergedTitle) { shown = t; title = t }
    fun close() { title = null }
}

@Composable
fun rememberPhoneCardMenu(): PhoneCardMenuState = remember { PhoneCardMenuState() }

/**
 * The card-menu sheet + the Fix Match sheets + a write-failed notice for one screen. Put it last
 * in the screen's root Box (inside its backdrop provider, as the other phone sheets).
 * [onPlay] plays an item from a position; [onOpen] opens the title's Details.
 */
@Composable
fun BoxScope.PhoneCardMenu(
    state: PhoneCardMenuState,
    place: MenuPlace,
    onPlay: (MediaItem, Long) -> Unit,
    onOpen: (MergedTitle) -> Unit,
    /** Details' episode cards: how many files an episode has, and its version sheet. */
    versions: (MediaItem) -> Int = { 1 },
    onVersions: (MediaItem) -> Unit = {},
    /** What Delete… deletes for a card's item (an episode's chosen file's entry). */
    deletes: (MediaItem) -> MediaItem = { it },
) {
    val graph = (LocalContext.current.applicationContext as LumenPlayApp).graph
    val servers by graph.serverStore.servers.collectAsState(initial = null)
    val writable = remember(servers) { servers?.writable.orEmpty().map(Routes::serverKey).toSet() }
    val fix = rememberFixMatch()
    val del = rememberDelete()
    var notice by rememberNotice()
    val favs = LocalFavorites.current

    val t = state.shown
    val fav = favs.state(t)
    val files = t?.let { versions(it.primary) } ?: 1
    val entries = remember(t, files, place, writable, t?.let(fix::canFix), t?.let(del::canDelete), fav) {
        t?.let { CardMenuRules.entries(it.primary, place, Routes.serverKey(it.primary.server) in writable, canFix = fix.canFix(it), canDelete = del.canDelete(it), favorite = fav, versions = files) }.orEmpty()
    }
    PhoneSheet(state.title != null, t?.let { Format.cardTitle(it.primary) }.orEmpty(), state::close) {
        t?.let { title ->
            // the TV menu's heading: source mark · second line (the sheet's title is the card title)
            Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!title.primary.fromRequests) { SourceBadge(title.primary.server.kind, size = 18.dp); Spacer(Modifier.width(9.dp)) }
                Format.cardSub(title.primary, long = true)?.let { Txt(it, PT.HeroMeta, maxLines = 1) }
            }
            entries.forEach { e ->
                SheetOption(e.label, e.hint, selected = false) {
                    if (!e.enabled) return@SheetOption
                    state.close()
                    when (val a = CardMenuAction.of(e.id, title.primary)) {
                        is CardMenuAction.Play -> onPlay(if (a.positionMs > 0L || e.id == MenuId.RESUME) a.item else graph.versionChoices.cardCopy(title), a.positionMs)
                        CardMenuAction.Open -> onOpen(title)
                        CardMenuAction.Version -> onVersions(title.primary)
                        is CardMenuAction.SetWatched ->
                            graph.watched.request(a.item, a.played) { notice = CardMenuRules.WRITE_FAILED }
                        is CardMenuAction.SetFavorite -> favs.toggle(title, a.on) { notice = it }
                        is CardMenuAction.Fix -> fix.start(a.action, title)
                        CardMenuAction.Delete -> del.start(deletes(title.primary), title.versions.filter { it.type == title.primary.type })
                    }
                }
            }
        }
    }
    PhoneFixMatch(fix)
    PhoneDelete(del)

    // a write the server refused (Home's notice, above the tab bar)
    PhoneNotice(notice)
}

/** A short notice (a write a server refused), bottom centre above the tab bar. */
@Composable
fun BoxScope.PhoneNotice(notice: String?) {
    AnimatedVisibility(
        notice != null,
        Modifier.align(Alignment.BottomCenter).padding(bottom = LocalTabBarSpace.current + 18.dp),
        enter = fadeIn(tween(Motion.T_FADE)), exit = fadeOut(tween(Motion.T_FADE)),
    ) {
        val last = remember { arrayOf("") }
        notice?.let { last[0] = it }
        Box(Modifier.glass(16.dp, base = LumenColors.Glass).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Txt(last[0], PT.Body.copy(color = LumenColors.Text))
        }
    }
}