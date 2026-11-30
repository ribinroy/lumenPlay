package com.ribin.lumenplay.mobile.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.ribin.lumenplay.core.library.CardStyle
import com.ribin.lumenplay.core.library.MergedTitle
import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.mobile.ui.theme.Lumen

val CardShape = RoundedCornerShape(14.dp)

/** Server-scaled artwork filling its box (a soft base colour while it loads / when there is none). */
@Composable
fun ArtImage(item: MediaItem, art: Artwork?, width: Dp, height: Dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val resolver = LocalArt.current
    val d = LocalDensity.current
    val req = remember(item.key, art, width, height) {
        with(d) { resolver.request(ctx, item.server, art, width.roundToPx(), height.roundToPx()) }
    }
    Box(modifier.background(Lumen.CardBase)) {
        if (req != null) AsyncImage(model = req, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/**
 * A touch card: art with a bottom scrim, title + subtitle, progress bar, and a dot per server
 * that has the title. A press dips the card (the web app's `:active` scale .96); a long press
 * is reserved for the card menu (later slice) and currently opens Details too.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TitleCard(title: MergedTitle, style: CardStyle, width: Dp, height: Dp, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val item = title.primary
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, tween(120), label = "press")
    Box(
        modifier
            .size(width, height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CardShape)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick, onLongClick = onClick),
    ) {
        ArtImage(item, cardArt(item, style), width, height, Modifier.fillMaxSize())
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.82f)),
            ),
        )
        ServerDots(title, Modifier.align(Alignment.TopEnd).padding(8.dp))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp)) {
            Text(Texts.title(item), style = MaterialTheme.typography.titleSmall.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize), color = Lumen.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Texts.subtitle(item)?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = Color(0xB8FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (item.progress > 0f && !item.played) {
                Spacer(Modifier.height(6.dp))
                ProgressBar(item.progress, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
fun ProgressBar(progress: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x40FFFFFF))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(Lumen.Progress))
    }
}

/** One small coloured dot per server holding the title (Plex amber, Jellyfin purple, Emby green). */
@Composable
fun ServerDots(title: MergedTitle, modifier: Modifier = Modifier) {
    val kinds = title.versions.map { it.server.kind }.distinct()
    Row(modifier) {
        kinds.forEachIndexed { i, k ->
            if (i > 0) Spacer(Modifier.width(4.dp))
            Box(Modifier.size(8.dp).clip(CircleShape).background(Lumen.of(k)))
        }
    }
}
