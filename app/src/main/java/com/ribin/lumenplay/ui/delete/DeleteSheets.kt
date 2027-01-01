package com.ribin.lumenplay.ui.delete

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.delete.DeleteCopy
import com.ribin.lumenplay.core.delete.DeletePlanner
import com.ribin.lumenplay.core.delete.DeleteResult
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.settings.GlassRow
import com.ribin.lumenplay.ui.settings.Glyph
import com.ribin.lumenplay.ui.settings.GlyphIcon
import com.ribin.lumenplay.ui.settings.MarkTile
import com.ribin.lumenplay.ui.settings.PillButton
import com.ribin.lumenplay.ui.settings.SK
import com.ribin.lumenplay.ui.settings.SideSheet
import com.ribin.lumenplay.ui.settings.Spinner
import com.ribin.lumenplay.ui.settings.VSpace
import com.ribin.lumenplay.ui.theme.LumenColors

/*
 * Delete on TV: the Settings side sheet (right-hand dark glass, focus trapped, Back closes) with
 * glass rows, check boxes and pill buttons — the Fix Match family. Pick servers (none ticked) →
 * confirm with a held Delete → per-server result.
 */

/** Draws [state]'s current step (nothing when closed). Put it last in the screen's root Box. */
@Composable
fun BoxScope.DeleteSheets(state: DeleteState) {
    when (val s = state.step) {
        null -> Unit
        is DeleteState.Step.Resolving -> SideSheet(DeleteCopyText.HEADING, DeletePlanner.name(s.target), state::close, width = SHEET_W) {
            Working(DeleteCopyText.FINDING)
        }
        is DeleteState.Step.Pick -> PickSheet(s, state)
        is DeleteState.Step.Confirm -> ConfirmSheet(s, state)
        is DeleteState.Step.Working -> SideSheet(DeleteCopyText.HEADING, DeleteCopyText.confirmFrom(s.chosen), state::close, width = SHEET_W) {
            Working(DeleteCopyText.WORKING)
        }
        is DeleteState.Step.Done -> DoneSheet(s, state)
    }
}

private val SHEET_W = 440.dp

@Composable
private fun Working(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spinner(size = 14.dp)
        Txt(text, SK.Body, Modifier.padding(start = 10.dp))
    }
}

@Composable
private fun BoxScope.PickSheet(s: DeleteState.Step.Pick, state: DeleteState) {
    val first = remember { FocusRequester() }
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { if (s.anyDeletable) first.requestFocus() else cancel.requestFocus() } }
    SideSheet(DeleteCopyText.HEADING, DeleteCopyText.pickLead(s.target), state::close, width = SHEET_W) {
        val firstOk = s.copies.indexOfFirst { it.deletable }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(s.copies, key = { _, c -> c.item.key }) { i, c ->
                CopyRow(c, c.item.key in s.ticked, if (i == firstOk) Modifier.focusRequester(first) else Modifier) { state.toggle(c) }
            }
        }
        VSpace(10.dp)
        when {
            !s.anyDeletable -> Txt(DeleteCopyText.NOTHING, SK.Summary, maxLines = 2)
            s.chosen.isEmpty() -> Txt(DeleteCopyText.TICK, SK.Summary)
            else -> Txt(DeleteCopyText.confirmFrom(s.chosen), SK.Summary)
        }
        VSpace(14.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            PillButton("Cancel", Modifier.focusRequester(cancel), onClick = state::close)
            if (s.anyDeletable) PillButton("Continue", Modifier.alpha(if (s.chosen.isEmpty()) 0.45f else 1f), onClick = state::next)
        }
    }
}

/** Check box · server mark · "Plex · 4K HDR10 · MKV · 38.4 GB" · server name / why it can't go. */
@Composable
private fun CopyRow(c: DeleteCopy, ticked: Boolean, modifier: Modifier, onClick: () -> Unit) {
    GlassRow(modifier, enabled = c.deletable, selected = ticked, minHeight = 54.dp, onClick = onClick) {
        Row(Modifier.alpha(if (c.deletable) 1f else 0.45f), verticalAlignment = Alignment.CenterVertically) {
            CheckBox(ticked, c.deletable)
            MarkTile(c.item.server.kind, size = 28.dp, modifier = Modifier.padding(start = 10.dp))
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Txt(DeletePlanner.label(c.item), SK.Title, maxLines = 1)
                val reason = c.reason
                if (reason != null) Txt(DeletePlanner.message(reason, c.item.server.kind), SK.Summary.copy(color = SK.Danger), maxLines = 2)
                else Txt(c.item.server.name, SK.Summary, maxLines = 1)
            }
        }
    }
}

/** A rounded check box: an outline, or the danger colour with a check when ticked. */
@Composable
internal fun CheckBox(ticked: Boolean, enabled: Boolean, size: Dp = 18.dp) {
    val danger = LumenColors.Danger
    Canvas(Modifier.size(size)) {
        val cr = CornerRadius(this.size.width * 0.28f)
        if (ticked) drawRoundRect(danger, cornerRadius = cr)
        else drawRoundRect(if (enabled) Color(0x99FFFFFF) else Color(0x44FFFFFF), cornerRadius = cr, style = Stroke(1.5.dp.toPx()))
        if (ticked) {
            val w = this.size.width
            val stroke = Stroke(w * 0.13f, cap = StrokeCap.Round)
            drawLine(LumenColors.OnLight, Offset(w * 0.26f, w * 0.52f), Offset(w * 0.43f, w * 0.69f), stroke.width, StrokeCap.Round)
            drawLine(LumenColors.OnLight, Offset(w * 0.43f, w * 0.69f), Offset(w * 0.75f, w * 0.33f), stroke.width, StrokeCap.Round)
        }
    }
}

@Composable
private fun BoxScope.ConfirmSheet(s: DeleteState.Step.Confirm, state: DeleteState) {
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
    SideSheet(DeleteCopyText.confirmTitle(s.target), DeleteCopyText.confirmFrom(s.chosen), state::back, width = SHEET_W) {
        s.chosen.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                MarkTile(c.item.server.kind, size = 24.dp)
                Txt(DeletePlanner.label(c.item), SK.Body, Modifier.padding(start = 10.dp), maxLines = 1)
            }
        }
        VSpace(6.dp)
        state.filesNote(s.chosen)?.let { Txt(it, SK.Body, Modifier.padding(bottom = 6.dp), maxLines = 6) }
        Txt(DeleteCopyText.WARNING, SK.Body.copy(color = SK.Danger), maxLines = 3)
        VSpace(16.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            PillButton("Cancel", Modifier.focusRequester(cancel), onClick = state::close)
            HoldToDelete(onConfirmed = state::confirm)
        }
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.CenterEnd) { Txt(DeleteCopyText.HOLD_TV, SK.Summary) }
    }
}

@Composable
private fun BoxScope.DoneSheet(s: DeleteState.Step.Done, state: DeleteState) {
    val done = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { done.requestFocus() } }
    SideSheet(DeleteCopyText.doneTitle(s.outcome), s.outcome.summary, state::close, width = SHEET_W) {
        s.outcome.results.forEach { ResultLine(it) }
        VSpace(14.dp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PillButton("Done", Modifier.focusRequester(done), primary = true, onClick = state::close)
        }
    }
}

/** One copy's result: mark · server · ✓ / ✗, and the error under it. */
@Composable
private fun ResultLine(r: DeleteResult) {
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.Top) {
        MarkTile(r.server.kind, size = 28.dp)
        Column(Modifier.padding(start = 10.dp).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt(r.server.kind.label(), SK.Title)
                if (r.ok) GlyphIcon(Glyph.CHECK, LumenColors.On, Modifier.padding(start = 8.dp).size(13.dp))
                else Txt("✗", SK.Title.copy(color = SK.Danger), Modifier.padding(start = 8.dp))
            }
            Txt(if (r.ok) DeleteCopyText.OK_LINE else r.error.orEmpty(), SK.Summary.copy(color = if (r.ok) LumenColors.Muted2 else SK.Danger), maxLines = 2)
        }
    }
}

