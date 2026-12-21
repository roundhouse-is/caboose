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
        val hour = { h: Int -> today.atTime(h, 0).atZone(zone).toInstant().toEpochMilli() }
        fun day(n: Long, sky: String, hi: Double, lo: Double, chance: Int, wind: Double) = WeatherCard.Day(today.plusDays(n).toString(), hi, lo, sky, chance, 0.0, wind)
        return WeatherCard(Place("Ostrelde", "Nordmark"), zone.id, at, WeatherTool.units(),
            WeatherCard.Now(4.2, 1.1, "lightrain", 5.0, 9.4),
            day(0, "lightrain", 6.2, 0.8, 70, 5.0),
            listOf(Triple(11, 4.4, 70), Triple(12, 5.1, 60), Triple(13, 5.8, 40), Triple(14, 6.1, 20), Triple(15, 5.2, 10), Triple(16, 3.4, 10)).map { (h, t, c) -> WeatherCard.Hour(hour(h), t, if (c >= 40) "lightrain" else "cloudy", c) },
            listOf(day(1, "cloudy", 5.0, 0.2, 20, 3.9), day(2, "snowshowers_day", 2.0, -3.0, 60, 7.2), day(3, "fair_day", 1.0, -5.0, 0, 2.2),
                day(4, "partlycloudy_day", 3.0, -2.0, 10, 3.1), day(5, "rain", 7.0, 2.0, 80, 8.3), day(6, "cloudy", 6.0, 3.0, 30, 5.5)))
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
