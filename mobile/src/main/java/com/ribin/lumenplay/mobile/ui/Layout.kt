package com.ribin.lumenplay.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Form factor + orientation → the sizes every screen uses. The numbers are the web app's phone
 * mode (tv/web/src/mobile/mode.ts, styles/mobile/base.css) so the two feel related:
 * phone = short side < 600 dp (bottom bar), tablet otherwise; portrait poster 2:3, landscape 16:9.
 * Pure ([of]): JVM-tested.
 */
@Immutable
data class Dims(
    val tablet: Boolean,
    val landscape: Boolean,
    val gutter: Dp,
    val cardGap: Dp,
    val posterW: Dp,
    val posterH: Dp,
    val landW: Dp,
    val landH: Dp,
    /** Home hero (details of the last touched card) height; landscape phones get one line (no overview). */
    val heroH: Dp,
    /** Details backdrop height. */
    val backdropH: Dp,
    /** Details: poster + text side by side instead of stacked. */
    val sideBySide: Boolean,
) {
    companion object {
        const val PHONE_MAX_SHORT = 600

        fun of(widthDp: Int, heightDp: Int): Dims {
            val tablet = minOf(widthDp, heightDp) >= PHONE_MAX_SHORT
            val landscape = widthDp > heightDp
            return when {
                tablet -> Dims(true, landscape, 28.dp, 16.dp, 144.dp, 216.dp, 296.dp, 166.dp,
                    heroH = 168.dp, backdropH = if (landscape) 360.dp else 420.dp, sideBySide = true)
                landscape -> Dims(false, true, 24.dp, 12.dp, 104.dp, 156.dp, 208.dp, 117.dp,
                    heroH = 76.dp, backdropH = 220.dp, sideBySide = true)
                else -> Dims(false, false, 16.dp, 12.dp, 112.dp, 168.dp, 232.dp, 130.dp,
                    heroH = 136.dp, backdropH = 260.dp, sideBySide = false)
            }
        }
    }
}

@Composable
fun rememberDims(): Dims {
    val c = LocalConfiguration.current
    return remember(c.screenWidthDp, c.screenHeightDp) { Dims.of(c.screenWidthDp, c.screenHeightDp) }
}
