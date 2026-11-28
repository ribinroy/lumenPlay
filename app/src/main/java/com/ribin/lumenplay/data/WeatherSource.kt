package com.ribin.lumenplay.data

import android.content.Context
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.weather.WeatherClient
import com.ribin.lumenplay.core.weather.Place
import com.ribin.lumenplay.core.weather.WeatherNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Weather for the screensaver: the last good location is kept (a failed lookup at boot doesn't
 * pin a wrong place), the reading is reused for [MAX_AGE_MS]. The unit follows the place.
 */
class WeatherSource(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("lumenplay_weather", Context.MODE_PRIVATE)
    private val client = WeatherClient(userAgent = "LumenPlay/${BuildConfig.VERSION_NAME}")
    private val lock = Mutex()
    @Volatile private var last: Pair<Long, Reading>? = null

    /** The weather and the place it's for. */
    data class Reading(val now: WeatherNow, val place: Place)

    suspend fun current(): Reading? = lock.withLock {
        val t = System.currentTimeMillis()
        last?.takeIf { t - it.first < MAX_AGE_MS }?.let { return@withLock it.second }
        val place = client.locate()?.also { save(it) } ?: saved() ?: return@withLock last?.second
        // the unit follows the PLACE (an en-US TV in Germany still gets °C); the TV's region only
        // when the lookup didn't say which country it is
        val fahrenheit = place.usesFahrenheit ?: (Locale.getDefault().country in Place.FAHRENHEIT_COUNTRIES)
        val w = client.current(place.lat, place.lon, fahrenheit) ?: return@withLock last?.second
        val r = Reading(w, place)
        last = t to r
        r
    }

    private suspend fun save(p: Place) = withContext(Dispatchers.IO) {
        prefs.edit().putString("lat", p.lat.toString()).putString("lon", p.lon.toString())
            .putString("city", p.city).putString("country", p.country).putString("cc", p.countryCode).apply()
    }

    private suspend fun saved(): Place? = withContext(Dispatchers.IO) {
        val lat = prefs.getString("lat", null)?.toDoubleOrNull() ?: return@withContext null
        val lon = prefs.getString("lon", null)?.toDoubleOrNull() ?: return@withContext null
        Place(lat, lon, prefs.getString("city", null), prefs.getString("country", null), prefs.getString("cc", null))
    }

    private companion object { const val MAX_AGE_MS = 20 * 60_000L }
}
