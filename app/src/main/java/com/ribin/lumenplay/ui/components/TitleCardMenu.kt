package com.ribin.lumenplay.ui.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.ui.delete.DeleteState
import com.ribin.lumenplay.ui.identify.FixMatchState

/**
 * The long-press menu of a title's card (Home, the grids, Search, "More like this"): the entries
 * ([CardMenuRules]) and what each one does; a screen only says how it plays, opens and marks.
 * (Phones: PhoneCardMenu. Details' own episode cards have their own: a version, no Details.)
 */
@Composable
internal fun BoxScope.TitleCardMenu(
    t: MergedTitle,
    place: MenuPlace,
    canWrite: Boolean,
    fix: FixMatchState,
    del: DeleteState,
    favs: FavoritesUi,
    onPlay: (MediaItem, Long) -> Unit,
    /** The copy Play / Play from start take ([com.ribin.lumenplay.data.VersionChoices.cardCopy]). */
    playCopy: () -> MediaItem,
    onOpen: () -> Unit,
    onWatched: (MediaItem, Boolean) -> Unit,
    onNotice: (String) -> Unit,
    onDismiss: () -> Unit,
    /** A Fix Match / Delete sheet is about to open from here. */
    onSheet: () -> Unit = {},
) {
    val item = t.primary
    val entries = CardMenuRules.entries(item, place, canWrite, canFix = fix.canFix(t), canDelete = del.canDelete(t), favorite = favs.state(t))
    val options = menuOptions(entries) { id ->
        onDismiss()
        when (id) {
            MenuId.RESUME -> onPlay(item, item.resumePositionMs)
            MenuId.PLAY, MenuId.START -> onPlay(playCopy(), 0L)
            MenuId.VERSION -> Unit // (Details' episode cards only)
            MenuId.DETAILS, MenuId.OPEN -> onOpen()
            MenuId.WATCHED, MenuId.UNWATCHED -> onWatched(item, id == MenuId.WATCHED)
            MenuId.IDENTIFY, MenuId.REFRESH, MenuId.UNMATCH -> id.matchAction?.let { onSheet(); fix.start(it, t) }
            MenuId.FAVORITE, MenuId.UNFAVORITE -> favs.toggle(t, id == MenuId.FAVORITE, onNotice)
            MenuId.DELETE, MenuId.DELETE_SEASON -> { onSheet(); del.start(t) }
        }
    }
    CardMenu(t, options, onDismiss = onDismiss)
}
