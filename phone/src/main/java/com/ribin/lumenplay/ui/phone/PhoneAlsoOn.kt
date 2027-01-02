package com.ribin.lumenplay.ui.phone

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.core.model.ServerKind
import com.ribin.lumenplay.ui.components.ServerMark
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.LumenColors

/** How much of the "also on <mark> <server>" group fits in the width the row leaves it. */
enum class AlsoOnFit { FULL, SERVER_ONLY, NONE }

/**
 * Never ellipsized: the whole group if it fits, else just the server mark + name, else nothing.
 * Widths in px; [wordsGap] sits between "also on" and the mark, [nameGap] between mark and name.
 */
fun alsoOnFit(available: Int, words: Int, mark: Int, name: Int, wordsGap: Int, nameGap: Int): AlsoOnFit {
    val server = mark + nameGap + name
    return when {
        words + wordsGap + server <= available -> AlsoOnFit.FULL
        server <= available -> AlsoOnFit.SERVER_ONLY
        else -> AlsoOnFit.NONE
    }
}

/**
 * "also on <mark> <server>", measured: each piece at its natural width, then dropped whole
 * ("also on" first, then the rest) when the incoming max width is too small — no "…".
 * Give it the leftover space of its row (e.g. `Modifier.weight(1f, fill = false)`).
 */
@Composable
fun PhoneAlsoOn(other: ServerKind, modifier: Modifier = Modifier, wordsGap: Dp = 6.dp, nameGap: Dp = 6.dp) {
    val style = PT.Small.copy(color = LumenColors.Muted)
    Layout(
        content = {
            Txt("also on", style)
            ServerMark(other, size = 12.dp)
            Txt(other.label(), style)
        },
        modifier = modifier,
    ) { measurables, constraints ->
        val loose = Constraints(maxHeight = constraints.maxHeight)
        val (words, mark, name) = measurables.map { it.measure(loose) }
        val wg = wordsGap.roundToPx()
        val ng = nameGap.roundToPx()
        val available = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val fit = alsoOnFit(available, words.width, mark.width, name.width, wg, ng)
        val shown = when (fit) {
            AlsoOnFit.FULL -> listOf(words, mark, name)
            AlsoOnFit.SERVER_ONLY -> listOf(mark, name)
            AlsoOnFit.NONE -> emptyList()
        }
        val gaps = when (fit) {
            AlsoOnFit.FULL -> listOf(0, wg, ng)
            AlsoOnFit.SERVER_ONLY -> listOf(0, ng)
            AlsoOnFit.NONE -> emptyList()
        }
        val width = (shown.sumOf { it.width } + gaps.sum()).coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = (shown.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var x = 0
            shown.forEachIndexed { i, p ->
                x += gaps[i]
                p.place(x, (height - p.height) / 2)
                x += p.width
            }
        }
    }
}
