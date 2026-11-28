package com.ribin.lumenplay.core.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherParserTest {
    @Test fun currentConditions() {
        val w = WeatherParser.current("""{"current":{"time":"2026-11-28T18:00","temperature_2m":5.6,"weather_code":61,"is_day":0}}""", false)!!
        assertEquals(6, w.temp)
        assertEquals(Sky.RAIN, w.sky)
        assertFalse(w.isDay)
        assertEquals("Light rain", w.condition)
        assertNull(WeatherParser.current("""{"current":{"weather_code":3}}""", false)) // no temperature
        assertNull(WeatherParser.current("nope", false))
    }

    @Test fun skies() {
        assertEquals(Sky.CLEAR, WeatherParser.sky(0))
        assertEquals(Sky.CLOUDS, WeatherParser.sky(2))
        assertEquals(Sky.CLOUDS, WeatherParser.sky(45))
        assertEquals(Sky.SNOW, WeatherParser.sky(73))
        assertEquals(Sky.RAIN, WeatherParser.sky(95))
    }

    @Test fun location() {
        assertEquals(52.52 to 13.4, WeatherParser.location("""{"city":"Berlin","latitude":52.52,"longitude":13.4}"""))
        assertNull(WeatherParser.location("""{"error":true,"reason":"RateLimited"}"""))
    }
}
