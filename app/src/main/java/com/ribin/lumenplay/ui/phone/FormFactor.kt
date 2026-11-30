package com.ribin.lumenplay.ui.phone

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One APK, two layouts (like VLC / Plex, and like the web app's phone mode): the TV layout
 * (fixed 960×540 canvas, D-pad focus, screensaver…) on televisions, the touch layout
 * (`ui/phone`) on phones and tablets. Decided once per process at start-up.
 */
enum class FormFactor { TV, PHONE;

    companion object {
        /** Debug builds: `am start … --es form phone|tv` forces a layout (screenshots, testing). */
        const val EXTRA = "form"

        @Volatile private var decided: FormFactor? = null

        /**
         * TV when the system runs in television mode or there is no touchscreen (TV boxes,
         * sticks, projectors); everything else gets the touch layout. [debugOverride] wins.
         * Pure: JVM-tested.
         */
        fun decide(television: Boolean, touchscreen: Boolean, debugOverride: String? = null): FormFactor = when (debugOverride?.lowercase()) {
            "tv" -> TV
            "phone", "tablet", "mobile" -> PHONE
            else -> if (television || !touchscreen) TV else PHONE
        }

        /** The process-wide choice (first call decides; a debug [intent] extra may force it). */
        fun of(context: Context, intent: Intent? = null, allowOverride: Boolean = false): FormFactor {
            val override = if (allowOverride) intent?.getStringExtra(EXTRA) else null
            if (override == null) decided?.let { return it }
            val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val tv = ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
            val touch = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
            return decide(tv, touch, override).also { decided = it }
        }
    }
}

/**
 * Phone / tablet sizes, from the web app's phone mode (tv/web/src/mobile/mode.ts,
 * styles/mobile/base.css): phone = short side < 600 dp (else tablet); portrait poster 2:3,
 * landscape card 16:9. Pure ([of]): JVM-tested.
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
    /** Home hero text block; landscape phones get a one-line hero (no overview). */
    val heroOverview: Boolean,
    /** Details backdrop height. */
    val backdropH: Dp,
) {
    companion object {
        const val PHONE_MAX_SHORT = 600

        fun of(widthDp: Int, heightDp: Int): Dims {
            val tablet = minOf(widthDp, heightDp) >= PHONE_MAX_SHORT
            val landscape = widthDp > heightDp
            return when {
                tablet -> Dims(true, landscape, 28.dp, 16.dp, 144.dp, 216.dp, 296.dp, 166.dp, heroOverview = true, backdropH = if (landscape) 380.dp else 460.dp)
                landscape -> Dims(false, true, 24.dp, 12.dp, 104.dp, 156.dp, 208.dp, 117.dp, heroOverview = false, backdropH = 240.dp)
                // web: --m-lw 232 × 130 is the minimum; Continue Watching cards there are ~56 % of the width
                else -> Dims(false, false, 16.dp, 12.dp, 112.dp, 168.dp, 232.dp, 130.dp, heroOverview = true, backdropH = 340.dp)
            }
        }
    }
}

@Composable
fun rememberDims(): Dims {
    val c = LocalConfiguration.current
    return remember(c.screenWidthDp, c.screenHeightDp) { Dims.of(c.screenWidthDp, c.screenHeightDp) }
}
