package app.caboose.weather

import android.content.Context
import android.content.Intent
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.ui.ChatVm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.ZoneId

/** Debug builds only: an invented chat about the weather in Ostrelde, with the card (`seed_weather=card`) or after MET failed and the tool read the web, with no card (`failed`). */
object WeatherBuild {
    private const val ID = "seed-weather"
    private val modes = setOf("card", "failed")

    fun prep(ctx: Context, intent: Intent): String? {
        val mode = intent.getStringExtra("seed_weather")?.trim()?.lowercase()?.takeIf { it in modes } ?: return null
        val theme = intent.getStringExtra("seed_weather_theme")?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        Prefs.get(ctx).update { st ->
            val base = if (st.servers.isEmpty()) st.copy(servers = listOf(ModelServer(ModelServer.FIRST, "", "Roundhouse", key = "k"))) else st
            base.copy(onboarded = true, theme = theme ?: st.theme)
        }
        return mode
    }

    /** Ostrelde at 10:02 today, in the phone's zone: the numbers of the mockups. */
    fun card(now: Long = System.currentTimeMillis()): WeatherCard {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val at = today.atTime(10, 2).atZone(zone).toInstant().toEpochMilli().coerceAtMost(now)
        fun hourMs(d: Long, h: Int) = today.plusDays(d).atTime(h, 0).atZone(zone).toInstant().toEpochMilli()

        val todaySteps = (10..23).map { h ->
            val mm = when (h) { 10 -> 0.8; 11 -> 0.7; 12 -> 0.5; 13 -> 0.3; 14 -> 0.1; else -> 0.0 }
            val ch = when (h) { 10 -> 70; 11 -> 60; 12 -> 40; 13 -> 20; 14 -> 10; 15 -> 10; else -> 0 }
            val temp = when (h) { 10 -> 4.2; 11 -> 4.4; 12 -> 5.1; 13 -> 5.8; 14 -> 6.1; 15 -> 5.2; 16 -> 3.4; 17 -> 2.8; 18 -> 2.2; 19 -> 1.9; 20 -> 1.6; 21 -> 1.3; 22 -> 1.0; else -> 0.8 }
            WeatherCard.Step(hourMs(0, h), 1, temp, sky = if (ch >= 40) "lightrain" else "cloudy", chance = ch, mm = mm, wind = 3.9, gust = 7.0)
        }
        val tomorrowSteps = (0..23).map { h ->
            val mm = if (h == 8 || h == 9) 0.1 else 0.0
            val ch = when (h) { in 6..7 -> 10; in 8..9 -> 20; in 10..12 -> 10; else -> 0 }
            val temp = when (h) { 0 -> 0.6; 1 -> 0.5; 2 -> 0.3; 3 -> 0.2; 4 -> 0.4; 5 -> 0.7; 6 -> 1.0; 7 -> 1.3; 8 -> 2.0; 9 -> 3.0; 10 -> 4.0; 11 -> 5.0; 12 -> 5.9; 13 -> 5.8; 14 -> 5.1; 15 -> 4.2; 16 -> 3.4; 17 -> 2.6; 18 -> 1.9; 19 -> 1.2; 20 -> 0.7; 21 -> 0.3; 22 -> 0.0; else -> -0.2 }
            val sky = when (h) { 9 -> "lightrain"; in 10..12 -> "partlycloudy_day"; 13 -> "fair_day"; else -> "cloudy" }
            WeatherCard.Step(hourMs(1, h), 1, temp, sky = sky, chance = ch, mm = mm, wind = 3.9, gust = 6.1)
        }
        val mixedSteps = (0..5).map { h ->
            val mm = if (h <= 2) 0.3 else 0.0
            val ch = if (h <= 2) 40 else 20
            WeatherCard.Step(hourMs(2, h), 1, -3.0 + h * 0.4, sky = if (h <= 4) "snowshowers_day" else "cloudy", chance = ch, mm = mm, wind = 6.5, gust = 10.5)
        } + listOf(
            WeatherCard.Step(hourMs(2, 6), 6, 0.8, high = 2.0, low = -1.2, sky = "snowshowers_day", chance = 60, mm = 1.2, wind = 7.2, gust = 11.4),
            WeatherCard.Step(hourMs(2, 12), 6, 1.8, high = 2.1, low = 0.2, sky = "partlycloudy_day", chance = 30, mm = 0.7, wind = 6.1, gust = 9.8),
            WeatherCard.Step(hourMs(2, 18), 6, -0.8, high = 0.2, low = -2.2, sky = "cloudy", chance = 20, mm = 0.3, wind = 4.8, gust = 8.1),
        )
        fun sixDaySteps(n: Long, sky: String, base: Double, hiOff: Double, loOff: Double, chance: Int, mmEach: Double, wind: Double, gust: Double?) =
            listOf(0, 6, 12, 18).mapIndexed { i, h ->
                val t = base + listOf(-1.5, 0.5, 2.0, -0.5)[i]
                WeatherCard.Step(hourMs(n, h), 6, t, high = t + hiOff, low = t - loOff, sky = sky, chance = chance, mm = mmEach, wind = wind, gust = gust)
            }

        fun day(n: Long, sky: String, hi: Double, lo: Double, chance: Int, amountMm: Double, wind: Double, gust: Double?, steps: List<WeatherCard.Step>) =
            WeatherCard.Day(today.plusDays(n).toString(), hi, lo, sky, chance, 0.0, wind, amountMm = amountMm, gust = gust, steps = steps)

        return WeatherCard(
            Place("Ostrelde", "Nordmark"), zone.id, at, WeatherTool.units(),
            WeatherCard.Now(4.2, 1.1, "lightrain", 5.0, 9.4),
            day(0, "lightrain", 6.2, 0.8, 70, 2.4, 3.9, 7.0, todaySteps),
            listOf(Triple(11, 4.4, 70), Triple(12, 5.1, 60), Triple(13, 5.8, 40), Triple(14, 6.1, 20), Triple(15, 5.2, 10), Triple(16, 3.4, 10)).map { (h, t, c) ->
                WeatherCard.Hour(hourMs(0, h), t, if (c >= 40) "lightrain" else "cloudy", c)
            },
            listOf(
                day(1, "partlycloudy_day", 6.0, -1.0, 20, 0.2, 3.9, 6.1, tomorrowSteps),
                day(2, "snowshowers_day", 2.0, -3.0, 60, 3.1, 7.2, 11.4, mixedSteps),
                day(3, "fair_day", 1.0, -5.0, 0, 0.0, 2.2, null, sixDaySteps(3, "fair_day", -1.5, 1.0, 1.2, 0, 0.0, 2.2, null)),
                day(4, "cloudy", 3.0, -2.0, 40, 0.9, 5.0, 7.8, sixDaySteps(4, "cloudy", 0.5, 1.2, 1.0, 40, 0.225, 5.0, 7.8)),
                day(5, "rain", 7.0, 2.0, 80, 6.8, 8.3, 13.3, sixDaySteps(5, "rain", 4.5, 1.5, 1.2, 80, 1.7, 8.3, 13.3)),
                day(6, "partlycloudy_day", 5.0, 0.0, 20, 0.3, 4.4, null, sixDaySteps(6, "partlycloudy_day", 2.5, 1.4, 1.1, 20, 0.075, 4.4, null)),
            ),
        )
    }

    fun read(ctx: Context, intent: Intent, chat: ChatVm): String? {
        val mode = intent.getStringExtra("seed_weather")?.trim()?.lowercase()?.takeIf { it in modes } ?: return null
        runBlocking(Dispatchers.IO) {
            val dao = AppDb.get(ctx).dao()
            dao.deleteMessages(ID); dao.deleteConversation(ID)
            val now = System.currentTimeMillis()
            dao.upsert(Conversation(ID, "Weather today", now - 60_000L, now))
            dao.insert(Message(conversationId = ID, role = "user", content = "What is the weather today?", createdAt = now - 50_000L))
            val (answer, steps) = if (mode == "card") {
                val c = card(now)
                "Light rain in Ostrelde until about 14:00, then dry and colder tonight, down to 1°. Take a jacket." to
                    listOf(ToolStep("seed-weather-1", WeatherTool.LABEL, "{}", "done", WeatherWords.text(c), 420, weather = c))
            } else {
                "Light rain in Ostrelde this morning, about 4°, then dry after 14:00, says example.org. High of 6°, low of 1°." to
                    listOf(ToolStep("seed-weather-1", WeatherTool.LABEL, "{\"place\":\"Ostrelde\"}", "done", "Weather for Ostrelde, Nordmark from a web search, because MET Norway did not answer. No card is shown, so give the main numbers in the answer and name the site.\n\nSearch results:\n1. Ostrelde weather - https://example.org/ostrelde", 6_600))
            }
            dao.insert(Message(conversationId = ID, role = "assistant", content = answer, createdAt = now - 40_000L, toolJson = SavedSteps.encode(steps)))
        }
        chat.open(ID)
        return ID
    }
}
