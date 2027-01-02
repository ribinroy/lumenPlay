package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.player.ShelfUi
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import java.util.Locale

/** Phone card size in the player's episode shelf (the web's mobile shelf: 160 × 90). */
private val CardW = 160.dp
private val CardH = 90.dp
private val LabelStyle = LumenType.style(10.sp, FontWeight.Bold, LumenColors.Muted.copy(alpha = 0.7f), letterSpacing = 1.2.sp)

/**
 * The player's episode shelf on phones (inside the control panel, under the chips): the TV's
 * shelf ([com.ribin.lumenplay.ui.player.EpisodeShelfTv]) as a row the finger scrolls — all the
 * show's episodes, opened on the playing one ("PLAYING", at the left edge; the earlier ones to
 * its left), season labels where a season starts. A tap plays.
 */
@Composable
fun PhoneShelfRow(shelf: ShelfUi, playingMs: Long, onPick: (Int) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 12.dp).height(18.dp + CardH + 4.dp)) {
        when {
            shelf.cards.size <= 1 && shelf.loading -> Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(4) { SkeletonBlock(Modifier.size(CardW, CardH), radius = 14.dp) }
            }
            shelf.cards.size <= 1 && shelf.failed -> Txt("Couldn't load the episodes", LumenType.style(12.sp, FontWeight.SemiBold, LumenColors.Muted), Modifier.padding(top = 40.dp))
            else -> {
                // the playing card's bar shows where playback is (taken when the row appears)
                val cur = shelf.cards[shelf.playing.coerceIn(0, shelf.cards.lastIndex)]
                val playing = remember(cur) { cur.copy(resumePositionMs = playingMs.takeIf { it > 0L } ?: cur.resumePositionMs) }
                // opens on the playing card (and moves there once the full row loads)
                val list = rememberLazyListState(initialFirstVisibleItemIndex = shelf.playing)
                LaunchedEffect(shelf.playing, shelf.cards.size) { list.scrollToItem(shelf.playing) }
                LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(end = 12.dp)) {
                    itemsIndexed(shelf.cards, key = { _, e -> e.key }) { i, e0 ->
                        val e = if (i == shelf.playing) playing else e0
                        Column {
                            Txt(shelf.labels.getOrNull(i)?.uppercase(Locale.ROOT) ?: "", LabelStyle, Modifier.height(18.dp))
                            PhoneCard(
                                MergedTitle(e), CardStyle.LANDSCAPE, CardW, CardH, onClick = { onPick(i) },
                                label = e.title.ifBlank { Format.episodeCode(e) ?: "" },
                                subLabel = listOfNotNull(Format.episodeCode(e), Format.runtime(e.durationMs)).joinToString(" · "),
                                tag = if (i == shelf.playing) "PLAYING" else null, showBadge = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Swipe up on the control panel opens the shelf, down closes it (only when there is one). */
fun Modifier.shelfSwipe(enabled: Boolean, onOpen: () -> Unit, onClose: () -> Unit): Modifier =
    if (!enabled) this else composed {
        // (the chrome recomposes with the position: the detector keeps running, reading the latest callbacks)
        val open by rememberUpdatedState(onOpen)
        val close by rememberUpdatedState(onClose)
        pointerInput(Unit) {
            var dy = 0f
            val threshold = 32.dp.toPx()
            detectVerticalDragGestures(
                onDragStart = { dy = 0f },
                onDragEnd = { if (dy < -threshold) open() else if (dy > threshold) close() },
                onVerticalDrag = { ch, d -> ch.consume(); dy += d },
            )
        }
    }
