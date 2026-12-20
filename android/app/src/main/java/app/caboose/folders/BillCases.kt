package app.caboose.folders

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The light beside the words of a state. Always with words; red only for what is late. */
@Suppress("EnumEntryName")
enum class Lamp(val word: String) { none(""), amber("amber"), red("red"), green("green") }

/**
 * One payment case of Your bills: a debt with one payee, one amount now, one pay-by day and one state. [id] is the step of the bill that it
 * comes from. The account, the reference and the code are not here: they are in the bill card that Pay opens.
 */
data class BillCase(
    val id: Long, val info: FolderBill.Info, val due: LocalDate?, val paid: LocalDate?, val open: Boolean,
    val name: String, val amount: String, val payBy: String, val state: String, val lamp: Lamp, val spoken: String,
    /** The section it is drawn in and how it came there, see [BillSections]. */
    val section: String = BillSections.ONE_OFF, val how: String = BillSections.RULE,
    /** Whose account the bill is paid to, when that is not the creditor named in [name]: a billing service. Blank otherwise. */
    val paidTo: String = "",
)

/**
 * Your bills, one case per bill (docs/design/bills-folder.md, slice 2): what a row shows, its state and lamp, the order of a section and To pay
 * next. Drawn from the folder's bills alone, never from a model. The cases are under `cases` in bills.json, which both apps are held to. Pure.
 */
object BillCases {
    /** Bills due in this many days or fewer are due soon. */
    private const val SOON = 3L

    /** The case of the bill [info] of step [id], which the person said was paid on [paid], or that is still open when that is null. */
    fun case(id: Long, info: FolderBill.Info, paid: LocalDate?, today: LocalDate, open: Boolean = paid == null, pick: BillSections.Pick = BillSections.of(info, "")): BillCase {
        val due = info.due.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val name = info.creditor.ifEmpty { info.payee }.ifEmpty { "A bill" }
        val paidTo = if (info.creditor.isNotEmpty() && BillSections.payeeKey(info.creditor) != BillSections.payeeKey(info.payee)) info.payee else ""
        val amount = listOf(info.amount, info.currency).filter(String::isNotEmpty).joinToString(" ")
        val left = due?.let { ChronoUnit.DAYS.between(today, it) }
        val (state, said, lamp) = when {
            !open -> Triple(paidWords(paid, today), paidWords(paid, today), Lamp.green)
            left == null || left > SOON -> Triple("To pay", "To pay", Lamp.none)
            left < 0 -> (-left).let { n -> Triple("Late, $n ${if (n == 1L) "day" else "days"}", "Late, $n ${if (n == 1L) "day" else "days"}", Lamp.red) }
            left == 0L -> Triple("Due today", "Due today", Lamp.amber)
            else -> Triple("Due ${FolderBill.day(due, today)}", "Due ${long(due, today)}", Lamp.amber)
        }
        val payBy = when { !open -> ""; due == null -> "No pay-by day"; left == 0L -> "Pay by today"; else -> "Pay by ${FolderBill.day(due, today)}" }
        val payBySaid = when { !open -> null; due == null -> "No pay-by day."; left == 0L -> "Pay by today."; else -> "Pay by ${long(due, today)}." }
        val spoken = listOfNotNull("$name.", "$said.", spokenAmount(info)?.let { "$it." }, payBySaid).joinToString(" ")
        return BillCase(id, info, due, paid, open, name, amount, payBy, state, lamp, spoken, pick.section, pick.how, paidTo)
    }

    /** The order of a section: open cases by pay-by day, those without one after them, then the paid ones, newest first. */
    fun order(cases: List<BillCase>): List<BillCase> =
        cases.filter { it.open }.sortedWith(compareBy<BillCase>({ it.due == null }, { it.due }, { it.id })) +
            cases.filter { !it.open }.sortedWith(compareByDescending<BillCase> { it.paid }.thenByDescending { it.id })

    /** To pay next: open cases with a pay-by day, soonest first, late ones included, [most] at most. */
    fun next(cases: List<BillCase>, most: Int): List<BillCase> = cases.filter { it.open && it.due != null }.sortedWith(compareBy({ it.due }, { it.id })).take(most)

    /** The cases of a folder: each bill whose step is not taken out. A bill whose step is no longer open was paid, on the day the person said so. */
    fun of(state: FolderState, zone: ZoneId, today: LocalDate): List<BillCase> {
        val open = state.stepCards.map { it.id }.toSet()
        return state.bills.map { (e, info) ->
            val isOpen = e.id in open
            val paid = if (isOpen) null else paidBy(state, e)?.let { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
            case(e.id, info, paid, today, open = isOpen, pick = BillSections.of(info, state.mails.firstOrNull { it.id == e.sourceId }?.text.orEmpty()))
        }
    }

    /** The person's Done that closed the bill's step [e], the newest, or null. Not paid after all takes it out. */
    fun paidBy(state: FolderState, e: FolderEntry): FolderEntry? =
        state.timeline.filter { it.kind == "event" && it.label == FolderEntry.DONE && !it.gone && it.words == FolderState.did(e.words) && it.at >= e.at }.maxByOrNull { it.at }

    private fun paidWords(paid: LocalDate?, today: LocalDate) = paid?.let { "Paid ${it.format(if (it.year == today.year) DAY else DAY_YEAR)}, you said" } ?: "Paid, you said"

    /** "Wednesday 30 December", with the year when it is not this year's. */
    private fun long(d: LocalDate, today: LocalDate) = d.format(if (d.year == today.year) LONG else LONG_YEAR)

    /** "189 euros 90" for the currencies with a word, "48.50 CHF" for the rest. */
    fun spokenAmount(i: FolderBill.Info): String? {
        if (i.amount.isEmpty()) return null
        val word = WORDS[i.currency] ?: return listOf(i.amount, i.currency).filter(String::isNotEmpty).joinToString(" ")
        val units = i.amount.substringBeforeLast('.'); val cents = if ('.' in i.amount) i.amount.substringAfterLast('.') else ""
        val noun = if (units == "1") word.first else word.second
        return listOf(units, noun, cents.takeIf { it.isNotEmpty() && it.any { c -> c != '0' } }).filterNotNull().joinToString(" ")
    }

    private val WORDS = mapOf("EUR" to ("euro" to "euros"), "USD" to ("dollar" to "dollars"), "GBP" to ("pound" to "pounds"))
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val LONG = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    private val LONG_YEAR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
}
