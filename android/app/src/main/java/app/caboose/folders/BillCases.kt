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
    /** The papers of the case, oldest first, each opening its paper. */
    val papers: List<CasePaper> = emptyList(),
    /** "These do not add up" when the newest paper's lines do not make its total, else blank. See [BillJoin.sum]. */
    val sums: String = "",
    /** The case it may be the same as, when the paper has to be compared, else null. */
    val compare: Compare? = null,
    /** "Abrechnungsstelle Nord asks again after you said you paid on 21 Dec." when a paper came after Paid, else blank. */
    val again: String = "",
    /** How the case was known to be paid (you, mail, statement, paper, debit), or null when open or plain Done. */
    val paidProof: BillMail.PaidProof? = null,
)

/** One paper of a case: the step it made, the mail or file it came from, what it is and the day it came. */
data class CasePaper(val step: Long, val mail: Long, val label: String, val day: LocalDate?, val info: FolderBill.Info)

/** The papers to compare side by side. [rule] is the row of the matching table, [why] what speaks for it. [here] is the paper that came, [there] the newest of the case it may belong to. */
data class Compare(val rule: Int, val why: String, val here: CasePaper, val there: CasePaper, val other: Long)

/**
 * Your bills, one case per bill (docs/design/bills-folder.md, slice 2): what a row shows, its state and lamp, the order of a section and To pay
 * next. Drawn from the folder's bills alone, never from a model. The cases are under `cases` in bills.json, which both apps are held to. Pure.
 */
object BillCases {
    /** Bills due in this many days or fewer are due soon. */
    private const val SOON = 3L

    /** The case of the bill [info] of step [id], which the person said was paid on [paid], or that is still open when that is null. */
    fun case(id: Long, info: FolderBill.Info, paid: LocalDate?, today: LocalDate, open: Boolean = paid == null, pick: BillSections.Pick = BillSections.of(info, ""), reminders: Int = 1, paidProof: BillMail.PaidProof? = null): BillCase {
        val due = info.due.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val name = info.creditor.ifEmpty { info.payee }.ifEmpty { "A bill" }
        val paidTo = if (info.creditor.isNotEmpty() && BillSections.payeeKey(info.creditor) != BillSections.payeeKey(info.payee)) info.payee else ""
        val amount = listOf(info.amount, info.currency).filter(String::isNotEmpty).joinToString(" ")
        val left = due?.let { ChronoUnit.DAYS.between(today, it) }
        val (state, said, lamp) = when {
            !open -> BillMail.paidWords(paidProof, paid, today, name).let { Triple(it, it, Lamp.green) }
            info.kind == BillJoin.COLLECTOR -> "With ${info.collector.ifEmpty { "a collector" }}".let { Triple(it, it, Lamp.red) }
            info.kind == BillJoin.FINAL -> Triple("Final notice", "Final notice", Lamp.red)
            left != null && left < 0 -> (-left).let { n -> Triple("Late, $n ${if (n == 1L) "day" else "days"}", "Late, $n ${if (n == 1L) "day" else "days"}", Lamp.red) }
            info.kind == BillJoin.REMINDER -> Triple("Reminder $reminders", "Reminder $reminders", Lamp.amber)
            left == null || left > SOON -> Triple("To pay", "To pay", Lamp.none)
            left == 0L -> Triple("Due today", "Due today", Lamp.amber)
            else -> Triple("Due ${FolderBill.day(due!!, today)}", "Due ${long(due, today)}", Lamp.amber)
        }
        val payBy = when { !open -> ""; due == null -> "No pay-by day"; left == 0L -> "Pay by today"; else -> "Pay by ${FolderBill.day(due, today)}" }
        val payBySaid = when { !open -> null; due == null -> "No pay-by day."; left == 0L -> "Pay by today."; else -> "Pay by ${long(due, today)}." }
        val spoken = listOfNotNull("$name.", "$said.", spokenAmount(info)?.let { "$it." }, payBySaid).joinToString(" ")
        return BillCase(id, info, due, paid, open, name, amount, payBy, state, lamp, spoken, pick.section, pick.how, paidTo, paidProof = paidProof)
    }

    /** The order of a section: open cases by pay-by day, those without one after them, then the paid ones, newest first. */
    fun order(cases: List<BillCase>): List<BillCase> =
        cases.filter { it.open }.sortedWith(compareBy<BillCase>({ it.due == null }, { it.due }, { it.id })) +
            cases.filter { !it.open }.sortedWith(compareByDescending<BillCase> { it.paid }.thenByDescending { it.id })

    /** To pay next: open cases with a pay-by day, soonest first, late ones included, [most] at most. */
    fun next(cases: List<BillCase>, most: Int): List<BillCase> = cases.filter { it.open && it.due != null }.sortedWith(compareBy({ it.due }, { it.id })).take(most)

    /** The cases of a folder: the papers that [BillJoin] puts together are one case. A case whose newest step is no longer open was paid, on the day the person said so. */
    fun of(state: FolderState, zone: ZoneId, today: LocalDate): List<BillCase> {
        val open = state.stepCards.map { it.id }.toSet()
        val steps = state.bills.associate { it.first.id to it.first }
        val groups = BillJoin.groups(state.bills).filter { g ->
            val newest = steps.getValue(g.newest.id)
            !(newest.doubt == FolderEntry.NEW && !newest.sure)
        }
        fun day(e: FolderEntry) = java.time.Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()
        fun papers(g: BillJoin.Group): List<CasePaper> {
            var n = 0
            return g.items.map { x ->
                val e = steps.getValue(x.id)
                if (x.info.kind == BillJoin.REMINDER) n++
                CasePaper(x.id, e.sourceId, label(x.info, n), day(e), x.info)
            }
        }
        val cases = groups.map { g ->
            val newest = steps.getValue(g.newest.id); val head = g.head.info
            val isOpen = newest.id in open
            val paidEntry = if (isOpen) null else paidBy(state, newest)
            val paidProof = paidEntry?.let(BillMail::paidOf)
            val paid = paidProof?.day?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: paidEntry?.let(::day)
            val info = if (g.items.size == 1) g.newest.info else g.newest.info.copy(creditor = head.creditor.ifEmpty { head.payee }, section = head.section, how = head.how,
                doctor = g.newest.info.doctor.ifEmpty { head.doctor }, treated = g.newest.info.treated.ifEmpty { head.treated })
            val text = state.mails.firstOrNull { it.id == newest.sourceId }?.text.orEmpty()
            val reminders = g.items.count { it.info.kind == BillJoin.REMINDER }
            val c = case(newest.id, info, paid, today, open = isOpen, pick = BillSections.of(info, text), reminders = reminders, paidProof = paidProof)
            val before = g.items.getOrNull(g.items.size - 2)
            val sums = before?.let { BillJoin.sum(g.newest.info, it.info)?.message }.orEmpty()
            val backEntry = if (isOpen) g.items.dropLast(1).firstNotNullOfOrNull { x -> paidBy(state, steps.getValue(x.id)) } else null
            val backProof = backEntry?.let(BillMail::paidOf)
            val backDay = backProof?.day?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: backEntry?.let(::day)
            c.copy(papers = papers(g), sums = sums, again = backDay?.let { BillMail.againWords(c.name, backProof, it, today) }.orEmpty())
        }
        // A paper that may belong to another case is compared with the newest paper of that one.
        return groups.mapIndexed { i, g ->
            val c = cases[i]; val ask = g.head.info.takeIf { it.join == BillJoin.ASK && g.items.size == 1 } ?: return@mapIndexed c
            val at = groups.indexOfFirst { it.head.id == ask.ask }.takeIf { it >= 0 && it != i } ?: return@mapIndexed c
            val there = cases[at].papers.last(); val here = c.papers.last()
            c.copy(compare = Compare(ask.rule, why(ask.rule, here.info, there.info), here, there, cases[at].id))
        }
    }

    /** "Invoice", "Reminder 2", "Final notice" or "Collector's letter": what a paper is. [n] counts the reminders up to it. */
    fun label(i: FolderBill.Info, n: Int): String = when (i.kind) { BillJoin.REMINDER -> "Reminder $n"; BillJoin.FINAL -> "Final notice"; BillJoin.COLLECTOR -> "Collector's letter"; else -> "Invoice" }

    /** What speaks for the two papers being one bill, by the row of the table that offered Compare. */
    private fun why(rule: Int, here: FolderBill.Info, there: FolderBill.Info): String = when (rule) {
        2 -> BillJoin.sum(here, there)?.message.orEmpty().ifEmpty { "It names the number of that bill." }
        3 -> "The same doctor on the same treatment day. Is this about the same treatment?"
        4 -> BillJoin.sum(here, there)?.let { s -> if (s.fees == 0L) "From the same sender, for the same amount." else "From the same sender, and it adds up: ${BillJoin.plain(s.open!!)} + ${BillJoin.plain(s.fees)} is ${BillJoin.plain(s.open + s.fees)}." } ?: ""
        else -> "It may follow this bill."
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
