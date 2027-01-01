package com.ribin.lumenplay.ui.details

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.playback.PlayableFiles
import com.ribin.lumenplay.ui.components.ButtonIcon
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.VersionChip
import com.ribin.lumenplay.ui.components.drawIcon
import com.ribin.lumenplay.ui.phone.PhoneSheet
import com.ribin.lumenplay.ui.phone.SheetOption
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.SideSheet
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.components.requestWhenAttached
import java.util.Locale

/** What the show page's picker stands for: [shown] = the focused episode's key, else what Play plays. */
internal fun versionEpisode(ui: DetailsUiState, shown: String?): MediaItem? =
    if (!ui.episodeVersions) null else shown?.let { k -> ui.episodes.firstOrNull { it.key == k } } ?: ui.playTarget

/** "VERSION · S1 E3 · 2 AVAILABLE" ("1 FILE" for an episode with one). */
internal fun episodeVersionLabel(ui: DetailsUiState, e: MediaItem): String {
    val n = ui.fileCount(e)
    return listOfNotNull("Version", Format.episodeCode(e), if (n > 1) "$n available" else "1 file").joinToString(" · ").uppercase(Locale.ROOT)
}

/** An episode's entries for the picker (its one file: itself). */
internal fun episodeFiles(ui: DetailsUiState, e: MediaItem): List<MediaItem> = ui.episodeFiles[e.key] ?: listOf(e)

/** An episode card's second line: "S1 · E3 · 52m · 2 versions". */
internal fun episodeSub(ui: DetailsUiState, e: MediaItem): String =
    listOfNotNull(Format.episodeCode(e), Format.runtime(ui.toPlay(e).durationMs ?: e.durationMs), Format.fileCount(ui.fileCount(e))).joinToString(" · ")

/**
 * The show page's version row for one episode. Always one row high, also for an episode with one
 * file (its chip, dimmed and not focusable): moving along the episodes never moves the page.
 */
@Composable
internal fun EpisodeVersions(ui: DetailsUiState, e: MediaItem, onChoose: (MediaItem, Int) -> Unit, modifier: Modifier) {
    val files = episodeFiles(ui, e)
    val labels = remember(files) { PlayableFiles.labels(files) }
    val picked = ui.episodePicks[e.key] ?: 0
    Column(modifier) {
        Txt(episodeVersionLabel(ui, e), LumenType.Label)
        Row(Modifier.padding(top = 8.dp).alpha(if (files.size > 1) 1f else 0.6f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            files.forEachIndexed { i, v ->
                // (by place: the chips stay and only their words change while another episode's come in)
                key(i) { VersionChip(v.server.kind, labels[i].title, labels[i].sub, selected = files.size > 1 && i == picked, enabled = files.size > 1) { onChoose(e, i) } }
            }
        }
    }
}

/** "Choose version…" from an episode card's menu. */
@Composable
internal fun BoxScope.EpisodeVersionSheet(ui: DetailsUiState, e: MediaItem?, touch: Boolean, onClose: () -> Unit, onChoose: (MediaItem, Int) -> Unit) {
    val files = e?.let { episodeFiles(ui, it) }.orEmpty()
    val labels = remember(files) { PlayableFiles.labels(files) }
    val picked = e?.let { ui.episodePicks[it.key] } ?: 0
    val name = e?.let { listOfNotNull(Format.episodeCode(it), it.title.ifBlank { null }).joinToString(" · ") }.orEmpty()
    if (touch) {
        PhoneSheet(e != null, listOf("Version", name).joinToString(" · "), onClose) {
            files.forEachIndexed { i, _ -> SheetOption(labels[i].title, labels[i].sub, selected = i == picked) { onClose(); e?.let { onChoose(it, i) } } }
        }
        return
    }
    e ?: return
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestWhenAttached() }
    SideSheet("Version", name, onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            files.forEachIndexed { i, v ->
                GlassRow(if (i == picked) Modifier.focusRequester(first) else Modifier, selected = i == picked, minHeight = 50.dp, onClick = { onClose(); onChoose(e, i) }) {
                    MarkTile(v.server.kind, size = 26.dp)
                    Column(Modifier.padding(start = 10.dp).weight(1f).align(Alignment.CenterVertically)) {
                        Txt(labels[i].title, SK.Title, maxLines = 1)
                        Txt(labels[i].sub, SK.Summary, maxLines = 1)
                    }
                    if (i == picked) Box(Modifier.align(Alignment.CenterVertically).size(16.dp).background(LumenColors.Accent, CircleShape), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(9.dp)) { drawIcon(ButtonIcon.CHECK, LumenColors.OnLight) }
                    }
                }
            }
        }
    }
}
