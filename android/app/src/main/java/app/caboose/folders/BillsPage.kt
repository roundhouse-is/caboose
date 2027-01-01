package app.caboose.folders

import app.caboose.bills.Bill
import app.caboose.bills.BillCode
import app.caboose.bills.PayCode
import app.caboose.scan.Amounts
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * What the page of Your bills shows and in which words, see "The page" in docs/design/bills-folder.md: what to pay next, what Caboose could not
 * settle, the month, what is taken by itself, and the way to all bills. The cases are in bills-page.json, which both apps are held to. Pure.
 */
object BillsPage {
    /** What the words of the paper say against paying [i], also when the person typed the sum, else blank. */
    fun noPay(i: FolderBill.Info): String = when (i.noPay) { app.caboose.bills.Bill.CREDIT -> "This may be a credit note."; app.caboose.bills.Bill.COLLECTED -> "This may be taken from your account by itself."; FolderBill.PAID -> "This may be paid already."; else -> "" }
    /**
     * What stands beside the account of the bill [c] where it is copied or shown as a code, else blank: what the paper says against paying, and that
     * the account is new, as the payment card says it. The account that this payee had among the bills [seen] counts before those of its papers.
     */
    fun warn(c: BillCase, seen: List<app.caboose.bills.BillRow>): String = listOf(noPay(c.info),
        details(c.info).let { b -> app.caboose.bills.BillMemory.changed(seen, b.payee, app.caboose.bills.BillMemory.account(b)) }?.let(app.caboose.bills.BillSay::changed) ?: c.newAccount).filter { it.isNotEmpty() }.joinToString(" ")
    /** Why the person is asked to look at the sum of [i]. */
    fun checkWhy(i: FolderBill.Info): String = noPay(i).ifEmpty { when (i.why) {
        app.caboose.bills.Bill.SEVERAL -> "The paper has codes for more than one payment, so look at the paper."
        FolderBill.ACCOUNT -> "The code and the print name two different accounts, so look at the paper."
        FolderBill.CURRENCY -> "Caboose read two different currencies, so look at the paper."
        FolderBill.TOTALS -> "The paper names more than one total, so look which one is to pay."
        FolderBill.SUMS -> "The paper names more than one sum, so look which one is to pay."
        else -> "Caboose read two different totals, so look at the paper."
    } }

    /** What the page of a bill asks before it can be paid: whether the person sent it, whether it has to be paid, which account is right, its sum, or its day. */
    enum class Ask { SENT, PAY, ACCOUNT, SUM, DAY }
    fun ask(i: FolderBill.Info): Ask = when {
        BillSide.asks(i) -> Ask.SENT
        i.check && i.why in setOf(app.caboose.bills.Bill.CREDIT, app.caboose.bills.Bill.COLLECTED, FolderBill.PAID) -> Ask.PAY
        i.check && i.why == FolderBill.ACCOUNT -> Ask.ACCOUNT
        i.check || FolderBill.AMOUNT in i.missing -> Ask.SUM
        else -> Ask.DAY
    }
    /** Nobody knows whether there is anything to pay, so nothing is offered to pay with until the person answers, however old the bill is. */
    fun doubted(i: FolderBill.Info): Boolean = i.check && ask(i) == Ask.PAY
    /** The question of [ask] as the heading of the page. */
    fun question(i: FolderBill.Info): String = when (ask(i)) {
        Ask.SENT -> "Did you send this invoice?"
        Ask.PAY -> "Do you have to pay this?"
        Ask.ACCOUNT -> "Which account is right?"
        // With several payments on one paper there is no total.
        Ask.SUM -> if (i.check && i.why == app.caboose.bills.Bill.SEVERAL) "How much do you have to pay?" else "What is the total?"
        Ask.DAY -> "Until when do you have to pay?"
    }

    /** Rows of a list before "3 more". */
    const val ROWS = 2
    /** Rows that one tap on "3 more" adds, so that a page with many hundred bills stays quick. */
    const val MORE = 25
    /** Rows under Have a look before "3 more". */
    const val LOOKS = 3
    /** A last day to cancel that is this near stands on the row. */
    private const val CANCEL_SOON = 30L

    /** What the page is: its bills, or what it says when there are none. */
    enum class Face { BILLS, LOOKING, WAITING, NOTHING, NO_MAIL }

    /** [any]: a bill or a sender to ask about. [on]: a mailbox is on. [failing]: one of them did not answer, so nobody can say that there is no bill. */
    fun face(any: Boolean, on: Boolean, first: Boolean, failing: Boolean): Face = when { any -> Face.BILLS; !on -> Face.NO_MAIL; failing -> Face.WAITING; first -> Face.LOOKING; else -> Face.NOTHING }

    /**
     * True while the first look goes on. [boxes] are the mailboxes that are on: whether their span was read to its end once, and whether they fail
     * now. One that fails does not hold back the rest for good once another was read.
     */
    fun first(boxes: List<Pair<Boolean, Boolean>>): Boolean = boxes.isNotEmpty() && (boxes.none { it.first } || boxes.any { (done, fails) -> !done && !fails })

    // To pay next

    /** What keeps a bill from being paid as it is, in one line, or null. Such a bill stands under Have a look and not under To pay next. */
    fun need(c: BillCase): String? = when {
        c.insurerReminder != null -> if (c.insurerReminder.feeCents > 0L) "Fee not assigned yet - check reminder" else "Sender asks for the rest: ${c.insurerReminder.restAsked}."
        c.asked != null -> when (c.asked.how) { BillMail.HOW_YOU -> "You said you paid the bill of this mail"; BillMail.HOW_STATEMENT -> "Your statement says the bill of this mail is paid"; else -> "A mail says the bill of this mail is paid" }
        !c.open -> if (c.compare == null) null else "May be the same bill as another one"
        c.info.unstatedShare -> "Check who pays"
        c.info.shareCurrencyMismatch -> "Check who pays (currencies differ)"
        BillSide.asks(c.info) -> "Did you send this invoice?"
        c.compare != null -> "May be the same bill as another one"
        doubted(c.info) -> "There may be nothing to pay"
        c.unknown -> null
        c.info.check && ask(c.info) == Ask.ACCOUNT -> "The account needs a check"
        FolderBill.AMOUNT in c.info.missing -> "The amount could not be read"
        c.info.check -> "The amount needs a check"
        FolderBill.DAY in c.info.missing -> "The day to pay by could not be read"
        nameless(c) -> "Caboose could not read who it is from"
        else -> null
    }

    /** [need] on a row of Have a look. Several bills of one mail ask the same, so their sums tell them apart. */
    fun look(c: BillCase): String = listOf(if (c.asked == null) "" else sum(c), need(c).orEmpty()).filter(String::isNotEmpty).joinToString(". ")

    /** True when the page of [c] asks the person for its amount or its day before anything else. */
    fun asks(c: BillCase): Boolean = need(c) != null && c.compare == null && c.asked == null && !c.info.unstatedShare && !c.info.shareCurrencyMismatch && c.insurerReminder == null && (c.info.check || c.info.missing.isNotEmpty())
    /** Nothing names who sent the bill. The person looks at its paper before they pay anybody. */
    fun nameless(c: BillCase): Boolean = c.name == BillCases.NAMELESS

    /** Every bill to pay that needs no look and is not on active auto-pay, by its day. Those of which the person said that there is no day are last. */
    fun next(cases: List<BillCase>): List<BillCase> = BillCases.order(cases.filter { it.open && !it.unknown && !it.autoPay && need(it) == null })
    fun needs(cases: List<BillCase>): List<BillCase> = BillCases.order(cases.filter { need(it) != null })
    /** The bills found long after their day, which one question asks about. */
    fun old(cases: List<BillCase>): List<BillCase> = BillCases.order(cases.filter { it.unknown && need(it) == null })

    /** The state of a bill in one line: "Late, 2 days", "Reminder 1, pay by Mon 28 Dec", "Pay by Wed 30 Dec". */
    fun line(c: BillCase): String = need(c) ?: when {
        c.info.isInsurerPaysAll -> "Insurer pays ${BillTotals.shown(c.info.wholeBill, c.info.currency)} · no reminder"
        !c.open || c.unknown || c.payBy.isEmpty() -> c.state
        c.state == "To pay" -> c.payBy
        c.state.startsWith("Due ") || c.state.startsWith("Late") -> c.state
        else -> "${c.state}, ${c.payBy.replaceFirstChar(Char::lowercase)}"
    }
    /** The sum of a bill, blank when none could be read or when the owner share is unstated. */
    fun sum(c: BillCase): String = when {
        c.info.unstatedShare -> ""
        c.info.isRefundCase && c.info.refundState == FolderBill.REFUND_EXPECTED && c.info.refundExpected.isNotEmpty() ->
            "${BillTotals.shown(c.info.refundExpected, c.info.refundCurrency.ifEmpty { c.info.currency })} back"
        c.info.isRefundCase && c.info.refundState == FolderBill.REFUND_UNSTATED -> "Refund expected"
        c.info.isInsurerPaysAll -> "${BillTotals.shown("0.00", c.info.payableCurrency)} yours"
        else -> c.amount.takeIf { c.info.payableAmount.isNotEmpty() }.orEmpty()
    }
    fun lamp(c: BillCase): Lamp = when {
        c.insurerReminder != null -> if (c.insurerReminder.feeCents > 0L) Lamp.amber else Lamp.none
        need(c) != null -> Lamp.amber
        else -> c.lamp
    }

    /**
     * What the bill is for, as far as its paper says: "Treatment on 14 Oct", "Electricity". Blank when nothing does, and for a medical bill while
     * the lock is [shut]: its rows show the name, the amount and the day to pay by, and no more.
     */
    fun about(c: BillCase, today: LocalDate, shut: Boolean): String = if (shut && c.medical) "" else day(c.info.treated)?.let { "Treatment on ${BillCases.short(it, today)}" }
        ?: c.info.sub.what.trim().ifEmpty { c.info.paperWord.trim().takeIf { c.section == "fines" || c.section == "taxes" }.orEmpty() }.replaceFirstChar(Char::uppercase)

    /** The last line of a row: what was paid of the bill, insurer split/refund summary, else what it is for. */
    fun note(c: BillCase, today: LocalDate, shut: Boolean): String = when {
        c.info.isRefundCase && c.info.refundState != FolderBill.REFUND_RECEIVED -> "Paid ${BillTotals.shown(c.info.cashPaid.ifEmpty { c.info.amount }, c.info.cashPaidCurrency.ifEmpty { c.info.currency })} cash"
        c.info.isRefundCase -> ""
        c.info.isSplitShare && c.open -> "Your part of ${BillTotals.shown(c.info.wholeBill, c.info.currency)}"
        c.info.isSplitShare && !c.open && c.insurerReminder == null -> "Rest: insurer"
        else -> c.part.takeIf { c.open }.orEmpty().ifEmpty { about(c, today, shut) }
    }
    fun spoken(c: BillCase, today: LocalDate, shut: Boolean): String = when {
        c.info.unstatedShare -> "${c.name}. Check who pays."
        c.info.isInsurerPaysAll -> "${c.name}. ${BillCases.insurerAllLine(c.info)}"
        c.insurerReminder != null -> "${c.name}. ${line(c)}."
        else -> listOfNotNull(c.name, BillCases.spokenAmount(c.info), line(c), note(c, today, shut).ifEmpty { null }).joinToString(". ") + "."
    }

    /** The days of the bills behind "2 more": "Wed 30 and Thu 31 Dec", or the first and the last of more. */
    fun days(rest: List<BillCase>, today: LocalDate): String {
        val l = rest.mapNotNull { it.due }.distinct().sorted(); val a = l.firstOrNull() ?: return "No pay-by day"; val b = l.last()
        return if (a == b) FolderBill.day(a, today) else if (l.size > 2) "${FolderBill.day(a, today)} to ${FolderBill.day(b, today)}"
            else "${if (a.month == b.month && a.year == b.year) a.format(WEEKDAY) else FolderBill.day(a, today)} and ${FolderBill.day(b, today)}"
    }

    // Old bills

    fun oldTitle(n: Int) = if (n == 1) "Is this paid?" else "Are these $n bills paid?"
    fun oldLine(old: List<BillCase>, today: LocalDate): String = if (old.size == 1) "No reminder came since."
        else "Their day has passed, and no reminder came since." + old.mapNotNull { it.due }.minOrNull()?.let { " The oldest is from ${month(it, today)}." }.orEmpty()
    fun oldPaid(n: Int) = if (n == 1) "It is paid" else "All $n paid"
    fun oldDay(c: BillCase, today: LocalDate): String = c.due?.let { "Was due ${FolderBill.day(it, today)}" } ?: c.state
    /** A bill on the card that asks about the older ones, as its row in the list shows it. What it is for stays out, also of a medical one. */
    data class Older(val name: String, val sum: String, /** Only of a single bill. */ val day: String, val spoken: String)
    fun oldRows(old: List<BillCase>, today: LocalDate): List<Older> = old.take(OLDER).map { c ->
        val day = if (old.size == 1) oldDay(c, today) else ""
        Older(c.name, sum(c), day, listOfNotNull(c.name, BillCases.spokenAmount(c.info), day.ifEmpty { null }).joinToString(". ") + ".")
    }
    fun oldMore(n: Int) = if (n > OLDER) "And ${n - OLDER} more" else ""
    private const val OLDER = 3

    // The month

    /** What the sums of the month leave out, or blank. */
    fun notCounted(cases: List<BillCase>, /** Those of the month that may be paid already. The page asks about them and lists them by themselves. */ unknown: Int = 0): String {
        val open = cases.filter { it.open && (!it.unknown || need(it) != null) }; val none = open.count { FolderBill.AMOUNT in it.info.missing }; val other = open.count { FolderBill.AMOUNT !in it.info.missing && (it.info.check || it.compare != null || it.asked != null || nameless(it) || it.info.unstatedShare || it.info.shareCurrencyMismatch) }
        return listOfNotNull(if (none == 0) null else if (none == 1) "1 bill without an amount is not counted." else "$none bills without an amount are not counted.",
            if (other == 0) null else if (other == 1) "1 bill that needs a look is not counted." else "$other bills that need a look are not counted.",
            if (unknown == 0) null else if (unknown == 1) "1 older bill may be paid already, so it is not counted." else "$unknown older bills may be paid already, so they are not counted.").joinToString(" ")
    }

    // Subscriptions

    /** What one provider takes by itself: the newest bill as [sub], the [older] ones, and the line of its row. */
    data class Taken(val sub: BillSubs.Sub, val older: List<BillCase>, val line: String, val lamp: Lamp)

    private fun byItself(c: BillCase) = c.section == BillSections.SUBSCRIPTIONS && (c.info.paper == BillPaper.DEBIT || c.info.paper == BillPaper.RECEIPT && c.info.sub.billing.isNotEmpty())

    /** The subscriptions, which are only what is taken by itself, one for each provider. Those to cancel soon are first, then the soonest charge. */
    fun taken(cases: List<BillCase>, today: LocalDate): List<Taken> =
        cases.filter(::byItself).groupBy { c -> BillSections.merchantKey(c.info.sub.provider.ifEmpty { c.read }) to c.info.currency }.values.map { l ->
            val sorted = l.sortedWith(compareBy<BillCase>({ it.paid ?: LocalDate.MIN }, { it.id })); val newest = sorted.last()
            // A contract that came with an earlier bill still says how this one ends.
            val data = sorted.fold(BillSubs.Data()) { d, c -> d.merged(c.info.sub) }
            val s = BillSubs.sub(newest.copy(info = newest.info.copy(sub = data)), today)
            val soon = s.cancelBy?.takeIf { it >= today && it <= today.plusDays(CANCEL_SOON) }; val charge = charge(newest, today)
            val line = when {
                soon != null -> "Cancel by ${FolderBill.day(soon, today)}" + if (s.yearly && !data.renewal.value.equals(BillSubs.NONE, true)) ", or it runs another year" else ""
                charge != null -> "Next charge ${FolderBill.day(charge, today)}"
                newest.paid != null -> "Last taken ${FolderBill.day(newest.paid, today)}"
                else -> s.end
            }
            Taken(s, sorted.dropLast(1).reversed(), line, if (soon != null) Lamp.amber else Lamp.none) to (soon ?: LocalDate.MAX)
        }.sortedWith(compareBy({ it.second }, { charge(it.first.sub.case, today) ?: LocalDate.MAX }, { it.first.sub.name }, { it.first.sub.id })).map { it.first }

    /** The day of the next charge, when a paper names one that is still to come. No day is worked out. */
    private fun charge(c: BillCase, today: LocalDate): LocalDate? = listOfNotNull(c.paid, c.due).filter { it >= today }.minOrNull()

    /** True when the paper of [t] names what it costs and how often. */
    private fun counted(t: Taken) = t.sub.case.info.let { !it.check && it.sub.billing.isNotEmpty() && BillTotals.cents(it.amount) != null }
    /** What the subscriptions cost in a month and in a year, for each currency. One without a currency stands by itself with its name, as in the sums of the month. [notInCosts] says what is left out. */
    fun costs(l: List<Taken>): List<Pair<String, String>> = l.filter(::counted).let { all -> sums(all.map { it.sub.case.info }.filter { it.currency.isNotEmpty() }) + all.filter { it.sub.case.info.currency.isEmpty() }.map { t ->
        "${BillTotals.shown(t.sub.case.info.amount, "")} a ${if (t.sub.case.info.sub.billing == BillSubs.YEAR) "year" else "month"}, ${BillTotals.NO_COIN}" to t.sub.name } }
    /** What [costs] leaves out, or blank. */
    fun notInCosts(l: List<Taken>): String { val n = l.count { !counted(it) }
        return if (n == 0 || n == l.size) "" else if (n == 1) "1 subscription is not counted: its sum or how often it is paid is not certain." else "$n subscriptions are not counted: their sums or how often they are paid are not certain." }
    private fun sums(l: List<FolderBill.Info>) = l.groupBy { it.currency }.toSortedMap().map { (currency, some) ->
        val month = some.sumOf { i -> BillTotals.cents(i.amount)!!.let { if (i.sub.billing == BillSubs.YEAR) (it + 6) / 12 else it } }
        val year = some.sumOf { i -> BillTotals.cents(i.amount)!!.let { if (i.sub.billing == BillSubs.YEAR) it else it * 12 } }
        "${BillTotals.text(BillTotals.Money(currency, month))} a month" to "${BillTotals.text(BillTotals.Money(currency, year))} a year"
    }

    // All bills

    /** One part of All bills. A [folded] one is a single row until it is tapped. */
    data class Shelf(val key: String, val heading: String, val cases: List<BillCase>, val folded: Boolean)

    /** Every bill but those of a subscription, by section, the open ones first. */
    fun shelves(cases: List<BillCase>, today: LocalDate): List<Shelf> {
        val rest = kept(cases, today)
        val sorted = BillCases.order(rest).let { l -> l.filter { it.open && !it.unknown } + l.filter { it.unknown } + l.filter { !it.open } }
        return BillSections.all.mapNotNull { s -> sorted.filter { it.section == s.key }.takeIf { it.isNotEmpty() }?.let { Shelf(s.key, if (s.key == BillSections.SUBSCRIPTIONS) "Power, phone, rent" else s.heading, it, s.key == "fines" || s.key == "taxes") } }
    }
    private fun kept(cases: List<BillCase>, today: LocalDate): List<BillCase> { val out = taken(cases, today).flatMap { t -> t.older.map { it.id } + t.sub.id }.toSet(); return cases.filter { it.id !in out } }

    /** "25 since December 2025, 19 of them paid", or null when there is none. */
    fun allLine(cases: List<BillCase>, today: LocalDate): String? {
        val l = kept(cases, today).ifEmpty { return null }; val paid = l.count { !it.open }
        val since = l.flatMap { c -> c.papers.mapNotNull { it.day } }.minOrNull()?.let { " since ${it.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${it.year}" }.orEmpty()
        return "${l.size}$since" + if (paid == 0) "" else if (paid == l.size) ", all paid" else ", $paid of them paid"
    }
    fun bills(n: Int) = if (n == 1) "1 bill" else "${count(n)} bills"

    // Invoices of the person

    /** An invoice that the person sent, with its entry [id], the [mail] or paper it is in and the [day] that it came. */
    data class Sent(val id: Long, val mail: Long, val name: String, val amount: String, val line: String, val day: String = "", /** Its papers are those of a medical bill. */ val medical: Boolean = false) {
        /** True while the lock hides its names: [covered] are the rows that ask. */
        fun hidden(covered: Set<Long>): Boolean = medical && mail in covered
        /** The row while its papers are under the lock. It names nobody. */
        val shut: Sent get() = copy(name = BillSide.NAMELESS, line = day)
    }

    /** The invoices that the person sent, the newest first. The same one in two mailboxes is one. */
    fun sent(state: FolderState, zone: ZoneId, today: LocalDate): List<Sent> { val medical = BillCases.sent(state, zone, today).filter { it.medical }.map { it.id }.toSet()
        return state.timeline.mapNotNull { e -> BillSide.of(e)?.let { e to it } }.sortedByDescending { it.first.at }
        .distinctBy { (e, i) -> BillJoin.key(i.number).ifEmpty { "${e.id}" } to BillSections.payeeKey(i.payee) }
        .map { (e, i) -> val day = FolderBill.day(Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate(), today)
            Sent(e.id, e.sourceId, i.billedTo.ifEmpty { BillSide.NAMELESS }, BillTotals.shown(i.amount, i.currency), listOf(if (i.payee.isEmpty()) "" else "From ${i.payee}", day).filter(String::isNotEmpty).joinToString(", ") + if (i.side.isEmpty()) ". Kept here by your earlier answer" else "", day, e.id in medical) } }
    fun sentLine(n: Int) = if (n == 1) "1 invoice, nothing to pay" else "${count(n)} invoices, nothing to pay"

    // The look through the mail

    /** What the box on top says while the first look goes on: how many mails, and how far back it is. */
    fun progress(l: List<BoxReach>, zone: ZoneId, today: LocalDate): String {
        val of = l.sumOf { it.of }; if (of == 0) return "Counting your mails"
        val back = l.mapNotNull { it.back }.maxOrNull()?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val far = if (back == null || back.year == today.year && back.month == today.month) "newest first" else "back to ${month(back, today)}"
        return "${count(l.sumOf { it.judged })} of ${mails(of)}, $far"
    }
    /** "All read: 25 bills, 5 subscriptions". */
    fun done(cases: List<BillCase>, today: LocalDate): String { val subs = taken(cases, today).size; val n = kept(cases, today).size
        return "All read: ${bills(n)}" + if (subs == 0) "" else if (subs == 1) ", 1 subscription" else ", $subs subscriptions" }
    fun doneLine(l: List<BoxReach>, names: List<String>, since: LocalDate?, today: LocalDate): String = "${mails(l.sumOf { it.of })} ${span(since, today)}" + if (names.isEmpty()) "." else ", in ${list(names)}."
    fun nothing(since: LocalDate?, today: LocalDate) = "Caboose looked at every mail ${span(since, today)}."
    private fun span(since: LocalDate?, today: LocalDate) = if (since == null) "of the last 12 months" else "since ${day(since)}"
    fun checked(at: Long, zone: ZoneId, today: LocalDate): String { val t = Instant.ofEpochMilli(at).atZone(zone); val d = t.toLocalDate(); return "${if (d == today) "today" else FolderBill.day(d, today)} at ${t.format(CLOCK)}" }
    /** "2,410 mails since 24 Dec 2025. 21 bills" under a mailbox. */
    fun box(r: BoxReach, bills: Int, since: LocalDate) = "${if (r.whole) mails(r.of) else "${count(r.judged)} of ${mails(r.of)}"} since ${day(since)}. ${bills(bills)}"
    /** How many bills each mailbox brought. A paper counts for the mailbox of the mail that it came with. */
    fun boxes(cases: List<BillCase>, state: FolderState): Map<String, Int> {
        val by = state.mails.associateBy { it.id }
        return cases.mapNotNull { c -> c.papers.firstNotNullOfOrNull { p -> by[p.mail]?.let { m -> if (m.part != 0L) by[m.part] else m.takeIf { !it.isPaper } }?.account } }.groupingBy { it }.eachCount()
    }
    /** The mails and papers of the folder that were read and gave no bill, the newest first. A mail whose paper is a bill is not among them. */
    fun noBill(state: FolderState): List<FolderMail> {
        val used = state.bills.mapTo(HashSet()) { it.first.sourceId } + state.timeline.mapNotNull { e -> BillMail.paidOf(e)?.mail?.takeIf { it > 0 } ?: e.sourceId.takeIf { BillSide.of(e) != null } }
        val by = state.mails.filter { it.part != 0L }.groupBy { it.part }
        // One that the person called no bill stays here, whatever else its mail holds or says, so that it can come back.
        fun out(m: FolderMail) = state.nothing[m.id]?.let(FolderBill::of)?.let { it.told == BillVendor.NO_BILL || it.follows == BillVendor.NO_BILL } == true
        return state.mails.filter { m -> m.place == FolderMail.IN && !m.own && m.readAt > 0L && !(m.isPaper && m.part != 0L) && (out(m) || m.id !in used && by[m.id].orEmpty().none { it.id in used } && m.part !in used && by[m.part].orEmpty().none { it.id in used }) }.sortedByDescending { it.at }
    }
    /** What came of the mails [ids] that the person put in: how many are not read yet, which are bills, and those in which none was found. */
    class Added(val reading: Int, val bills: List<Long>, val none: List<FolderMail>) {
        val all get() = reading + bills.size + none.size
        val title get() = if (reading > 0) "Reading ${mails(reading)}" else if (all == 1) (if (none.isEmpty()) "The mail is a bill" else "No bill found in this mail") else if (none.isEmpty()) "All $all mails are bills" else if (bills.isEmpty()) "None of the $all mails is a bill" else "${bills.size} of $all mails ${if (bills.size == 1) "is a bill" else "are bills"}"
    }
    /** Null when none of them is in the folder any more. */
    fun added(state: FolderState, ids: List<Long>): Added? {
        val l = ids.mapNotNull { id -> state.mails.firstOrNull { it.id == id && it.place == FolderMail.IN } }.ifEmpty { return null }
        val none = noBill(state).mapTo(HashSet()) { it.id }
        // The paper of a mail is read after it and can be the bill.
        val (done, reading) = l.partition { m -> m.readAt > 0 && state.mails.none { it.part == m.id && it.readAt == 0L } }
        return Added(reading.size, done.filter { it.id !in none }.map { it.id }, done.filter { it.id in none })
    }
    fun mails(n: Int) = if (n == 1) "1 mail" else "${count(n)} mails"
    private fun day(d: LocalDate) = d.format(LONG)

    // Are these bills?

    /** The mails of one sender that may be bills, the newest first. */
    data class Maybe(val sender: String, val name: String, val mails: List<FolderMail>)

    fun maybes(mails: List<FolderMail>): List<Maybe> = mails.filter { it.place == FolderMail.WAITS && !it.isPaper }
        .groupBy { BillMail.effectiveSender(it).first.lowercase() }
        .map { (s, l) -> l.sortedByDescending { it.at }.let { sorted ->
            val (effSender, effName) = BillMail.effectiveSender(sorted.first())
            Maybe(s, BillMail.who(effName, effSender).ifEmpty { "A mail" }, sorted)
        } }.sortedByDescending { it.mails.first().at }
    fun maybeTitle(n: Int) = if (n == 1) "1 sender may have sent a bill" else "$n senders may have sent bills"
    fun maybeLine(n: Int) = if (n == 1) "One tap" else "One tap each"
    /** "Sat 19 Dec, and 3 mails like it". */
    fun came(m: Maybe, zone: ZoneId, today: LocalDate): String = FolderBill.day(Instant.ofEpochMilli(m.mails.first().at).atZone(zone).toLocalDate(), today) + when (val n = m.mails.size - 1) { 0 -> ""; 1 -> ", and 1 mail like it"; else -> ", and $n mails like it" }
    /** What the mail itself names, as far as the rules that read amounts and days find it. */
    fun names(m: FolderMail): String {
        val sum = amount(m) ?: return "Names no amount."
        return "Names $sum" + if (m.text.lines().none { app.caboose.bills.BillCheck.dates(it).isNotEmpty() }) ", but no day." else if (m.newsletter) ". May be an offer." else "."
    }
    /** The largest amount with a currency in [m], as "58.00 EUR", or null. */
    fun amount(m: FolderMail): String? = m.text.lines().flatMap { Amounts.of(it) }.filter { it.currency != null }.maxByOrNull { it.value }?.let { "${it.value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()} ${it.currency}" }
    fun saidYes(m: Maybe) = "${m.name} is a bill" to (amount(m.mails.first())?.let { "$it. " }.orEmpty() + "Caboose reads their other mails again, and new ones as they come.")
    fun saidNo(m: Maybe) = "${m.name}: not a bill" to "Caboose will not ask about mails like these from them again. A clear bill would still show."

    // One bill

    /** Whether [amount] is a part of what is left to pay of the open bill [c]. */
    fun part(c: BillCase, amount: String): Boolean = c.open && BillTotals.cents(amount).let { it != null && it > 0 && it < (BillTotals.cents(c.info.payableAmount) ?: 0) }
    /** What the page says when it asks about something else first, see [BillCase.waits]. */
    const val HELD = "Another paper that may be about this bill names another account. You can pay after your answer."
    /** What the payment card in a chat says, and the answer about the folder, in place of the ways to pay while the page of its bill asks which of two accounts is right. */
    const val WAITS = "Another paper may be about this bill, and it names another account. Answer that in Your bills before you pay."

    /** The ways to pay a bill, see [ways]. */
    enum class Way { UPI, BANK, PAGE, CODE, COPY, PAPER }

    /**
     * What the page of [c] offers, the best way first, which is its main button. Empty when there is nothing to pay, and while the person is asked which of two accounts is right. With [codeFirst] a UPI code is
     * shown to be scanned, for a phone that does not say which app opens its link.
     */
    fun ways(c: BillCase, codeFirst: Boolean = false): List<Way> {
        if (!c.open || c.held != null || BillSide.asks(c.info) || doubted(c.info) || c.info.unstatedShare || c.info.isInsurerPaysAll || c.info.shareCurrencyMismatch || c.info.isRefundCase || c.insurerReminder != null) return emptyList(); val i = c.info; val upi = upi(i) != null; val page = Way.PAGE.takeIf { i.link.isNotEmpty() }; val code = Way.CODE.takeIf { code(i) != null }
        val l = when {
            upi -> listOfNotNull(if (codeFirst) Way.CODE else Way.UPI, page, Way.CODE.takeIf { !codeFirst })
            i.account.isNotEmpty() -> listOfNotNull(Way.BANK, code, Way.COPY, page)
            page != null -> listOfNotNull(page, code)
            code != null -> listOf(code)
            else -> listOf(Way.PAPER)
        }
        return if (nameless(c)) (listOf(Way.PAPER) + l).distinct() else l
    }
    /** A code on the bill that asks for the same sum as the bill (or owner share), or for none, and pays into its account. After a fee was added the old code asks for too little. */
    private fun printed(i: FolderBill.Info): Pair<String, PayCode>? = i.codes.firstNotNullOfOrNull { r -> BillCode.read(r)?.takeIf { c -> !c.misread && (c.amount == null || i.payableAmount.isEmpty() || BillTotals.cents(c.amount) == BillTotals.cents(i.payableAmount)) && sameCoin(c, i) && (c.kind == BillCode.UPI || c.account == null || i.account.isEmpty() || c.account == i.account) }?.let { r to it } }
    /** A sign such as € is no code of a currency, so it is no other one. */
    private fun sameCoin(c: PayCode, i: FolderBill.Info) = i.payableCurrency.length != 3 || !i.payableCurrency.all(Char::isLetter) || c.currency.isEmpty() || c.currency.equals(i.payableCurrency, true)
    /** The link that hands the payment to a UPI app, and whether the sum is in it. */
    fun upi(i: FolderBill.Info): Pair<String, Boolean>? = printed(i)?.takeIf { it.second.kind == BillCode.UPI }?.let { (_, c) -> c.link?.let { it to (c.amount != null) } }
    /** What the code screen draws: the code of the bill, or one made of its account, amount (owner share when split) and payee. Null when there is neither. */
    fun code(i: FolderBill.Info): Bill? = printed(i)?.let { (raw, c) -> Bill(payee = c.payee.trim(), account = c.account, amount = c.amount, currency = c.currency, reference = c.reference, raw = raw) }
        ?: details(i).takeIf { i.account.isNotEmpty() && BillCode.make(i.payee, i.account, i.payableAmount, i.payableCurrency, i.reference.ifEmpty { null }) != null }
    /** The fields to copy into a bank app. Uses owner share when a partial share is stated. */
    fun details(i: FolderBill.Info) = Bill(payee = i.payee.ifEmpty { null }, account = i.account.ifEmpty { null }, amount = i.payableAmount.ifEmpty { null }, currency = i.payableCurrency.ifEmpty { null }, reference = i.reference.ifEmpty { null })
    /** The same for the payment card, when the person typed the sum. Null when the paper says it, and then the card reads the paper. */
    fun own(i: FolderBill.Info): Bill? = details(i).takeIf { FolderBill.AMOUNT in i.typed && i.payableAmount.isNotEmpty() }
    /** What the person said on the page of a bill, for the payment card, which reads the paper again and else asks the same: the bill with the sum that they [typed], and the [account] that they took of two or that another paper of the bill names. The bill comes from the [paper] in the folder Your bills [folder]. */
    data class Said(val typed: Bill? = null, val account: String = "", val folder: Long = 0, val paper: Long = 0, /** The sum of [typed] is what is left of the bill. */ val rest: Boolean = false)
    fun said(i: FolderBill.Info) = Said(own(i), i.chosen.takeIf { it == i.account }.orEmpty())
    fun said(c: BillCase) = said(c.info).let { s -> val useRest = c.rest != null || c.info.isSplitShare; s.copy(typed = s.typed ?: details(c.info).takeIf { useRest }, rest = useRest, account = s.account.ifEmpty { c.info.account.takeIf { c.current?.info?.account.isNullOrEmpty() }.orEmpty() }, paper = c.current?.mail ?: 0) }
    /** What a payment card in a chat for [amount] says when that is not the sum of its bill [c] any more, with the button that puts that sum on it. [left]: the card is for what was left of the bill, and whether it is now. Null when the card is right. */
    data class Changed(val line: String, val button: String, val left: Boolean)
    fun changed(c: BillCase?, amount: String?, left: Boolean): Changed? = when {
        c == null || !c.open || BillTotals.cents(c.info.payableAmount) == amount?.let(BillTotals::cents) -> null
        c.info.isSplitShare -> Changed(BillCases.splitLine(c.info), "Pay ${BillTotals.shown(c.info.ownerShare, c.info.ownerShareCurrency)}", true)
        c.rest != null -> Changed("${c.partly}.", "Pay what is left", true)
        left -> Changed("The part you paid was taken back, so ${c.amount} is to pay.", "Pay the whole sum", false)
        else -> null
    }
    /** "bluebird.example" of a link. */
    fun host(link: String): String = runCatching { java.net.URI(link).host }.getOrNull().orEmpty().removePrefix("www.")

    /** The heading of a paper: "Bill of Wed 16 Dec", "Reminder 1 of Tue 15 Dec", and "Mail of Tue 15 Dec" when the bill is the mail itself. */
    fun paperTitle(p: CasePaper, mail: Boolean, today: LocalDate): String = (if (p.label != "Invoice") p.label else if (mail) "Mail" else "Bill") + p.day?.let { " of ${FolderBill.day(it, today)}" }.orEmpty()
    /** "PDF, 2 pages, and the mail it came with". [pages] is null until they are counted. */
    fun paperLine(pdf: Boolean, pages: Int?, scanned: Boolean, withMail: Boolean): String =
        listOfNotNull("PDF".takeIf { pdf }, pages?.takeIf { it > 0 }?.let { if (it == 1) "1 page" else "$it pages" }, "scanned".takeIf { scanned }).joinToString(", ").ifEmpty { "A picture" } + if (withMail) ", and the mail it came with" else ""
    const val IN_MAIL = "The bill is in the mail, no PDF"

    /** "Bill 187.40 and reminder fee 2.50." of a reminder whose lines say so. */
    fun parts(c: BillCase): String {
        val l = c.info.lines.map { x -> (when (x.label) { "claim" -> "Bill"; "fee" -> "reminder fee"; else -> x.label }) to x.amount.split(' ').firstOrNull { it.any(Char::isDigit) }.orEmpty() }
        return if (l.size < 2 || l.first().first != "Bill" || l.any { it.second.isEmpty() }) "" else l.dropLast(1).joinToString(", ") { "${it.first} ${it.second}" } + " and ${l.last().first} ${l.last().second}."
    }
    /** The line with Undo: the bill as its row names it, and what was done: "Water works: marked paid". */
    fun did(name: String, said: String): String = "$name: ${said.replaceFirstChar { it.lowercase() }}"
    /** The same for bills that were marked paid at once: "Marked 3 bills paid: Water works, Phone works and 1 more". */
    fun didPay(names: List<String>): String = names.singleOrNull()?.let { did(it, "Marked paid") }
        ?: ("Marked ${names.size} bills paid: " + if (names.size == 2) names.joinToString(" and ") else "${names.take(2).joinToString(", ")} and ${names.size - 2} more")
    /** The receipt of a typed name. */
    fun renamed(name: String): String = if (name.isEmpty()) "The name of the paper is back" else "Named $name"
    /** That the person typed the name, and what the paper says, so that nobody takes it for the owner of the account. */
    fun named(i: FolderBill.Info): String { val read = FolderBill.who(i.creditor.ifEmpty { i.payee })
        return if (i.named.isEmpty()) "" else "You typed the name." + if (read.isEmpty()) "" else " The paper says $read" + if (read.endsWith(".")) "" else "." }
    /** What the person filled in, so that nobody takes it for the paper's word. */
    fun typed(i: FolderBill.Info): String = when { FolderBill.AMOUNT in i.typed && FolderBill.DAY in i.typed -> "The amount and the day: you typed them."; FolderBill.AMOUNT in i.typed -> "The amount: you typed it."; FolderBill.DAY in i.typed -> "The day: you typed it."; FolderBill.CURRENCY in i.typed -> "The currency: you typed it."; i.noDay && i.follows.isEmpty() -> "You said that there is no day to pay by."; else -> "" }

    private fun day(s: String) = s.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    private fun month(d: LocalDate, today: LocalDate) = d.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH) + if (d.year == today.year) "" else " ${d.year}"
    private fun count(n: Int) = n.toString().reversed().chunked(3).joinToString(",").reversed()
    private fun list(l: List<String>) = if (l.size < 2) l.joinToString("") else l.dropLast(1).joinToString(", ") + " and " + l.last()
    private val WEEKDAY = DateTimeFormatter.ofPattern("EEE d", Locale.ENGLISH)
    private val LONG = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
}
