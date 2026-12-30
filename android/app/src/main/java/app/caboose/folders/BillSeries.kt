package app.caboose.folders

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Recurring merchant series for Your bills.
 * Groups bills by normalized merchant key + currency + cadence (never fixed amount),
 * keeping every distinct invoice separate in history (multi-charge months stay distinct).
 * Variable recurring bills (utilities, usage plans) stay in one series with a typical
 * range and only flag large jumps (> 50% above recent median). Pure.
 */
object BillSeries {
    enum class Cadence(val days: IntRange, val label: String) {
        MONTHLY(21..38, "Monthly"),
        QUARTERLY(80..105, "Quarterly"),
        YEARLY(340..390, "Yearly");

        fun next(from: LocalDate): LocalDate = when (this) {
            MONTHLY -> from.plusMonths(1)
            QUARTERLY -> from.plusMonths(3)
            YEARLY -> from.plusYears(1)
        }
    }

    /** A recurring series of distinct [cases] (newest first) for one merchant and currency. */
    data class Series(
        val id: String,
        val merchantKey: String,
        val currency: String,
        val cadence: Cadence,
        val name: String,
        val cases: List<BillCase>,
        val typicalCents: Long,
        val minCents: Long,
        val maxCents: Long,
        val amountLine: String,
        val rangeLine: String,
        val nextEstimated: LocalDate?,
        val monthCount: Int,
        val largeJump: Boolean,
        val drift: Boolean,
        val autoPay: Boolean,
        val currentMonth: YearMonth?,
        val currentMonthCases: List<BillCase>,
        val olderCases: List<BillCase>,
    ) {
        val newest: BillCase get() = cases.first()
        val older: List<BillCase> get() = cases.drop(1)
    }

    private const val CLUSTER_DAYS = 20L
    private const val RECENT = 6

    /** Explicit owner override for auto-pay on [id]/[merchantKey], or null when unset. Per-bill overrides beat merchant overrides. */
    fun autoPayOverride(
        id: Long,
        merchantKey: String,
        autoPayMerchants: Set<String> = emptySet(),
        autoPayBills: Set<Long> = emptySet(),
        autoPayOffMerchants: Set<String> = emptySet(),
        autoPayOffBills: Set<Long> = emptySet(),
    ): Boolean? = when {
        id in autoPayBills -> true
        id in autoPayOffBills -> false
        merchantKey.isNotEmpty() && merchantKey in autoPayMerchants -> true
        merchantKey.isNotEmpty() && merchantKey in autoPayOffMerchants -> false
        else -> null
    }

    /** True when [c] is treated as auto-pay after applying explicit on/off overrides over paper defaults. */
    fun isAutoPay(
        c: BillCase,
        autoPayMerchants: Set<String> = emptySet(),
        autoPayBills: Set<Long> = emptySet(),
        autoPayOffMerchants: Set<String> = emptySet(),
        autoPayOffBills: Set<Long> = emptySet(),
    ): Boolean = autoPayOverride(
        c.id,
        BillSections.merchantKey(c.read),
        autoPayMerchants,
        autoPayBills,
        autoPayOffMerchants,
        autoPayOffBills,
    ) ?: (c.info.autoPay || c.info.paper == BillPaper.DEBIT)

    /** Date anchor for a bill case in recurring cadence analysis. */
    fun dateOf(c: BillCase): LocalDate? = c.paid ?: c.due ?: c.papers.firstNotNullOfOrNull { it.day }

    /**
     * Groups eligible [cases] into recurring series keyed by (merchantKey, currency, cadence).
     * Never mixes currencies and never merges distinct invoices inside a month.
     */
    fun of(
        cases: List<BillCase>,
        today: LocalDate,
        splitIds: Set<Long> = emptySet(),
        notRecurring: Set<String> = emptySet(),
        autoPayMerchants: Set<String> = emptySet(),
        autoPayBills: Set<Long> = emptySet(),
        autoPayOffMerchants: Set<String> = emptySet(),
        autoPayOffBills: Set<Long> = emptySet(),
    ): List<Series> {
        val eligible = cases.filter { c ->
            val mk = BillSections.merchantKey(c.read)
            val isMedical = c.section == BillSections.MEDICAL && c.info.sub.billing.isEmpty()
            !c.info.check && c.compare == null && c.id !in splitIds &&
                mk.isNotEmpty() && mk !in notRecurring && !isMedical &&
                c.info.currency.isNotBlank() && BillTotals.cents(c.info.amount) != null
        }
        val out = ArrayList<Series>()
        for ((key, group) in eligible.groupBy { BillSections.merchantKey(it.read) to it.info.currency.uppercase() }) {
            val (mk, currency) = key
            val dated = group.mapNotNull { c -> dateOf(c)?.let { c to it } }
                .sortedWith(compareBy<Pair<BillCase, LocalDate>>({ it.second }, { it.first.id }))
            if (dated.isEmpty()) continue
            val cadence = detectCadence(dated) ?: continue
            val newestFirst = dated.reversed().map { it.first }
            val newestDate = dated.last().second
            val recentAmounts = newestFirst.take(RECENT).mapNotNull { BillTotals.cents(it.info.amount) }
            val typical = median(recentAmounts) ?: continue
            val min = recentAmounts.minOrNull() ?: typical
            val max = recentAmounts.maxOrNull() ?: typical
            val drift = max - min > maxOf(100L, typical / 50L)
            val priorAmounts = newestFirst.drop(1).take(RECENT).mapNotNull { BillTotals.cents(it.info.amount) }
            val newestCents = BillTotals.cents(newestFirst.first().info.amount) ?: typical
            val priorMedian = median(priorAmounts)
            // Flag only large jumps (> 50% above recent median) once at least 2 earlier invoices exist.
            val largeJump = priorAmounts.size >= 2 && priorMedian != null && priorMedian > 0L && newestCents * 2L > priorMedian * 3L
            val currentMonth = YearMonth.from(newestDate)
            val inMonth = dated.filter { YearMonth.from(it.second) == currentMonth }.reversed().map { it.first }
            val olderList = dated.filter { YearMonth.from(it.second) != currentMonth }.reversed().map { it.first }
            val nextEst = cadence.next(newestDate)
            val autoPay = newestFirst.any { isAutoPay(it, autoPayMerchants, autoPayBills, autoPayOffMerchants, autoPayOffBills) }
            val name = newestFirst.first().name
            val amountLine = "~${BillTotals.text(BillTotals.Money(currency, newestCents))}"
            val rangeLine = if (min == max) {
                "Usually ${formatShort(min, currency)}"
            } else {
                "Usually ${formatShort(min, currency)} to ${formatShort(max, currency)}"
            }
            out += Series(
                id = "$mk:$currency:${cadence.name.lowercase()}",
                merchantKey = mk,
                currency = currency,
                cadence = cadence,
                name = name,
                cases = newestFirst,
                typicalCents = typical,
                minCents = min,
                maxCents = max,
                amountLine = amountLine,
                rangeLine = rangeLine,
                nextEstimated = nextEst,
                monthCount = inMonth.size,
                largeJump = largeJump,
                drift = drift,
                autoPay = autoPay,
                currentMonth = currentMonth,
                currentMonthCases = inMonth,
                olderCases = olderList,
            )
        }
        return out.sortedWith(compareBy<Series>({ !it.largeJump }, { it.nextEstimated ?: LocalDate.MAX }, { it.name }, { it.currency }))
    }

    /** Calm summary line for a recurring row: e.g. "2 in Dec · Next ~27 Jan (est.)" or "Monthly · Next ~27 Jan (est.)". */
    fun rowLine(s: Series, today: LocalDate): String {
        val monthShort = s.currentMonth?.month?.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH).orEmpty()
        val head = if (s.monthCount > 1 && monthShort.isNotEmpty()) "${s.monthCount} in $monthShort" else s.cadence.label
        val next = s.nextEstimated?.let { "Next ~${BillCases.short(it, today)} (est.)" }.orEmpty()
        val jump = if (s.largeJump) "Higher than usual" else ""
        return listOf(head, next, jump).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** Difference between [current] and [previous] when both share a currency and differ, e.g. "+0.05 EUR". */
    fun deltaLine(current: BillCase, previous: BillCase?): String {
        if (previous == null) return ""
        val a = BillTotals.cents(current.info.amount) ?: return ""
        val b = BillTotals.cents(previous.info.amount) ?: return ""
        if (a == b || !current.info.currency.equals(previous.info.currency, true) || current.info.currency.isBlank()) return ""
        val diff = a - b
        val sign = if (diff > 0) "+" else "-"
        return "$sign${BillTotals.text(BillTotals.Money(current.info.currency.uppercase(), abs(diff)))}"
    }

    /** Detects cadence from distinct month-clusters (gaps >= 21 days), or explicit printed billing period. */
    private fun detectCadence(dated: List<Pair<BillCase, LocalDate>>): Cadence? {
        val clusters = ArrayList<LocalDate>()
        for ((_, d) in dated) {
            if (clusters.isEmpty() || ChronoUnit.DAYS.between(clusters.last(), d) >= CLUSTER_DAYS) {
                clusters += d
            }
        }
        if (clusters.size >= 2) {
            val gaps = clusters.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }
            val med = median(gaps) ?: return null
            return Cadence.entries.firstOrNull { med in it.days }
        }
        val billing = dated.last().first.info.sub.billing
        return when (billing) {
            BillSubs.MONTH -> Cadence.MONTHLY
            BillSubs.YEAR -> Cadence.YEARLY
            else -> null
        }
    }

    private fun median(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun formatShort(cents: Long, currency: String): String =
        if (cents % 100L == 0L) {
            val units = (cents / 100L).toString().reversed().chunked(3).joinToString(",").reversed()
            listOf(units, currency).filter { it.isNotEmpty() }.joinToString(" ")
        } else {
            BillTotals.text(BillTotals.Money(currency, cents))
        }
}
