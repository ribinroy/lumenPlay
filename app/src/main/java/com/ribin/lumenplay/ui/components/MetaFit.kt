package com.ribin.lumenplay.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One part of a title's meta line; a [soft] part (genre, episode name) gives up its room first. */
data class MetaPart(val text: String, val soft: Boolean = false)

/**
 * Fits a meta line ("2024 · 2h 4m · Drama · PG-13 · ★ 7.4") into the room the progress bar and
 * time left leave it — those are laid out first and never shrink (the web hero's `.parts`
 * flexbox does the same: styles.css `.hero-meta`). A soft part shrinks first (ellipsis) and is
 * dropped, with its dot, below [minPart]; if the line still doesn't fit, it is cut at its end:
 * the part that crosses the edge is ellipsized (or dropped below [minPart]), the rest dropped.
 */
object MetaFit {
    /**
     * Widths for [natural] (each part's own width, its dot excluded); 0 = the part and its dot
     * are not shown. [dot] = one separator with its padding, [budget] = the room for the parts.
     */
    fun fit(natural: List<Int>, soft: List<Boolean>, dot: Int, budget: Int, minPart: Int): List<Int> {
        val out = natural.toMutableList()
        fun total(): Int {
            var sum = 0; var first = true
            out.forEach { w -> if (w > 0) { sum += w + if (first) 0 else dot; first = false } }
            return sum
        }
        if (total() <= budget) return out
        for (i in out.indices) {
            if (!soft.getOrElse(i) { false } || out[i] <= 0) continue
            val over = total() - budget
            if (over <= 0) break
            val w = out[i] - over
            out[i] = if (w >= minPart) w else 0
        }
        if (total() <= budget) return out
        var used = 0; var first = true
        for (i in out.indices) {
            if (out[i] <= 0) continue
            val sep = if (first) 0 else dot
            val room = budget - used - sep
            if (out[i] > room) out[i] = if (room >= minPart) room else 0
            if (out[i] > 0) { used += out[i] + sep; first = false }
        }
        return out
    }
}

/**
 * [parts] on one line, separated by [dot], fitted into the width it is given ([MetaFit]): put it
 * in a Row with `weight(1f, fill = false)` before the progress bar + time left, which the Row
 * measures first, so they always keep their room (phone Home hero).
 */
@Composable
fun FittedMeta(parts: List<MetaPart>, style: TextStyle, dot: String, modifier: Modifier = Modifier, minPart: Dp = 24.dp) {
    Layout(
        content = {
            parts.forEach { Txt(it.text, style) }
            repeat((parts.size - 1).coerceAtLeast(0)) { Txt(dot, style) }
        },
        modifier = modifier,
    ) { ms, c ->
        val n = parts.size
        val natural = ms.take(n).map { it.maxIntrinsicWidth(c.maxHeight) }
        val dotW = ms.getOrNull(n)?.maxIntrinsicWidth(c.maxHeight) ?: 0
        val budget = if (c.hasBoundedWidth) c.maxWidth else natural.sum() + dotW * n
        val widths = MetaFit.fit(natural, parts.map { it.soft }, dotW, budget, minPart.roundToPx())
        val placed = ArrayList<Placeable>()
        var dots = 0
        widths.forEachIndexed { i, w ->
            if (w <= 0) return@forEachIndexed
            if (placed.isNotEmpty()) placed += ms[n + dots++].measure(Constraints(maxWidth = dotW))
            placed += ms[i].measure(Constraints(maxWidth = w))
        }
        val h = placed.maxOfOrNull { it.height } ?: 0
        layout(placed.sumOf { it.width }.coerceAtMost(c.maxWidth), h) {
            var x = 0
            placed.forEach { p -> p.placeRelative(x, (h - p.height) / 2); x += p.width }
        }
    }
}
