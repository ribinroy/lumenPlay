package com.ribin.lumenplay.core.library

import com.ribin.lumenplay.core.model.Artwork
import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType
import com.ribin.lumenplay.core.prefs.ScreensaverDelay

/**
 * One screensaver picture: wide [art] owned by [item]'s server, with its caption: only the title
 * (a show's name for an episode), no line under it. [logo] = the copy whose title logo replaces
 * [title] ([TitleLogo.pick]; null = the name shows). The caption of a slide with a logo waits
 * until the logo has loaded and decoded; a logo that fails to load falls back to the name.
 */
data class ScreensaverSlide(
    val key: String,
    val item: MediaItem,
    val art: Artwork,
    val title: String,
    val logo: MediaItem? = null,
)

/**
 * What the ambient screensaver shows until the first titles of the whole library are in
 * ([ScreensaverDeck] / [ScreensaverFeed]), or while no server answers: backdrops of the titles on
 * Home — Continue Watching and Recently Added first (interleaved), topped up from the other rows when they are short. One
 * slide per show (episodes of the same series collapse), backdrops only (a portrait poster
 * stretched full-screen looks wrong).
 */
object ScreensaverPlaylist {
    const val MAX = 30
    /** Below this many slides the other Home rows top the list up. */
    const val TOP_UP_BELOW = 8

    private val PRIMARY = listOf(HomeRowKind.CONTINUE_WATCHING, HomeRowKind.RECENTLY_ADDED)

    fun build(snapshot: HomeSnapshot?, max: Int = MAX): List<ScreensaverSlide> {
        val rows = snapshot?.rows.orEmpty()
        val primary = PRIMARY.map { k -> rows.filter { it.kind == k }.flatMap { it.items } }
        val out = LinkedHashMap<String, ScreensaverSlide>()
        fun add(t: MergedTitle) {
            if (out.size >= max) return
            val s = slideOf(t) ?: return
            out.putIfAbsent(identity(s.item), s)
        }
        // interleave CW / RA so neither dominates
        val longest = primary.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) primary.forEach { list -> list.getOrNull(i)?.let(::add) }
        if (out.size < TOP_UP_BELOW) rows.filter { it.kind !in PRIMARY }.forEach { r -> r.items.forEach(::add) }
        return out.values.toList()
    }

    /** The first version with a backdrop carries the slide; the logo comes from any version (primary first). */
    fun slideOf(t: MergedTitle): ScreensaverSlide? {
        val item = t.versions.firstOrNull { it.backdrop != null } ?: return null
        val art = item.backdrop ?: return null
        val title = if (item.type == MediaType.EPISODE) item.seriesTitle ?: item.title else item.title
        return ScreensaverSlide(t.key, item, art, title, TitleLogo.pick(t))
    }

    /** Same show = one slide (by series id per server, else series title). */
    private fun identity(i: MediaItem): String = when {
        i.type == MediaType.EPISODE && i.seriesId != null -> "${i.server.kind}:${i.server.id}:s:${i.seriesId}"
        i.type == MediaType.EPISODE -> TitleIdentity.nameKey(i.seriesTitle)?.let { "t:$it" } ?: i.key
        else -> i.key
    }
}

/**
 * One slow Ken-Burns move: scale and translation (fractions of the screen size) at the start
 * and end of a slide. Translations always stay inside the overscan the scale creates, so no
 * edge ever shows.
 */
data class KenBurnsMove(
    val fromScale: Float, val toScale: Float,
    val fromX: Float, val fromY: Float,
    val toX: Float, val toY: Float,
) {
    fun scaleAt(p: Float) = fromScale + (toScale - fromScale) * p
    fun xAt(p: Float) = fromX + (toX - fromX) * p
    fun yAt(p: Float) = fromY + (toY - fromY) * p
}

object KenBurns {
    private const val MIN = 1.04f
    private const val MAX = 1.14f

    /** Four alternating moves (zoom in / out × pan direction), so consecutive slides differ. */
    fun move(index: Int): KenBurnsMove {
        val i = ((index % 4) + 4) % 4
        val zoomIn = i % 2 == 0
        val (s0, s1) = if (zoomIn) MIN to MAX else MAX to MIN
        // keep the pan inside the smaller scale's overscan (½ of the extra size each side), with margin
        val roomX = (MIN - 1f) / 2f * 0.9f
        val roomY = roomX * 0.5f
        val dir = if (i < 2) 1f else -1f
        return KenBurnsMove(s0, s1, -roomX * dir, roomY * dir, roomX * dir, -roomY * dir)
    }

    /** The light move (Lightweight mode, the TV web app): a slow zoom only, up to this scale. */
    const val GENTLE_MAX = 1.06f

    /**
     * Lightweight mode (and the TV web app, screensaver.ts gentleZoom): no pan, only a slow zoom,
     * in on even slides and out on odd ones, so the backdrop drifts behind the steady title and
     * gives it a little depth. One scale per frame: cheap on any GPU.
     */
    fun gentle(index: Int): KenBurnsMove {
        val zoomIn = ((index % 2) + 2) % 2 == 0
        val (s0, s1) = if (zoomIn) 1f to GENTLE_MAX else GENTLE_MAX to 1f
        return KenBurnsMove(s0, s1, 0f, 0f, 0f, 0f)
    }
}

/** When the screensaver may start. */
object ScreensaverTiming {
    /** Each slide is on screen this long (the cross-fade overlaps the next one). */
    const val SLIDE_MS = 12_000L
    const val CROSSFADE_MS = 1_800L
    /**
     * A slide's title / logo rises in this long after the slide starts: once its backdrop has
     * fully faded in and is zooming (the logo loads meanwhile; a slow logo comes in when ready).
     */
    const val CAPTION_IN_MS = CROSSFADE_MS + 200L

    /**
     * Idle time before the screensaver, or null when it is off. [debugSeconds] > 0 (a
     * debug-only build flag) shortens every non-off setting, for testing.
     */
    fun idleMs(delay: ScreensaverDelay, debugSeconds: Int = 0): Long? = when {
        delay == ScreensaverDelay.OFF -> null
        debugSeconds > 0 -> debugSeconds * 1000L
        else -> delay.minutes * 60_000L
    }

    /** True when [idleForMs] of no input has reached the [delay] (never when off). */
    fun shouldStart(idleForMs: Long, delay: ScreensaverDelay, debugSeconds: Int = 0): Boolean =
        idleMs(delay, debugSeconds)?.let { idleForMs >= it } ?: false
}
