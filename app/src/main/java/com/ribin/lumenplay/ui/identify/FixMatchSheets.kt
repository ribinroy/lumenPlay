package com.ribin.lumenplay.ui.identify

import com.ribin.lumenplay.ui.components.NoArtBrush
import androidx.compose.foundation.background
import coil3.request.crossfade
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest as CoilRequest
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.identify.MatchAction
import com.ribin.lumenplay.core.identify.MatchCandidate
import com.ribin.lumenplay.core.identify.MatchOutcome
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.Glyph
import com.ribin.lumenplay.ui.settings.GlyphIcon
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.PillButton
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.SideSheet
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.settings.VSpace
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType

/*
 * Fix Match on TV: the Settings side sheet (right-hand dark glass, focus trapped, Back closes)
 * with glass rows and pill buttons — the same family as the sort / genre pickers and the
 * Settings sheets, so it reads as part of LumenPlay, not a system dialog.
 */

/** Draws [state]'s current step (nothing when closed). Put it last in the screen's root Box. */
@Composable
fun BoxScope.FixMatchSheets(state: FixMatchState) {
    when (val s = state.step) {
        null -> Unit
        is FixMatchState.Step.Identify -> IdentifySheet(s, state)
        is FixMatchState.Step.ConfirmUnmatch -> ConfirmUnmatchSheet(s, state)
        is FixMatchState.Step.Working -> SideSheet(FixMatchState.heading(s.action), FixMatchState.scope(s.targets), state::close, width = SHEET_W) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spinner(size = 14.dp)
                Txt(FixMatchCopy.working(s.action), SK.Body, Modifier.padding(start = 10.dp))
            }
        }
        is FixMatchState.Step.Done -> ResultSheet(s, state)
    }
}

private val SHEET_W = 440.dp

@Composable
private fun BoxScope.IdentifySheet(s: FixMatchState.Step.Identify, state: FixMatchState) {
    var text by remember(s.title) { mutableStateOf(s.query) }
    val field = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val searchButton = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val search = { state.search(text) }
    // results in: focus the best candidate (the field stays one press Up)
    // focusing the field opens the TV keyboard, so it gets focus only when typing is the next
    // step (nothing found); results in → the best candidate (the field stays one press Up)
    LaunchedEffect(s.candidates) {
        val c = s.candidates
        when {
            c == null -> runCatching { searchButton.requestFocus() }
            c.isEmpty() -> runCatching { field.requestFocus() }
            else -> { keyboard?.hide(); runCatching { first.requestFocus() } }
        }
    }
    SideSheet("Identify", FixMatchCopy.identifyLead(s.targets), state::close, width = SHEET_W) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val shape = RoundedCornerShape(10.dp)
            BasicTextField(
                value = text,
                onValueChange = { text = it.take(200) },
                singleLine = true,
                textStyle = LumenType.style(14.sp, FontWeight.SemiBold, LumenColors.Text),
                cursorBrush = SolidColor(LumenColors.Accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { search() }, onDone = { search() }),
                modifier = Modifier
                    .focusRequester(field)
                    .weight(1f)
                    .height(40.dp)
                    .background(Color(0x14FFFFFF), shape)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) Txt(FixMatchCopy.PLACEHOLDER, LumenType.style(14.sp, FontWeight.Medium, Color(0x668A93A6)))
                        inner()
                    }
                },
            )
            PillButton("Search", Modifier.focusRequester(searchButton), onClick = { keyboard?.hide(); search() })
        }
        Txt(FixMatchCopy.HINT, SK.Summary, Modifier.padding(top = 6.dp, start = 2.dp))
        VSpace(12.dp)
        when {
            s.searching -> Row(verticalAlignment = Alignment.CenterVertically) {
                Spinner()
                Txt("Searching…", SK.Body, Modifier.padding(start = 8.dp))
            }
            s.error != null -> Txt(s.error, SK.Body.copy(color = SK.Danger), maxLines = 2)
            s.candidates?.isEmpty() == true -> Txt(FixMatchCopy.NO_RESULTS, SK.Body, maxLines = 2)
        }
        val list = s.candidates.orEmpty()
        if (!s.searching && list.isNotEmpty()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(4.dp)) {
                itemsIndexed(list, key = { i, c -> "$i:${c.ref}" }) { i, c ->
                    CandidateRow(c, if (i == 0) Modifier.focusRequester(first) else Modifier) { state.choose(c) }
                }
            }
        }
    }
}

/** Poster · name (year) · source / ids · two lines of overview. */
@Composable
private fun CandidateRow(c: MatchCandidate, modifier: Modifier, onClick: () -> Unit) {
    GlassRow(modifier, minHeight = 76.dp, onClick = onClick) {
        Poster(c.posterUrl, Modifier.width(44.dp).height(66.dp))
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Txt(FixMatchCopy.nameYear(c), SK.Title, maxLines = 1)
            Txt(FixMatchCopy.source(c), SK.Value.copy(fontSize = 10.sp), Modifier.padding(top = 2.dp), maxLines = 1)
            c.overview?.let { Txt(it, SK.Summary, Modifier.padding(top = 3.dp), maxLines = 2) }
        }
    }
}

/**
 * A candidate's poster, over the cards' gradient for none or one that fails. The URL is the metadata provider's own (TMDb,
 * Plex's metadata CDN — absolute http(s) only, see the core parsers): no server token is
 * involved, so it is loaded as is.
 */
@Composable
internal fun Poster(url: String?, modifier: Modifier) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(6.dp)
    val request = remember(url) { url?.let { CoilRequest.Builder(ctx).data(it).size(180, 270).crossfade(false).build() } }
    Box(modifier.clip(shape).background(LumenColors.CardBase).background(NoArtBrush).border(1.dp, Color(0x14FFFFFF), shape)) {
        if (request != null) AsyncImage(request, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
    }
}

@Composable
private fun BoxScope.ConfirmUnmatchSheet(s: FixMatchState.Step.ConfirmUnmatch, state: FixMatchState) {
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
    SideSheet(FixMatchCopy.unmatchTitle(s.targets), FixMatchCopy.unmatchBody(s.targets), state::close, width = SHEET_W) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            PillButton("Cancel", Modifier.focusRequester(cancel), onClick = state::close)
            // not "primary" (white): on TV that reads as focused, and Cancel is where focus starts
            PillButton("Unmatch", onClick = state::confirmUnmatch)
        }
    }
}

@Composable
private fun BoxScope.ResultSheet(s: FixMatchState.Step.Done, state: FixMatchState) {
    val done = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { done.requestFocus() } }
    SideSheet(FixMatchCopy.doneTitle(s.outcome), s.outcome.summary, state::close, width = SHEET_W) {
        s.outcome.results.forEach { ResultLine(it.server.kind, it.ok, if (it.ok) FixMatchCopy.OK_LINE else it.error.orEmpty()) }
        if (s.outcome.anyOk) Txt(FixMatchCopy.DONE_NOTE, SK.Summary, Modifier.padding(top = 4.dp), maxLines = 3)
        VSpace(14.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PillButton("Done", Modifier.focusRequester(done), primary = true, onClick = state::close)
        }
    }
}

/** One server's (one copy's) result: mark · name · ✓ / ✗, and under it [line] (what was done, or the error). */
@Composable
internal fun ResultLine(kind: ServerKind, ok: Boolean, line: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.Top) {
        MarkTile(kind, size = 28.dp)
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(kind.label(), SK.Title)
                if (ok) GlyphIcon(Glyph.CHECK, LumenColors.On, Modifier.padding(start = 8.dp).size(13.dp))
                else Txt("✗", SK.Title.copy(color = SK.Danger), Modifier.padding(start = 8.dp))
            }
            Txt(line, SK.Summary.copy(color = if (ok) LumenColors.Muted2 else SK.Danger), maxLines = 2)
        }
    }
}

/** Shared copy (TV + phone), so both layouts say exactly the same. */
internal object FixMatchCopy {
    const val PLACEHOLDER = "Title (year)"
    const val HINT = "Title and (year), or paste an IMDb / TMDb id or link."
    const val NO_RESULTS = "No matches. Try another title, or paste an IMDb / TMDb id."
    const val OK_LINE = "Updated"
    const val DONE_NOTE = "Servers update artwork and details in the background — it can take a minute to show."

    fun identifyLead(targets: List<MediaItem>) =
        "Pick the right title. It is applied on ${FixMatchState.scope(targets)}."

    fun nameYear(c: MatchCandidate) = if (c.year != null) "${c.name} (${c.year})" else c.name

    fun source(c: MatchCandidate) = listOfNotNull(c.source, c.ids.imdb, c.ids.tmdb?.let { "TMDb $it" }).joinToString(" · ")

    fun working(action: MatchAction) = when (action) {
        MatchAction.IDENTIFY -> "Applying the match…"
        MatchAction.REFRESH -> "Refreshing metadata…"
        MatchAction.UNMATCH -> "Unmatching…"
    }

    fun unmatchTitle(targets: List<MediaItem>) = "Unmatch “${targets.first().title}”?"

    fun unmatchBody(targets: List<MediaItem>) =
        "${FixMatchState.scope(targets)} will forget what this title is. It shows by its file name until you identify it again."

    fun doneTitle(o: MatchOutcome) = when {
        o.allOk -> "Done"
        o.anyOk -> "Partly done"
        else -> "Couldn't update"
    }
}
