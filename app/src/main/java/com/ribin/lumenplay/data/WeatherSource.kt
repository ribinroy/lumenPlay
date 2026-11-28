package com.ribin.lumenplay.data

import android.content.Context
import com.ribin.lumenplay.BuildConfig
import com.ribin.lumenplay.core.weather.WeatherClient
import com.ribin.lumenplay.core.weather.WeatherNow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Weather for the screensaver: the last good location is kept (a failed lookup at boot doesn't
 * pin a wrong place), the reading is reused for [MAX_AGE_MS]. Fahrenheit on US-region TVs.
 */
class WeatherSource(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("lumenplay_weather", Context.MODE_PRIVATE)
    private val client = WeatherClient(userAgent = "LumenPlay/${BuildConfig.VERSION_NAME}")
    private val lock = Mutex()
    @Volatile private var last: Pair<Long, WeatherNow>? = null

    suspend fun current(): WeatherNow? = lock.withLock {
        val now = System.currentTimeMillis()
        last?.takeIf { now - it.first < MAX_AGE_MS }?.let { return@withLock it.second }
        val loc = client.locate()?.also { save(it) } ?: saved() ?: return@withLock last?.second
        val fahrenheit = Locale.getDefault().country in setOf("US", "LR", "MM")
        val w = client.current(loc.first, loc.second, fahrenheit) ?: return@withLock last?.second
        last = now to w
        w
    }

    private suspend fun save(loc: Pair<Double, Double>) = withContext(Dispatchers.IO) {
        prefs.edit().putString("lat", loc.first.toString()).putString("lon", loc.second.toString()).apply()
    }

    private suspend fun saved(): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        val lat = prefs.getString("lat", null)?.toDoubleOrNull() ?: return@withContext null
        val lon = prefs.getString("lon", null)?.toDoubleOrNull() ?: return@withContext null
        lat to lon
    }

    private companion object { const val MAX_AGE_MS = 20 * 60_000L }
}
