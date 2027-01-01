package com.ribin.lumenplay.ui.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.delete.DeleteCopy
import com.ribin.lumenplay.core.delete.DeletePlanner
import com.ribin.lumenplay.core.delete.DeleteResult
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.delete.CheckBox
import com.ribin.lumenplay.ui.delete.DeleteCopyText
import com.ribin.lumenplay.ui.delete.DeleteState
import com.ribin.lumenplay.ui.delete.DeleteState.Step
import com.ribin.lumenplay.ui.delete.HoldToDelete
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.theme.LumenColors

/*
 * Delete on phones: the phone bottom sheets with the same steps and copy as the TV side sheets
 * (DeleteSheets) — pick servers (tap to tick; none ticked), confirm with a press-and-hold
 * Delete, per-server result.
 */

/** Draws [state]'s steps as phone sheets. Put it last in the screen's root Box. */
@Composable
fun PhoneDelete(state: DeleteState) {
    val step = state.step
    val resolving = latestOf(step as? Step.Resolving)
    val pick = latestOf(step as? Step.Pick)
    val confirm = latestOf(step as? Step.Confirm)
    val working = latestOf(step as? Step.Working)
    val done = latestOf(step as? Step.Done)

    PhoneSheet(step is Step.Resolving, DeleteCopyText.HEADING, state::close) {
        resolving?.let { Busy(DeleteCopyText.FINDING) }
    }
    PhoneSheet(step is Step.Pick, DeleteCopyText.HEADING, state::close) {
        pick?.let { s ->
            Txt(DeleteCopyText.pickLead(s.target), PT.Body, maxLines = 3)
            s.copies.forEach { c -> CopyRow(c, c.item.key in s.ticked) { state.toggle(c) } }
            Txt(
                when {
                    !s.anyDeletable -> DeleteCopyText.NOTHING
                    s.chosen.isEmpty() -> DeleteCopyText.TICK
                    else -> DeleteCopyText.confirmFrom(s.chosen)
                },
                PT.Small, Modifier.padding(top = 12.dp, start = 4.dp), maxLines = 2,
            )
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillBtn("Cancel", Modifier.weight(1f), onClick = state::close)
                if (s.anyDeletable) PillBtn("Continue", Modifier.weight(1f), primary = true, enabled = s.chosen.isNotEmpty(), onClick = state::next)
            }
        }
    }
    PhoneSheet(step is Step.Confirm, confirm?.let { DeleteCopyText.confirmTitle(it.target) }.orEmpty(), state::back) {
        confirm?.let { s ->
            Txt(DeleteCopyText.confirmFrom(s.chosen), PT.Body.copy(color = LumenColors.Text2), maxLines = 2)
            s.chosen.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    MarkTile(c.item.server.kind, size = 26.dp)
                    Txt(DeletePlanner.label(c.item), PT.Body.copy(color = LumenColors.Text), Modifier.padding(start = 10.dp), maxLines = 1)
                }
            }
            state.filesNote(s.chosen)?.let { Txt(it, PT.Body, Modifier.padding(top = 14.dp), maxLines = 6) }
            Txt(DeleteCopyText.WARNING, PT.Body.copy(color = LumenColors.Danger), Modifier.padding(top = 14.dp), maxLines = 3)
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PillBtn("Cancel", Modifier.weight(1f), onClick = state::close)
                HoldToDelete(Modifier.weight(1f), height = TvScale.dp(38f), radius = TvScale.dp(10f), fontSize = PT.Button.fontSize, onConfirmed = state::confirm)
            }
            Txt(DeleteCopyText.HOLD_TOUCH, PT.Small, Modifier.padding(top = 10.dp, start = 4.dp))
        }
    }
    PhoneSheet(step is Step.Working, DeleteCopyText.HEADING, state::close) {
        working?.let { Busy(DeleteCopyText.WORKING) }
    }
    PhoneSheet(step is Step.Done, done?.let { DeleteCopyText.doneTitle(it.outcome) }.orEmpty(), state::close) {
        done?.let { d ->
            Txt(d.outcome.summary, PT.Body.copy(color = LumenColors.Text2), Modifier.padding(bottom = 12.dp))
            d.outcome.results.forEach { ResultLine(it) }
            PillBtn("Done", Modifier.fillMaxWidth().padding(top = 18.dp), primary = true, onClick = state::close)
        }
    }
}

@Composable
private fun Busy(text: String) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Spinner(size = 18.dp)
        Txt(text, PT.Body, Modifier.padding(start = 12.dp))
    }
}

/** Tap to tick: check box · mark · "Plex · 4K HDR10 · MKV · 38.4 GB" · server / reason. */
@Composable
private fun CopyRow(c: DeleteCopy, ticked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.padding(top = 10.dp).fillMaxWidth().press(0.98f, enabled = c.deletable, onClick = onClick)
            .glass(14.dp, base = if (ticked) LumenColors.Danger.copy(alpha = 0.10f) else LumenColors.Glass)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .alpha(if (c.deletable) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckBox(ticked, c.deletable, size = 20.dp)
        MarkTile(c.item.server.kind, size = 30.dp, modifier = Modifier.padding(start = 12.dp))
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Txt(DeletePlanner.label(c.item), PT.Button.copy(color = LumenColors.Text), maxLines = 1)
            val reason = c.reason
            if (reason != null) Txt(DeletePlanner.message(reason, c.item.server.kind), PT.Small.copy(color = LumenColors.Danger), Modifier.padding(top = 2.dp), maxLines = 2)
            else Txt(c.item.server.name, PT.Small, Modifier.padding(top = 2.dp), maxLines = 1)
        }
    }
}

@Composable
private fun ResultLine(r: DeleteResult) {
    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.Top) {
        MarkTile(r.server.kind, size = 32.dp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(r.server.kind.label(), PT.Button.copy(color = LumenColors.Text))
                if (r.ok) GlyphIcon(Glyph.CHECK, LumenColors.On, Modifier.padding(start = 8.dp), size = 16.dp)
                else GlyphIcon(Glyph.CLOSE, LumenColors.Danger, Modifier.padding(start = 8.dp), size = 14.dp)
            }
            Txt(if (r.ok) DeleteCopyText.OK_LINE else r.error.orEmpty(), PT.Small.copy(color = if (r.ok) LumenColors.Muted2 else LumenColors.Danger), maxLines = 2)
        }
    }
}

/** [v], or the last non-null value it had (a closing sheet keeps its content). */
@Composable
private fun <T : Any> latestOf(v: T?): T? {
    val last = remember { arrayOfNulls<Any>(1) }
    if (v != null) last[0] = v
    @Suppress("UNCHECKED_CAST")
    return last[0] as T?
}
