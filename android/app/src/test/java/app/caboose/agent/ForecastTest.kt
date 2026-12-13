package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class ForecastTest {
    private val vienna = """{"latitude":48.2,"longitude":16.35,"timezone":"Europe/Vienna","current_units":{"time":"iso8601","interval":"seconds","temperature_2m":"°C","weather_code":"wmo code"},
        "current":{"time":"2026-12-13T01:00","interval":900,"temperature_2m":4.6,"weather_code":1},
        "daily_units":{"time":"iso8601","weather_code":"wmo code","temperature_2m_max":"°C","wind_gusts_10m_max":"km/h","precipitation_probability_max":"%"},
        "daily":{"time":["2026-12-13","2026-12-14","2026-12-15"],"weather_code":[80,80,61],"temperature_2m_max":[7.1,7.1,null],"wind_gusts_10m_max":[68.4,64.4,27.0],"precipitation_probability_max":[90,95,40]}}"""

    @Test fun everyDayHasItsWeekdayAndWordsForTheSky() = assertEquals("""
        Weather from Open-Meteo. Times are those of Europe/Vienna.
        Now, Sunday 13 December 2026, 01:00: temperature 4.6 °C, mostly clear

        Sunday 13 December 2026 (today): light rain showers, temperature max 7.1 °C, wind gusts max 68.4 km/h, precipitation probability max 90%
        Monday 14 December 2026 (tomorrow): light rain showers, temperature max 7.1 °C, wind gusts max 64.4 km/h, precipitation probability max 95%
        Tuesday 15 December 2026: light rain, wind gusts max 27.0 km/h, precipitation probability max 40%
    """.trimIndent(), Forecast.read(vienna))
    @Test fun hoursAreReadAsWell() {
        val t = Forecast.read("""{"timezone":"GMT","hourly":{"time":["2026-12-14T15:00"],"temperature_2m":[3.2],"weather_code":[123]},"hourly_units":{"temperature_2m":"°C"}}""")!!
        assertTrue(t, t.endsWith("Monday 14 December 2026, 15:00: temperature 3.2 °C")); assertFalse("no day is today without the time there", "today" in t)
    }
    @Test fun otherDataStaysAsItIs() = listOf("{}", "[1]", "not json \"weather_code\"", """{"weather_code":3}""", """{"daily":{"weather_code":[3]}}""", """{"rates":{"CHF":0.93}}""").forEach { assertNull(it, Forecast.read(it)) }
}
