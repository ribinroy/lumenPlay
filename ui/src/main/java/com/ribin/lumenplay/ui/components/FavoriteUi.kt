package com.ribin.lumenplay.ui.components

import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.favorites.FavoritesBook
import com.ribin.lumenplay.core.favorites.FavoritesPlan
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.inLibrary
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.ui.theme.LumenColors

/**
 * Favorites as the UI sees them (provided once at the roots from `AppGraph.favorites`):
 * the book, whether any server takes part, and the ♡ toggle (optimistic; [toggle]'s callback
 * gets the short notice when a server refused).
 */
@Immutable
class FavoritesUi(
    val book: FavoritesBook,
    val active: Boolean,
    val toggle: (MergedTitle, Boolean, (String) -> Unit) -> Unit,
    /** The taking-part servers by kind ("Plex + Jellyfin"), for the empty Favorites summary. */
    val servers: String = "",
) {
    /** The card badge: a favorite on any participating server. */
    fun isFavorite(item: MediaItem): Boolean = active && book.isFavorite(item)

    fun isFavorite(t: MergedTitle): Boolean = active && book.isFavorite(t)

    /** The card menu / Details ♡ for [t]: null = none (favorites off, not a movie / show, not in a library). */
    fun state(t: MergedTitle?): Boolean? {
        val item = t?.primary ?: return null
        if (!active || !FavoritesPlan.favoritable(item.type) || !item.inLibrary) return null
        return book.isFavorite(t)
    }

    companion object {
        val OFF = FavoritesUi(FavoritesBook.EMPTY, false, { _, _, _ -> })
    }
}

val LocalFavorites = compositionLocalOf { FavoritesUi.OFF }

/** [FavoritesUi] from the app's favorites store (provide it once, at a root). */
@Composable
fun rememberFavoritesUi(favorites: com.ribin.lumenplay.data.Favorites): FavoritesUi {
    val book by favorites.book.collectAsState()
    val active by favorites.active.collectAsState()
    val keys by favorites.participatingKeys.collectAsState()
    return remember(book, active, keys) {
        val servers = ServerKind.entries.filter { k -> keys.any { it.startsWith("$k:") } }.joinToString(" + ") { it.label() }
        FavoritesUi(book, active, favorites::toggle, servers)
    }
}

/** The Material "favorite" heart in a 24-unit box (the web draws the same path). */
private val HEART = PathParser().parsePathString(
    "M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09" +
        "C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z",
).toPath()

/** The heart scaled to this draw area: [filled] in [fill], else an outline in [line]. */
fun DrawScope.drawHeart(filled: Boolean, line: Color, fill: Color = LumenColors.Favorite) {
    val s = size.width / 24f
    scale(s, s, pivot = androidx.compose.ui.geometry.Offset.Zero) {
        if (filled) drawPath(HEART, fill)
        else drawPath(HEART, line, style = Stroke(width = 2.2f, join = StrokeJoin.Round))
    }
}

/** The card's favorite badge: the watched badge's dark square with a filled heart (in the card's top right corner, [CardCorner]). */
@Composable
fun FavoriteBadge(modifier: Modifier = Modifier, size: Dp = 13.dp) {
    val shape = RoundedCornerShape(size * 0.3f)
    Box(
        modifier.size(size)
            .background(Color(0xFF0A0C12), shape)
            .border(0.5.dp, Color(0x2EFFFFFF), shape)
            .drawWithCache {
                val inset = this.size.width * 0.2f
                onDrawBehind {
                    inset(inset) { drawHeart(true, LumenColors.Favorite) }
                }
            },
    )
}
