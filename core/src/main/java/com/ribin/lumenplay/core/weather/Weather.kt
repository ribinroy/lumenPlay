package com.ribin.lumenplay.core.weather

import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.limitedBody
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.double
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Current weather for the screensaver (as LumenTV shows it): location from the network's IP
 * (ipapi.co), conditions from Open-Meteo. Both are free, keyless and get no user data. Pure
 * Kotlin + OkHttp; the app caches the location and the last reading.
 */
enum class Sky { CLEAR, CLOUDS, RAIN, SNOW }

data class WeatherNow(val sky: Sky, val temp: Int, val isDay: Boolean, val condition: String, val fahrenheit: Boolean)

/** Where the weather is for (from the IP lookup): coordinates + a display name + country code. */
data class Place(val lat: Double, val lon: Double, val city: String? = null, val country: String? = null, val countryCode: String? = null) {
    /** "Berlin, Germany" / "Germany" / null. */
    val label: String? get() = listOfNotNull(city, country).joinToString(", ").ifBlank { null }

    /** Fahrenheit where it's the everyday unit (by the place, not the TV's language region). */
    val usesFahrenheit: Boolean? get() = countryCode?.uppercase()?.let { it in FAHRENHEIT_COUNTRIES }

    companion object { val FAHRENHEIT_COUNTRIES = setOf("US", "LR", "MM", "BS", "BZ", "KY", "PW", "FM", "MH") }
}

class WeatherClient(private val http: OkHttpClient = Http.client, private val userAgent: String = "LumenPlay") {

    /** Approximate location from the public IP; null on any failure. */
    suspend fun locate(): Place? = withContext(Dispatchers.IO) {
        runCatching {
            http.newCall(Request.Builder().url("https://ipapi.co/json/").header("User-Agent", userAgent).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                WeatherParser.location(r.limitedBody())
            }
        }.getOrNull()
    }

    /** Current conditions at [lat] / [lon]; null on any failure. */
    suspend fun current(lat: Double, lon: Double, fahrenheit: Boolean): WeatherNow? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,is_day&timezone=auto" +
                if (fahrenheit) "&temperature_unit=fahrenheit" else ""
            http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                WeatherParser.current(r.limitedBody(), fahrenheit)
            }
        }.getOrNull()
    }
}

/** Pure parsing (JVM-tested). */
object WeatherParser {
    fun location(json: String): Place? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val lat = o.double("latitude") ?: return null
        val lon = o.double("longitude") ?: return null
        return Place(lat, lon, o.str("city"), o.str("country_name"), o.str("country_code") ?: o.str("country"))
    }

    fun current(json: String, fahrenheit: Boolean): WeatherNow? {
        val cur = runCatching { Js.parseObject(json) }.getOrNull()?.obj("current") ?: return null
        val temp = cur.double("temperature_2m") ?: return null
        val code = cur.int("weather_code") ?: return null
        return WeatherNow(sky(code), Math.round(temp).toInt(), (cur.int("is_day") ?: 1) == 1, condition(code), fahrenheit)
    }

    /** WMO weather code → sky. */
    fun sky(code: Int): Sky = when (code) {
        0 -> Sky.CLEAR
        in 51..67, in 80..82, in 95..99 -> Sky.RAIN
        in 71..77, 85, 86 -> Sky.SNOW
        else -> Sky.CLOUDS
    }

    /** WMO weather code → short text. */
    fun condition(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 80 -> "Light rain"
        63, 81 -> "Rain"
        65, 82 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71, 85 -> "Light snow"
        73 -> "Snow"
        75, 86 -> "Heavy snow"
        77 -> "Snow grains"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm, hail"
        else -> "Cloudy"
    }
}
