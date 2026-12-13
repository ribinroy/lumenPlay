package com.ribin.lumenplay.ui.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.ribin.lumenplay.core.library.PersonResult
import com.ribin.lumenplay.ui.components.LocalArtwork
import com.ribin.lumenplay.ui.components.LocalNavSound
import com.ribin.lumenplay.ui.components.NoAutoBringIntoView
import com.ribin.lumenplay.ui.components.SelectKeyState
import com.ribin.lumenplay.ui.components.SourceBadge
import com.ribin.lumenplay.ui.components.Txt
import com.ribin.lumenplay.ui.theme.Grid
import com.ribin.lumenplay.ui.theme.LocalLightweight
import com.ribin.lumenplay.ui.theme.LumenColors
import com.ribin.lumenplay.ui.theme.LumenType
import com.ribin.lumenplay.ui.theme.Motion
import java.util.Locale

private val FACE = 72.dp
private val TILE_W = 88.dp

/**
 * Left-anchored rail of people (same motion as [com.ribin.lumenplay.ui.components.Rail]):
 * the focused face rests at the anchor, the scroll uses springRow and the chime plays before
 * it. Faces zoom 1.1× with the 1.5 dp white rim; the source badge hides on focus.
 */
@Composable
fun PeopleRail(
    people: List<PersonResult>,
    state: LazyListState,
    focusedIndex: Int,
    active: Boolean,
    rowFocus: FocusRequester,
    modifier: Modifier = Modifier,
    onFocusIndex: (Int, PersonResult) -> Unit,
    onClick: (PersonResult) -> Unit,
) {
    val sound = LocalNavSound.current
    val armed = remember { booleanArrayOf(false) }
    val onFocusNow by rememberUpdatedState(onFocusIndex)
    val onClickNow by rememberUpdatedState(onClick)
    LaunchedEffect(focusedIndex) {
        if (armed[0]) {
            sound.play()
            val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == focusedIndex }
            if (info != null) runCatching { state.animateScrollBy(info.offset.toFloat(), Motion.springRow()) }
            else runCatching { state.animateScrollToItem(focusedIndex) }
        } else {
            armed[0] = true
            if (state.firstVisibleItemIndex != focusedIndex || state.firstVisibleItemScrollOffset != 0) runCatching { state.scrollToItem(focusedIndex) }
        }
    }
    NoAutoBringIntoView {
        LazyRow(
            state = state,
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(start = Grid.EdgeX - (TILE_W - FACE) / 2, end = Grid.EdgeX, top = 16.dp, bottom = 12.dp),
        ) {
            itemsIndexed(people, key = { _, p -> p.key }) { i, p ->
                PersonTile(
                    p,
                    modifier = if (i == focusedIndex.coerceAtMost(people.lastIndex)) Modifier.focusRequester(rowFocus) else Modifier,
                    dimmed = !active,
                    onFocused = { onFocusNow(i, p) },
                    onClick = { onClickNow(p) },
                )
            }
        }
    }
}

@Composable
private fun PersonTile(p: PersonResult, modifier: Modifier, dimmed: Boolean, onFocused: () -> Unit, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val resolver = LocalArtwork.current
    val light = LocalLightweight.current
    var focused by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    val keys = remember { SelectKeyState() }
    val zoom = remember { Animatable(1f) }
    LaunchedEffect(focused, pressed) {
        val target = when { focused && pressed -> 1.1f * 0.96f; focused -> 1.1f; else -> 1f }
        if (pressed) zoom.animateTo(target, tween(Motion.T_PRESS)) else zoom.animateTo(target, Motion.springFocus())
    }
    val rim by animateFloatAsState(if (focused) 1f else 0f, tween(Motion.T_FAST, easing = LinearEasing), label = "faceRim")
    val dim by animateFloatAsState(if (dimmed && !focused) 0.72f else 1f, tween(Motion.T_DIM), label = "faceDim")
    val ref = p.primary
    val px = 160
    val request = remember(p.key) {
        resolver.public(ctx, ref.photoUrl, px) ?: ref.photo?.let { resolver.coil(ctx, ref.server, it, px, px) }
    }
    var loaded by remember(request) { mutableStateOf(request == null) }
    val reveal by animateFloatAsState(if (loaded) 1f else 0f, tween(Motion.T_REVEAL, easing = Motion.EaseOut), label = "faceReveal")
    Column(
        modifier
            .width(TILE_W)
            .graphicsLayer { alpha = dim }
            .onFocusChanged { val f = it.isFocused; if (f != focused) { focused = f; if (f) onFocused() }; if (!f) pressed = false }
            .onKeyEvent { keys.handle(it.nativeKeyEvent, onClick) { pr -> pressed = pr } }
            .focusable(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(FACE).graphicsLayer { scaleX = zoom.value; scaleY = zoom.value }) {
            Box(
                Modifier.matchParentSize().clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF2A3348), Color(0xFF161B26)))),
                contentAlignment = Alignment.Center,
            ) {
                Txt(initials(p.name), LumenType.style(20.sp, FontWeight.ExtraBold, Color(0x8CFFFFFF)))
                if (request != null) AsyncImage(
                    request, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().graphicsLayer {
                        alpha = reveal
                        val s = if (light) 1f else 1.08f - 0.08f * reveal
                        scaleX = s; scaleY = s
                    },
                    onSuccess = { loaded = true }, onError = { loaded = true },
                )
                Box(Modifier.matchParentSize().border(1.dp, LumenColors.Border, CircleShape))
            }
            if (rim > 0.001f) Box(Modifier.matchParentSize().graphicsLayer { alpha = rim }.border(1.5.dp, LumenColors.Rim, CircleShape))
            if (rim < 0.999f) SourceBadge(ref.server.kind, Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp).graphicsLayer { alpha = 1f - rim })
        }
        Txt(p.name, LumenType.style(10.sp, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center), Modifier.padding(top = 9.dp).fillMaxWidth())
        val role = p.refs.firstNotNullOfOrNull { it.role }?.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        Txt(role ?: "Person", LumenType.style(8.5.sp, FontWeight.Medium, LumenColors.Muted2).copy(textAlign = TextAlign.Center), Modifier.fillMaxWidth())
    }
}

private fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase(Locale.getDefault())
