package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.core.identify.MatchCandidate
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.ui.components.CardMenuRules
import com.ribin.lumenplay.ui.components.MenuEntry
import com.ribin.lumenplay.ui.components.MenuId
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.identify.FixMatchCopy
import com.ribin.lumenplay.ui.identify.FixMatchState
import com.ribin.lumenplay.ui.identify.FixMatchState.Step
import com.ribin.lumenplay.ui.identify.Poster
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors

/*
 * Fix Match on phones: the phone bottom sheets (the web phone mode's `.sheet-panel`) with the
 * same steps and copy as the TV side sheets (FixMatchSheets) — search, candidates, confirm,
 * per-server result.
 */

/** Draws [state]'s steps as phone sheets. Put it last in the screen's root Box. */
@Composable
fun PhoneFixMatch(state: FixMatchState) {
    val step = state.step
    // each sheet keeps drawing its last step while it slides away
    val identify = latest(step as? Step.Identify)
    val confirm = latest(step as? Step.ConfirmUnmatch)
    val working = latest(step as? Step.Working)
    val done = latest(step as? Step.Done)

    PhoneSheet(step is Step.Identify, "Identify", state::close) { identify?.let { IdentifyBody(it, state) } }
    PhoneSheet(step is Step.ConfirmUnmatch, confirm?.let { FixMatchCopy.unmatchTitle(it.targets) }.orEmpty(), state::close) {
        confirm?.let {
            Txt(FixMatchCopy.unmatchBody(it.targets), PT.Body, maxLines = 4)
            Row(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillBtn("Cancel", Modifier.weight(1f), onClick = state::close)
                PillBtn("Unmatch", Modifier.weight(1f), primary = true, onClick = state::confirmUnmatch)
            }
        }
    }
    PhoneSheet(step is Step.Working, working?.let { FixMatchState.heading(it.action) }.orEmpty(), state::close) {
        working?.let {
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Spinner(size = 18.dp)
                Txt(FixMatchCopy.working(it.action), PT.Body, Modifier.padding(start = 12.dp))
            }
        }
    }
    PhoneSheet(step is Step.Done, done?.let { FixMatchCopy.doneTitle(it.outcome) }.orEmpty(), state::close) {
        done?.let { d ->
            Txt(d.outcome.summary, PT.Body.copy(color = LumenColors.Text2), Modifier.padding(bottom = 12.dp))
            d.outcome.results.forEach { PhoneResultLine(it.server.kind, it.ok, if (it.ok) FixMatchCopy.OK_LINE else it.error.orEmpty()) }
            if (d.outcome.anyOk) Txt(FixMatchCopy.DONE_NOTE, PT.Small, Modifier.padding(top = 4.dp), maxLines = 3)
            PillBtn("Done", Modifier.fillMaxWidth().padding(top = 18.dp), primary = true, onClick = state::close)
        }
    }
}

@Composable
private fun IdentifyBody(s: Step.Identify, state: FixMatchState) {
    var text by remember(s.title) { mutableStateOf(s.query) }
    Txt(FixMatchCopy.identifyLead(s.targets), PT.Body, maxLines = 2)
    PhoneField("Search", text, { text = it.take(200) }, FixMatchCopy.PLACEHOLDER, ime = ImeAction.Search, onIme = { state.search(text) })
    Txt(FixMatchCopy.HINT, PT.Small, Modifier.padding(top = 8.dp, start = 6.dp), maxLines = 2)
    when {
        s.searching -> Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Spinner(size = 16.dp)
            Txt("Searching…", PT.Body, Modifier.padding(start = 10.dp))
        }
        s.error != null -> SheetError(s.error)
        s.candidates?.isEmpty() == true -> Txt(FixMatchCopy.NO_RESULTS, PT.Body, Modifier.padding(top = 16.dp), maxLines = 2)
        else -> s.candidates.orEmpty().forEach { c -> CandidateRow(c) { state.choose(c) } }
    }
}

/** The TV candidate row at touch size: poster · name (year) · source · overview. */
@Composable
private fun CandidateRow(c: MatchCandidate, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 10.dp).fillMaxWidth().press(0.98f, onClick = onClick)
            .glass(14.dp, base = LumenColors.Glass).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Poster(c.posterUrl, Modifier.width(52.dp).height(78.dp))
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Txt(FixMatchCopy.nameYear(c), PT.Button.copy(color = LumenColors.Text), maxLines = 1)
            Txt(FixMatchCopy.source(c), PT.Small.copy(color = LumenColors.Accent), Modifier.padding(top = 2.dp), maxLines = 1)
            c.overview?.let { Txt(it, PT.Small, Modifier.padding(top = 4.dp), maxLines = 2) }
        }
    }
}

/** The TV sheets' result line at touch size (Fix Match, Delete). */
@Composable
internal fun PhoneResultLine(kind: ServerKind, ok: Boolean, line: String) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.Top) {
        MarkTile(kind, size = 32.dp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(kind.label(), PT.Button.copy(color = LumenColors.Text))
                if (ok) GlyphIcon(Glyph.CHECK, LumenColors.On, Modifier.padding(start = 8.dp), size = 16.dp)
                else GlyphIcon(Glyph.CLOSE, LumenColors.Danger, Modifier.padding(start = 8.dp), size = 14.dp)
            }
            Txt(line, PT.Small.copy(color = if (ok) LumenColors.Muted2 else LumenColors.Danger), maxLines = 2)
        }
    }
}

/** [v], or the last non-null value it had (a closing sheet keeps its content). Not state: [v] drives recomposition. */
@Composable
internal fun <T : Any> latest(v: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (v != null) last[0] = v
    @Suppress("UNCHECKED_CAST")
    return last[0] as T?
}

/** The "More" sheet on phone Details: the same entries as the TV menu (Fix Match, Delete…). */
@Composable
fun PhoneMoreSheet(visible: Boolean, onDismiss: () -> Unit, entries: List<MenuEntry> = CardMenuRules.FIX_MATCH, onPick: (MenuId) -> Unit) {
    val shown = latest(entries.takeIf { visible })
    PhoneSheet(visible, "More", onDismiss) {
        shown.orEmpty().forEach { e -> SheetOption(e.label, selected = false) { onPick(e.id) } }
    }
}
