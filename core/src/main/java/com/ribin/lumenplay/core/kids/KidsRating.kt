package com.ribin.lumenplay.core.kids

import com.ribin.lumenplay.core.model.MediaItem
import com.ribin.lumenplay.core.model.MediaType

/**
 * A server's rating string → the minimum age it stands for; null = unknown (treated as unrated).
 * Shared with the web app (spec/cases/kids.json). Never guesses low: a label that means
 * different things in different countries takes the higher age, and anything not listed here is
 * unknown.
 */
object KidsRating {
    private val US = mapOf("G" to 0, "PG" to 10, "PG-13" to 13, "PG13" to 13, "R" to 17, "NC-17" to 18, "NC17" to 18, "X" to 18, "XXX" to 18, "AO" to 18)
    private val US_TV = mapOf("Y" to 0, "Y7" to 7, "G" to 0, "PG" to 10, "14" to 14, "MA" to 17)
    private val UK = mapOf("U" to 0, "UC" to 0, "PG" to 8, "12A" to 12, "R18" to 18)
    private val INDIA = mapOf("U" to 0, "UA" to 12, "U/A" to 12, "A" to 18, "S" to 18)

    /** No country given: every label above, the higher age where they differ (PG: US 10 / UK 8). */
    private val ANY = UK + INDIA + US

    private val KNOWN_COUNTRY = Regex("^(US|GB|UK|DE|IN)\\s*[-:/ ]\\s*(.+)$")
    /** Plex's "country/rating" for any other country. */
    private val OTHER_COUNTRY = Regex("^[A-Z]{2}\\s*[/:]\\s*(.+)$")
    private val OTHER_NUMBER = Regex("^(?!TV|PG|NC)[A-Z]{2}-(\\d{1,2}\\+?)$")
    private val TV = Regex("^TV-(Y7|Y|G|PG|14|MA)(?:-(?:FV|[DLSV]+))?$")
    private val FSK = Regex("^FSK[- ]?(\\d{1,2})$")
    private val UA_AGE = Regex("^U/?A[- ]?(\\d{1,2})\\+?$")
    private val SPACE = Regex("\\s+")
    private val NUMBER = Regex("^(\\d{1,2})\\+?$")

    fun minAge(raw: String?): Int? {
        val s = raw?.trim()?.uppercase(java.util.Locale.ROOT)?.replace(SPACE, " ")?.removePrefix("RATED ") ?: return null
        KNOWN_COUNTRY.find(s)?.let { m ->
            val label = m.groupValues[2]
            return when (m.groupValues[1]) {
                "US" -> US[label] ?: tv(label) ?: number(label)
                "DE" -> fsk(label) ?: number(label)
                "IN" -> INDIA[label] ?: uaAge(label) ?: number(label)
                else -> UK[label] ?: number(label)
            }
        }
        (OTHER_COUNTRY.find(s) ?: OTHER_NUMBER.find(s))?.let { return number(it.groupValues[1]) }
        return ANY[s] ?: tv(s) ?: fsk(s) ?: uaAge(s) ?: number(s)
    }

    private fun tv(s: String) = TV.find(s)?.let { US_TV[it.groupValues[1]] }
    private fun fsk(s: String) = FSK.find(s)?.let { number(it.groupValues[1]) }
    private fun uaAge(s: String) = UA_AGE.find(s)?.let { number(it.groupValues[1]) }

    /** A bare age. 1 and 2 are no rating anywhere (more likely a season or a score): unknown. */
    private fun number(s: String): Int? =
        NUMBER.find(s)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it == 0 || it in 3..21 }
}

/** What the Kids profile shows: titles rated up to [maxAge]; without a (known) rating only with [showUnrated]. */
data class KidsFilter(val maxAge: Int, val showUnrated: Boolean = false) {
    fun allows(rating: String?): Boolean = KidsRating.minAge(rating)?.let { it <= maxAge } ?: showUnrated

    /** [item] by its own rating (an episode's inherited one is filled in by [KidsLibrarySource]). */
    fun allows(item: MediaItem): Boolean = allows(item.contentRating)

    companion object {
        /** The ages offered in Settings. */
        val AGES = listOf(0, 6, 9, 12, 16)
        const val DEFAULT_AGE = 6

        /** A setup that can't be read: nothing that isn't for everyone. */
        val STRICTEST = KidsFilter(0, false)

        /** An episode / season carries its show's rating when it has none of its own. */
        fun inherits(item: MediaItem): Boolean =
            (item.type == MediaType.EPISODE || item.type == MediaType.SEASON) && item.contentRating.isNullOrBlank()

        fun ageLabel(age: Int): String = if (age == 0) "All ages (0)" else "Up to $age"
    }
}
