package app.caboose.folders

import app.caboose.bills.Bill
import app.caboose.bills.Checks
import app.caboose.bills.BillRead
import app.caboose.bills.Mark
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * A paper of a folder that reads as a bill, by the rules of the bill card and without a model. Its pay-by day becomes a step of the person, so
 * it has its reminder and its row in Your turn, and a folder of papers only is drawn as a bill: named after the payee, with a sentence the app
 * draws from the bill. See docs/design/bills-folder.md, slice 1. Pure.
 */
object FolderBill {
    /**
     * What the bill said, kept on its step as JSON in [FolderEntry.plan]. [counted] when the day was counted from the date of the bill. [section]
     * is the section of Your bills and [how] says how it came, see [BillSections]; both are blank until one is chosen. [check] when the amount did
     * not agree with the paper, so that no total counts it.
     */
    @Serializable
    data class Info(val payee: String = "", val amount: String = "", val currency: String = "", val due: String = "", val counted: Boolean = false, val account: String = "", val reference: String = "",
        val section: String = "", val how: String = "", val check: Boolean = false,
        val creditor: String = "", val doctor: String = "", val treated: String = "",
        /** What the model said the paper is, see [BillJoin]: [kind] reminder, final or collector, blank for a bill; its own [word]; the invoice [number] and the number it [names] as the earlier one; the [collector]'s name; the [lines] that add to the total. */
        val kind: String = "", val word: String = "", val number: String = "", val names: String = "", val collector: String = "", val lines: List<BillJoin.Line> = emptyList(),
        /** Whether the paper joins an earlier bill, see [BillJoin]: blank until decided; [into] is the step of the case it joined, [ask] the one it may belong to, [rule] the row of the matching table that decided, 0 for the person. */
        val join: String = "", val into: Long = 0, val ask: Long = 0, val rule: Int = 0,
        /** The subscription contract read from the paper, see [BillSubs]. */
        val sub: BillSubs.Data = BillSubs.Data(),
        /** What the model said the paper is, see [BillPaper]: [BillPaper.PAY] for a bill to pay, a debit, a paid invoice, a receipt or other, blank when it said nothing; its own [word]. */
        val paper: String = "", val paperWord: String = "",
        /** The day the money is taken (a debit) or was paid (a receipt), ISO. Blank when the paper gives none. */
        val paid: String = "")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    const val DEFAULT_NAME = "New folder"
    /** The name of the folder of all bills, see [FolderWork.bills]. */
    const val YOURS = "Your bills"

    /**
     * The bill on [text], or null when the model said it is no bill. A paper is a bill when the model said so ([said], see [BillPaper]) and
     * the code checked what it gave against the page. An account is needed only for a bill the person has to pay: a direct debit, a paid
     * invoice and a receipt have none. Without a model's word, only a bill to pay with an account and an amount counts, as before.
     */
    fun read(text: String, today: LocalDate, said: BillPaper.Read? = null): Bill? {
        val rule = BillRead.read(listOf(text), emptyList(), today)
        if (said?.kind == BillPaper.OTHER) return null
        val kind = said?.kind?.takeIf { it in BillPaper.kinds }
        // Without a kind from the model, the bill's own rule still decides: a bill to pay only, with account and amount.
        if (said == null || kind == null) return rule.takeIf { it.kind == Bill.PAY && it.account != null && it.amount != null }
        val (modelAmount, modelCurrency) = BillMail.splitMoney(said.amount.value)
        val currencyModel = said.currency.value.trim().ifEmpty { modelCurrency }
        if (kind != BillPaper.PAY) {
            // A direct debit, a paid invoice and a receipt take their fields from the model's checked reading alone: no account to pay into.
            return Bill(kind = Bill.PAY, payee = said.payee.value.ifEmpty { null }, amount = modelAmount.ifEmpty { null },
                currency = currencyModel.ifEmpty { null }, reference = said.reference.value.ifEmpty { null }, due = said.due.value.ifEmpty { null })
        }
        val currency = currencyModel.ifEmpty { rule.currency.orEmpty() }.ifEmpty { null }
        val account = said.account.value.filterNot(Char::isWhitespace).uppercase().ifEmpty { rule.account }
        // Two readings that differ are for the person to compare, and what the rules said of their own value does not hold for another.
        val read = BillTotals.cents(modelAmount); val ruled = rule.amount?.let(BillTotals::cents)
        // A sign such as € or a short form such as Fr. is not a code, so it is no other currency.
        val otherMoney = currency != null && currency.length == 3 && currency.all(Char::isLetter) && rule.currency != null && !currency.equals(rule.currency, true)
        val differs = read != null && ruled != null && (read != ruled || otherMoney)
        val otherDay = said.due.value.isNotEmpty() && said.due.value != rule.due
        val bill = rule.copy(
            marks = rule.marks.copy(amount = if (differs) Mark.compare else rule.marks.amount, due = if (otherDay) Mark.printed else rule.marks.due),
            kind = Bill.PAY,
            payee = said.payee.value.ifEmpty { rule.payee },
            account = account,
            amount = modelAmount.ifEmpty { rule.amount },
            currency = currency,
            reference = said.reference.value.ifEmpty { rule.reference },
            due = said.due.value.ifEmpty { rule.due },
        )
        // A bill to pay needs an account and an amount, from the model's checked reading or from the bill rules.
        return bill.takeIf { it.account != null && it.amount != null }
    }

    /** [i] as it is kept on its step. */
    fun write(i: Info): String = json.encodeToString(Info.serializer(), i)

    /** The bill of a step that this reading made, or null for any other entry. */
    fun of(e: FolderEntry): Info? = if (e.kind != "step" || e.label != PAY || e.plan.isEmpty()) null else runCatching { json.decodeFromString<Info>(e.plan) }.getOrNull()?.takeIf { it.paper != BillPaper.OTHER }

    /**
     * What the folder keeps of [paper]: the bill's own step and account take the place of what the model read for them, since they were
     * checked by rule. Everything else the model read stays.
     */
    fun merge(paper: FolderMail, model: List<FolderEntry>, bill: Bill?, saidPaper: BillPaper.Read? = null): List<FolderEntry> {
        if (bill == null) return model.filterNot { it.kind == BillJoin.KIND || it.kind == BillPaper.KIND }
        val lines = paper.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val due = bill.due?.let(LocalDate::parse)
        val visit = BillVisit.of(model, paper.id); val said = BillJoin.read(model, paper.id); val subs = BillSubs.read(model, paper.id, paper.sender)
        val info = Info(bill.payee.orEmpty(), bill.amount.orEmpty(), bill.currency.orEmpty(), bill.due.orEmpty(), bill.marks.due == Mark.counted, bill.account.orEmpty(), bill.reference.orEmpty(), check = bill.marks.amount == Mark.compare,
            doctor = visit?.doctor.orEmpty(), treated = visit?.day.orEmpty(),
            kind = said.kind, word = said.word, number = said.number, names = said.names, collector = said.collector, lines = said.lines, sub = subs,
            paper = saidPaper?.kind.orEmpty(), paperWord = saidPaper?.word.orEmpty(),
            paid = saidPaper?.takeIf { it.kind in BillPaper.settled }?.day.orEmpty())
        fun entry(kind: String, label: String, words: String, quote: String, value: String = "", who: String = "", due: String = "", plan: String = "") =
            FolderEntry(folderId = paper.folderId, kind = kind, label = label, who = who, words = words, value = value, due = due, quote = quote, source = FolderEntry.MAIL, sourceId = paper.id, at = paper.at, plan = plan)
        val step = entry("step", PAY, pay(info), quote(lines, due, bill.amount), who = "person", due = bill.due.orEmpty(), plan = json.encodeToString(Info.serializer(), info))
        // In groups of four, as banks print it, so that it breaks between groups at a large text size.
        val account = bill.account?.let { a -> lines.firstOrNull { Checks.compact(it).contains(a) }?.let { entry("number", "account", "Account", it, value = a.chunked(4).joinToString(" ")) } }
        // What the model said of the paper is kept in the step, not as entries of their own.
        val kept = model.filterNot { it.kind == BillJoin.KIND || it.kind == BillPaper.KIND || it.kind == BillSubs.KIND || it.sourceId == paper.id && (it.kind == "step" && it.label == PAY || it.kind == "number" && it.label == "account") }
        return kept + listOfNotNull(step, account)
    }

    /** The words of the step: who and how much. The day stands beside them wherever a step is shown. A direct debit or a receipt says what happened, not what to do. */
    fun pay(i: Info): String = when (i.paper) {
        BillPaper.DEBIT -> listOfNotNull("Collected", i.payee.ifEmpty { null }?.let { "$it," }, money(i)).joinToString(" ")
        BillPaper.RECEIPT, BillPaper.PAID -> listOfNotNull("Paid", i.payee.ifEmpty { null }?.let { "$it," }, money(i)).joinToString(" ")
        else -> listOfNotNull("Pay", i.payee.ifEmpty { null }?.let { "$it," }, money(i) ?: "the bill").joinToString(" ")
    }

    private fun money(i: Info) = i.amount.ifEmpty { null }?.let { listOf(it, i.currency).filter(String::isNotEmpty).joinToString(" ") }

    /** The line that names the pay-by day, else the one that says how many days, else the one with the amount. */
    private fun quote(lines: List<String>, due: LocalDate?, amount: String?): String =
        due?.let { d -> lines.firstOrNull { l -> app.caboose.bills.BillCheck.dates(l).contains(d) && PAYING.containsMatchIn(l) } ?: lines.lastOrNull { l -> app.caboose.bills.BillCheck.dates(l).contains(d) } }
            ?: lines.firstOrNull { DAYS.containsMatchIn(it) }
            ?: amount?.let { a -> lines.firstOrNull { app.caboose.scan.Amounts.of(it).any { m -> m.text == a } } }
            ?: lines.first()

    /** True when the folder reads a mailbox: one is turned on for it, or a mail is in it. A folder of papers only has no mail to look for. */
    fun readsMail(f: Folder, mails: List<FolderMail>): Boolean = f.boxIds().isNotEmpty() || mails.any { !it.isPaper }

    /** The newest bill of the folder whose step is not taken out. */
    fun newest(state: FolderState): Pair<FolderEntry, Info>? = state.bills.lastOrNull()

    /** The payee as the folder's name, when the folder holds papers only, has the app's first name, and the person gave none. */
    fun name(f: Folder, mails: List<FolderMail>, entries: List<FolderEntry>): String? {
        if (f.given.isNotBlank() || f.name != DEFAULT_NAME || readsMail(f, mails)) return null
        return entries.filter { !it.gone }.sortedBy { it.at }.mapNotNull(::of).lastOrNull()?.payee?.ifEmpty { null }
    }

    /**
     * The sentence on top of a folder that holds a bill, drawn from the bill alone: always in a folder of papers only, see [drawn], and in one
     * that reads mail while no model wrote a sentence. A model's sentence could say what a bill cannot hold, such as an answer to wait for. It
     * names no step: Your turn under it does. Null when the folder holds no bill, or a model's sentence stands.
     */
    fun line(f: Folder, state: FolderState, today: LocalDate): String? {
        if (readsMail(f, state.mails) && f.said.isNotBlank()) return null
        val (e, i) = newest(state) ?: return null
        val head = (i.payee.ifEmpty { null }?.let { "A bill from $it" } ?: "A bill") + (money(i)?.let { ", $it" } ?: "")
        val open = state.stepCards.any { it.id == e.id }
        val due = i.due.ifEmpty { null }?.let(LocalDate::parse)
        val paid = i.paid.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return when {
            i.paper == BillPaper.DEBIT -> "$head, " + (paid?.let { d ->
                if (d < today) "collected ${BillCases.short(d, today)}, not checked." else "collected on ${BillCases.short(d, today)}."
            } ?: "collected.")
            i.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) -> "$head, " + (paid?.let { "paid ${BillCases.short(it, today)}, by mail." } ?: "paid, by mail.")
            !open -> "$head, paid, you said."
            due == null -> "$head. It names no day."
            due < today -> "$head. The pay-by day was ${day(due, today)}."
            else -> "$head, to pay by ${day(due, today)}" + (if (i.counted) ", counted from the date of the bill." else ".")
        }
    }

    /**
     * The sentence on top of the folder page. While the bill's step is open it says nothing the Your turn card under it says: only that the
     * day was counted, when it was. Null where a model's sentence stands, as for [line].
     */
    fun page(f: Folder, state: FolderState, today: LocalDate): String? {
        val said = line(f, state, today) ?: return null
        val (e, i) = newest(state) ?: return said
        if (state.stepCards.none { it.id == e.id }) return said
        return if (i.counted && i.due.isNotEmpty()) "The pay-by day is counted from the date of the bill." else ""
    }

    /** True when the app draws the sentence of [f] from its bill and asks no model: a folder of papers only that holds a bill. */
    fun drawn(f: Folder, state: FolderState): Boolean = !readsMail(f, state.mails) && newest(state) != null

    /** "Wed 30 Dec", with the year when it is not this year's. */
    fun day(d: LocalDate, today: LocalDate): String = d.format(if (d.year == today.year) SHORT else SHORT_YEAR)
    private val SHORT = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH)
    private val SHORT_YEAR = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy", java.util.Locale.ENGLISH)

    const val PAY = "pay"
    private val PAYING = Regex("(?i)zahl|überweis|begleich|fällig|\\bpay|\\bdue\\b|\\bsettle")
    private val DAYS = Regex("(?i)\\b\\d{1,3}\\s+(tagen?|wochen?|days?|weeks?)\\b")
}
