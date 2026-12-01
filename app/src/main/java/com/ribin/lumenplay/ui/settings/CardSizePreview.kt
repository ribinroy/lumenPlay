package com.ribin.lumenplay.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.HomeRowKind
import com.ribin.lumenplay.core.library.HomeSnapshot
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.prefs.AppSettings
import com.ribin.lumenplay.core.prefs.CardArt
import com.ribin.lumenplay.ui.components.Format
import com.ribin.lumenplay.ui.components.HEADING_GAP
import com.ribin.lumenplay.ui.components.PosterCard
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.components.cardHeight
import com.ribin.lumenplay.ui.components.styleAspect
import com.ribin.lumenplay.ui.theme.LocalAppSettings
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import kotlinx.coroutines.delay

/**
 * Widest stage: what stays visible beside the Card size picker (the pane starts at x = 252 and
 * the narrow previewing sheet at x = 760), so the preview never jumps when the picker opens.
 */
private val STAGE_W = 500.dp
private val PAD_X = 16.dp
private val GAP = 12.dp
private val HEADING_H = 26.dp
private const val MAX_CARDS = 6

/** One card of the preview: a real Home title in the style Home would show it. */
private class StageCard(val title: MergedTitle, val style: CardStyle)

/**
 * Settings → Display → Card size preview: a mini Home row (heading, a Continue Watching thumb,
 * then library cards) drawn with the real PosterCard at the TRUE size of the highlighted card
 * size — every decoration your current settings show (source marks, watched ticks, unwatched
 * counts, NEW, progress, titles, artwork type, spoiler blur), the first card in the focused
 * look (1.1× + rim). Only as many cards as fit are shown, none cropped; if even the first two
 * wouldn't fit, the whole stage scales down uniformly and says so. Opens under the row while
 * the row or its picker has focus; Lightweight mode switches every animation off.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardSizePreview(vm: SettingsViewModel) {
    val settings by vm.settings.collectAsState()
    val active = vm.cardSizeRowFocused.value || vm.cardSizeHighlight.value != null
    val size = vm.cardSizeHighlight.value ?: settings.display.cardSize
    val lightweight = LocalLightweight.current
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(active, size) {
        if (!active) return@LaunchedEffect
        delay(if (lightweight) 30 else 260) // after the stage has opened / resized
        runCatching { bring.bringIntoView() }
    }
    AnimatedVisibility(
        visible = active,
        enter = if (lightweight) EnterTransition.None else fadeIn(tween(Motion.T_UI)) + expandVertically(tween(240, easing = Motion.EaseOut)),
        exit = if (lightweight) ExitTransition.None else fadeOut(tween(Motion.T_FAST)) + shrinkVertically(tween(Motion.T_UI)),
    ) {
        val snapshot by vm.graph.snapshot.collectAsState()
        val cards = remember(snapshot, settings.display.cardArt, settings.home.hideWatched) {
            stageCards(snapshot, settings.display.cardArt, settings.home.hideWatched)
        }
        Stage(cards, size.scale, size.label, settings, lightweight, Modifier.bringIntoViewRequester(bring))
    }
}

@Composable
private fun Stage(cards: List<StageCard>?, scale: Float, label: String, settings: AppSettings, lightweight: Boolean, modifier: Modifier) {
    // the cards in order (placeholders without Home data): landscape thumb first
    val styles = cards?.map { it.style }
        ?: List(MAX_CARDS) { if (it == 0 || settings.display.cardArt == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else CardStyle.PORTRAIT }
    fun w(st: CardStyle): Dp = cardHeight(st, scale) * styleAspect(st)
    val inner = STAGE_W - PAD_X * 2
    // how many fit at true size (at least two; fewer room → the whole stage scales down)
    var used = 0.dp
    var count = 0
    for (st in styles) {
        val next = used + (if (count > 0) GAP else 0.dp) + w(st)
        if (next > inner && count >= 2) break
        used = next; count++
        if (count >= 2 && used > inner) break
    }
    val fit = if (used > inner) inner / used else 1f
    val maxH = styles.take(count).maxOf { cardHeight(it, scale) }
    // zoom headroom (the focused card grows 5 % on every side), plus Home's clear gap under
    // the heading
    val padTop = maxH * 0.05f + HEADING_GAP
    val padBottom = maxH * 0.05f + 8.dp
    val stageH = HEADING_H + (padTop + padBottom + maxH) * fit
    val h by animateDpAsState(stageH, if (lightweight) snap() else Motion.springSize(), label = "stageH")
    // the panel hugs the cards it shows (they never reach past it)
    val stageW by animateDpAsState(PAD_X * 2 + used * fit, if (lightweight) snap() else Motion.springSize(), label = "stageW")
    // layout jumps to the new size at once; a layer scale (cheap) glides from the old one
    val shownScale by animateFloatAsState(scale * fit, if (lightweight) snap() else Motion.springSize(), label = "stageScale")

    Column(
        modifier
            .padding(top = 8.dp, start = 2.dp, end = 2.dp)
            .width(maxOf(stageW, 240.dp))
            .height(h)
            .background(Color(0x0DFFFFFF), RoundedCornerShape(14.dp)),
    ) {
        Row(Modifier.height(HEADING_H).padding(start = PAD_X, top = 9.dp), verticalAlignment = Alignment.Bottom) {
            Txt("Preview", LumenType.RowHeading)
            val sub = if (fit < 0.995f) "$label · shown at ${(fit * 100).toInt()} %" else "$label · actual size"
            Txt(sub, LumenType.RowSub, Modifier.padding(start = 8.dp))
        }
        Box(
            Modifier
                .padding(start = PAD_X, top = padTop * fit)
                .graphicsLayer {
                    // draw at the target size; while gliding, scale from the previous size
                    val s = shownScale / (scale * fit)
                    scaleX = s * fit; scaleY = s * fit
                    transformOrigin = TransformOrigin(0f, 0f)
                },
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.Top) {
                styles.forEachIndexed { i, st ->
                    val c = cards?.getOrNull(i)
                    key(c?.title?.key ?: "ph$i") {
                        AnimatedVisibility(
                            visible = i < count,
                            enter = if (lightweight) EnterTransition.None else fadeIn(tween(220)) + slideInHorizontally(tween(260)) { it / 3 } + expandHorizontally(tween(240)),
                            exit = if (lightweight) ExitTransition.None else fadeOut(tween(140)) + slideOutHorizontally(tween(Motion.T_UI)) { it / 3 } + shrinkHorizontally(tween(220)),
                        ) {
                            Row {
                                if (i > 0) Box(Modifier.width(GAP))
                                val ch = cardHeight(st, scale)
                                if (c == null) {
                                    SkeletonBlock(Modifier.width(w(st)).height(ch), radius = 12.dp)
                                } else {
                                    PosterCard(
                                        item = c.title.primary,
                                        style = st,
                                        alsoOn = c.title.alsoOnKinds,
                                        watchedOn = c.title.watchedOn,
                                        height = ch,
                                        previewFocused = i == 0,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The preview's titles from Home's current data, as Home shows them (Display → Card artwork,
 * Home → Hide watched): a Continue Watching / Up Next thumb first, then library cards — the
 * ones with the most decorations first (on both servers, watched, unwatched count, NEW).
 * null = no Home data yet (placeholders).
 */
private fun stageCards(snap: HomeSnapshot?, art: CardArt, hideWatched: Boolean): List<StageCard>? {
    val rows = snap?.rows?.filter { it.items.isNotEmpty() } ?: return null
    val ongoing = { k: HomeRowKind -> k == HomeRowKind.CONTINUE_WATCHING || k == HomeRowKind.UP_NEXT }
    val lead = rows.firstOrNull { ongoing(it.kind) }?.items?.first()
    val library = rows.filter { !ongoing(it.kind) }
        .flatMap { r -> r.items.map { it to (if (art == CardArt.LANDSCAPE) CardStyle.LANDSCAPE else r.style) } }
        .filter { (t, _) -> !(hideWatched && t.primary.played) && t.key != lead?.key }
        .distinctBy { it.first.key }
    if (lead == null && library.isEmpty()) return null
    val picks = ArrayList<Pair<MergedTitle, CardStyle>>()
    listOf<(MergedTitle) -> Boolean>(
        { it.alsoOn.isNotEmpty() },
        { it.primary.played },
        { (it.primary.unwatchedCount ?: 0) > 0 },
        { Format.isNew(it.primary) },
    ).forEach { want -> library.firstOrNull { (t, _) -> want(t) && picks.none { p -> p.first.key == t.key } }?.let(picks::add) }
    library.forEach { p -> if (picks.size < MAX_CARDS && picks.none { it.first.key == p.first.key }) picks += p }
    val first = lead?.let { StageCard(it, CardStyle.LANDSCAPE) }
        ?: picks.removeAt(0).let { StageCard(it.first, CardStyle.LANDSCAPE) }
    return listOf(first) + picks.take(MAX_CARDS - 1).map { StageCard(it.first, it.second) }
}
