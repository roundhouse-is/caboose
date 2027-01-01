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
    /** The earliest Order by this round has had, so a stopped closure never moves a reminder later. */
    val earliest: String = "",
    /** Optional override for how this medicine is ordered: phone, form, app, mail, or in_person. */
    val way: String = "",
    /** Who wrote the prescription it was read from, as printed. */
    val prescriber: String = "",
    /** YYYY-MM-DD the paper it was read from was written. */
    val written: String = "",
    /** Numbers whose two readings of a picture did not agree, by field (strength, per_day, pack): what was read. The field stays empty until the person fills it. */
    val unsure: Map<String, String> = emptyMap(),
    /** Course lifecycle: ongoing, short_term, as_needed, unknown; blank for legacy pre-course entries. */
    val course: String = "",
    /** Finite duration in whole days, when stated on the paper or entered by the person. */
    val duration_days: String = "",
    /** YYYY-MM-DD end date for a short course, when stated or entered. */
    val end_date: String = "",
    /** Copied duration or course wording from the paper. */
    val duration_quote: String = "",
    /** Lifecycle status: blank (active), finished, or stopped. */
    val status: String = "",
    /** YYYY-MM-DD when a course finished or was stopped. */
    val ended: String = "",
)

/** Extra fields on a health care_step or safety_net entry, kept in [FolderEntry.plan]. */
@Serializable
data class CareStepInfo(
    val kind: String = "",
    val due: String = "",
    val duration_quote: String = "",
    val date: String = "",
    val paper_kind: String = "",
)

/** Extra fields on a health report finding entry, kept in [FolderEntry.plan]. */
@Serializable
data class FindingInfo(
    val side: String = "",
    val area: String = "",
    val date: String = "",
    val paper_kind: String = "",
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
    val paper_kind: String = "",
)

/** The practice's phone, page and how it takes orders, kept in the plan of the person entry with label practice. */
@Serializable
data class PracticeInfo(
    val phone: String = "",
    val phoneFromPage: Boolean = false,
    val page: String = "",
    val site: String = "",
    val title: String = "",
    val ways: List<String> = emptyList(),
    val way_quote: String = "",
    val mail: String = "",
    val checked: Long = 0,
    val fault: String = "",
    val faultSince: Long = 0,
    val minute: Int = 0,
    val etag: String = "",
    val modified: String = "",
    val app: String = "",
    val appName: String = "",
    val form: String = "",
    val hours: String = "",
    /** The person's insurance answer from Find a doctor, kept once. */
    val insurance: String = "",
    /** The street address, as the person typed it or a found result gave it. */
    val address: String = "",
)

/** One notice read from the practice's page. [kind] is closed, away or offer. */
@Serializable
data class NoticeInfo(
    val kind: String = "",
    val from: String = "",
    val to: String = "",
    val doctor: String = "",
    val seen: String = "",
)

/**
 * Counting the repeat order, the order words and collected state. Pure: the same medicine and day give the same result.
 * See docs/design/health-folder.md, "Counting" and "Order now".
 */
object HealthOrders {
    const val COURSE_ONGOING = "ongoing"
    const val COURSE_SHORT_TERM = "short_term"
    const val COURSE_AS_NEEDED = "as_needed"
    const val COURSE_UNKNOWN = "unknown"
    const val STATUS_FINISHED = "finished"
    const val STATUS_STOPPED = "stopped"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val shortDay = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val plainDay = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val longDay = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)
    private val weekday = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH)

    /** Resolves a medicine's course lifecycle. Blank (legacy pre-course record) stays blank unless finite duration or as_needed is set. */
    fun effectiveCourse(info: MedicineInfo): String {
        if (info.as_needed) return COURSE_AS_NEEDED
        return when (info.course.trim().lowercase()) {
            COURSE_AS_NEEDED -> COURSE_AS_NEEDED
            COURSE_SHORT_TERM -> COURSE_SHORT_TERM
            COURSE_UNKNOWN -> COURSE_UNKNOWN
            COURSE_ONGOING -> COURSE_ONGOING
            else -> if (info.end_date.isNotBlank() || (info.duration_days.trim().toIntOrNull() ?: 0) > 0) COURSE_SHORT_TERM else ""
        }
    }

    /** True when the user marked a medicine finished or stopped. */
    fun isPast(info: MedicineInfo): Boolean =
        info.status == STATUS_FINISHED || info.status == STATUS_STOPPED || info.ended.isNotBlank()

    fun markFinished(info: MedicineInfo, on: LocalDate): MedicineInfo =
        info.copy(status = STATUS_FINISHED, ended = on.toString())

    fun markStopped(info: MedicineInfo, on: LocalDate): MedicineInfo =
        info.copy(status = STATUS_STOPPED, ended = on.toString())

    fun restart(info: MedicineInfo): MedicineInfo =
        info.copy(status = "", ended = "")

    /** True only when an active medicine may produce repeat-order math, reminders, or pack-size order prompts. */
    fun repeats(info: MedicineInfo): Boolean {
        if (isPast(info)) return false
        val c = effectiveCourse(info)
        return c == COURSE_ONGOING || c.isEmpty()
    }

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
            stage = s("stage").ifBlank { "order" }, ordered = s("ordered"), links = links, earliest = s("earliest"), way = s("way"),
            prescriber = s("prescriber"), written = s("written"),
            unsure = (o["unsure"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap(),
            course = s("course"), duration_days = s("duration_days"), end_date = s("end_date"), duration_quote = s("duration_quote"),
            status = s("status"), ended = s("ended"),
        )
    }

    fun encodeInfo(i: MedicineInfo): String = if (i == MedicineInfo()) "" else json.encodeToString(MedicineInfo.serializer(), i)

    fun parseCareStep(e: FolderEntry): CareStepInfo = parseCareStep(e.plan)

    fun parseCareStep(plan: String): CareStepInfo {
        if (plan.isBlank() || !plan.trimStart().startsWith('{')) return CareStepInfo()
        val o = runCatching { Json.parseToJsonElement(plan).jsonObject }.getOrNull() ?: return CareStepInfo()
        return CareStepInfo(o.str("kind"), o.str("due"), o.str("duration_quote"), o.str("date"), o.str("paper_kind"))
    }

    fun encodeCareStep(i: CareStepInfo): String = if (i == CareStepInfo()) "" else json.encodeToString(CareStepInfo.serializer(), i)

    fun parseFinding(e: FolderEntry): FindingInfo = parseFinding(e.plan)

    fun parseFinding(plan: String): FindingInfo {
        if (plan.isBlank() || !plan.trimStart().startsWith('{')) return FindingInfo()
        val o = runCatching { Json.parseToJsonElement(plan).jsonObject }.getOrNull() ?: return FindingInfo()
        return FindingInfo(o.str("side"), o.str("area"), o.str("date"), o.str("paper_kind"))
    }

    fun encodeFinding(i: FindingInfo): String = if (i == FindingInfo()) "" else json.encodeToString(FindingInfo.serializer(), i)

    fun parseDiagnosis(e: FolderEntry): DiagnosisInfo = parseDiagnosis(e.plan)

    fun parseDiagnosis(plan: String): DiagnosisInfo {
        if (plan.isBlank() || !plan.trimStart().startsWith('{')) return DiagnosisInfo()
        val o = runCatching { Json.parseToJsonElement(plan).jsonObject }.getOrNull() ?: return DiagnosisInfo()
        return DiagnosisInfo(o.str("code"), o.str("certainty"), o.str("side"), o.str("chronic"), o.str("chronic_quote"), o.str("date"), o.str("paper_kind"))
    }

    fun encodeDiagnosis(i: DiagnosisInfo): String = if (i == DiagnosisInfo()) "" else json.encodeToString(DiagnosisInfo.serializer(), i)

    fun parsePractice(e: FolderEntry): PracticeInfo = parsePractice(e.plan)

    fun parsePractice(plan: String): PracticeInfo {
        if (plan.isBlank() || !plan.trimStart().startsWith('{')) return PracticeInfo()
        val o = runCatching { Json.parseToJsonElement(plan).jsonObject }.getOrNull() ?: return PracticeInfo()
        val ways = (o["ways"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
        fun long(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.toLongOrNull() ?: 0L
        fun int(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull() ?: 0
        return PracticeInfo(
            phone = o.str("phone"), phoneFromPage = (o["phone_from_page"] as? JsonPrimitive)?.let { if (it.isString) it.content.equals("true", true) else it.booleanOrNull } ?: false,
            page = o.str("page"), site = o.str("site"), title = o.str("title"),
            ways = ways, way_quote = o.str("way_quote"), mail = o.str("mail"), checked = long("checked"),
            fault = o.str("fault"), faultSince = long("fault_since"), minute = int("minute"),
            etag = o.str("etag"), modified = o.str("modified"),
            app = o.str("app"), appName = o.str("app_name"), form = o.str("form"), hours = o.str("hours"),
            insurance = o.str("insurance"), address = o.str("address"),
        )
    }

    fun encodePractice(i: PracticeInfo): String {
        if (i == PracticeInfo()) return ""
        val o = buildJsonObject {
            if (i.phone.isNotBlank()) put("phone", i.phone)
            if (i.phoneFromPage) put("phone_from_page", true)
            if (i.page.isNotBlank()) put("page", i.page)
            if (i.site.isNotBlank()) put("site", i.site)
            if (i.title.isNotBlank()) put("title", i.title)
            if (i.ways.isNotEmpty()) put("ways", JsonArray(i.ways.map { JsonPrimitive(it) }))
            if (i.way_quote.isNotBlank()) put("way_quote", i.way_quote)
            if (i.mail.isNotBlank()) put("mail", i.mail)
            if (i.checked != 0L) put("checked", i.checked)
            if (i.fault.isNotBlank()) put("fault", i.fault)
            if (i.faultSince != 0L) put("fault_since", i.faultSince)
            if (i.minute != 0) put("minute", i.minute)
            if (i.etag.isNotBlank()) put("etag", i.etag)
            if (i.modified.isNotBlank()) put("modified", i.modified)
            if (i.app.isNotBlank()) put("app", i.app)
            if (i.appName.isNotBlank()) put("app_name", i.appName)
            if (i.form.isNotBlank()) put("form", i.form)
            if (i.hours.isNotBlank()) put("hours", i.hours)
            if (i.insurance.isNotBlank()) put("insurance", i.insurance)
            if (i.address.isNotBlank()) put("address", i.address)
        }
        return o.toString()
    }

    fun parseNotice(e: FolderEntry): NoticeInfo = parseNotice(e.plan)

    fun parseNotice(plan: String): NoticeInfo {
        if (plan.isBlank() || !plan.trimStart().startsWith('{')) return NoticeInfo()
        val o = runCatching { Json.parseToJsonElement(plan).jsonObject }.getOrNull() ?: return NoticeInfo()
        return NoticeInfo(o.str("kind"), o.str("from"), o.str("to"), o.str("doctor"), o.str("seen"))
    }

    fun encodeNotice(i: NoticeInfo): String = if (i == NoticeInfo()) "" else json.encodeToString(NoticeInfo.serializer(), i)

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

    /** A kept closure of the practice: its first and last closed day. */
    data class Closed(val from: LocalDate, val to: LocalDate, val words: String = "")

    /** The kept closed notices of a health folder as date ranges. */
    fun closed(entries: List<FolderEntry>): List<Closed> = entries.filter { it.kind == "notice" && it.sure && !it.gone }
        .mapNotNull { e -> val i = parseNotice(e); if (i.kind != "closed") return@mapNotNull null
            val from = FolderCheck.date(i.from) ?: return@mapNotNull null
            val to = FolderCheck.date(i.to) ?: return@mapNotNull null
            if (to < from) null else Closed(from, to, e.value)
        }

    private fun closedDays(closed: List<Closed>): Set<LocalDate> = buildSet {
        for (c in closed) { var d = c.from; while (!d.isAfter(c.to)) { add(d); d = d.plusDays(1) } }
    }

    private fun working(d: LocalDate, region: String, closed: Set<LocalDate>): Boolean =
        d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY && !Holidays.isHoliday(region, d) && d !in closed

    /** The number of working days from [start] forward, counting days entered. Holidays and closure days do not count. */
    fun workdaysAfter(start: LocalDate, days: Int, region: String = "", closed: List<Closed> = emptyList()): LocalDate {
        val c = closedDays(closed); var d = start; var n = 0
        while (n < days) { d = d.plusDays(1); if (working(d, region, c)) n++ }
        return d
    }

    /** The number of working days before [start], counting days stepped onto. Holidays and closure days do not count. */
    fun workdaysBefore(start: LocalDate, days: Int, region: String = "", closed: List<Closed> = emptyList()): LocalDate {
        val c = closedDays(closed); var d = start; var n = 0
        while (n < days) { d = d.minusDays(1); if (working(d, region, c)) n++ }
        return d
    }

    /** Order by: step back from the day it runs out, counting working days stepped onto, then back to a working day. */
    fun orderBy(runsOut: LocalDate, needs: Int, region: String = "", closed: List<Closed> = emptyList()): LocalDate {
        val c = closedDays(closed); var d = runsOut; var n = 0
        while (n < needs) { d = d.minusDays(1); if (working(d, region, c)) n++ }
        while (!working(d, region, c)) d = d.minusDays(1)
        return d
    }

    /** Three working days before Order by. */
    fun early(orderBy: LocalDate, region: String = "", closed: List<Closed> = emptyList()): LocalDate =
        workdaysBefore(orderBy, 3, region, closed)

    /** The day it runs out from a pack start or pill count, or null when it cannot be counted or is not an ongoing repeat. */
    fun runsOut(info: MedicineInfo): LocalDate? {
        if (!repeats(info)) return null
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
    fun ready(info: MedicineInfo, region: String = "", closed: List<Closed> = emptyList()): LocalDate? {
        val ordered = FolderCheck.date(info.ordered) ?: return null
        val needs = info.needs.trim().toIntOrNull() ?: 5
        return workdaysAfter(ordered, needs, region, closed)
    }

    /** A trip that is still to come, by its first and last day. */
    data class Away(val first: LocalDate, val last: LocalDate)

    /**
     * The order day that the first of [trips] asks for: so early that the new pack is there the day before leaving, when the pack does not last until
     * two days after the trip or its [usual] order day falls on it. Null when no trip moves it. Never stored, so it moves back with the trip.
     */
    private fun beforeTrip(out: LocalDate, usual: LocalDate, needs: Int, region: String, closed: List<Closed>, trips: List<Away>): Pair<Away, LocalDate>? = trips.sortedBy { it.first }
        .filter { t -> out < t.last.plusDays(Packing.EXTRA.toLong()) || usual in t.first..t.last }.map { it to orderBy(it.first.minusDays(1), needs, region, closed) }.minByOrNull { it.second }?.takeIf { it.second < usual }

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

    fun order(name: String, info: MedicineInfo, region: String = Locale.getDefault().country, closed: List<Closed> = emptyList(), patient: String = "", trips: List<Away> = emptyList()): Order {
        if (!repeats(info)) return Order(null, null, null, null, null, null)
        val out = runsOut(info)
        if (info.stage == "collect") {
            val r = ready(info, region)
            val germany = region.equals("DE", true)
            val title = if (germany) HealthWords.redeemAction(name, patient) else HealthWords.collectAction(name, patient)
            val line = if (germany) "Take your card to the pharmacy, or use your E-Rezept app." else null
            return Order(out, null, null, r, r?.let { Turn(title, it, line) }, line)
        }
        val needs = info.needs.trim().toIntOrNull() ?: 5
        val computed = out?.let { orderBy(it, needs, region, closed) }
        val earliest = FolderCheck.date(info.earliest)
        val usual = listOfNotNull(computed, earliest).minOrNull()
        val trip = if (out == null || usual == null) null else beforeTrip(out, usual, needs, region, closed, trips)
        val by = trip?.second ?: usual
        val early = by?.let { early(it, region, closed) }
        val line = trip?.let { (t, _) -> "Your trip starts on ${shortDate(t.first)}. Without it the day would be ${shortDate(usual!!)}." }
        return Order(out, by, early, ready(info, region), by?.let { Turn(HealthWords.orderAction(name, patient), it, line) }, null)
    }

    /** Collected on [on]: the next pack starts that day, pill count clears, and it is order again. */
    fun collected(info: MedicineInfo, on: LocalDate): MedicineInfo =
        info.copy(began = on.toString(), left = "", counted = "", stage = "order", ordered = "", earliest = "")

    /** I ordered on [on]: it becomes collect and is due when ready. */
    fun ordered(info: MedicineInfo, on: LocalDate): MedicineInfo =
        info.copy(stage = "collect", ordered = on.toString(), earliest = "")

    /** Whether an I ordered was tapped in [entries] in the calendar quarter of [today]. */
    fun orderedThisQuarter(entries: List<FolderEntry>, today: LocalDate): Boolean {
        val q = (today.monthValue - 1) / 3
        return entries.filter { it.kind == "medicine" && !it.gone }.any { e ->
            val d = FolderCheck.date(parseInfo(e).ordered) ?: return@any false
            d.year == today.year && (d.monthValue - 1) / 3 == q
        }
    }

    data class Words(val lines: List<String>, val card: String? = null)
    data class OrderMainAction(val way: String, val button: String?, val note: String?)
    data class OrderMailDraft(val to: String, val subject: String, val body: String)

    /** Resolves how a medicine is ordered: medicine override, else first practice way, else phone. Mail without an address falls back to phone. */
    fun effectiveWay(medicineWay: String, practice: PracticeInfo): String {
        val allowed = setOf("phone", "form", "app", "mail", "in_person")
        val chosen = medicineWay.trim().lowercase().takeIf { it in allowed }
            ?: practice.ways.firstOrNull { it.trim().lowercase() in allowed }?.trim()?.lowercase()
            ?: "phone"
        return if (chosen == "mail" && practice.mail.isBlank()) "phone" else chosen
    }

    private fun displayUrl(url: String): String =
        url.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')

    /** Computes the main button label and helper note for Order now by way and device capabilities. */
    fun orderMainAction(
        way: String,
        practice: PracticeInfo,
        hasMailbox: Boolean,
        canDial: Boolean,
        appInstalled: Boolean,
        isAndroid: Boolean,
    ): OrderMainAction = when (way) {
        "form" -> {
            val url = practice.form.ifBlank { practice.page }.trim()
            if (url.isNotEmpty()) OrderMainAction("form", HealthWords.OPEN_THE_FORM, displayUrl(url))
            else OrderMainAction("form", null, null)
        }
        "app" -> {
            if (isAndroid && appInstalled && practice.appName.isNotBlank()) {
                OrderMainAction("app", HealthWords.openApp(practice.appName), null)
            } else {
                OrderMainAction("app", null, HealthWords.OPEN_PRACTICE_APP_LINE)
            }
        }
        "mail" -> {
            val addr = practice.mail.trim()
            if (addr.isEmpty()) OrderMainAction("phone", if (canDial && practice.phone.isNotBlank()) HealthWords.CALL_PRACTICE else null, if (!canDial && practice.phone.isNotBlank()) practice.phone else null)
            else if (hasMailbox) OrderMainAction("mail", HealthWords.WRITE_TO_PRACTICE, addr)
            else OrderMainAction("mail", null, addr)
        }
        "in_person" -> OrderMainAction("in_person", null, practice.hours.ifBlank { practice.way_quote }.ifBlank { null })
        else -> {
            val phone = practice.phone.trim()
            if (phone.isNotEmpty() && canDial) OrderMainAction("phone", HealthWords.CALL_PRACTICE, null)
            else OrderMainAction("phone", null, phone.ifBlank { null })
        }
    }

    /** Draft payload for ordering by mail: no name or date of birth is held or sent. */
    fun mailDraft(to: String, lines: List<String>): OrderMailDraft =
        OrderMailDraft(to.trim(), HealthWords.REPEAT_PRESCRIPTION, lines.joinToString("\n\n"))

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
    fun spoken(e: FolderEntry, info: MedicineInfo, region: String, today: LocalDate, closed: List<Closed> = emptyList(), trips: List<Away> = emptyList()): String {
        val name = spokenName(e.value, e.words)
        if (isPast(info)) {
            val label = if (info.status == STATUS_STOPPED) HealthWords.STOPPED_LABEL else HealthWords.FINISHED_LABEL
            val d = FolderCheck.date(info.ended)?.let(::spokenDay)
            return listOfNotNull(name, label, d).filter { it.isNotEmpty() }.joinToString(". ").let { if (it.isEmpty()) "" else "$it." }
        }
        val course = effectiveCourse(info)
        if (course == COURSE_AS_NEEDED) {
            return listOf(name, "as needed").filter { it.isNotEmpty() }.joinToString(". ").let { if (it.isEmpty()) "" else "$it." }
        }
        if (course == COURSE_SHORT_TERM) {
            val detail = shortCourseDetail(info, spoken = true)
            return listOf(name, spokenDose(info), detail).filter { it.isNotEmpty() }.joinToString(". ").let { if (it.isEmpty()) "" else "$it." }
        }
        if (course == COURSE_UNKNOWN) {
            return listOf(name, spokenDose(info), HealthWords.MED_COURSE_UNKNOWN).filter { it.isNotEmpty() }.joinToString(". ").let { if (it.isEmpty()) "" else "$it." }
        }
        val o = order(e.value, info, region, closed, trips = trips)
        val dose = spokenDose(info)
        val line = o.turn?.let { t ->
            when {
                info.stage == "collect" -> if (region.equals("DE", true)) "Pick up by ${spokenDay(t.due)}." else "Collect by ${spokenDay(t.due)}."
                else -> "Order by ${spokenDay(t.due)}."
            }
        }
        return listOfNotNull(name, dose, line).filter { it.isNotEmpty() }.joinToString(". ").let { if (it.isEmpty()) "" else "$it." }
    }

    private fun shortCourseDetail(info: MedicineInfo, spoken: Boolean): String {
        val end = FolderCheck.date(info.end_date)
        val days = info.duration_days.trim().toIntOrNull()?.takeIf { it > 0 }
        return when {
            end != null -> if (spoken) "${HealthWords.MED_SHORT_COURSE}, ends ${spokenDay(end)}" else "${HealthWords.MED_SHORT_COURSE}, ends ${end.format(shortDay)}"
            days != null -> "${HealthWords.MED_SHORT_COURSE}, $days ${if (days == 1) "day" else "days"}"
            else -> HealthWords.MED_SHORT_COURSE
        }
    }

    /** "Ramipril 5 milligrams". */
    fun spokenName(name: String, strength: String): String = listOf(name, unitWords(strength)).filter { it.isNotEmpty() }.joinToString(" ")
    /** "one a day", or empty when it is not known. */
    fun spokenDose(info: MedicineInfo): String = perDay(info)?.let { "${numberWords(it)} a day" }.orEmpty()
    /** How many a day, or null when Your health does not know it. */
    fun perDay(info: MedicineInfo): BigDecimal? = decimal(info.per_day)?.takeIf { it > BigDecimal.ZERO }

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

    /** Progress summary for a short course: "Day 4 of 7 · Ends Mon 4 Jan", or null when not a short course. */
    fun shortCourseProgress(info: MedicineInfo, startDay: LocalDate?, today: LocalDate): String? {
        if (effectiveCourse(info) != COURSE_SHORT_TERM) return null
        val end = FolderCheck.date(info.end_date)
        val days = info.duration_days.trim().toIntOrNull()?.takeIf { it > 0 }
        val baseStart = FolderCheck.date(info.written) ?: FolderCheck.date(info.began) ?: startDay
        val computedEnd = end ?: if (baseStart != null && days != null) baseStart.plusDays((days - 1).toLong()) else null
        val parts = ArrayList<String>()
        if (baseStart != null && days != null) {
            val dayNum = (java.time.temporal.ChronoUnit.DAYS.between(baseStart, today).toInt() + 1).coerceIn(1, days)
            parts += HealthWords.courseProgress(dayNum, days)
        } else if (days != null) {
            parts += "$days ${if (days == 1) "day" else "days"}"
        }
        if (computedEnd != null) {
            parts += HealthWords.endsOn(computedEnd.format(shortDay))
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" \u00B7 ")
    }

    /** Normalized 0..1 progress for a short course rail, or null when duration is unknown. */
    fun shortCourseFraction(info: MedicineInfo, startDay: LocalDate?, today: LocalDate): Float? {
        if (effectiveCourse(info) != COURSE_SHORT_TERM) return null
        val days = info.duration_days.trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val baseStart = FolderCheck.date(info.written) ?: FolderCheck.date(info.began) ?: startDay ?: return null
        val dayNum = (java.time.temporal.ChronoUnit.DAYS.between(baseStart, today).toInt() + 1).coerceIn(0, days)
        return dayNum.toFloat() / days.toFloat()
    }

    /** Display of an order day in a row: "1 a day. Order by Mon 14 Dec". */
    fun rowLine(e: FolderEntry, info: MedicineInfo, region: String, today: LocalDate, closed: List<Closed> = emptyList(), trips: List<Away> = emptyList()): String {
        if (isPast(info)) {
            val label = if (info.status == STATUS_STOPPED) HealthWords.STOPPED_LABEL else HealthWords.FINISHED_LABEL
            val d = FolderCheck.date(info.ended)?.let(::plainDate)
            return listOfNotNull(label, d).joinToString(" \u00B7 ")
        }
        val course = effectiveCourse(info)
        val dose = dosePerDay(info).takeIf { it.isNotEmpty() }
        if (course == COURSE_AS_NEEDED) return HealthWords.MED_AS_NEEDED_ROW
        if (course == COURSE_SHORT_TERM) return listOfNotNull(dose, shortCourseDetail(info, spoken = false)).joinToString(". ")
        if (course == COURSE_UNKNOWN) return listOfNotNull(dose, HealthWords.MED_COURSE_UNKNOWN).joinToString(". ")
        val o = order(e.value, info, region, closed, trips = trips)
        val day = o.turn?.let { t ->
            val label = if (info.stage == "collect") (if (region.equals("DE", true)) "Pick up by" else "Collect by") else "Order by"
            val moved = if (info.stage == "collect" || t.line != null) null else closureThatMoved(e, info, region, closed)
            val base = "$label ${t.due.format(shortDay)}"
            if (moved != null) "$base, ${HealthWords.closureLine(moved.from, moved.to)}" else base
        }
        return listOfNotNull(dose, day).joinToString(". ").ifEmpty {
            when {
                decimal(info.per_day) == null -> "Add how many a day to get an order day"
                info.pack.isBlank() -> "Add the pack size to get an order day"
                else -> ""
            }
        }
    }

    private fun closureThatMoved(e: FolderEntry, info: MedicineInfo, region: String, closed: List<Closed>): Closed? {
        if (closed.isEmpty()) return null
        val out = runsOut(info) ?: return null
        val needs = info.needs.trim().toIntOrNull() ?: 5
        val without = orderBy(out, needs, region)
        val withClosed = orderBy(out, needs, region, closed)
        val by = order(e.value, info, region, closed).orderBy ?: return null
        if (by >= without) return null
        return closed.firstOrNull { !it.from.isAfter(without) && !it.to.isBefore(by) } ?: closed.firstOrNull()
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
