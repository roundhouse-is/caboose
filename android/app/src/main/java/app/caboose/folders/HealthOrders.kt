package app.caboose.folders

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A medicine linked to a diagnosis. [diagnosis] is the entry id. */
@Serializable
data class MedLink(val diagnosis: Long = 0, val by: String = "", val day: String = "")

/** The health fields of a medicine entry, kept in [FolderEntry.plan]. Empty strings mean unknown. */
@Serializable
data class MedicineInfo(
    val per_day: String = "",
    val as_needed: Boolean = false,
    val pack: String = "",
    val began: String = "",
    val left: String = "",
    val counted: String = "",
    val needs: String = "",
    val stage: String = "order",
    val ordered: String = "",
    val links: List<MedLink> = emptyList(),
)

/** The health fields of a diagnosis entry, kept in [FolderEntry.plan]. */
@Serializable
data class DiagnosisInfo(
    val code: String = "",
    val certainty: String = "",
    val side: String = "",
    val chronic: String = "",
    val chronic_quote: String = "",
    val date: String = "",
)

/** The practice's phone, kept in the plan of the person entry with label practice. */
@Serializable
data class PracticeInfo(val phone: String = "")

/**
 * Counting the repeat order, the order words and collected state. Pure: the same medicine and day give the same result.
 * See docs/design/health-folder.md, "Counting" and "Order now".
 */
object HealthOrders {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val shortDay = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val plainDay = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val longDay = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private val weekday = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)

    fun parseInfo(e: FolderEntry): MedicineInfo = parseInfo(e.plan)

    fun parseInfo(plan: String): MedicineInfo {
        if (plan.isBlank() || !plan.trimStart().startsWith('{')) return MedicineInfo()
        val o = runCatching { Json.parseToJsonElement(plan).jsonObject }.getOrNull() ?: return MedicineInfo()
        fun s(k: String) = o.str(k)
        fun b(k: String) = o[k]?.let { p -> (p as? JsonPrimitive)?.let { if (it.isString) it.content.equals("true", true) else it.booleanOrNull } } ?: false
        val links = (o["links"] as? JsonArray).orEmpty().mapNotNull { x ->
            val l = x as? JsonObject ?: return@mapNotNull null
            MedLink(l.long("diagnosis"), l.str("by"), l.str("day"))
        }
        return MedicineInfo(
            per_day = s("per_day"), as_needed = b("as_needed"), pack = s("pack"), began = s("began"),
            left = s("left"), counted = s("counted"), needs = s("needs"),
            stage = s("stage").ifBlank { "order" }, ordered = s("ordered"), links = links,
        )
    }

    fun encodeInfo(i: MedicineInfo): String = if (i == MedicineInfo()) "" else json.encodeToString(MedicineInfo.serializer(), i)

    fun parseDiagnosis(e: FolderEntry): DiagnosisInfo = parseDiagnosis(e.plan)

    fun parseDiagnosis(plan: String): DiagnosisInfo {
        if (plan.isBlank() || !plan.trimStart().startsWith('{')) return DiagnosisInfo()
        val o = runCatching { Json.parseToJsonElement(plan).jsonObject }.getOrNull() ?: return DiagnosisInfo()
        return DiagnosisInfo(o.str("code"), o.str("certainty"), o.str("side"), o.str("chronic"), o.str("chronic_quote"), o.str("date"))
    }

    fun encodeDiagnosis(i: DiagnosisInfo): String = if (i == DiagnosisInfo()) "" else json.encodeToString(DiagnosisInfo.serializer(), i)

    fun parsePractice(e: FolderEntry): PracticeInfo {
        if (e.plan.isBlank() || !e.plan.trimStart().startsWith('{')) return PracticeInfo()
        val o = runCatching { Json.parseToJsonElement(e.plan).jsonObject }.getOrNull() ?: return PracticeInfo()
        return PracticeInfo(o.str("phone"))
    }

    fun encodePractice(i: PracticeInfo): String = if (i.phone.isBlank()) "" else json.encodeToString(PracticeInfo.serializer(), i)

    private fun JsonObject.str(k: String): String {
        val p = this[k] as? JsonPrimitive ?: return ""
        return if (p is JsonNull) "" else p.contentOrNull.orEmpty().trim()
    }
    private fun JsonObject.long(k: String): Long = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.toLongOrNull() ?: 0L

    private fun decimal(s: String): BigDecimal? = s.trim().takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it.replace(',', '.')) }.getOrNull() }

    private fun numberString(d: BigDecimal): String {
        val n = d.stripTrailingZeros()
        return if (n.scale() <= 0) n.toBigInteger().toString() else n.toPlainString()
    }

    /** The number of working days from [start] forward, counting days entered. */
    fun workdaysAfter(start: LocalDate, days: Int): LocalDate {
        var d = start; var n = 0
        while (n < days) { d = d.plusDays(1); if (d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY) n++ }
        return d
    }

    /** The number of working days before [start], counting days stepped onto. */
    fun workdaysBefore(start: LocalDate, days: Int): LocalDate {
        var d = start; var n = 0
        while (n < days) { d = d.minusDays(1); if (d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY) n++ }
        return d
    }

    /** Order by: step back from the day it runs out, counting working days stepped onto, then back to Friday if a weekend. */
    fun orderBy(runsOut: LocalDate, needs: Int): LocalDate {
        var d = runsOut; var n = 0
        while (n < needs) { d = d.minusDays(1); if (d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY) n++ }
        while (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) d = d.minusDays(1)
        return d
    }

    /** Three working days before Order by. */
    fun early(orderBy: LocalDate): LocalDate = workdaysBefore(orderBy, 3)

    /** The day it runs out from a pack start or pill count, or null when it cannot be counted. */
    fun runsOut(info: MedicineInfo): LocalDate? {
        if (info.as_needed) return null
        val per = decimal(info.per_day)?.takeIf { it > BigDecimal.ZERO } ?: return null
        val (base, units) = if (info.left.isNotBlank() && info.counted.isNotBlank()) {
            (FolderCheck.date(info.counted) ?: return null) to (decimal(info.left) ?: return null)
        } else {
            (FolderCheck.date(info.began) ?: return null) to (decimal(info.pack) ?: return null)
        }
        if (units <= BigDecimal.ZERO) return base.minusDays(1)
        val days = units.divide(per, 0, RoundingMode.FLOOR).toLong()
        return base.plusDays(days - 1)
    }

    /** When the practice has it ready after Ordered, or null when it cannot be counted. */
    fun ready(info: MedicineInfo): LocalDate? {
        val ordered = FolderCheck.date(info.ordered) ?: return null
        val needs = info.needs.trim().toIntOrNull() ?: 5
        return workdaysAfter(ordered, needs)
    }

    data class Turn(val title: String, val due: LocalDate, val line: String? = null)

    /** Everything the folder computes for one medicine on a day. */
    data class Order(
        val runsOut: LocalDate?,
        val orderBy: LocalDate?,
        val early: LocalDate?,
        val ready: LocalDate?,
        val turn: Turn?,
        val line: String? = null,
    )

    fun order(name: String, info: MedicineInfo, region: String = Locale.getDefault().country): Order {
        val out = runsOut(info)
        val collect = info.stage == "collect"
        if (collect) {
            val r = ready(info)
            val germany = region.equals("DE", true)
            val title = if (germany) "Redeem $name" else "Collect $name"
            val line = if (germany) "Take your card to the pharmacy, or use your E-Rezept app." else null
            return Order(out, null, null, r, r?.let { Turn(title, it, line) }, line)
        }
        val needs = info.needs.trim().toIntOrNull() ?: 5
        val by = out?.let { orderBy(it, needs) }
        val early = by?.let(::early)
        return Order(out, by, early, ready(info), by?.let { Turn("Order $name", it, null) }, null)
    }

    /** Collected on [on]: the next pack starts that day, pill count clears, and it is order again. */
    fun collected(info: MedicineInfo, on: LocalDate): MedicineInfo =
        info.copy(began = on.toString(), left = "", counted = "", stage = "order", ordered = "")

    /** I ordered on [on]: it becomes collect and is due when ready. */
    fun ordered(info: MedicineInfo, on: LocalDate): MedicineInfo = info.copy(stage = "collect", ordered = on.toString())

    /** Whether an I ordered was tapped in [entries] in the calendar quarter of [today]. */
    fun orderedThisQuarter(entries: List<FolderEntry>, today: LocalDate): Boolean {
        val q = (today.monthValue - 1) / 3
        return entries.filter { it.kind == "medicine" && !it.gone }.any { e ->
            val d = FolderCheck.date(parseInfo(e).ordered) ?: return@any false
            d.year == today.year && (d.monthValue - 1) / 3 == q
        }
    }

    data class Words(val lines: List<String>, val card: String? = null)

    /** The lines of Order now and the German card line, from the printed name, strength and pack. */
    fun words(name: String, strength: String, pack: String, region: String, orderedThisQuarter: Boolean): Words {
        val packN = pack.trim().takeIf { it.isNotEmpty() }
        val s = strength.trim()
        val germany = region.equals("DE", true)
        val out = ArrayList<String>()
        if (germany) {
            val packPart = if (packN != null) ", Packung mit $packN Stück" else ""
            out += "Ich hätte gern ein Folgerezept für $name${if (s.isNotEmpty()) " $s" else ""}$packPart."
        }
        out += "I would like a repeat prescription for $name${if (s.isNotEmpty()) " $s" else ""}" + (if (packN != null) ", pack of $packN." else ".")
        val card = if (germany && !orderedThisQuarter) "If you have not been to the practice this quarter, they may ask you to bring your card." else null
        return Words(out, card)
    }

    /** For a kept medicine entry, with its printed name and strength. */
    fun words(e: FolderEntry, region: String, today: LocalDate): Words =
        words(e.value, e.words, parseInfo(e).pack, region, orderedThisQuarter(listOf(e), today))

    fun words(e: FolderEntry, all: List<FolderEntry>, region: String, today: LocalDate): Words =
        words(e.value, e.words, parseInfo(e).pack, region, orderedThisQuarter(all, today))

    /** "1 a day", "0.5 a day", or empty when unknown. */
    fun dosePerDay(info: MedicineInfo): String {
        val d = decimal(info.per_day) ?: return ""
        return "${numberString(d)} a day"
    }

    /** Words for the spoken row: "Ramipril 5 milligrams, one a day. Order by Monday 14 December." */
    fun spoken(e: FolderEntry, info: MedicineInfo, region: String, today: LocalDate): String {
        val o = order(e.value, info, region)
        val strength = unitWords(e.words)
        val name = listOf(e.value, strength).filter { it.isNotEmpty() }.joinToString(" ")
        val dose = when {
            info.as_needed -> "as needed"
            decimal(info.per_day) != null -> "${numberWords(decimal(info.per_day)!!)} a day"
            else -> ""
        }
        val line = o.turn?.let { t ->
            when {
                info.stage == "collect" -> "Collect by ${spokenDay(t.due)}."
                else -> "Order by ${spokenDay(t.due)}."
            }
        }
        return listOfNotNull(name, dose, line).filter { it.isNotEmpty() }.joinToString(". ").let { if (it.isEmpty()) "" else "$it." }
    }

    private fun spokenDay(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH))

    private fun numberWords(n: BigDecimal): String {
        val s = numberString(n)
        return when (s) {
            "1" -> "one"; "2" -> "two"; "3" -> "three"; "4" -> "four"; "5" -> "five"; "6" -> "six"; "7" -> "seven"; "8" -> "eight"; "9" -> "nine"; "10" -> "ten"
            "0.5" -> "half"; "1.5" -> "one and a half"; "0.25" -> "a quarter"
            else -> s
        }
    }

    /** Unit words for the spoken row, leaving unknown units as printed. */
    private fun unitWords(strength: String): String {
        val m = Regex("^(\\d+(?:[.,]\\d+)?)\\s*(mg|g|µg|mcg|ml|IU|IE)$", RegexOption.IGNORE_CASE).matchEntire(strength.trim()) ?: return strength
        val n = m.groupValues[1].replace(',', '.')
        val unit = when (m.groupValues[2].lowercase()) {
            "mg" -> if (n == "1") "milligram" else "milligrams"
            "g" -> if (n == "1") "gram" else "grams"
            "µg", "mcg" -> if (n == "1") "microgram" else "micrograms"
            "ml" -> if (n == "1") "millilitre" else "millilitres"
            "iu", "ie" -> if (n == "1") "unit" else "units"
            else -> m.groupValues[2]
        }
        return "$n $unit"
    }

    private fun BigDecimal.isOne() = compareTo(BigDecimal.ONE) == 0

    /** Display of an order day in a row: "1 a day. Order by Mon 14 Dec". */
    fun rowLine(e: FolderEntry, info: MedicineInfo, region: String, today: LocalDate): String {
        val o = order(e.value, info, region)
        val dose = dosePerDay(info).takeIf { it.isNotEmpty() }
        val day = o.turn?.let { t ->
            val label = if (info.stage == "collect") (if (region.equals("DE", true)) "Redeem by" else "Collect by") else "Order by"
            "$label ${t.due.format(shortDay)}"
        }
        return listOfNotNull(dose, day).joinToString(". ").ifEmpty {
            when {
                info.as_needed -> "As needed"
                decimal(info.per_day) == null -> "Add how many a day to get an order day"
                info.pack.isBlank() -> "Add the pack size to get an order day"
                else -> ""
            }
        }
    }

    /** The link line under a medicine row. */
    fun linkLine(links: List<MedLink>, diagnoses: Map<Long, FolderEntry>): String {
        if (links.isEmpty()) return "No condition linked"
        val l = links.mapNotNull { l ->
            diagnoses[l.diagnosis]?.let { d ->
                val words = d.value.ifBlank { d.words }
                when {
                    l.by == "person" -> "$words, linked by you"
                    else -> {
                        val day = FolderCheck.date(l.day)?.let { it.format(longDay) } ?: l.day
                        "$words, linked in the letter of $day"
                    }
                }
            }
        }
        return if (l.isEmpty()) "No condition linked" else "For: " + l.joinToString("; ") + "."
    }

    /** The link phrase under a medicine row, as the shared cases state it. */
    fun linkPhrase(by: String, date: String): String = when (by) {
        "letter" -> "Linked in the letter of " + (FolderCheck.date(date)?.format(plainDay) ?: date)
        "person" -> "Linked by you"
        else -> "No condition linked"
    }

    /** Links for one medicine from kept diagnoses. */
    fun linkedDiagnoses(links: List<MedLink>, diagnoses: List<FolderEntry>): List<FolderEntry> {
        val byId = diagnoses.associateBy { it.id }
        return links.mapNotNull { byId[it.diagnosis] }
    }

    /** The letter date, or the source's own day when the date was not taken. */
    fun diagnosisDay(e: FolderEntry, info: DiagnosisInfo): LocalDate? =
        FolderCheck.date(info.date) ?: InstantDay(e.at)

    private fun InstantDay(ms: Long): LocalDate =
        java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    /** The phone's region for the country rules: DE, GB and so on. */
    fun region(): String = Locale.getDefault().country

    fun longDate(d: LocalDate): String = d.format(longDay)
    fun plainDate(d: LocalDate): String = d.format(plainDay)
    fun shortDate(d: LocalDate): String = d.format(shortDay)
    fun weekdayName(d: LocalDate): String = d.format(weekday)
}
