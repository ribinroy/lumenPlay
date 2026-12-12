package com.ribin.lumenplay.data

import android.content.Context
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.weather.Place
import com.ribin.lumenplay.core.weather.WeatherClient
import com.ribin.lumenplay.core.weather.WeatherNow
import com.ribin.lumenplay.core.weather.WeatherPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Weather for the screensaver. Which place: the one saved in Settings → Weather location, else
 * the one found from the network's IP — kept for [WeatherPolicy.PLACE_MAX_AGE_MS] (the IP
 * services' quotas are per public IP, shared by every device at home), and kept after that too
 * when a new lookup fails. A reading is reused for [WeatherPolicy.READING_MAX_AGE_MS]; when every
 * weather service fails the last reading stays. The unit follows the place.
 * Web twin: tv/web/src/weather.ts.
 */
class WeatherSource(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("lumenplay_weather", Context.MODE_PRIVATE)
    private val client = WeatherClient(userAgent = "LumenPlay/${BuildConfig.VERSION_NAME}")
    private val lock = Mutex()
    @Volatile private var last: Pair<Long, Reading>? = null
    private val _saved = MutableStateFlow(readPlace(MANUAL))

    /** The weather and the place it's for. */
    data class Reading(val now: WeatherNow, val place: Place)

    /** The place saved in Settings (null = found from the network). */
    val savedPlace: StateFlow<Place?> = _saved.asStateFlow()

    suspend fun current(): Reading? = lock.withLock {
        val t = System.currentTimeMillis()
        last?.takeIf { t - it.first < WeatherPolicy.READING_MAX_AGE_MS }?.let { return@withLock it.second }
        val place = placeNow(t) ?: return@withLock last?.second
        // the unit follows the PLACE (an en-US TV in Germany still gets °C); the TV's region only
        // when the lookup didn't say which country it is
        val fahrenheit = place.usesFahrenheit ?: (Locale.getDefault().country in Place.FAHRENHEIT_COUNTRIES)
        val w = client.current(place.lat, place.lon, fahrenheit) ?: return@withLock last?.second
        Reading(w, place).also { last = t to it }
    }

    /** Settings → Weather location: places named like [query] (empty on any failure). */
    suspend fun search(query: String): List<Place> = client.searchPlaces(query)

    /** Settings → Weather location: use [place] from now on (null = find it from the network again). */
    suspend fun setSavedPlace(place: Place?) = lock.withLock {
        withContext(Dispatchers.IO) {
            prefs.edit().apply { if (place == null) clearPlace(MANUAL) else putPlace(MANUAL, place) }.apply()
        }
        _saved.value = place
        last = null // the next reading is for the new place
    }

    private suspend fun placeNow(now: Long): Place? = withContext(Dispatchers.IO) {
        readPlace(MANUAL)?.let { return@withContext it }
        val auto = readPlace(AUTO)
        val fresh = now - prefs.getLong(AUTO_AT, 0L) < WeatherPolicy.PLACE_MAX_AGE_MS
        if (auto != null && fresh) return@withContext auto
        client.locate()?.also { p -> prefs.edit().putPlace(AUTO, p).putLong(AUTO_AT, now).apply() } ?: auto
    }

    private fun readPlace(prefix: String): Place? {
        val lat = prefs.getString("${prefix}lat", null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString("${prefix}lon", null)?.toDoubleOrNull() ?: return null
        return Place(lat, lon, prefs.getString("${prefix}city", null), prefs.getString("${prefix}country", null), prefs.getString("${prefix}cc", null))
    }

    private fun android.content.SharedPreferences.Editor.putPlace(prefix: String, p: Place) =
        putString("${prefix}lat", p.lat.toString()).putString("${prefix}lon", p.lon.toString())
            .putString("${prefix}city", p.city).putString("${prefix}country", p.country).putString("${prefix}cc", p.countryCode)

    private fun android.content.SharedPreferences.Editor.clearPlace(prefix: String) =
        listOf("lat", "lon", "city", "country", "cc").fold(this) { e, k -> e.remove("$prefix$k") }

    private companion object {
        /** The IP-found place: the keys the app always used (no prefix), so a known place carries over. */
        const val AUTO = ""
        const val AUTO_AT = "auto_at"
        const val MANUAL = "manual_"
    }
}
