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
    fun zoneOf(c: WeatherCard): ZoneId = c.z()
    private fun WeatherCard.local() = Instant.ofEpochMilli(at).atZone(z())
    private fun cap(s: String) = s.replaceFirstChar { it.uppercaseChar() }
    private fun WeatherCard.deg(c: Double) = "${units.temp(c)} ${units.degrees}"
    private fun WeatherCard.rainText(d: WeatherCard.Day) = d.chance?.let { "rain chance $it%" } ?: "rain ${units.rain(d.mm)}"
    private fun WeatherCard.hourRain(h: WeatherCard.Hour) = h.chance?.let { "$it%" } ?: units.rain(h.mm)

    enum class Cadence { NONE, HOURLY, MIXED, SIX_HOURLY }
    enum class Metric { TEMP, RAIN, WIND }
    data class DayWindow(
        val hourly: List<WeatherCard.Step>,
        val totalHourly: Int,
        val sixHour: List<WeatherCard.Step>,
        val truncated: Boolean,
        val showCollapseFooter: Boolean,
    )

    /** Effective stored rain amount in mm; guards legacy cards that wrote mm = 0.0 alongside chance without amountMm. */
    fun effectiveMm(d: WeatherCard.Day): Double? = when {
        d.amountMm != null -> d.amountMm
        d.steps.isNotEmpty() -> null
        d.chance == null -> d.mm
        else -> null
    }

    fun rainSummary(chance: Int?, mm: Double?, units: Units): String = when {
        chance != null && mm != null -> "$chance% chance · ${units.rain(mm)}"
        mm != null -> units.rain(mm)
        chance != null -> "$chance% chance"
        else -> "Not given"
    }

    fun rainCompact(chance: Int?, mm: Double?, units: Units): String = when {
        chance != null && mm != null -> "$chance% · ${units.rain(mm)}"
        mm != null -> units.rain(mm)
        chance != null -> "$chance%"
        else -> "Not given"
    }

    fun rainSpoken(chance: Int?, mm: Double?, units: Units, kindLower: String): String = when {
        chance != null && mm != null -> "$chance percent chance, ${units.rainSaid(mm)} of $kindLower"
        mm != null -> "${units.rainSaid(mm)} of $kindLower"
        chance != null -> "$chance percent chance of $kindLower"
        else -> "$kindLower not given"
    }

    fun rainStepSpoken(chance: Int?, mm: Double?, units: Units, kindLower: String): String = when {
        chance != null && mm != null -> "$chance percent chance, ${units.rainSaid(mm)}"
        mm != null -> units.rainSaid(mm)
        chance != null -> "$chance percent chance"
        else -> "$kindLower not given"
    }

    fun dayShortText(date: String): String = dayShort.format(LocalDate.parse(date))
    fun daySpokenText(date: String): String = dayLong.format(LocalDate.parse(date))
    fun rainKind(sky: String?): String = kind(sky)

    fun cadence(steps: List<WeatherCard.Step>): Cadence {
        val has1 = steps.any { it.span == 1 }
        val has6 = steps.any { it.span == 6 }
        return when {
            has1 && has6 -> Cadence.MIXED
            has1 -> Cadence.HOURLY
            has6 -> Cadence.SIX_HOURLY
            else -> Cadence.NONE
        }
    }

    fun cadenceLabel(steps: List<WeatherCard.Step>): String = when (cadence(steps)) {
        Cadence.HOURLY -> "Hourly"
        Cadence.MIXED -> "Hourly, then every 6 hours"
        Cadence.SIX_HOURLY -> "Every 6 hours"
        Cadence.NONE -> ""
    }

    fun timelineHeader(d: WeatherCard.Day): String {
        val label = cadenceLabel(d.steps)
        return if (label.isEmpty()) dayShortText(d.date) else "${dayShortText(d.date)} · $label"
    }

    fun timelineHeaderSpoken(d: WeatherCard.Day): String = when (cadence(d.steps)) {
        Cadence.HOURLY -> "${daySpokenText(d.date)}, hourly"
        Cadence.MIXED -> "${daySpokenText(d.date)}, hourly, then every 6 hours"
        Cadence.SIX_HOURLY -> "${daySpokenText(d.date)}, every 6 hours"
        Cadence.NONE -> daySpokenText(d.date)
    }

    fun sixHourDivider(steps: List<WeatherCard.Step>, zone: ZoneId, hour24: Boolean): String? {
        if (cadence(steps) != Cadence.MIXED) return null
        val first6 = steps.firstOrNull { it.span == 6 } ?: return null
        val fmt = if (hour24) hm else hour12
        return "Every 6 hours from ${fmt.format(Instant.ofEpochMilli(first6.at).atZone(zone))}"
    }

    fun stepTime(step: WeatherCard.Step, zone: ZoneId, hour24: Boolean): String {
        val fmt = if (hour24) hm else hour12
        val start = Instant.ofEpochMilli(step.at).atZone(zone)
        return if (step.span == 6) "${fmt.format(start)}-${fmt.format(start.plusHours(6))}" else fmt.format(start)
    }

    fun stepTimeSpoken(step: WeatherCard.Step, zone: ZoneId, hour24: Boolean): String {
        val fmt = if (hour24) hm else hour12
        val start = Instant.ofEpochMilli(step.at).atZone(zone)
        return if (step.span == 6) "${fmt.format(start)} to ${fmt.format(start.plusHours(6))}" else fmt.format(start)
    }

    fun stepTempRange(step: WeatherCard.Step, units: Units): String? {
        if (step.span != 6) return null
        val lo = step.low ?: return null
        val hi = step.high ?: return null
        val loD = units.temp(lo)
        val hiD = units.temp(hi)
        return if (loD != hiD) "$loD° to $hiD°" else null
    }

    /** Slices hourly steps to 8 daytime hours starting at local 06:00 when more than 8 hourly steps exist. */
    fun dayWindow(steps: List<WeatherCard.Step>, zone: ZoneId, showAll: Boolean): DayWindow {
        val allHourly = steps.filter { it.span == 1 }
        val sixHour = steps.filter { it.span == 6 }
        val needsToggle = allHourly.size > 8
        val visibleHourly = if (needsToggle && !showAll) {
            val startIdx = allHourly.indexOfFirst { Instant.ofEpochMilli(it.at).atZone(zone).hour >= 6 }
            when {
                startIdx >= 0 && startIdx + 8 <= allHourly.size -> allHourly.subList(startIdx, startIdx + 8)
                startIdx >= 0 -> allHourly.drop((allHourly.size - 8).coerceAtLeast(0))
                else -> allHourly.take(8)
            }
        } else allHourly
        val truncated = needsToggle && !showAll
        return DayWindow(
            hourly = visibleHourly,
            totalHourly = allHourly.size,
            sixHour = sixHour,
            truncated = truncated,
            showCollapseFooter = visibleHourly.size + sixHour.size > 8 || truncated,
        )
    }

    /** Upcoming steps for Today's Next hours block (up to 6 rows). */
    fun nextTodaySteps(c: WeatherCard): List<WeatherCard.Step> {
        if (c.today.steps.isEmpty()) return emptyList()
        return c.today.steps.filter { it.at > c.at }.ifEmpty { c.today.steps }.take(6)
    }

    /** Normalized [start, end] bar range inside [min, max], keeping a visible mark when low equals high. */
    fun barRange(low: Double, high: Double, min: Double, max: Double): Pair<Float, Float> {
        if (max <= min) return 0.44f to 0.56f
        val span = max - min
        if (high <= low) {
            val center = ((low - min) / span).toFloat().coerceIn(0f, 1f)
            val start = (center - 0.05f).coerceIn(0f, 0.90f)
            return start to (start + 0.10f).coerceAtMost(1f)
        }
        val rawStart = ((low - min) / span).toFloat().coerceIn(0f, 1f)
        val rawEnd = ((high - min) / span).toFloat().coerceIn(0f, 1f)
        if (rawEnd - rawStart >= 0.06f) return rawStart to rawEnd
        val start = rawStart.coerceAtMost(0.94f)
        return start to (start + 0.06f).coerceAtMost(1f)
    }

    fun rainFill(chance: Int?, mm: Double?, useChance: Boolean, maxMm: Double, floorMm: Double): Float =
        if (useChance) {
            if (chance == null || chance <= 0) 0f else (chance / 100f).coerceIn(0f, 1f)
        } else {
            val denom = maxOf(maxMm, floorMm)
            if (mm == null || mm <= 0.0) 0f else (mm / denom).toFloat().coerceIn(0f, 1f)
        }

    fun windScale(speedsMs: List<Double>, units: Units): Double {
        val floor = if (units == Units.METRIC) 20.0 else 12.0
        val peak = speedsMs.maxOfOrNull { units.wind(it).toDouble() } ?: 0.0
        return maxOf(peak, floor)
    }

    fun windFill(speedMs: Double?, scaleDisplay: Double, units: Units): Float {
        if (speedMs == null || scaleDisplay <= 0.0) return 0f
        val v = units.wind(speedMs)
        if (v <= 0) return 0f
        return (v / scaleDisplay).toFloat().coerceIn(0f, 1f)
    }

    fun dayRowSpoken(d: WeatherCard.Day, metric: Metric, units: Units, hasSteps: Boolean): String {
        val parts = mutableListOf(daySpokenText(d.date))
        val k = kind(d.sky).lowercase(Locale.ROOT)
        when (metric) {
            Metric.TEMP -> {
                Sky.words(d.sky)?.let { parts += it }
                parts += "high ${units.temp(d.high)}, low ${units.temp(d.low)}"
            }
            Metric.RAIN -> {
                parts += "$k ${rainStepSpoken(d.chance, effectiveMm(d), units, k)}"
            }
            Metric.WIND -> {
                parts += buildString {
                    append("wind ${units.wind(d.wind)} ${units.speedSaid}")
                    d.gust?.let { append(", gusts ${units.wind(it)}") }
                }
            }
        }
        if (hasSteps) {
            when (cadence(d.steps)) {
                Cadence.HOURLY -> parts += "hourly steps"
                Cadence.MIXED -> parts += "hourly, then every 6 hours"
                Cadence.SIX_HOURLY -> parts += "every 6 hours"
                Cadence.NONE -> Unit
            }
        }
        return parts.joinToString(", ") + "."
    }

    fun stepSpoken(s: WeatherCard.Step, zone: ZoneId, hour24: Boolean, metric: Metric, units: Units): String {
        val parts = mutableListOf(stepTimeSpoken(s, zone, hour24))
        Sky.words(s.sky)?.let { parts += it }
        when (metric) {
            Metric.TEMP -> {
                parts += "${units.temp(s.temp)} degrees"
                if (s.span == 6 && s.low != null && s.high != null) {
                    val loD = units.temp(s.low)
                    val hiD = units.temp(s.high)
                    if (loD != hiD) parts += "range $loD to $hiD"
                }
            }
            Metric.RAIN -> {
                parts += rainStepSpoken(s.chance, s.mm, units, kind(s.sky).lowercase(Locale.ROOT))
            }
            Metric.WIND -> {
                parts += s.wind?.let { w ->
                    buildString {
                        append("wind ${units.wind(w)} ${units.speedSaid}")
                        s.gust?.let { append(", gusts ${units.wind(it)}") }
                    }
                } ?: "wind not given"
            }
        }
        return parts.joinToString(", ") + "."
    }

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
            val dayRain = rainCompact(d.chance, effectiveMm(d), u).let { if (it == "Not given") "not given" else it }
            DayLine(dayShort.format(LocalDate.parse(d.date)), cap(Sky.words(d.sky).orEmpty()), "${u.temp(d.high)}° / ${u.temp(d.low)}°",
                kind(d.sky) + " $dayRain · wind ${u.wind(d.wind)} ${u.speed}")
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
                rain = rainSummary(focus.chance, effectiveMm(focus), u),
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
            rain = rainSummary(c.today.chance, effectiveMm(c.today), u),
            wind = "${u.wind(c.now.wind)} ${u.speed}" + c.now.gust?.let { ", gusts ${u.wind(it)}" }.orEmpty(),
            hoursLabel = "Next hours · " + if (c.hours.all { it.chance != null }) "rain chance" else "rain",
            hours = c.hours.map { h -> HourLine(hour.format(Instant.ofEpochMilli(h.at).atZone(c.z())), "${u.temp(h.temp)}°", c.hourRain(h)) },
            days = days,
            more = "Hours and ${c.days.size} days",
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
                append(rainSpoken(focus.chance, effectiveMm(focus), u, k))
                append(". Wind ${u.wind(focus.wind)} ${u.speedSaid}.")
            } else {
                val n = c.now; val k = kind(n.sky).lowercase()
                append("${u.temp(n.temp)} degrees")
                Sky.words(n.sky)?.let { append(", ").append(it) }
                n.feels?.let { append(", feels like ${u.temp(it)}") }
                append(". Today high ${u.temp(c.today.high)}, low ${u.temp(c.today.low)}, ")
                append(rainSpoken(c.today.chance, effectiveMm(c.today), u, k))
                append(". Wind ${u.wind(n.wind)} ${u.speedSaid}")
                n.gust?.let { append(", gusts ${u.wind(it)}") }
                append(".")
            }
        }
    }
}
