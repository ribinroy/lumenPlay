package com.ribin.lumenplay.core.time

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.TimeZone

/**
 * Settings → Display → Time zone: which zone's time of day the app shows. [AUTOMATIC] is the
 * device's own; anything else moves what is shown only (never positions, durations or what servers
 * are told). The [CITIES] carry their own summer-time rules, so a pick is right on a TV whose
 * system zone data is years old. The web app ports this (tv/web/src/timeZone.ts);
 * spec/cases/time-zone.json binds both.
 */
object TimeZones {
    const val AUTOMATIC = "auto"
    const val AUTOMATIC_LABEL = "Automatic"
    const val SEARCH_LABEL = "Find a city"
    const val SEARCH_PLACEHOLDER = "City or country"
    const val NO_MATCH = "No time zone with that name"
    /** Letters before a search starts, and the most rows it shows. */
    const val MIN_CHARS = 2
    const val MAX_RESULTS = 40

    /** The first [day] on or after [from] in [month], [minutes] after midnight on the city's standard time. */
    internal class Switch(val month: Int, val day: DayOfWeek, val from: Int, val minutes: (Int) -> Int) {
        fun at(year: Int, standardMin: Int): Long =
            LocalDate.of(year, month, from).with(TemporalAdjusters.nextOrSame(day)).toEpochDay() * DAY_MS + (minutes(standardMin) - standardMin) * MINUTE_MS
    }

    /** When clocks are an hour ahead: from [start] to [end] (the other way round in the south). */
    internal enum class Summer(val start: Switch, val end: Switch) {
        /** 01:00 UTC everywhere. */
        EU(Switch(3, SUNDAY, 25) { 60 + it }, Switch(10, SUNDAY, 25) { 60 + it }),
        US(Switch(3, SUNDAY, 8) { 120 }, Switch(11, SUNDAY, 1) { 60 }),
        CHILE(Switch(9, SUNDAY, 2) { 0 }, Switch(4, SUNDAY, 2) { -60 }),
        EGYPT(Switch(4, FRIDAY, 24) { 0 }, Switch(10, THURSDAY, 25) { 23 * 60 }),
        ISRAEL(Switch(3, FRIDAY, 23) { 120 }, Switch(10, SUNDAY, 25) { 60 }),
        AUSTRALIA(Switch(10, SUNDAY, 1) { 120 }, Switch(4, SUNDAY, 1) { 120 }),
        NEW_ZEALAND(Switch(9, SUNDAY, 24) { 120 }, Switch(4, SUNDAY, 1) { 120 }),
    }

    class City internal constructor(val id: String, val name: String, private val standardMin: Int, private val summer: Summer?) {
        /** "India: Bharat, Calcutta, …" */
        val place = TIME_ZONE_PLACES[id].orEmpty()
        private val country = place.substringBefore(": ")
        /** "Kolkata, India"; "Singapore". */
        val label = if (country.isEmpty() || country == name) name else "$name, $country"
        /** Its other names, as typed: country, regions, large cities, old spellings. */
        internal val also: List<String> = place.split(": ", ", ").filter { it.isNotEmpty() }.map(::fold)

        fun offsetMin(ms: Long): Int {
            val s = summer ?: return standardMin
            val year = LocalDate.ofEpochDay(Math.floorDiv(ms + standardMin * MINUTE_MS, DAY_MS)).year
            val start = s.start.at(year, standardMin)
            val end = s.end.at(year, standardMin)
            val on = if (start < end) ms in start until end else ms >= start || ms < end
            return standardMin + if (on) 60 else 0
        }
    }

    // before CITIES, which folds its names with it
    private val ACCENTS = Regex("[\\u0300-\\u036f]")
    private fun city(id: String, standardMin: Int, summer: Summer? = null, name: String = lastPart(id)) = City(id, name, standardMin, summer)

    val CITIES: List<City> = listOf(
        city("Pacific/Honolulu", -600),
        city("America/Anchorage", -540, Summer.US),
        city("America/Los_Angeles", -480, Summer.US),
        city("America/Denver", -420, Summer.US),
        city("America/Phoenix", -420),
        city("America/Vancouver", -420),
        city("America/Chicago", -360, Summer.US),
        city("America/Mexico_City", -360),
        city("America/Bogota", -300, name = "Bogotá"),
        city("America/Lima", -300),
        city("America/New_York", -300, Summer.US),
        city("America/Toronto", -300, Summer.US),
        city("America/Halifax", -240, Summer.US),
        city("America/Santiago", -240, Summer.CHILE),
        city("America/St_Johns", -210, Summer.US, "St. John's"),
        city("America/Argentina/Buenos_Aires", -180),
        city("America/Sao_Paulo", -180, name = "São Paulo"),
        city("Atlantic/Azores", -60, Summer.EU),
        city("Europe/Dublin", 0, Summer.EU),
        city("Europe/Lisbon", 0, Summer.EU),
        city("Europe/London", 0, Summer.EU),
        city("Atlantic/Reykjavik", 0),
        city("Europe/Amsterdam", 60, Summer.EU),
        city("Europe/Berlin", 60, Summer.EU),
        city("Africa/Lagos", 60),
        city("Europe/Madrid", 60, Summer.EU),
        city("Europe/Paris", 60, Summer.EU),
        city("Europe/Rome", 60, Summer.EU),
        city("Europe/Stockholm", 60, Summer.EU),
        city("Europe/Vienna", 60, Summer.EU),
        city("Europe/Warsaw", 60, Summer.EU),
        city("Europe/Zurich", 60, Summer.EU),
        city("Europe/Athens", 120, Summer.EU),
        city("Africa/Cairo", 120, Summer.EGYPT),
        city("Europe/Helsinki", 120, Summer.EU),
        city("Asia/Jerusalem", 120, Summer.ISRAEL),
        city("Africa/Johannesburg", 120),
        city("Europe/Kyiv", 120, Summer.EU),
        city("Europe/Istanbul", 180),
        city("Europe/Moscow", 180),
        city("Africa/Nairobi", 180),
        city("Asia/Riyadh", 180),
        city("Asia/Tehran", 210),
        city("Asia/Dubai", 240),
        city("Asia/Kabul", 270),
        city("Asia/Karachi", 300),
        city("Asia/Kolkata", 330),
        city("Asia/Kathmandu", 345),
        city("Asia/Dhaka", 360),
        city("Asia/Yangon", 390),
        city("Asia/Bangkok", 420),
        city("Asia/Jakarta", 420),
        city("Asia/Hong_Kong", 480),
        city("Asia/Manila", 480),
        city("Australia/Perth", 480),
        city("Asia/Shanghai", 480),
        city("Asia/Singapore", 480),
        city("Asia/Seoul", 540),
        city("Asia/Tokyo", 540),
        city("Australia/Adelaide", 570, Summer.AUSTRALIA),
        city("Australia/Brisbane", 600),
        city("Australia/Sydney", 600, Summer.AUSTRALIA),
        city("Pacific/Auckland", 720, Summer.NEW_ZEALAND),
    )
    private val byId = CITIES.associateBy { it.id }

    /** Older names devices still report for a listed city. */
    private val OLD_NAMES = mapOf(
        "Asia/Calcutta" to "Asia/Kolkata", "Asia/Katmandu" to "Asia/Kathmandu", "Asia/Rangoon" to "Asia/Yangon",
        "Europe/Kiev" to "Europe/Kyiv", "America/Buenos_Aires" to "America/Argentina/Buenos_Aires",
    )
    private val PLACE = Regex("^(Africa|America|Antarctica|Arctic|Asia|Atlantic|Australia|Europe|Indian|Pacific)/.+")

    /** What is picked now; the app points it at its settings. */
    @Volatile var picked: () -> String = { AUTOMATIC }

    private fun listed(id: String): City? = byId[OLD_NAMES[id] ?: id]
    private fun lastPart(id: String) = id.substringAfterLast('/').replace('_', ' ')

    /** A zone's city ("Berlin"); null when the id names no place ("Etc/Unknown", "GMT+01:00", "UTC"). */
    fun placeName(id: String): String? = listed(id)?.name ?: if (PLACE.matches(id)) lastPart(id) else null

    /** A zone in the picker: "Kolkata, India"; the city alone when it isn't a listed one. */
    fun placeLabel(id: String): String? = listed(id)?.label ?: placeName(id)

    /** A stored pick that can be shown. */
    fun known(id: String): Boolean = id == AUTOMATIC || listed(id) != null || (PLACE.matches(id) && id in TimeZone.getAvailableIDs())

    /** How far [pick]'s clock is ahead of UTC at [ms]. */
    fun offsetMs(ms: Long, pick: String = picked()): Long =
        listed(pick)?.let { it.offsetMin(ms) * MINUTE_MS }
            ?: (if (pick == AUTOMATIC) TimeZone.getDefault() else TimeZone.getTimeZone(pick)).getOffset(ms).toLong()

    /** [ms] moved so that its UTC fields read as [pick]'s clock and calendar. */
    fun wallMs(ms: Long, pick: String = picked()): Long = ms + offsetMs(ms, pick)

    fun hour(ms: Long, pick: String = picked()): Int = Math.floorMod(Math.floorDiv(wallMs(ms, pick), 60 * MINUTE_MS), 24L).toInt()

    /** The calendar days from [nowMs] to [ms] (0 = today, 1 = tomorrow). */
    fun daysAhead(ms: Long, nowMs: Long, pick: String = picked()): Long =
        Math.floorDiv(wallMs(ms, pick), DAY_MS) - Math.floorDiv(wallMs(nowMs, pick), DAY_MS)

    /** "UTC+1", "UTC+5:30", "UTC−3", "UTC". */
    fun offsetText(min: Int): String {
        if (min == 0) return "UTC"
        val m = Math.abs(min)
        return "UTC" + (if (min < 0) "−" else "+") + m / 60 + if (m % 60 == 0) "" else ":" + (m % 60).toString().padStart(2, '0')
    }

    /** The row's value: "Automatic · Berlin · 21:16", "Automatic · UTC+1 · 21:16" (no place known), "Tokyo · 05:16". */
    fun value(pick: String, deviceId: String, offsetMin: Int, time: String): String =
        if (pick == AUTOMATIC) "$AUTOMATIC_LABEL · ${placeName(deviceId) ?: offsetText(offsetMin)} · $time"
        else "${placeName(pick) ?: pick} · $time"

    /** A picker row's second line: "UTC+1 · 21:16"; Automatic's starts with the place found. */
    fun detail(pick: String, deviceId: String, offsetMin: Int, time: String): String =
        listOfNotNull(if (pick == AUTOMATIC) placeName(deviceId) else null, offsetText(offsetMin), time).joinToString(" · ")

    /** The main cities from west to east, as their clocks are at [ms]. */
    fun cities(ms: Long): List<String> = CITIES.sortedBy { it.offsetMin(ms) }.map { it.id }

    /**
     * The main cities and [all] the system knows that [query] finds, one per place: by name, and the
     * main cities by [City.also] too. Words that start with it come first, main cities before others.
     */
    fun search(query: String, all: Collection<String>): List<String> {
        val q = fold(query.trim())
        if (q.length < MIN_CHARS) return emptyList()
        return (CITIES.map { it.id } + all.filter { PLACE.matches(it) && listed(it) == null && fold(lastPart(it)) !in cityNames }).distinct()
            .mapNotNull { id -> rank(id, q)?.let { id to it } }
            .sortedWith(compareBy({ it.second }, { lastPart(it.first) }))
            .take(MAX_RESULTS).map { it.first }
    }

    /** The system's second names for a main city (Asia/Istanbul, America/Montreal) would be there twice. */
    private val cityNames: Set<String> by lazy { CITIES.flatMap { it.also + fold(it.name) }.toSet() }

    private fun rank(id: String, q: String): Int? {
        val city = listed(id)
        // without the id's first part: "india" isn't after every Indian/… island
        val name = fold(" ${placeLabel(id)} ${id.substringAfter('/').replace('_', ' ').replace('/', ' ')}")
        val other = if (city == null) 1 else 0
        return when {
            " $q" in name || city?.also.orEmpty().any { " $q" in " $it" } -> other
            q in name -> 2 + other
            else -> null
        }
    }

    /** Lower case without accents: "Łódź" → "lodz". Most names have none: every letter typed folds hundreds. */
    private fun fold(s: String): String = s.lowercase().let { low ->
        if (low.all { it.code < 128 }) low else Normalizer.normalize(low, Normalizer.Form.NFD).replace(ACCENTS, "").replace('ł', 'l')
    }

    private const val MINUTE_MS = 60_000L
    private const val DAY_MS = 86_400_000L
}
