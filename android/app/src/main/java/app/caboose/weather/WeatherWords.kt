package app.caboose.weather

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A forecast in words: for the model, for the card and for a screen reader. Both phones write the same, see `weather.json`. */
object WeatherWords {
    const val SOURCE = "MET Norway"
    const val CREDIT = "Data from MET Norway"
    /** Where the data comes from, for the step details: the licence asks for a credit and welcomes a link. */
    const val LINK = "https://api.met.no/"
    private val hm = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val long = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH)
    private val dayLong = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    private val dayShort = DateTimeFormatter.ofPattern("EEE d", Locale.ENGLISH)
    private val asOfOld = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH)
    private val saidOld = DateTimeFormatter.ofPattern("EEEE d MMMM, HH:mm", Locale.ENGLISH)
    /** The phone's 12-hour clock: a time on its own, an hour in the narrow row, and both after a day. */
    private val hm12 = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    private val hour12 = DateTimeFormatter.ofPattern("h a", Locale.ENGLISH)
    private val asOfOld12 = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)
    private val saidOld12 = DateTimeFormatter.ofPattern("EEEE d MMMM, h:mm a", Locale.ENGLISH)

    private fun WeatherCard.z(): ZoneId = runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault())
    private fun WeatherCard.local() = Instant.ofEpochMilli(at).atZone(z())
    private fun cap(s: String) = s.replaceFirstChar { it.uppercaseChar() }
    private fun WeatherCard.deg(c: Double) = "${units.temp(c)} ${units.degrees}"
    private fun WeatherCard.rainText(d: WeatherCard.Day) = d.chance?.let { "rain chance $it%" } ?: "rain ${units.rain(d.mm)}"
    private fun WeatherCard.hourRain(h: WeatherCard.Hour) = h.chance?.let { "$it%" } ?: units.rain(h.mm)

    /** What the model reads. The last line is part of the result, not of the prompt, so the prefix stays the same. */
    fun text(c: WeatherCard): String {
        val now = c.local()
        val p = c.place
        val head = (if (p.name.isNotEmpty()) "Weather for ${p.name}" + (if (p.region.isNotEmpty()) ", ${p.region}" else "") + (if (p.near) ", where the user is" else "") + ", from $SOURCE."
            else "Weather where the user is, from $SOURCE.") +
            " Local time ${long.format(now)} (UTC${now.offset.id.let { if (it == "Z") "+00:00" else it }})."
        val n = c.now
        val nowParts = listOfNotNull(c.deg(n.temp), n.feels?.let { "feels like ${c.deg(it)}" }, Sky.words(n.sky), "wind ${c.units.wind(n.wind)} ${c.units.speed}", n.gust?.let { "gusts ${c.units.wind(it)} ${c.units.speed}" })
        val lines = mutableListOf(head, "Now: " + nowParts.joinToString(", ") + ".", "Today: high ${c.deg(c.today.high)}, low ${c.deg(c.today.low)}, ${c.rainText(c.today)}.")
        if (c.hours.isNotEmpty()) lines += "Next hours: " + c.hours.joinToString("; ") { h ->
            listOfNotNull(hm.format(Instant.ofEpochMilli(h.at).atZone(c.z())), c.deg(h.temp), Sky.words(h.sky), c.hourRain(h)).joinToString(" ")
        } + "."
        val today = now.toLocalDate()
        for (d in c.days) {
            val date = LocalDate.parse(d.date)
            val near = if (date == today.plusDays(1)) " (tomorrow)" else ""
            lines += dayLong.format(date) + near + ": " + listOfNotNull(Sky.words(d.sky), "${c.deg(d.high)} / ${c.deg(d.low)}", c.rainText(d), "wind ${c.units.wind(d.wind)} ${c.units.speed}").joinToString(", ") + "."
        }
        lines += "The person sees these numbers on a card under your answer. Answer in one or two sentences."
        return lines.joinToString("\n")
    }

    data class HourLine(val time: String, val temp: String, val rain: String)
    data class DayLine(val day: String, val sky: String, val temps: String, val more: String)
    data class Lines(
        val head: String, val asOf: String, val temp: String, val sky: String, val feels: String, val today: String, val rainLabel: String, val rain: String,
        val wind: String, val hoursLabel: String, val hours: List<HourLine>, val days: List<DayLine>, val more: String, val credit: String,
        val dayLabel: String = "Today",
    ) {
        /** The source and the time in one, for Live. */
        val source get() = CREDIT.removePrefix("Data from ") + ", " + asOf.removePrefix("As of ")
    }

    private fun old(c: WeatherCard, seen: Instant) = seen.atZone(c.z()).toLocalDate() != c.local().toLocalDate()
    private fun kind(sky: String?) = if (Sky.snows(sky)) "Snow" else "Rain"

    /** The focused future day on [c], when [c.focus] names a day in [c.days] after the card's own local date. */
    fun focusDay(c: WeatherCard): WeatherCard.Day? {
        val f = c.focus?.takeIf { it.isNotEmpty() } ?: return null
        val date = runCatching { LocalDate.parse(f) }.getOrNull() ?: return null
        if (!date.isAfter(c.local().toLocalDate())) return null
        return c.days.firstOrNull { it.date == f }
    }

    private fun dayLabel(d: WeatherCard.Day, today: LocalDate): String {
        val date = LocalDate.parse(d.date)
        return if (date == today.plusDays(1)) "Tomorrow" else dayShort.format(date)
    }

    /** The card as it reads at [seen]: a card of another day says which day. */
    fun card(c: WeatherCard, seen: Instant, hour24: Boolean = true): Lines {
        val now = c.local(); val u = c.units
        val hm = if (hour24) hm else hm12; val hour = if (hour24) this.hm else hour12; val asOfOld = if (hour24) asOfOld else asOfOld12
        val days = c.days.map { d ->
            DayLine(dayShort.format(LocalDate.parse(d.date)), cap(Sky.words(d.sky).orEmpty()), "${u.temp(d.high)}° / ${u.temp(d.low)}°",
                kind(d.sky) + " " + (d.chance?.let { "$it%" } ?: u.rain(d.mm)) + " · wind ${u.wind(d.wind)} ${u.speed}")
        }
        val focus = focusDay(c)
        if (focus != null) {
            val label = dayLabel(focus, now.toLocalDate())
            return Lines(
                head = "Weather · " + c.place.name.ifEmpty { "where you are" },
                asOf = "As of " + if (old(c, seen)) asOfOld.format(now) else hm.format(now),
                temp = "${u.temp(focus.high)}°",
                sky = cap(Sky.words(focus.sky).orEmpty()),
                feels = "Low ${u.temp(focus.low)}°",
                today = "High ${u.temp(focus.high)}° · Low ${u.temp(focus.low)}°",
                rainLabel = kind(focus.sky),
                rain = focus.chance?.let { "$it% chance" } ?: u.rain(focus.mm),
                wind = "${u.wind(focus.wind)} ${u.speed}",
                hoursLabel = "$label · " + if (c.focusHours.isNotEmpty() && c.focusHours.all { it.chance != null }) "rain chance" else "rain",
                hours = c.focusHours.map { h -> HourLine(hour.format(Instant.ofEpochMilli(h.at).atZone(c.z())), "${u.temp(h.temp)}°", c.hourRain(h)) },
                days = days,
                more = "Hours and ${c.days.size} days",
                credit = CREDIT,
                dayLabel = label,
            )
        }
        return Lines(
            head = "Weather · " + c.place.name.ifEmpty { "where you are" },
            asOf = "As of " + if (old(c, seen)) asOfOld.format(now) else hm.format(now),
            temp = "${u.temp(c.now.temp)}°",
            sky = cap(Sky.words(c.now.sky).orEmpty()),
            feels = c.now.feels?.let { "Feels like ${u.temp(it)}°" }.orEmpty(),
            today = "High ${u.temp(c.today.high)}° · Low ${u.temp(c.today.low)}°",
            rainLabel = kind(c.now.sky),
            rain = c.today.chance?.let { "$it% chance" } ?: u.rain(c.today.mm),
            wind = "${u.wind(c.now.wind)} ${u.speed}" + c.now.gust?.let { ", gusts ${u.wind(it)}" }.orEmpty(),
            hoursLabel = "Next hours · " + if (c.hours.all { it.chance != null }) "rain chance" else "rain",
            hours = c.hours.map { h -> HourLine(hour.format(Instant.ofEpochMilli(h.at).atZone(c.z())), "${u.temp(h.temp)}°", c.hourRain(h)) },
            days = days,
            more = "Next hours and ${c.days.size} days",
            credit = CREDIT,
        )
    }

    /** What the card shows before it is opened, as plain lines, for a copy and a share. */
    fun lines(c: WeatherCard, seen: Instant, hour24: Boolean = true): List<String> = card(c, seen, hour24).let { l ->
        listOf(l.head + ". " + l.asOf, listOf(l.temp, l.sky, l.feels).filter { it.isNotEmpty() }.joinToString(", "), "${l.dayLabel}: " + l.today.replace(" · ", ", "), "${l.rainLabel}: ${l.rain}", "Wind: ${l.wind}", l.credit)
    }

    /** The card for a screen reader, in one sentence. */
    fun spoken(c: WeatherCard, seen: Instant, hour24: Boolean = true): String {
        val hm = if (hour24) hm else hm12; val saidOld = if (hour24) saidOld else saidOld12
        val u = c.units
        val focus = focusDay(c)
        return buildString {
            append(if (c.place.name.isNotEmpty()) "Weather for ${c.place.name}" else "Weather where you are")
            append(", as of ").append(if (old(c, seen)) saidOld.format(c.local()) else hm.format(c.local())).append(". ")
            if (focus != null) {
                val k = kind(focus.sky).lowercase()
                append(dayLabel(focus, c.local().toLocalDate()))
                Sky.words(focus.sky)?.let { append(", ").append(it) }
                append(", high ${u.temp(focus.high)}, low ${u.temp(focus.low)}, ")
                append(focus.chance?.let { "$it percent chance of $k" } ?: "${u.rainSaid(focus.mm)} of $k")
                append(". Wind ${u.wind(focus.wind)} ${u.speedSaid}.")
            } else {
                val n = c.now; val k = kind(n.sky).lowercase()
                append("${u.temp(n.temp)} degrees")
                Sky.words(n.sky)?.let { append(", ").append(it) }
                n.feels?.let { append(", feels like ${u.temp(it)}") }
                append(". Today high ${u.temp(c.today.high)}, low ${u.temp(c.today.low)}, ")
                append(c.today.chance?.let { "$it percent chance of $k" } ?: "${u.rainSaid(c.today.mm)} of $k")
                append(". Wind ${u.wind(n.wind)} ${u.speedSaid}")
                n.gust?.let { append(", gusts ${u.wind(it)}") }
                append(".")
            }
        }
    }
}
