package com.ribin.lumenplay.ui.music

import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.music.Artist
import com.ribin.lumenplay.core.music.MusicHits
import com.ribin.lumenplay.core.music.MusicItem
import com.ribin.lumenplay.core.music.Track
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.phone.PT

/** Music in the Search page: a row of covers, or songs standing under each other in columns. */
internal sealed interface Tunes {
    val id: String
    val title: String
    val keys: List<String>
    class Covers(override val id: String, override val title: String, val items: List<MusicItem>) : Tunes { override val keys = items.map { "$id-${it.refs[0].key}" } }
    class Songs(override val id: String, override val title: String, val songs: List<Track>) : Tunes { override val keys = songs.indices.map { "$id-$it" } }

    companion object {
        /** Songs to a column. */
        const val HIGH = 4

        fun of(m: MusicHits): List<Tunes> = listOfNotNull(
            m.artists.takeIf { it.isNotEmpty() }?.let { Covers("artists", "Artists", it) },
            m.albums.takeIf { it.isNotEmpty() }?.let { Covers("albums", "Albums", it) },
            m.songs.takeIf { it.isNotEmpty() }?.let { Songs("songs", "Songs", it) },
            m.playlists.takeIf { it.isNotEmpty() }?.let { Covers("playlists", "Playlists", it) },
        )
    }
}

/** The row's height on a TV, heading and all. */
internal val Tunes.pitch: Dp get() = when (this) {
    is Tunes.Songs -> 27.dp + 36.dp * minOf(Tunes.HIGH, songs.size) + 20.dp
    is Tunes.Covers -> if (items[0] is Artist) 149.dp else 179.dp
}

/** [used]: it led somewhere, so the query is worth remembering. */
@Composable
internal fun TunesRow(ui: MusicUi, row: Tunes, page: PageFocus, edge: Dp, modifier: Modifier = Modifier, used: () -> Unit) {
    val phone = ui.phone
    when (row) {
        is Tunes.Covers -> {
            val round = row.items[0] is Artist
            CoverRail(ui, page, row.id, row.items, edge, modifier, if (phone) (if (round) 92.dp else 124.dp) else if (round) 80.dp else 98.dp) { used(); ui.open(it) }
        }
        is Tunes.Songs -> {
            fun play(i: Int) { used(); ui.player.play(row.songs, i, false) }
            if (phone) Column(modifier.padding(start = edge - 4.dp, end = (edge - 10.dp).coerceAtLeast(0.dp))) {
                row.songs.take(8).forEachIndexed { i, t -> SongRow(ui, t, "${i + 1}", page, row.keys[i], art = true) { play(i) } }
            } else CompositionLocalProvider(LocalBringIntoViewSpec provides RailScroll) {
                LazyRow(modifier.fillMaxWidth(), rememberLazyListState(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(row.songs.chunked(Tunes.HIGH), key = { i, _ -> i }) { c, col ->
                        Column(Modifier.width(286.dp).comesIn(c, true), Arrangement.spacedBy(2.dp)) {
                            col.forEachIndexed { k, t -> (c * Tunes.HIGH + k).let { i -> SongRow(ui, t, "${i + 1}", page, row.keys[i], art = true) { play(i) } } }
                        }
                    }
                }
            }
        }
    }
}

/** A phone's row with its heading. */
@Composable
internal fun PhoneTunes(ui: MusicUi, row: Tunes, page: PageFocus, edge: Dp, used: () -> Unit) {
    Column(Modifier.padding(top = 18.dp)) {
        Txt(row.title, PT.RowHead, Modifier.padding(start = edge, bottom = 8.dp))
        TunesRow(ui, row, page, edge, used = used)
    }
}
