package com.ribin.lumenplay.core.library

import kotlin.math.roundToLong

/**
 * The texts of a title's meta line (Home hero, Details) that both apps must write the same way.
 * Shared with the web app (titleMeta.ts; spec/cases/title-meta.json).
 */
object TitleMeta {
    /**
     * The community / audience rating as "★ 7.4": one decimal, always (8 → "★ 8.0", like the
     * Browse "Rating" sort's card line), rounded half up on the tenths. Null when absent, not a
     * number, or 0 and below (servers send 0 for "no rating").
     */
    fun score(rating: Double?): String? {
        val r = rating ?: return null
        if (r.isNaN() || r.isInfinite() || r <= 0.0) return null
        val tenths = (r * 10).roundToLong()
        if (tenths <= 0L) return null
        return "★ ${tenths / 10}.${tenths % 10}"
    }

    /**
     * "1h 06m left" / "34m left": what is left after [positionMs] of [durationMs], in whole minutes
     * (the last minute still reads "1m left"). Null when nothing was watched or nothing is left —
     * the hero's progress bar shows exactly when this is non-null, so the bar never stands alone.
     */
    fun timeLeft(durationMs: Long?, positionMs: Long?): String? {
        val d = durationMs ?: return null
        val pos = positionMs ?: return null
        if (d <= 0L || pos <= 0L || pos >= d) return null
        val left = ((d - pos) / 60_000L).coerceAtLeast(1L)
        return if (left >= 60) "${left / 60}h ${(left % 60).toString().padStart(2, '0')}m left" else "${left}m left"
    }
}
