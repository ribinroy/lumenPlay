package com.ribin.lumenplay.core.weather

import kotlin.math.abs

/**
 * Settings → Display → Weather location: the row, its sheet's texts and what the sheet shows
 * while you type. Shared with the web app (tv/web/src/weather.ts `WEATHER_LOCATION` /
 * `weatherSearchStatus` / `placeRow`) through spec/cases/weather.json `locationUi`. Pure.
 */
object WeatherLocationCopy {
    const val TITLE = "Weather location"
    const val SUMMARY = "The weather under the screensaver clock."
    const val SHEET_SUBTITLE = "The screensaver shows the weather for this place."
    const val AUTOMATIC = "Automatic"
    const val AUTOMATIC_SUB = "Found from your internet connection"
    const val SEARCH_LABEL = "Search for a place"
    const val PLACEHOLDER = "City name"
    const val TYPE_MORE = "Type at least 2 letters of a city."
    const val SEARCHING = "Searching…"
    const val NO_RESULTS = "No places found. Check the spelling or the internet connection."

    /** A search starts once this many letters are typed… */
    const val MIN_CHARS = 2
    /** …and this long after the last key (ms). */
    const val DEBOUNCE_MS = 400L

    /** The row's value: the saved place, or "Automatic". */
    fun value(saved: Place?): String = saved?.label ?: AUTOMATIC

    /** Whether [query] is long enough to search for. */
    fun searchable(query: String): Boolean = query.trim().length >= MIN_CHARS

    /**
     * The line under the search field: [results] = how many places the last search for [query]
     * found, null while it's still waiting / searching. null = no line (the results show).
     */
    fun status(query: String, results: Int?): String? = when {
        !searchable(query) -> TYPE_MORE
        results == null -> SEARCHING
        results == 0 -> NO_RESULTS
        else -> null
    }

    /** A result row: the city ("Kochi, Kerala") over its country. */
    fun row(p: Place): Pair<String, String?> =
        if (p.city != null) p.city to p.country
        else (p.country ?: "%.2f, %.2f".format(java.util.Locale.ROOT, p.lat, p.lon)) to null

    /** [a] and [b] are the same place (the saved one is marked in the results). */
    fun same(a: Place?, b: Place?): Boolean =
        a != null && b != null && abs(a.lat - b.lat) < 1e-4 && abs(a.lon - b.lon) < 1e-4
}
