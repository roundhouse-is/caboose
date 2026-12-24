package app.caboose.folders

import kotlinx.serialization.Serializable
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Subscriptions of Your bills (docs/design/bills-folder.md, slice 6): term, notice period and cancel-by from contracts, per month and per year,
 * Cancel, and the 14-day row. The server's model answers every field on a paper; code counts days, formats the line and checks a cancel link
 * against the sender's domain. When the model gives nothing, nothing is kept and no end date is guessed. The cases are under `subscriptions`
 * in bills.json, which both apps are held to. Pure.
 */
object BillSubs {
    const val KIND = "subscription"
    const val MONTH = "month"
    const val YEAR = "year"
    const val NONE = "none"

    /** The fixed words appended to the reading instruction. Static, so the prompt prefix stays byte-stable. */
    const val READING = "subscription: for a paper about a subscription or a contract. Each entry of kind subscription has one label and its own quote: " +
        "provider (the company that runs the subscription), what (up to 4 words for what it is for, like streaming), billing (month or year, how often it is charged), " +
        "start (the day the contract or plan began, YYYY-MM-DD), term (how long it runs before it can be ended, as a number and day, week, month or year, like 12 months, or none when it can be ended any time), " +
        "notice (how far before the end it has to be cancelled, as a number and day, week, month or year, like 1 month), " +
        "renewal (how long it renews for, as a number and day, week, month or year, like 12 months, or none), " +
        "cancel_by (a last day to cancel that the paper prints, YYYY-MM-DD), cancel_url (a web address where this subscription can be cancelled, copied sign by sign). " +
        "Give term, notice, renewal, start, cancel_by and cancel_url only when the paper says them. Do not work out any day; copy what is printed. Never guess them."

    /** One printed field with its sentence on the paper. */
    @Serializable data class Clause(val value: String = "", val quote: String = "")

    /** What the model said of one paper, kept on the bill's step as JSON. Blank where it said nothing. */
    @Serializable data class Data(
        val provider: String = "", val what: String = "", val billing: String = "", val start: Clause = Clause(),
        val term: Clause = Clause(), val notice: Clause = Clause(), val renewal: Clause = Clause(),
        val cancelBy: Clause = Clause(), val cancelUrl: Clause = Clause(),
    ) {
        /** The fields of [other] take the place of blank ones, so a contract added later fills what was missing. */
        fun merged(other: Data) = Data(
            provider = other.provider.ifEmpty { provider }, what = other.what.ifEmpty { what }, billing = other.billing.ifEmpty { billing },
            start = other.start.takeUnless { it.value.isEmpty() } ?: start, term = other.term.takeUnless { it.value.isEmpty() } ?: term,
            notice = other.notice.takeUnless { it.value.isEmpty() } ?: notice, renewal = other.renewal.takeUnless { it.value.isEmpty() } ?: renewal,
            cancelBy = other.cancelBy.takeUnless { it.value.isEmpty() } ?: cancelBy, cancelUrl = other.cancelUrl.takeUnless { it.value.isEmpty() } ?: cancelUrl,
        )
    }

    private data class Period(val n: Int, val unit: String)

    private fun period(value: String): Period? {
        val parts = value.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size != 2) return null
        val n = parts[0].toIntOrNull() ?: return null
        if (n < 0) return null
        val unit = when (parts[1]) {
            "day", "days" -> "day"
            "week", "weeks" -> "week"
            "month", "months" -> "month"
            "year", "years" -> "year"
            else -> return null
        }
        return Period(n, unit)
    }

    private fun months(p: Period?): Int = when (p?.unit) {
        "month" -> p.n
        "year" -> p.n * 12
        else -> 0
    }

    private fun addDay(d: LocalDate, p: Period) = when (p.unit) {
        "day" -> d.plusDays(p.n.toLong())
        "week" -> d.plusWeeks(p.n.toLong())
        "month" -> d.plusMonths(p.n.toLong())
        else -> d.plusYears(p.n.toLong())
    }

    private fun subDay(d: LocalDate, p: Period) = when (p.unit) {
        "day" -> d.minusDays(p.n.toLong())
        "week" -> d.minusWeeks(p.n.toLong())
        "month" -> d.minusMonths(p.n.toLong())
        else -> d.minusYears(p.n.toLong())
    }

    /** A link to cancel or to pay is used only when it is on the domain of the sender of its paper. */
    internal fun url(value: String, sender: String): String {
        val raw = value.trim()
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) return ""
        val host = runCatching { URI(raw).host }.getOrNull()?.lowercase().orEmpty()
        val domain = sender.trim().substringAfter('@', "").lowercase()
        if (host.isEmpty() || domain.isEmpty()) return ""
        return if (host == domain || host.endsWith(".$domain")) raw else ""
    }

    /** The entries of kind [KIND] of [paper] that the checks of the reading kept. [sender] is the sender of its mail, to check a cancel link. */
    fun read(entries: List<FolderEntry>, paper: Long, sender: String = ""): Data {
        val mine = entries.filter { it.kind == KIND && it.sourceId == paper && it.doubt.isEmpty() && !it.gone && it.value.isNotBlank() }
        fun clause(label: String) = mine.firstOrNull { it.label == label }?.let { Clause(it.value.trim(), it.quote.trim()) } ?: Clause()
        val billing = mine.firstOrNull { it.label == "billing" }?.value?.trim()?.lowercase()?.takeIf { it == MONTH || it == YEAR }.orEmpty()
        val term = clause("term").let { c -> if (c.value.isEmpty()) c else if (c.value.lowercase() == NONE || period(c.value) != null) c else Clause() }
        val notice = clause("notice").let { c -> if (c.value.isEmpty()) c else if (period(c.value) != null) c else Clause() }
        val renewal = clause("renewal").let { c -> if (c.value.isEmpty()) c else if (c.value.lowercase() == NONE || period(c.value) != null) c else Clause() }
        val start = clause("start").let { c -> if (c.value.isEmpty()) c else if (FolderCheck.date(c.value) != null) c else Clause() }
        val cancelBy = clause("cancel_by").let { c -> if (c.value.isEmpty()) c else if (FolderCheck.date(c.value) != null) c else Clause() }
        val cancel = clause("cancel_url").let { c -> val ok = url(c.value, sender); if (ok.isEmpty()) Clause() else Clause(ok, c.quote) }
        return Data(mine.firstOrNull { it.label == "provider" }?.value?.trim().orEmpty(), mine.firstOrNull { it.label == "what" }?.value?.trim().orEmpty(), billing,
            start, term, notice, renewal, cancelBy, cancel)
    }

    /** One subscription of Your bills, drawn from its case. */
    data class Sub(
        val id: Long, val name: String, val what: String, val money: String, val next: String, val end: String,
        val cancelBy: LocalDate?, val yearly: Boolean, val cancelUrl: String, val sub: Data, val case: BillCase,
        /** On the subscription card: how to cancel (notice, cancel link) when read, else "Not in the papers yet". */
        val howToEnd: String = "Not in the papers yet",
        /** On the subscription card: when the term ends (and cancel-by day when earlier), or empty when not known. */
        val ends: String = "",
    ) {
        val displayName get() = if (what.isEmpty()) name else "$name, $what"
    }

    /** A cancel row of Your turn, from the day 14 days before its cancel-by day until the day itself. */
    data class CancelRow(val id: String, val title: String, val dueDay: LocalDate, val cancelBy: LocalDate)

    /** What a subscription shows and how it ends. Days are counted in code, never by the model. */
    fun sub(c: BillCase, today: LocalDate): Sub {
        val i = c.info; val d = i.sub
        val cents = BillTotals.cents(i.amount)
        val perMonth = when { cents == null -> null; d.billing == MONTH -> cents; d.billing == YEAR -> (cents + 6) / 12; else -> null }
        val perYear = when { cents == null -> null; d.billing == MONTH -> cents * 12; d.billing == YEAR -> cents; else -> null }
        val money = when {
            perMonth == null || perYear == null -> listOf(i.amount, i.currency).filter(String::isNotEmpty).joinToString(" ")
            else -> "${BillTotals.text(BillTotals.Money(i.currency, perMonth))} a month, ${BillTotals.text(BillTotals.Money(i.currency, perYear))} a year"
        }
        val due = i.due.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val next = due?.let { shortDay(it, today) }.orEmpty()
        val termNone = d.term.value.equals(NONE, true)
        val printed = FolderCheck.date(d.cancelBy.value)
        val start = FolderCheck.date(d.start.value)
        val termPeriod = period(d.term.value)
        val noticePeriod = period(d.notice.value)
        val notice = noticePeriod ?: Period(0, "day")
        val termEnd = if (start != null && termPeriod != null) addDay(start, termPeriod).minusDays(1) else null
        val computed = if (printed == null && termEnd != null) subDay(termEnd, notice) else null
        val cancelBy = printed ?: computed
        val end = when {
            cancelBy != null -> "Cancel by ${longDay(cancelBy, today)}"
            termNone && d.billing == MONTH -> "Cancel any time, ends at month end"
            termNone && d.billing == YEAR -> "Cancel any time, ends at year end"
            termNone -> "Cancel any time"
            else -> "End date not known"
        }
        val cancelHost = d.cancelUrl.value.takeIf { it.isNotEmpty() }?.let { runCatching { URI(it).host }.getOrNull()?.lowercase().orEmpty() }.orEmpty()
        val howParts = buildList {
            when {
                termNone && noticePeriod != null && noticePeriod.n > 0 -> add("Cancel any time, ${d.notice.value.trim()} notice")
                termNone -> add("Cancel any time")
                noticePeriod != null && noticePeriod.n == 0 -> add("No notice period")
                noticePeriod != null -> add("${d.notice.value.trim()} notice")
            }
            if (cancelHost.isNotEmpty()) add("online at $cancelHost")
        }
        val howToEnd = if (howParts.isEmpty()) "Not in the papers yet" else howParts.joinToString(", ").replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ENGLISH) else it.toString() }
        val ends = when {
            termEnd != null && cancelBy != null && cancelBy != termEnd -> "${longDay(termEnd, today)}, cancel by ${longDay(cancelBy, today)}"
            termEnd != null -> longDay(termEnd, today)
            cancelBy != null -> "Cancel by ${longDay(cancelBy, today)}"
            termNone && d.billing == MONTH -> "At month end"
            termNone && d.billing == YEAR -> "At year end"
            else -> ""
        }
        val yearly = months(termPeriod) >= 12 || months(period(d.renewal.value)) >= 12 || d.billing == YEAR
        return Sub(c.id, c.name, d.what, money, next, end, cancelBy, yearly, d.cancelUrl.value, d, c, howToEnd, ends)
    }

    /** The subscriptions of a folder, soonest next charge first, with those without a day after them. */
    fun of(cases: List<BillCase>, today: LocalDate): List<Sub> =
        cases.filter { it.section == BillSections.SUBSCRIPTIONS }.map { sub(it, today) }
            .sortedWith(compareBy({ it.case.due == null }, { it.case.due }, { it.id }))

    /** The line at the top of the section, per currency, per month and per year: "41.99 EUR a month, 503.88 EUR a year". Null when none has a period. */
    fun total(subs: List<Sub>): String? {
        val known = subs.filter { it.case.section == BillSections.SUBSCRIPTIONS && it.money.isNotEmpty() && it.case.info.sub.billing.isNotEmpty() && !it.case.info.check }
        val by = known.groupBy { it.case.info.currency }.toSortedMap()
        val lines = by.mapNotNull { (currency, list) ->
            val cents = list.sumOf { it.case.info.let { i -> BillTotals.cents(i.amount) ?: 0L } }
            val month = when (list.first().case.info.sub.billing) { MONTH -> cents; YEAR -> (cents + 6) / 12; else -> return@mapNotNull null }
            val year = when (list.first().case.info.sub.billing) { MONTH -> cents * 12; YEAR -> cents; else -> return@mapNotNull null }
            "${BillTotals.text(BillTotals.Money(currency, month))} a month, ${BillTotals.text(BillTotals.Money(currency, year))} a year"
        }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    /** The cancel row of a yearly contract from 14 days before its cancel-by day until the day itself, unless kept for that term. */
    fun cancelRow(s: Sub, today: LocalDate, kept: Set<String> = emptySet()): CancelRow? {
        val by = s.cancelBy ?: return null
        if (!s.yearly || today < by.minusDays(14) || today > by) return null
        val id = "cancel:${s.id}:$by"
        if (id in kept) return null
        return CancelRow(id, "Cancel ${s.name} by ${shortDay(by, today)}, if you want to", by.minusDays(14), by)
    }

    /** The cancellation mail written from the contract: subject and body. Sent only through email.send and its ask. */
    fun cancelDraft(s: Sub): Pair<String, String> =
        "Cancel ${s.name}" to "Hello,\n\nI would like to cancel my subscription, ${s.name}.\n\nPlease confirm the cancellation and tell me when it ends.\n\nThank you."

    private fun shortDay(d: LocalDate, today: LocalDate) = FolderBill.day(d, today)
    private fun longDay(d: LocalDate, today: LocalDate) = d.format(LONG_YEAR)
    private val LONG_YEAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
}
