package app.caboose.cards

import android.content.Context
import app.caboose.agent.ToolStep
import app.caboose.data.AppLock
import app.caboose.data.Message
import app.caboose.net.Json
import app.caboose.weather.WeatherWords
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** The cards of an answer away from the screen: in a copy, a share, a PDF, read aloud and in a search. */
object CardsAside {
    /** What a card may show here: [locked] closes the rows of a health folder. */
    data class Look(val locked: Boolean = true, val hour24: Boolean = true, val now: Instant = Instant.now(), val zone: ZoneId = ZoneId.systemDefault()) {
        val clock: LocalDateTime get() = LocalDateTime.ofInstant(now, zone)
    }
    fun look(ctx: Context) = Look(AppLock.applies(ctx), android.text.format.DateFormat.is24HourFormat(ctx))

    private const val WEATHER = "weather"
    fun steps(json: String?): List<ToolStep> = json?.takeIf { "\"card\":{" in it || "\"weather\":{" in it }?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty()

    /** The cards of [steps] by their place, since some servers give every round the same ids. */
    fun drawn(steps: List<ToolStep>): List<FactCards.Drawn> = steps.flatMapIndexed { i, s ->
        listOfNotNull(s.weather?.let { FactCards.Drawn("$i", WEATHER) }, s.card?.takeIf { s.status == "done" }?.let { FactCards.Drawn("$i", it.kind, it) })
    }
    /** The cards of an answer that are shown, in their order. */
    fun placed(steps: List<ToolStep>, said: String): List<FactCards.Placed> = FactCards.arrange(drawn(steps), said)

    /** All cards under [m] as plain lines, also those that are folded: a copy cannot be opened. */
    fun lines(m: Message, look: Look): String {
        val l = steps(m.toolJson)
        return placed(l, m.content).map { p -> l[p.id.toInt()] }.joinToString("\n\n") { s ->
            (s.card?.let { FactCards.lines(FactCards.seen(it, look.locked), look.clock, look.zone) } ?: s.weather?.let { WeatherWords.lines(it, look.now, look.hour24) }.orEmpty()).joinToString("\n")
        }
    }

    private val marks = Regex("[*`\\[\\]<>#|]")
    /** [lines] where Markdown is read: every line stays a line, and a sign in a title marks nothing. */
    fun markdown(lines: String): String = if (lines.isEmpty()) "" else lines.lines().joinToString("\n") { l -> val w = marks.replace(l, ""); if (w.isBlank() || w.startsWith("- ")) w else "- $w" }

    fun aloud(m: Message, look: Look): String {
        val l = steps(m.toolJson)
        return FactCards.aloud(placed(l, m.content).filter { it.open }.mapNotNull { l[it.id.toInt()].card }.map { FactCards.seen(it, look.locked) })
    }

    fun words(json: String, look: Look): String = steps(json).mapNotNull { it.card }.joinToString("\n") { FactCards.words(it, look.locked) }
}
