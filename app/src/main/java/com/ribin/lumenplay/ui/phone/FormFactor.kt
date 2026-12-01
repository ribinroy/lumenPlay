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
import com.ribin.lumenplay.ui.theme.LumenTokens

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
         * TV when the system runs in television mode, the device is an Android TV
         * ([leanback]: FEATURE_LEANBACK — even one that also reports a touchscreen) or there is
         * no touchscreen (TV boxes, sticks, projectors); only a plain touch device gets the
         * touch layout. [debugOverride] wins. Pure: JVM-tested.
         */
        fun decide(television: Boolean, touchscreen: Boolean, leanback: Boolean = false, debugOverride: String? = null): FormFactor = when (debugOverride?.lowercase()) {
            "tv" -> TV
            "phone", "tablet", "mobile" -> PHONE
            else -> if (television || leanback || !touchscreen) TV else PHONE
        }

        /** The process-wide choice (first call decides; a debug [intent] extra may force it). */
        fun of(context: Context, intent: Intent? = null, allowOverride: Boolean = false): FormFactor {
            val override = if (allowOverride) intent?.getStringExtra(EXTRA) else null
            if (override == null) decided?.let { return it }
            val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            val tv = ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
            val pm = context.packageManager
            val touch = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
            val leanback = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
            return decide(tv, touch, leanback, override).also { decided = it }
        }
    }
}

/**
 * Phone / tablet sizes (design/tokens.json `phone`, generated into LumenTokens.Phone), from the
 * TV's own card geometry (PosterCard: landscape 114 dp tall 16:9, poster 125 dp tall 2:3) scaled
 * for touch: ×1.15 for landscape cards, ×1.3 for posters on a phone (so the TV's card text — also
 * ×1.3 — keeps its proportion), ×1.45 / ×1.6 on a tablet; a phone held upright shows posters at
 * the 2-column grid's width. The web app's mobile mode uses the same tokens.
 * Phone = short side < 600 dp. Pure ([of]): JVM-tested.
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
    /** The TV details block's overview line (off on a landscape phone: little height). */
    val heroOverview: Boolean,
    /** Details backdrop height (portrait: art on top; landscape: art behind, right). */
    val backdropH: Dp,
) {
    companion object {
        const val PHONE_MAX_SHORT = LumenTokens.Phone.MaxShortSide
        /** Poster width on a phone held upright (= the grid's minimum cell, [gridColumns]). */
        val PHONE_POSTER_W = LumenTokens.Phone.Portrait.posterW.value

        fun of(widthDp: Int, heightDp: Int): Dims {
            val tablet = minOf(widthDp, heightDp) >= PHONE_MAX_SHORT
            val landscape = widthDp > heightDp
            val t = with(LumenTokens.Phone) {
                when {
                    tablet && landscape -> TabletLandscape
                    tablet -> Tablet
                    landscape -> Landscape
                    else -> Portrait
                }
            }
            return Dims(
                tablet = tablet,
                landscape = landscape,
                gutter = t.gutter,
                cardGap = t.cardGap,
                posterW = t.posterW,
                posterH = t.posterH,
                landW = t.landW,
                landH = t.landH,
                heroOverview = !(landscape && !tablet),
                backdropH = t.backdropH,
            )
        }
    }
}

@Composable
fun rememberDims(): Dims {
    val c = LocalConfiguration.current
    return remember(c.screenWidthDp, c.screenHeightDp) { Dims.of(c.screenWidthDp, c.screenHeightDp) }
}
