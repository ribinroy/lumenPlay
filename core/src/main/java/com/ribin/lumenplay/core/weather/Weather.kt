package com.ribin.lumenplay.core.weather

import com.ribin.lumenplay.core.net.Http
import com.ribin.lumenplay.core.net.exchange
import com.ribin.lumenplay.core.net.runSuspendCatching
import com.ribin.lumenplay.core.util.Js
import com.ribin.lumenplay.core.util.arr
import com.ribin.lumenplay.core.util.bool
import com.ribin.lumenplay.core.util.double
import com.ribin.lumenplay.core.util.int
import com.ribin.lumenplay.core.util.obj
import com.ribin.lumenplay.core.util.objects
import com.ribin.lumenplay.core.util.str
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Current weather for the screensaver (as LumenTV shows it). Every service is free and keyless
 * and gets no user data; their quotas count per public IP, so each has a backup:
 *  - the place from the network's IP: ipapi.co, else ipwho.is, else geojs.io (or a city the
 *    user saved in Settings, found with Open-Meteo's geocoding);
 *  - the conditions: Open-Meteo, else MET Norway (api.met.no), else wttr.in.
 * Every provider's answer is turned into a WMO weather code, so [WeatherParser.sky] /
 * [WeatherParser.condition] read the same whichever answered. Pure Kotlin + OkHttp; the app
 * keeps the place ([WeatherPolicy]) and the last reading. Web twin: tv/web/src/weather.ts.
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

/** How long the app keeps what it found. */
object WeatherPolicy {
    /** An IP-found place is asked for again after this (a day: the IP services' quotas are small). */
    const val PLACE_MAX_AGE_MS = 24 * 60 * 60_000L
    /** A reading is reused this long. */
    const val READING_MAX_AGE_MS = 20 * 60_000L
}

class WeatherClient(private val http: OkHttpClient = Http.client, private val userAgent: String = "LumenPlay") {

    /** Approximate location from the public IP, trying each service in turn; null when all fail. */
    suspend fun locate(): Place? =
        get("https://ipapi.co/json/", WeatherParser::location)
            ?: get("https://ipwho.is/", WeatherParser::ipwho)
            ?: get("https://get.geojs.io/v1/ip/geo.json", WeatherParser::geojs)

    /** Current conditions at [lat] / [lon], trying each service in turn; null when all fail. */
    suspend fun current(lat: Double, lon: Double, fahrenheit: Boolean): WeatherNow? {
        val unit = if (fahrenheit) "&temperature_unit=fahrenheit" else ""
        return get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,is_day&timezone=auto$unit") { WeatherParser.current(it, fahrenheit) }
            ?: get("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=${round4(lat)}&lon=${round4(lon)}") { WeatherParser.metNo(it, fahrenheit) }
            ?: get("https://wttr.in/${round4(lat)},${round4(lon)}?format=j1") { WeatherParser.wttr(it, fahrenheit) }
    }

    /** Places named like [query] (Settings → Weather location), best match first; empty on any failure. */
    suspend fun searchPlaces(query: String): List<Place> {
        val q = query.trim().takeIf { it.length >= 2 } ?: return emptyList()
        val url = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", q).addQueryParameter("count", "8").addQueryParameter("language", "en").build()
        return get(url.toString(), WeatherParser::places).orEmpty()
    }

    private suspend fun <T> get(url: String, parse: (String) -> T?): T? = runSuspendCatching {
        val r = http.exchange(Request.Builder().url(url).header("User-Agent", userAgent).build())
        if (r.isSuccessful) parse(r.text) else null
    }.getOrNull()

    /** MET Norway asks for at most 4 decimals (better cache hits; ~10 m is plenty). */
    private fun round4(v: Double) = Math.round(v * 10_000) / 10_000.0
}

/** Pure parsing (JVM-tested). */
object WeatherParser {
    fun location(json: String): Place? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val lat = o.double("latitude") ?: return null
        val lon = o.double("longitude") ?: return null
        return Place(lat, lon, o.str("city"), o.str("country_name"), o.str("country_code") ?: o.str("country"))
    }

    /** ipwho.is: `success` false on any failure (rate limit included). */
    fun ipwho(json: String): Place? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        if (o.bool("success") == false) return null
        val lat = o.double("latitude") ?: return null
        val lon = o.double("longitude") ?: return null
        return Place(lat, lon, o.str("city"), o.str("country"), o.str("country_code"))
    }

    /** get.geojs.io: coordinates as strings. */
    fun geojs(json: String): Place? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val lat = o.double("latitude") ?: return null
        val lon = o.double("longitude") ?: return null
        return Place(lat, lon, o.str("city"), o.str("country"), o.str("country_code"))
    }

    /** Open-Meteo geocoding → places ("Kochi, Kerala, India" shows as city "Kochi, Kerala"). */
    fun places(json: String): List<Place> {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return emptyList()
        return o.arr("results")?.objects().orEmpty().mapNotNull { r ->
            val lat = r.double("latitude") ?: return@mapNotNull null
            val lon = r.double("longitude") ?: return@mapNotNull null
            val name = r.str("name") ?: return@mapNotNull null
            val region = r.str("admin1")?.takeIf { it != name }
            Place(lat, lon, listOfNotNull(name, region).joinToString(", "), r.str("country"), r.str("country_code"))
        }
    }

    /** MET Norway locationforecast (compact): the first hour's temperature (°C) and symbol. */
    fun metNo(json: String, fahrenheit: Boolean): WeatherNow? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val first = o.obj("properties")?.arr("timeseries")?.objects()?.firstOrNull()?.obj("data") ?: return null
        val c = first.obj("instant")?.obj("details")?.double("air_temperature") ?: return null
        val symbol = (first.obj("next_1_hours") ?: first.obj("next_6_hours"))?.obj("summary")?.str("symbol_code") ?: return null
        val code = metNoCode(symbol)
        val temp = if (fahrenheit) c * 9 / 5 + 32 else c
        return WeatherNow(sky(code), Math.round(temp).toInt(), !symbol.endsWith("_night"), condition(code), fahrenheit)
    }

    /** wttr.in (format=j1): current_condition[0]; it doesn't say day or night (day assumed). */
    fun wttr(json: String, fahrenheit: Boolean): WeatherNow? {
        val o = runCatching { Js.parseObject(json) }.getOrNull() ?: return null
        val cur = o.arr("current_condition")?.objects()?.firstOrNull() ?: return null
        val temp = cur.double(if (fahrenheit) "temp_F" else "temp_C") ?: return null
        val code = wttrCode(cur.int("weatherCode") ?: return null)
        return WeatherNow(sky(code), Math.round(temp).toInt(), true, condition(code), fahrenheit)
    }

    /** MET Norway symbol ("lightrainshowers_day", "partlycloudy_night", …) → WMO code. */
    fun metNoCode(symbol: String): Int {
        val s = symbol.substringBefore('_')
        val light = s.startsWith("light")
        val heavy = s.startsWith("heavy")
        return when {
            s == "clearsky" -> 0
            s == "fair" -> 1
            s == "partlycloudy" -> 2
            s == "cloudy" -> 3
            s == "fog" -> 45
            "thunder" in s -> 95
            "sleet" in s -> 66
            "snow" in s -> if ("showers" in s) (if (heavy) 86 else 85) else if (light) 71 else if (heavy) 75 else 73
            "rain" in s -> if ("showers" in s) (if (light) 80 else if (heavy) 82 else 81) else if (light) 61 else if (heavy) 65 else 63
            else -> 3
        }
    }

    /** wttr.in's World Weather Online condition code → WMO code. */
    fun wttrCode(code: Int): Int = when (code) {
        113 -> 0
        116 -> 2
        119, 122 -> 3
        143, 248, 260 -> 45
        263, 266 -> 51
        176, 293, 296, 353 -> 61
        299, 302, 356 -> 63
        305, 308, 359 -> 65
        281, 284, 311, 314, 182, 185, 317, 320, 350, 362, 365, 374, 377 -> 66
        179, 227, 323, 326, 368 -> 71
        329, 332, 371 -> 73
        230, 335, 338, 395 -> 75
        200, 386, 389, 392 -> 95
        else -> 3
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
