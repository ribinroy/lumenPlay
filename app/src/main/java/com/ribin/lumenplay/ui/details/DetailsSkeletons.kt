package com.ribin.lumenplay.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ribin.lumenplay.core.library.label
import com.ribin.lumenplay.ui.components.LumenButton
import com.ribin.lumenplay.ui.components.SkeletonBlock
import com.ribin.lumenplay.ui.components.SkeletonCardRow
import com.ribin.lumenplay.ui.components.SkeletonCircle
import com.ribin.lumenplay.ui.components.SkeletonLine
import com.ribin.lumenplay.ui.components.cardScale
import com.ribin.lumenplay.ui.theme.Grid

/** Hero column (source · title · meta · overview · buttons) at the real column's place. */
@Composable
internal fun HeroSkeleton() {
    Column(Modifier.padding(start = Grid.EdgeX, top = 66.dp)) {
        SkeletonLine(46.dp, 7.dp, 14.dp)
        SkeletonLine(330.dp, 34.dp, 44.dp, Modifier.padding(top = 10.dp))
        SkeletonLine(230.dp, 9.dp, 18.dp, Modifier.padding(top = 12.dp))
        Column(Modifier.padding(top = 8.dp)) {
            SkeletonLine(440.dp, 8.dp, 18.6.dp)
            SkeletonLine(420.dp, 8.dp, 18.6.dp)
            SkeletonLine(280.dp, 8.dp, 18.6.dp)
        }
        ButtonsSkeleton(Modifier.padding(top = 19.dp))
        Box(Modifier.padding(top = 16.dp).offset(x = -Grid.EdgeX)) { CastSkeleton(Modifier) }
    }
}

/** Primary + secondary action pills (LumenButton: 38 dp tall, 10 dp radius). */
@Composable
internal fun ButtonsSkeleton(modifier: Modifier) {
    Row(modifier) {
        SkeletonBlock(Modifier.width(118.dp).height(38.dp), radius = 10.dp)
        Spacer(Modifier.width(22.dp))
        SkeletonBlock(Modifier.width(150.dp).height(38.dp), radius = 10.dp)
    }
}

/**
 * Episode tiles: 80 dp tall at card size L (72 in the mock, ~10 % bigger like every card),
 * scaled with Settings → Display → Card size.
 */
private val EPISODE_H = 80.dp
@Composable
internal fun episodeH() = EPISODE_H * cardScale()

/** Episodes row: label + landscape tiles at the real row's size. */
@Composable
internal fun EpisodesSkeleton(modifier: Modifier) {
    Column(modifier) {
        SkeletonLine(110.dp, 7.dp, 13.dp, Modifier.padding(start = Grid.EdgeX))
        val h = episodeH()
        SkeletonCardRow(7, h * (16f / 9f), h, 18.dp, Modifier.padding(start = Grid.EdgeX, top = 20.dp, bottom = 10.dp))
    }
}

/** Cast row: label + 64 dp round faces with name / role bars (PersonTile: 80 wide, 10 apart). */
@Composable
internal fun CastSkeleton(modifier: Modifier) {
    Column(modifier) {
        SkeletonLine(90.dp, 7.dp, 13.dp, Modifier.padding(start = Grid.EdgeX))
        Row(Modifier.padding(start = Grid.EdgeX, top = 10.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(10) {
                Column(Modifier.width(80.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    SkeletonCircle(FaceSize)
                    SkeletonLine(52.dp, 6.dp, 13.dp, Modifier.padding(top = 6.dp))
                    SkeletonLine(38.dp, 5.dp, 12.dp)
                }
            }
        }
    }
}
