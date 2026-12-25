package app.caboose.folders

import app.caboose.bills.Bill
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the person said of how a company bills, counted for its other bills of the same kind (docs/design/bills-folder.md, "An answer counts for
 * the next bill"). An answer is kept on the bill that it was given for. It only answers the same question again: a bill that asks nothing is never
 * changed by it. [follow] works out anew each time which bills follow an answer, so the order in which bills and answers came makes no
 * difference, and a bill whose reason to follow is gone asks again, as it did before. That they sent an invoice is remembered by [BillSide]. The
 * cases are in bills-vendor.json, which both apps are held to. Pure.
 */
object BillVendor {
    /** The answers: there is no day to pay by, the money is taken by itself, and there is nothing to pay. That one bill is paid says nothing of another. */
    const val NO_DAY = FolderBill.NO_DAY; const val TAKEN = "taken"; const val NOTHING = "nothing"
    /** A sum of more than this many times the largest one that the person called taken by itself is not the usual one, such as a year in place of a month. A smaller change is a new price or a colder winter. */
    private const val USUAL = 2

    /** What a bill said before an answer changed it, to give it back exactly. */
    @Serializable
    data class Was(val paper: String = "", val paid: String = "", val check: Boolean = false, val why: String = "", val noPay: String = "", val codes: List<String> = emptyList(), val link: String = "")

    /** The question that [i] asks, by the answer that an earlier bill may give, or blank. */
    fun asks(i: FolderBill.Info): String = if (!i.check) (if (i.missing == listOf(FolderBill.DAY)) NO_DAY else "") else when (i.why) { Bill.COLLECTED -> TAKEN; Bill.CREDIT -> NOTHING; else -> "" }
    /** What the person answered about [i] itself, or blank. */
    fun answer(i: FolderBill.Info): String = if (i.follows.isNotEmpty()) "" else i.told.ifEmpty { if (i.noDay) NO_DAY else "" }

    /** [i] with the [answer] in place. */
    fun with(i: FolderBill.Info, answer: String): FolderBill.Info {
        val was = Was(i.paper, i.paid, i.check, i.why, i.noPay, i.codes, i.link)
        return when (answer) {
            NO_DAY -> i.copy(noDay = true)
            TAKEN -> FolderBill.taken(i).copy(was = was)
            else -> i
        }
    }
    private fun without(i: FolderBill.Info, answer: String): FolderBill.Info {
        val o = i.copy(told = "", follows = "", alone = false, was = null)
        return if (answer == NO_DAY) o.copy(noDay = false) else i.was?.let { o.copy(paper = it.paper, paid = it.paid, check = it.check, why = it.why, noPay = it.noPay, codes = it.codes, link = it.link) } ?: o
    }
    private fun entry(e: FolderEntry, i: FolderBill.Info) = e.copy(plan = FolderBill.write(i), words = FolderBill.pay(i), due = i.due)

    /** [e] after the person gave [answer] about it. */
    fun told(e: FolderEntry, answer: String): FolderEntry { val x = free(e); val i = FolderBill.of(x) ?: return e
        return entry(x, with(i, answer).copy(told = if (answer == NO_DAY) "" else answer, alone = false)).let { if (answer == NOTHING) it.copy(fix = FolderEntry.GONE) else it }
    }

    /** [e] as it is without the answer about another bill. */
    fun free(e: FolderEntry): FolderEntry {
        if ("follows" !in e.plan) return e
        val i = FolderBill.of(e)?.takeIf { it.follows.isNotEmpty() } ?: return e
        return entry(e, without(i, i.follows)).let { if (i.follows == NOTHING && e.gone) it.copy(fix = "", fixedAt = 0) else it }
    }

    private fun key(s: String) = BillSections.payeeKey(s)
    private fun same(a: String, b: String) = a.isEmpty() || b.isEmpty() || a == b
    /** True when the answer [a] about the bill [from] is one about [i] too: a bill of the same company and kind. One that settles
     * or hides a bill is about no account that is not among [accounts]. That there is no day says nothing of the account. */
    private fun fits(from: FolderBill.Info, i: FolderBill.Info, a: String, accounts: Set<String>): Boolean =
        key(from.payee).let { it.isNotEmpty() && it == key(i.payee) } && from.kind.isEmpty() && i.kind.isEmpty() && same(from.section, i.section) && same(key(from.creditor), key(i.creditor)) &&
            (a == NO_DAY || i.account.isEmpty() || key(i.account) in accounts) &&
            // One that hides a bill is about the same kind of paper alone, and never about one that may be medical.
            (a != NOTHING || key(from.paperWord).let { it.isNotEmpty() && it == key(i.paperWord) } && listOf(from, i).none { it.section.isEmpty() || it.section == "medical" })
    /** The bills of [entries] of which the person gave the answer [a], and that count for others. */
    private fun sources(entries: List<FolderEntry>, a: String): List<Pair<FolderEntry, FolderBill.Info>> = entries.mapNotNull { e -> FolderBill.of(e)?.let { e to it } }.filter { (e, i) -> answer(i) == a && !i.alone && e.gone == (a == NOTHING) }
    /** The accounts of those of [l] that are of the company of [i]. */
    private fun accounts(l: List<FolderBill.Info>, i: FolderBill.Info) = l.filter { key(it.payee) == key(i.payee) && it.kind.isEmpty() }.map { key(it.account) }.filter { it.isNotEmpty() }.toSet()

    /**
     * The entries that change so that each open bill that asks what the person answered for another one of its company has that answer, and no
     * other bill has. What would settle a bill or hide it needs more than the answer: the look at this very paper has to say the same
     * ([FolderBill.Info.money]), and nothing else may be in doubt on it.
     */
    fun follow(mails: List<FolderMail>, entries: List<FolderEntry>, zone: ZoneId, today: LocalDate): List<FolderEntry> {
        val free = entries.map(::free); val was = entries.associateBy { it.id }
        val all = listOf(NO_DAY, TAKEN, NOTHING).associateWith { sources(free, it) }
        if (all.values.all { it.isEmpty() }) return free.filter { it != was[it.id] }
        val state = FolderState(mails, free, zone); val steps = free.associateBy { it.id }; val texts by lazy { mails.associateBy { it.id } }
        val now = HashMap<Long, FolderEntry>()
        for (c in BillCases.of(state, zone, today)) {
            if (!c.open || c.papers.size != 1 || c.question != null || c.asked != null || c.again.isNotEmpty() || !BillsPage.asks(c)) continue
            val e = steps[c.id]?.takeIf { it.fix.isEmpty() && !it.confirmed } ?: continue; val i = FolderBill.of(e) ?: continue
            val a = asks(i).ifEmpty { null } ?: continue
            val l = all.getValue(a).map { it.second }; val into = accounts(l, i)
            if (l.none { fits(it, i, a, into) && (a != TAKEN || usual(it, i)) } || a != NO_DAY && !sure(i, a, texts[e.sourceId])) continue
            now[e.id] = entry(e, with(i, a).copy(follows = a)).let { if (a == NOTHING) it.copy(fix = FolderEntry.GONE) else it }
        }
        return free.map { now[it.id] ?: it }.filter { it != was[it.id] }
    }
    private fun usual(from: FolderBill.Info, i: FolderBill.Info): Boolean { val one = BillTotals.cents(from.amount); val sum = BillTotals.cents(i.amount)
        return one != null && sum != null && sum <= one * USUAL && same(from.currency.uppercase(), i.currency.uppercase()) }
    private fun sure(i: FolderBill.Info, a: String, paper: FolderMail?): Boolean = !i.owed && BillTotals.cents(i.amount) != null && paper != null && paper.text.isNotBlank() &&
        i.money == (if (a == TAKEN) "will_be_taken" else "back") && FolderBill.reason(paper.text, FolderBill.codes(paper), i.amount, i.currency, server = null, answered = i.why).isEmpty()

    /** The entries that change when the person takes back the answer on the bill [id]: it counts for no other bill any more, and is gone from this one. */
    fun back(entries: List<FolderEntry>, id: Long): List<FolderEntry> {
        val e = entries.firstOrNull { it.id == id } ?: return emptyList(); val i = FolderBill.of(e) ?: return emptyList(); val a = i.follows.ifEmpty { answer(i) }.ifEmpty { return emptyList() }
        val l = sources(entries, a); val into = accounts(l.map { it.second }, i)
        val others = l.filter { (x, s) -> x.id != id && fits(s, i, a, into + key(i.account)) }.map { (x, s) -> x.copy(plan = FolderBill.write(s.copy(alone = true))) }
        return others + (if (i.follows.isNotEmpty()) free(e) else entry(e, without(i, a)).let { if (a == NOTHING) it.copy(fix = "", fixedAt = 0) else it })
    }

    /** The bills of [entries] that follow the answer that the person gave on the bill [id], each by its sum and its day or number, or null when it counts for no other. */
    fun others(entries: List<FolderEntry>, id: Long, today: LocalDate): List<String>? {
        val e = entries.firstOrNull { it.id == id } ?: return null
        // An invoice that they sent counts for the others by itself, see [BillSide.known].
        BillSide.of(e)?.let { i -> return if (i.side != BillSide.SENT || key(i.payee).isEmpty()) null else entries.mapNotNull(BillSide::of).filter { it.side.isEmpty() && key(it.payee) == key(i.payee) }.map { named(it, today) } }
        val i = FolderBill.of(e) ?: return null; val a = answer(i)
        if (a.isEmpty() || i.alone || !fits(i, i.copy(account = ""), a, emptySet())) return null
        return entries.mapNotNull(FolderBill::of).filter { it.follows == a && key(it.payee) == key(i.payee) }.map { named(it, today) }
    }
    /** "91.20 EUR due 4 Feb", or with its number when it has no day. */
    private fun named(i: FolderBill.Info, today: LocalDate): String { val day = FolderCheck.date(i.due); val sum = BillTotals.shown(i.amount, i.currency)
        return if (day != null) "$sum due ${BillCases.short(day, today)}" else if (i.number.isNotEmpty()) "$sum (${i.number})" else sum }

    /** The bills among [entries] that are none because there is nothing to pay, as the person said, by the mail or paper that they stand in and the mail that brought it. */
    fun nothing(mails: List<FolderMail>, entries: List<FolderEntry>): Map<Long, FolderEntry> { val part = mails.associate { it.id to it.part }
        return entries.filter { e -> e.gone && FolderBill.of(e)?.let { it.told == NOTHING || it.follows == NOTHING } == true }.flatMap { e -> listOfNotNull(e.sourceId, part[e.sourceId]?.takeIf { it != 0L }).map { it to e } }.toMap() }

    // The words

    /** What an answer says of a bill. */
    fun says(answer: String): String = when (answer) { NO_DAY -> "No day to pay by"; TAKEN -> "Taken by itself"; else -> "Nothing to pay" }
    /** The receipt [said] of an answer about a bill of [name], with the [others] that have it too: the first few by name. */
    fun receipt(said: String, others: List<String>?, name: String): String = if (others == null) said else "$said. Also for " + when (others.size) { 0 -> "later bills of $name like this one"; 1 -> "1 other bill of $name: "; else -> "${others.size} other bills of $name: " } +
        others.take(NAMED).joinToString(", ") + if (others.size > NAMED) " and ${others.size - NAMED} more" else ""
    private const val NAMED = 3
    /** Why the bill [i] of [name] asks nothing, when it follows an answer, else blank. */
    fun line(i: FolderBill.Info, name: String): String = if (i.follows.isEmpty()) "" else "${says(i.follows)}, as you said for another bill of $name."
    /** The same for a mail whose bill [i] is none, also when they said it of this very one. */
    fun none(i: FolderBill.Info): String = line(i, FolderBill.who(i.payee)).ifEmpty { "Nothing to pay, as you said." }
    /** The answer that can be taken back on the bill [i] of [name], or blank. */
    fun note(i: FolderBill.Info, name: String): String { val a = i.follows.ifEmpty { answer(i) }
        return if (a.isEmpty()) "" else says(a) + if (i.alone || i.kind.isNotEmpty() || i.payee.isEmpty()) "" else ", also for other bills of $name" }
    const val TAKE_BACK = "Take back your answer"; const val TOOK_BACK = "Your answer is taken back"
}
