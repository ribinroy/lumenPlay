package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import kotlinx.serialization.json.JsonObject
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A title's logo (clear logo / title art), shown in place of its name in the Home details
 * block and on Details once it has loaded. The web app ports this (`tv/web/src/titleLogo.ts`);
 * `spec/cases/title-logo.json` binds both.
 *
 * - Jellyfin / Emby: the item's own `ImageTags.Logo`. Episodes and seasons show the series'
 *   name, so they take the series' logo: `ParentLogoItemId` + `ParentLogoImageTag` (or
 *   `SeriesId` + `ParentLogoImageTag` when the server leaves the item id out) — never their own.
 * - Plex: the `clearLogo` entry of the Metadata's `Image` array (newer servers). An episode's
 *   entry is the show's logo (episodes have none of their own).
 */
object TitleLogo {

    /** How much taller than the title's line the logo may be (it may overflow the line box, centred). */
    const val HEIGHT_FACTOR = 1.6f

    /**
     * The one size every logo is asked for (dp; × density = px — 1200 × 200 on a 1080p TV, as the
     * web's LOGO_MAX_W × LOGO_MAX_H), whatever box it's drawn in: Home, Details and the screensaver
     * share one download and one decoded copy, each fitting it into its own box.
     */
    const val REQUEST_W_DP = 600
    const val REQUEST_H_DP = 100

    /** Mean luminance below this = a dark logo (it gets a light glow, not a drop shadow). */
    const val DARK_LUMA = 0.3f

    /** Relative luminance (0..1) of an sRGB colour, Rec. 709 weights (no gamma: a cheap estimate). */
    fun luma(r: Int, g: Int, b: Int): Double = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0

    /** A logo whose visible pixels average [meanLuma] reads poorly on the dark glass. */
    fun isDark(meanLuma: Float?): Boolean = meanLuma != null && meanLuma < DARK_LUMA

    /** Home's details block: the logo replaces the source line AND the name (the server shows as
     *  a mark on the logo's corner), top-aligned in their joint box at most this tall, so some
     *  space stays free above the meta line (web `.tl-home`). */
    const val HOME_HEIGHT_FACTOR = 0.86f

    /** A Jellyfin / Emby BaseItemDto's logo, as `/Items/{id}/Images/Logo` + tag. */
    fun jellyfin(o: JsonObject): Artwork? {
        val series = when (o.str("Type")) { "Episode", "Season" -> true; else -> false }
        if (!series) {
            val id = o.str("Id") ?: return null
            return o.obj("ImageTags")?.str("Logo")?.let { Artwork(path(id), it) }
        }
        val tag = o.str("ParentLogoImageTag") ?: return null
        val owner = o.str("ParentLogoItemId") ?: o.str("SeriesId") ?: return null
        return Artwork(path(owner), tag)
    }

    /** A Plex Metadata's `Image` clearLogo (`{"type":"clearLogo","url":"/library/metadata/…"}`). */
    fun plex(o: JsonObject): Artwork? =
        o.arr("Image")?.objects()?.firstOrNull { it.str("type") == "clearLogo" }?.str("url")?.let { Artwork(it) }

    /**
     * The copy whose logo a merged title shows: the primary's when it has one, else the first
     * other copy (version order) that has one; null = show the name.
     */
    fun pick(versions: List<MediaItem>): MediaItem? = versions.firstOrNull { it.logo != null }

    fun pick(title: MergedTitle): MediaItem? = pick(title.versions.ifEmpty { listOf(title.primary) })

    /**
     * The logo's drawn size: [imageW]×[imageH] scaled to fit [maxW]×[maxH] keeping its aspect
     * (up or down: as large as the box allows; 0×0 when a size is unknown). Same unit as the box.
     */
    fun fit(imageW: Int, imageH: Int, maxW: Int, maxH: Int): Pair<Int, Int> {
        if (imageW <= 0 || imageH <= 0 || maxW <= 0 || maxH <= 0) return 0 to 0
        val scale = minOf(maxW.toFloat() / imageW, maxH.toFloat() / imageH)
        return max(1, (imageW * scale).roundToInt()) to max(1, (imageH * scale).roundToInt())
    }

    private fun path(itemId: String) = "/Items/$itemId/Images/Logo"
}
