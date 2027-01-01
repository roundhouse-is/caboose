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
    /** True when the paper itself settles the case (receipt, paid invoice, direct debit), so it has no payment action. */
    val settledByPaper: Boolean = false,
    /** What said that the bill of its mail is paid, while the person has not said whether that was this one, see [BillMail.PaidProof.asks]. Such a case is [unknown]. */
    val asked: BillMail.PaidProof? = null,
    /** The word that the bill is paid, which came before the paper that asks again, or null without [again]. */
    val earlier: FolderEntry? = null,
    /** The question about this bill and another one while the two, or bills with its number, name two accounts, also when it stands on the page of the other one, else null. Until it is answered there is no way to pay either. */
    val held: Compare? = null,
    /** Another account that the papers of this open bill name than the one it is paid into, else null. */
    val otherAccount: BillJoin.Other? = null,
    /** The person is asked whether it is the same bill as a medical one. */
    val besideMedical: Boolean = false,
    /** What was paid of it in parts, or null. An open bill has what is left as its sum, in [info] and [amount], and a paid one the whole. */
    val rest: BillJoin.Rest? = null,
    /** True when effective auto-pay is active (and not failed), keeping this bill out of To pay next. */
    val autoPay: Boolean = false,
    /** Non-null when a later reminder asks for the full sum (with optional unexpected fee) after owner share was paid or covered 100%. */
    val insurerReminder: BillJoin.InsurerReminder? = null,
) {
    /** Its papers, its treatment and its visit are under the lock: a medical bill, or what may be one until the person answers. */
    val medical: Boolean get() = section == BillSections.MEDICAL || besideMedical
    /** The name on its papers, which matches it with others and with payments. The one that the person typed is only shown, unless nobody could be read. */
    val read: String get() = FolderBill.who(info.creditor.ifEmpty { info.payee }).ifEmpty { name }
    /** "New account. Last time it ended in 000." or, when the account is not new, "Another paper of this bill names another account", with what to do, else blank. */
    val newAccount: String get() = otherAccount?.let { if (it.first) app.caboose.bills.BillSay.changed(it.account) else app.caboose.bills.BillSay.another(it.account) }.orEmpty()
    /** "50.00 of 84.00 paid, 34.00 EUR left", blank without a part. */
    val partly: String get() = part.let { if (it.isEmpty() || !open) it else "$it, $amount left" }
    /** "50.00 of 84.00 paid", for a row, which has what is left as its sum. */
    val part: String get() = rest?.let { r -> listOfNotNull(if (r.sum == 0L) null else "${BillJoin.plain(r.sum)} of ${BillJoin.plain(r.total)} paid", if (r.off == 0L) null else "${if (r.sum == 0L) "Credit note" else "credit note"} ${BillJoin.plain(r.off)}").joinToString(", ") }.orEmpty()
    /** The parts that the person said, which they can take back. */
    val said: List<BillJoin.Paid> get() = rest?.paid.orEmpty().filter { it.step == 0L }
    /** The question that its page asks. */
    val question: Compare? get() = compare ?: held
    /** Why there is no way to pay, when the [question] is about something else than the account, else blank. */
    val waits: String get() = if (held != null && question?.accounts == false) BillsPage.HELD else ""
    /** Nobody knows whether it is paid, see [BillCases.unknown]. */
    val unknown: Boolean get() = state == BillCases.UNKNOWN
    /** The paper that says what is owed now. An old copy that came later is not it. */
    val current: CasePaper? get() = papers.firstOrNull { it.step == id } ?: papers.lastOrNull()
    val asUnknown: BillCase get() = copy(state = BillCases.UNKNOWN, lamp = Lamp.none, spoken = spoken.replace("$state.", "${BillCases.UNKNOWN}."))
    /** "No account on the paper" and the way there is to pay, for an open bill that names none. Blank otherwise. */
    val noAccount: String get() = if (open) info.noAccount else ""
}

/** One paper of a case: the step it made, the mail or file it came from, what it is and the day it came. */
data class CasePaper(val step: Long, val mail: Long, val label: String, val day: LocalDate?, val info: FolderBill.Info)

/** The papers to compare side by side. [rule] is the row of the matching table, [why] what speaks for it. [here] is the paper that came, [there] the newest of the case it may belong to, or the direct debit that may have paid it. [step] is the paper whose question it is: others may have joined it since, and the answer is about it. [hereInto] and [thereInto] are the accounts that the two bills are paid into, which a receipt among their papers does not name. */
data class Compare(val rule: Int, val why: String, val here: CasePaper, val there: CasePaper, val other: Long, val step: Long = here.step,
    val hereInto: String = BillJoin.payInto(here.info), val thereInto: String = BillJoin.payInto(there.info)) {
    /** In what the two differ, which their boxes mark. */
    val differs: List<BillJoin.Differ> = BillJoin.differ(here.info, there.info, hereInto, thereInto)
    /** True when the two are to be paid into different accounts, so that both are shown. */
    val accounts: Boolean get() = BillJoin.Differ.account in differs
}

/**
 * Your bills, one case per bill (docs/design/bills-folder.md, slice 2): what a row shows, its state and lamp, the order of a section and To pay
 * next. Drawn from the folder's bills alone, never from a model. The cases are under `cases` in bills.json, which both apps are held to. Pure.
 */
object BillCases {
    /** Bills due in this many days or fewer are due soon. */
    private const val SOON = 3L
    /** A bill that came to the folder more than this many days past its day may have been paid long ago. */
    private const val LONG_PAST = 30L
    const val UNKNOWN = "Paid? Not known"
    /** Nobody knows whether the person has to pay the bill or sent it, see [BillSide]. */
    const val NOT_KNOWN = "Sent by you? Not known"
    /** The name of a bill when neither the paper, its title nor its mail names who sent it. */
    const val NAMELESS = "A bill"

    /**
     * True for a bill that was found long past its day, with no reminder after it: most likely it was paid, and nothing says so. It is not
     * called late and gives no notice. A bill that got late while the folder knew it stays late, and so does one that the person said is not paid.
     */
    fun unknown(c: BillCase, found: LocalDate?): Boolean = c.open && !c.autoPay && !c.info.unstatedShare && !c.info.isInsurerPaysAll && !c.info.isRefundCase && !c.info.shareCurrencyMismatch && c.insurerReminder == null && c.due != null && found != null && c.due < found.minusDays(LONG_PAST) &&
        c.papers.none { it.info.kind.isNotEmpty() || it.info.owed } && c.info.kind.isEmpty() && c.again.isEmpty() && c.rest == null

    /** Split-bill sentence matching approved design copy. */
    fun splitLine(i: FolderBill.Info): String =
        "Your part ${BillTotals.shown(i.ownerShare, i.ownerShareCurrency)} of ${BillTotals.shown(i.wholeBill, i.currency)}, the insurer pays the rest."

    /** Insurer-pays-all sentence matching approved design copy. */
    fun insurerAllLine(i: FolderBill.Info): String =
        "0.00 ${i.currency.ifEmpty { "EUR" }} yours · Insurer pays ${BillTotals.shown(i.wholeBill, i.currency)}."

    /** Refund-expected state label (kept separate from partial share). */
    fun refundStateLine(i: FolderBill.Info): String =
        if (i.refundState == FolderBill.REFUND_RECEIVED) "Paid full - Refund received" else "Paid full - Refund expected"

    /**
     * The case of the bill [info] of step [id], which the person said was paid on [paid], or that is still open when that is null.
     * A direct debit (unless explicitly turned off via [autoPayOverride]) and a receipt are settled by their paper, so they have no
     * Pay button, and the day their paper gives stands in place of a pay-by day.
     */
    fun case(id: Long, info: FolderBill.Info, paid: LocalDate?, today: LocalDate, open: Boolean = paid == null, pick: BillSections.Pick = BillSections.of(info, ""), reminders: Int = 1, paidProof: BillMail.PaidProof? = null, title: String = "", autoPayOverride: Boolean? = null): BillCase {
        val due = info.due.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val name = info.named.ifEmpty { FolderBill.who(info.creditor.ifEmpty { info.payee }) }.ifEmpty { title }.ifEmpty { NAMELESS }
        val paidTo = if (info.creditor.isNotEmpty() && BillSections.merchantKey(info.creditor) != BillSections.merchantKey(info.payee)) info.payee else ""
        val amount = BillTotals.shown(info.payableAmount, info.payableCurrency)
        val effectiveAutoPay = autoPayOverride ?: (info.autoPay || info.paper == BillPaper.DEBIT)
        val activeAutoPay = effectiveAutoPay && !info.autoPayFailed
        // A direct debit names the day it takes the money, and a receipt the day it was paid: neither is a day to pay by.
        val settledByPaper = (info.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) || (info.paper == BillPaper.DEBIT && effectiveAutoPay)) && !info.autoPayFailed
        val own = info.paid.takeIf { settledByPaper }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        // A receipt or a paid invoice is proof by itself that the money went, so its day says how it is known.
        val proof = paidProof ?: info.paid.takeIf { settledByPaper && info.paper != BillPaper.DEBIT && it.isNotEmpty() }?.let { BillMail.PaidProof(how = BillMail.HOW_MAIL, who = info.payee, day = it) }
        val left = due?.let { ChronoUnit.DAYS.between(today, it) }
        val isOpen = if (info.isRefundCase || info.isInsurerPaysAll) false else open && !settledByPaper
        val (state, said, lamp) = when {
            info.isRefundCase -> refundStateLine(info).let { Triple(it, it, if (info.refundState == FolderBill.REFUND_RECEIVED) Lamp.green else Lamp.none) }
            info.isInsurerPaysAll -> insurerAllLine(info).let { Triple(it, it, Lamp.none) }
            info.unstatedShare && isOpen -> Triple("Check who pays", "Check who pays", Lamp.amber)
            info.shareCurrencyMismatch && isOpen -> Triple("Check who pays", "Check who pays", Lamp.amber)
            info.isSplitShare && !isOpen -> {
                val d = if (settledByPaper) own else paid
                val line = if (d != null) "Paid ${short(d, today)} · nothing left open." else "Paid · nothing left open."
                Triple(line, line, Lamp.green)
            }
            info.autoPayFailed && isOpen -> Triple("Auto-pay failed", "Auto-pay failed", Lamp.red)
            isOpen && BillSide.asks(info) -> Triple(NOT_KNOWN, NOT_KNOWN, Lamp.amber)
            settledByPaper -> when {
                info.paper == BillPaper.DEBIT -> (own?.let { d -> if (d < today) "Collected ${short(d, today)}, not checked" else "Collected on ${short(d, today)}" } ?: "Direct debit").let { Triple(it, it, Lamp.none) }
                else -> (own?.let { "Paid ${short(it, today)}, by mail" } ?: "Paid, by mail").let { Triple(it, it, Lamp.green) }
            }
            !isOpen -> BillMail.paidWords(paidProof, paid, today, name).let { Triple(it, it, Lamp.green) }
            activeAutoPay -> (due?.let { d -> if (d < today) "Collected ${short(d, today)}, not checked" else "Auto-pay on ${short(d, today)}" } ?: "Auto-pay").let { Triple(it, it, Lamp.none) }
            info.kind == BillJoin.COLLECTOR -> "With ${info.collector.ifEmpty { "a collector" }}".let { Triple(it, it, Lamp.red) }
            info.kind == BillJoin.FINAL -> Triple("Final notice", "Final notice", Lamp.red)
            left != null && left < 0 -> (-left).let { n -> Triple("Late, $n ${if (n == 1L) "day" else "days"}", "Late, $n ${if (n == 1L) "day" else "days"}", Lamp.red) }
            info.kind == BillJoin.REMINDER -> Triple("Reminder $reminders", "Reminder $reminders", Lamp.amber)
            left == null || left > SOON -> Triple("To pay", "To pay", Lamp.none)
            left == 0L -> Triple("Due today", "Due today", Lamp.amber)
            else -> Triple("Due ${FolderBill.day(due!!, today)}", "Due ${long(due, today)}", Lamp.amber)
        }
        val payBy = when { info.isRefundCase || info.isInsurerPaysAll || info.unstatedShare || info.shareCurrencyMismatch -> ""; info.autoPayFailed && isOpen -> "Pay now"; !isOpen || settledByPaper || activeAutoPay || BillSide.asks(info) -> ""; due == null -> "No pay-by day"; left == 0L -> "Pay by today"; else -> "Pay by ${FolderBill.day(due, today)}" }
        val payBySaid = when { info.isRefundCase || info.isInsurerPaysAll || info.unstatedShare || info.shareCurrencyMismatch -> null; !isOpen || settledByPaper || activeAutoPay || BillSide.asks(info) -> null; due == null -> "No pay-by day."; left == 0L -> "Pay by today."; else -> "Pay by ${long(due, today)}." }
        val spokenAmt = if (info.unstatedShare || info.shareCurrencyMismatch) null else spokenAmount(info)?.let { "$it." }
        val spoken = listOfNotNull("$name.", "$said.", spokenAmt, payBySaid).joinToString(" ")
        // A settled case leaves the open list, so its day also stands in what orders it.
        return BillCase(id, info, due, if (settledByPaper) own else paid, isOpen, name, amount, payBy, state, lamp, spoken, pick.section, pick.how, paidTo, paidProof = proof, settledByPaper = settledByPaper, autoPay = activeAutoPay)
    }

    /**
     * The mails and papers of the medical bills in Your bills, which are under the lock like a health folder: those of each case, the mail that
     * a paper came with and its whole conversation, their other papers, and the same paper from another mail with that mail. The
     * paper of a bill of another section is not, also when it came along with a medical one. Each with the name of its bill,
     * which is all that a row says of it while the lock is shut. [said] has what the person said about a paper, which counts before this rule: one
     * that is not private any more is left out, and so are the mails of a bill once all its papers are. A medical invoice that the person sent is
     * locked as any medical bill, see [sent].
     */
    fun medical(state: FolderState, files: List<FolderFile>, zone: ZoneId, today: LocalDate, said: Map<Long, Boolean> = emptyMap(), cases: List<BillCase> = of(state, zone, today)): Map<Long, String> {
        val (sick, others) = (cases + sent(state, zone, today) + none(state, zone, today)).partition { it.medical }
        if (sick.isEmpty()) return emptyMap()
        val reach = Reach(state, files); val papers = reach.papers
        val bills = sick.map { it.name to reach.own(it) }; val names = HashMap<Long, String>()
        val free = (reach.twins(others.flatMap(reach::own).toSet()) intersect papers) - bills.flatMap { it.second }.toSet()
        val all = bills.map { (_, own) -> reach.around(own) - free }
        fun asking(l: Set<Long>, whole: Set<Long>) = l.filter { id -> if (id in papers) PaperLock.asks(said[id], medical = true) else PaperLock.mailAsks(papers.filter { it in whole }.map(said::get)) }
        bills.forEachIndexed { i, (name, own) -> asking(own, own + all[i]).forEach { names.putIfAbsent(it, name) } }
        bills.forEachIndexed { i, (name, own) -> asking(all[i], own + all[i]).forEach { names.putIfAbsent(it, name) } }
        return names
    }
    /** The medical ones among the bills that the person said are none. What stands in their mails is as private as before. */
    private fun none(state: FolderState, zone: ZoneId, today: LocalDate): List<BillCase> = state.nothing.values.distinctBy { it.id }.mapNotNull { e ->
        val i = FolderBill.of(e) ?: return@mapNotNull null; val text = state.mails.firstOrNull { it.id == e.sourceId }?.let { FolderPapers.words(it, state.mails) }.orEmpty()
        case(e.id, i, null, today, open = false, pick = BillSections.of(i, text)).copy(papers = listOf(CasePaper(e.id, e.sourceId, label(i, 1), java.time.Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate(), i))).takeIf { it.medical }
    }
    /** The invoices that the person sent as the cases that the lock knows, each with the one name that a row may show of it. They are no bills. */
    fun sent(state: FolderState, zone: ZoneId, today: LocalDate): List<BillCase> = state.timeline.mapNotNull { e ->
        val i = BillSide.of(e) ?: return@mapNotNull null; val text = state.mails.firstOrNull { it.id == e.sourceId }?.let { FolderPapers.words(it, state.mails) }.orEmpty()
        case(e.id, i, null, today, open = false, pick = BillSections.of(i, text)).copy(name = BillSide.NAMELESS, besideMedical = i.lock,
            papers = listOf(CasePaper(e.id, e.sourceId, label(i, 1), java.time.Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate(), i)))
    }
    /**
     * The papers that Make private and Not private any more on the page of each bill are about: its own, those that say it is paid, and for a
     * medical one everything that [medical] puts under the lock with it, so that one word opens it all. A paper of another bill stays out.
     */
    fun papers(state: FolderState, files: List<FolderFile>, cases: List<BillCase>, sent: List<BillCase> = emptyList()): Map<Long, Set<Long>> {
        val reach = Reach(state, files); val own = (cases + sent).associate { it.id to reach.own(it) }
        return cases.associate { c ->
            val mine = own.getValue(c.id)
            c.id to ((if (c.medical) mine + (reach.around(mine) - own.filterKeys { it != c.id }.values.flatten().toSet()) else mine) intersect reach.papers)
        }
    }
    /** True when the treatment and the visit of [c] are out of sight while the lock is shut: it is a medical bill or may be one, and one of its papers is among the rows that ask. */
    fun hidden(c: BillCase, covered: Set<Long>): Boolean = c.medical && c.papers.any { it.mail in covered }
    /** Which mails and papers of a folder belong to a bill. */
    private class Reach(private val state: FolderState, files: List<FolderFile>) {
        val papers = state.papers.map { it.id }.toSet()
        private val threads = Conversations.of(state.mails.filter { !it.isPaper }).map { t -> t.mails.map { it.id } }
        private val same = FolderPapers.groups(state.papers, files).map { g -> g.rows.map { it.id } }
        /** With the same papers from elsewhere. */
        fun twins(l: Set<Long>) = l + same.filter { g -> g.any { it in l } }.flatten()
        fun own(c: BillCase) = twins((c.papers.map { it.mail } + listOfNotNull(c.paidProof, c.asked, c.earlier?.let(BillMail::paidOf)).map { it.mail }).toSet() - 0L)
        /** The mails that [own] came with, their conversations, and the papers of those. */
        fun around(own: Set<Long>): Set<Long> {
            val sent = own + state.mails.filter { it.id in own }.map { it.part } - 0L
            val whole = sent + threads.filter { t -> t.any { it in sent } }.flatten()
            return twins(whole + state.mails.filter { it.part in whole }.map { it.id })
        }
    }

    /** The order of a section: open cases by pay-by day, those without one after them, then the paid ones, newest first. */
    fun order(cases: List<BillCase>): List<BillCase> =
        cases.filter { it.open }.sortedWith(compareBy<BillCase>({ it.due == null }, { it.due }, { it.id })) +
            cases.filter { !it.open }.sortedWith(compareByDescending<BillCase> { it.paid }.thenByDescending { it.id })

    /** To pay next: open cases with a pay-by day, soonest first, late ones included, [most] at most. Not those of which nobody knows whether they are paid or that are on active auto-pay. */
    fun next(cases: List<BillCase>, most: Int): List<BillCase> = cases.filter { it.open && it.due != null && !it.unknown && !it.autoPay }.sortedWith(compareBy({ it.due }, { it.id })).take(most)

    /** The case that a page about the bill of [step] shows: once that is joined to another bill as its copy, the case that holds both. */
    fun with(step: Long, cases: List<BillCase>): BillCase? = cases.firstOrNull { it.id == step } ?: cases.firstOrNull { c -> c.papers.any { it.step == step } }

    internal fun shareItem(g: BillJoin.Group): BillJoin.Item? =
        g.all.lastOrNull { it.info.shareSource == FolderBill.SHARE_PERSON }
            ?: g.all.lastOrNull { it.info.isSplitShare || it.info.isInsurerPaysAll }
            ?: g.all.lastOrNull { it.info.shareStated && !it.info.isRefundCase }

    /** Carries insurer share, evidence metadata, or paid-full refund state across papers in [g] so reminders and edits never drop it. */
    internal fun withGroupInsurer(
        r: FolderBill.Info,
        g: BillJoin.Group,
        refundItem: BillJoin.Item? = g.all.lastOrNull { it.info.isRefundCase },
        shareItem: BillJoin.Item? = shareItem(g),
        insurerItem: BillJoin.Item? = g.all.lastOrNull { it.info.insurerInvolved && !it.info.isRefundCase },
    ): FolderBill.Info {
        if (refundItem != null && !r.isRefundCase) {
            val src = refundItem.info
            return r.copy(
                totalAmount = r.totalAmount.ifEmpty { src.totalAmount },
                insurerInvolved = true,
                paidFull = src.paidFull,
                cashPaid = src.cashPaid,
                cashPaidCurrency = src.cashPaidCurrency,
                refundExpected = src.refundExpected,
                refundCurrency = src.refundCurrency,
                refundInsurer = src.refundInsurer,
                refundQuote = src.refundQuote,
                refundSourceMail = src.refundSourceMail,
                refundState = src.refundState,
                refundReceivedDay = src.refundReceivedDay,
            )
        }
        if (shareItem != null && !r.isRefundCase) {
            val src = shareItem.info
            val quoteItem = if (r.shareQuote.isNotEmpty()) null
                else shareItem.takeIf { it.info.shareQuote.isNotEmpty() }
                    ?: g.all.lastOrNull { !it.info.isRefundCase && it.info.shareStated && it.info.shareQuote.isNotEmpty() }
                    ?: g.all.lastOrNull { !it.info.isRefundCase && it.info.shareQuote.isNotEmpty() }
            val shareQuote = r.shareQuote.ifEmpty { quoteItem?.info?.shareQuote.orEmpty() }
            val shareSourceMail = when {
                r.shareSourceMail != 0L -> r.shareSourceMail
                quoteItem != null && quoteItem.info.shareSourceMail != 0L -> quoteItem.info.shareSourceMail
                src.shareSourceMail != 0L -> src.shareSourceMail
                else -> g.all.lastOrNull { !it.info.isRefundCase && it.info.shareSourceMail != 0L }?.info?.shareSourceMail ?: 0L
            }
            val insurerName = r.insurerName
                .ifEmpty { src.insurerName }
                .ifEmpty { g.all.lastOrNull { !it.info.isRefundCase && it.info.insurerName.isNotEmpty() }?.info?.insurerName.orEmpty() }
            val takeShare = r.shareSource != FolderBill.SHARE_PERSON && src.shareSource == FolderBill.SHARE_PERSON || !r.shareStated
            return if (takeShare) r.copy(
                totalAmount = src.totalAmount.ifEmpty { src.wholeBill },
                ownerShare = src.ownerShare,
                ownerShareCurrency = src.ownerShareCurrency,
                shareQuote = shareQuote,
                shareSourceMail = shareSourceMail,
                insurerInvolved = true,
                shareStated = src.shareStated,
                insurerName = insurerName,
                shareSource = src.shareSource,
            ) else if (shareQuote != r.shareQuote || shareSourceMail != r.shareSourceMail || insurerName != r.insurerName) r.copy(
                shareQuote = shareQuote,
                shareSourceMail = shareSourceMail,
                insurerName = insurerName,
            ) else r
        }
        if (insurerItem != null && !r.insurerInvolved && !r.isRefundCase) {
            val src = insurerItem.info
            return r.copy(
                totalAmount = r.totalAmount.ifEmpty { src.totalAmount },
                insurerInvolved = true,
                insurerName = r.insurerName.ifEmpty { src.insurerName },
                shareQuote = r.shareQuote.ifEmpty { src.shareQuote },
                shareSourceMail = if (r.shareSourceMail != 0L) r.shareSourceMail else src.shareSourceMail,
            )
        }
        return r
    }

    /**
     * The cases of a folder: the papers that [BillJoin] puts together are one case. A case whose newest step is no longer open was
     * paid, on the day the person said so or on the day its receipt or direct debit gives.
     */
    fun of(
        state: FolderState,
        zone: ZoneId,
        today: LocalDate,
        autoPayMerchants: Set<String> = emptySet(),
        autoPayBills: Set<Long> = emptySet(),
        autoPayOffMerchants: Set<String> = emptySet(),
        autoPayOffBills: Set<Long> = emptySet(),
    ): List<BillCase> {
        val open = state.stepCards.map { it.id }.toSet()
        val bills = state.bills
        val steps = bills.associate { it.first.id to it.first }; val mails = state.mails.associateBy { it.id }
        val rawGroups = state.groups.filter { g -> steps.getValue(g.newest.id).let { e -> e.doubt != FolderEntry.NEW || e.sure } }
        // Exact duplicate PDFs or matching transaction/invoice IDs on settled papers collapse silently, keeping all papers.
        val groups = mergeExact(rawGroups)
        fun day(e: FolderEntry) = java.time.Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()
        fun papers(g: BillJoin.Group): List<CasePaper> {
            var n = 0
            return g.all.map { x ->
                val e = steps.getValue(x.id)
                // A second copy of a reminder is no second reminder.
                if (x.info.kind == BillJoin.REMINDER && x in g.claims) n++
                CasePaper(x.id, e.sourceId, label(x.info, maxOf(n, 1)), day(e), x.info)
            }
        }
        fun proofOf(i: FolderBill.Info, mail: Long) = i.paid.takeIf { i.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) && it.isNotEmpty() }?.let {
            BillMail.PaidProof(how = BillMail.HOW_MAIL, who = i.payee, day = it, mail = mail)
        }
        val cases = groups.map { g ->
            val newest = steps.getValue(g.newest.id); val head = g.head.info; val controller = BillJoin.deciding(g); val leads = BillSections.leads(g.all.map { it.info })
            // A receipt, a paid invoice or a direct debit (unless turned off by owner) settles its case, whatever file order it came in.
            val readWho = FolderBill.who(head.creditor.ifEmpty { head.payee }.ifEmpty { controller.info.creditor.ifEmpty { controller.info.payee } })
            val apOverride = BillSeries.autoPayOverride(newest.id, BillSections.merchantKey(readWho), autoPayMerchants, autoPayBills, autoPayOffMerchants, autoPayOffBills)
            val effectiveAutoPay = apOverride ?: (controller.info.autoPay || controller.info.paper == BillPaper.DEBIT)
            val byPaper = (controller.info.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) || (controller.info.paper == BillPaper.DEBIT && effectiveAutoPay)) && !controller.info.autoPayFailed
            // A receipt without a day counts on the day it came.
            val rest = g.rest?.let { r -> r.copy(paid = r.paid.map { p -> if (p.day.isEmpty()) p.copy(day = "${java.time.Instant.ofEpochMilli(p.at).atZone(zone).toLocalDate()}") else p }) }
            // All its parts were paid, the last one on its day.
            val last = rest?.takeIf { it.left == 0L }?.paid?.last()
            val userPaid = paidBy(state, newest)
            val prevPaid = userPaid ?: state.paidBefore(newest).maxByOrNull { it.at }
            val refundItem = g.all.lastOrNull { it.info.isRefundCase }
            val shareItem = shareItem(g)
            val insurerItem = g.all.lastOrNull { it.info.insurerInvolved && !it.info.isRefundCase }
            val receiptItem = g.all.lastOrNull { p ->
                shareItem != null &&
                    !shareItem.info.shareCurrencyMismatch &&
                    p.info.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) &&
                    p.at <= newest.at &&
                    shareItem.info.ownerShareCurrency.isNotEmpty() &&
                    p.info.currency.equals(shareItem.info.ownerShareCurrency, ignoreCase = true) &&
                    BillTotals.cents(shareItem.info.ownerShare)?.let { it > 0L && it == BillTotals.cents(p.info.amount) } == true
            }
            val insurerRem = if (refundItem == null && shareItem != null) BillJoin.insurerReminder(g, shareItem.info, ownerPaid = prevPaid != null || receiptItem != null) else null
            val isOpen = refundItem == null && insurerRem == null && shareItem?.info?.isInsurerPaysAll != true &&
                !byPaper && last == null && (newest.id in open || (controller.info.paper == BillPaper.DEBIT && !effectiveAutoPay && userPaid == null))
            val paidEntry = if (insurerRem != null) prevPaid else if (isOpen || byPaper) null else userPaid
            val paidProof = paidEntry?.let(BillMail::paidOf) ?: last?.let { p -> steps[p.step].let { BillMail.PaidProof(how = if (it == null) BillMail.HOW_YOU else BillMail.HOW_MAIL, who = controller.info.payee, day = p.day, mail = it?.sourceId ?: 0) } } ?: proofOf(controller.info, steps.getValue(controller.id).sourceId)
            val receiptDay = receiptItem?.info?.paid?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val refundPaidDay = refundItem?.info?.paid?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val paid = paidProof?.day?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: paidEntry?.takeIf { paidProof?.undated != true }?.let(::day) ?: (if (insurerRem != null) receiptDay else refundPaidDay)
            // A paper that names no account, such as a copy with a day, does not hide the one that is known.
            val into = BillJoin.paysInto(g)?.info
            val base = (if (isOpen) g.owed else controller.info).let { i -> if (!isOpen || i.account.isNotEmpty() || i.noPay.isNotEmpty() || into == null) i else i.copy(account = into.account, reference = i.reference.ifEmpty { into.reference }) }
            val read = (if (g.items.size == 1) base else base.copy(
                payee = base.payee.ifEmpty { head.payee.ifEmpty { g.newest.info.payee } },
                creditor = head.creditor.ifEmpty { head.payee }.ifEmpty { base.creditor }.ifEmpty { g.newest.info.creditor },
                section = leads.section, how = leads.how,
                doctor = base.doctor.ifEmpty { head.doctor }, treated = base.treated.ifEmpty { head.treated }))
                // The person named the bill, and a paper of it that came later has no such word.
                .let { r -> if (r.named.isNotEmpty()) r else r.copy(named = g.all.lastOrNull { it.info.named.isNotEmpty() }?.info?.named.orEmpty()) }
                // Carry insurer share or paid-full refund state from the owning paper so reminders never drop it.
                .let { r -> withGroupInsurer(r, g, refundItem, shareItem, insurerItem) }
            val info = if (read.currency.isNotEmpty()) read else read.copy(currency = BillTotals.coin(read, g.all.mapNotNull { x -> mails[steps.getValue(x.id).sourceId]?.let { FolderPapers.words(it, state.mails) } }, bills.map { it.second }))
            val text = mails[steps.getValue(controller.id).sourceId]?.let { FolderPapers.words(it, state.mails) }.orEmpty()
            val reminders = g.claims.count { it.info.kind == BillJoin.REMINDER }
            // The paper's own title names a bill whose payee nobody could read.
            val title = if (info.creditor.isNotEmpty() || info.payee.isNotEmpty()) "" else g.items.reversed().firstNotNullOfOrNull { x -> mails[steps.getValue(x.id).sourceId]?.title?.ifBlank { null } }.orEmpty()
            val c = case(newest.id, info, paid, today, open = isOpen, pick = BillSections.of(info, text), reminders = reminders, paidProof = paidProof, title = title, autoPayOverride = apOverride)
            val sums = listOf(BillJoin.message(g), if (isOpen) BillJoin.foreign(g) else "").filter { it.isNotEmpty() }.joinToString(" ")
            // The word about the bill of the mail asks only while no paper of the case has a word of its own. A reminder that came after it asks again, as after any payment.
            val word = if (isOpen && g.items.none { it.info.owed }) g.items.firstOrNull { state.asked[it.id] != null }?.let { state.asked[it.id] } else null
            val late = word != null && g.items.any { it.info.kind.isNotEmpty() && steps.getValue(it.id).at > word.at }
            val backEntry = if (isOpen && insurerRem == null) state.paidBefore(newest).firstOrNull() ?: word?.takeIf { late } else null
            val backProof = backEntry?.let(BillMail::paidOf)
            val backDay = backProof?.day?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: backEntry?.takeIf { backProof?.undated != true }?.let(::day)
            val whole = c.copy(papers = papers(g), sums = if (insurerRem != null) "" else sums, rest = if (insurerRem != null) null else rest,
                again = backEntry?.let { BillMail.againWords(c.name, backProof, backDay, today) }.orEmpty(), earlier = backEntry,
                otherAccount = if (isOpen) BillJoin.otherAccount(g) else null,
                asked = word?.takeIf { backEntry == null }?.let(BillMail::paidOf),
                insurerReminder = insurerRem).let { w ->
                if (insurerRem == null) w else {
                    val line = if (insurerRem.feeCents > 0L) "Fee not assigned yet - check reminder" else "Sender asks for the rest: ${insurerRem.restAsked}."
                    w.copy(open = false, state = line, lamp = if (insurerRem.feeCents > 0L) Lamp.amber else Lamp.none, payBy = "", spoken = "${w.name}. $line")
                }
            }
            // The day its first paper came to the folder. A paper of a mail came with that mail. One that the person put in is no old mail: they know what it is.
            val from = g.all.mapNotNull { x -> mails[steps.getValue(x.id).sourceId] }
            val found = if (from.any { it.added }) null else from.mapNotNull { m -> (if (m.foundAt == 0L && m.part != 0L) mails[m.part] else m)?.foundAt?.takeIf { it > 0 } }.minOrNull()
            if (whole.asked != null || unknown(whole, found?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() })) whole.asUnknown else whole
        }
        // A paper that may belong to another case is compared with the newest paper of that one. The bill that is still to pay asks, not the receipt that may have paid it.
        val asks = HashMap<Int, Compare>(); val asked = List(groups.size) { ArrayList<Compare>() }; val into = groups.map(BillJoin::into); val pairs = ArrayList<Pair<Int, Int>>()
        groups.forEachIndexed { i, g ->
            // Either side may have got more papers since, and only an answer ends the question.
            val (step, ask) = g.all.firstOrNull { it.info.join == BillJoin.ASK }?.let { it.id to it.info } ?: return@forEachIndexed
            val at = groups.indexOfFirst { o -> o.all.any { it.id == ask.ask } }.takeIf { it >= 0 && it != i } ?: return@forEachIndexed
            pairs += i to at
            val there = cases[at].current!!; val here = cases[i].current!!; val differs = BillJoin.differ(here.info, there.info, into[i], into[at])
            val question = Compare(ask.rule, why(ask.rule, here.info, there.info, differs), here, there, cases[at].id, step, into[i], into[at])
            listOf(i to at, at to i).forEach { (x, y) -> asked[x] += question.copy(other = cases[y].id) }
            // A row asks one question at a time, so a second one stands on its other bill.
            val on = (if (!cases[i].open && cases[at].open) listOf(at, i) else listOf(i, at)).let { l -> l.firstOrNull { it !in asks } ?: return@forEachIndexed }
            asks[on] = question.copy(other = cases[if (on == i) at else i].id)
        }
        // Once a bill would be late, it is asked about with the direct debit that may have paid it. The later of the two is the paper that came.
        val late = groups.indices.filter { i -> cases[i].let { it.open && !it.unknown && it.due != null && it.due < today } && i !in asks }
        BillJoin.collected(late.map(groups::get), groups, asks.values.flatMap { listOf(it.here.step, it.there.step) }.toSet(), today).forEach { (bill, debit) ->
            val on = groups.indexOfFirst { it.head.id == bill }; val from = cases.first { c -> c.papers.any { it.step == debit } }
            pairs += on to cases.indexOf(from)
            val pair = listOf(cases[on].current!!, from.papers.first { it.step == debit }).sortedBy { p -> bills.indexOfFirst { it.first.id == p.step } }
            asks[on] = Compare(BillJoin.SETTLES, why(BillJoin.SETTLES, pair[1].info, pair[0].info, emptyList()), pair[1], pair[0], from.id)
        }
        // Two paid bills on the same day with the same amount and merchant (without differing IDs or exact hash match) ask once via Compare.
        val paid = groups.indices.filter { i -> cases[i].let { !it.open && it.paid != null && it.rest == null } }
        val paidByDay = HashMap<LocalDate, MutableList<Int>>()
        for (i in paid) if (i !in asks) {
            val day = cases[i].paid!!
            val seen = paidByDay[day]
            if (seen != null) {
                val due = cases[i].info.due
                val on = seen.firstOrNull { it !in asks && (due.isEmpty() || cases[it].info.due.isEmpty() || cases[it].info.due == due) && BillJoin.twice(groups[it], groups[i]) }
                if (on != null) {
                    val here = cases[i].current!!; val there = cases[on].current!!
                    asks[i] = Compare(BillJoin.TWICE, why(BillJoin.TWICE, here.info, there.info, emptyList()), here, there, cases[on].id); pairs += i to on
                }
            }
            paidByDay.getOrPut(day) { ArrayList() } += i
        }
        // What may be a medical bill is as private as one, also when only a third paper stands between the two.
        val sick = groups.indices.filter { cases[it].section == BillSections.MEDICAL }.toMutableSet()
        do { val n = sick.size; for ((a, b) in pairs) if (a in sick || b in sick) { sick += a; sick += b } } while (sick.size > n)
        // A bill that is asked about waits while the other one of a question, or any one with its number, names another account: they may all be one, unless the person said of these accounts that they are not.
        fun held(i: Int): Compare? = asked[i].let { l -> l.firstOrNull { it.accounts } ?: l.firstOrNull() }?.takeIf { q ->
            cases[i].open && (q.accounts || into[i].isNotEmpty() && groups.indices.any { y -> into[y].isNotEmpty() && into[y] != into[i] && BillJoin.numbered(groups[i], groups[y]) && !BillJoin.toldApart(into[i], into[y], groups) }) }
        return cases.mapIndexed { i, one -> val c = one.copy(held = held(i), besideMedical = i in sick && one.section != BillSections.MEDICAL); val compare = asks[i] ?: return@mapIndexed c
            c.copy(compare = compare).let { if (it.open && compare.rule >= BillJoin.COPY && cases.none { o -> o.id == compare.other && o.open } && it.papers.none { p -> p.info.owed }) it.asUnknown else it } }
    }
    /** "Invoice", "Reminder 2", "Final notice", "Collector's letter", "Receipt", "Direct debit" or "Paid invoice": what a paper is. [n] counts the reminders up to it. */
    fun label(i: FolderBill.Info, n: Int): String = when (i.paper) {
        BillPaper.RECEIPT -> "Receipt"
        BillPaper.DEBIT -> "Direct debit"
        BillPaper.PAID -> "Paid invoice"
        else -> when (i.kind) { BillJoin.REMINDER -> "Reminder $n"; BillJoin.FINAL -> "Final notice"; BillJoin.COLLECTOR -> "Collector's letter"; else -> "Invoice" }
    }

    /** What speaks for the two papers being one bill, by the row of the table that offered Compare. */
    private fun why(rule: Int, here: FolderBill.Info, there: FolderBill.Info, differs: List<BillJoin.Differ>): String = when (rule) {
        1, 2 -> differs.firstOrNull().let { d -> when (d) {
            BillJoin.Differ.account -> "It has the number of that bill, but another account. Check it before you pay."
            BillJoin.Differ.sum -> "It has the number of that bill, but another amount."
            BillJoin.Differ.day -> "It has the number of that bill, but another day to pay by."
            null -> "It names the number of that bill."
        } }
        BillJoin.COPY -> "From the same sender, for the same amount and the same day to pay by."
        3 -> "The same doctor on the same treatment day. Is this about the same treatment?"
        BillJoin.SETTLES -> "From the same sender, for the same amount."
        BillJoin.TWICE -> "The same amount, paid on the same day, from ${FolderBill.who(there.creditor.ifEmpty { there.payee })} and ${FolderBill.who(here.creditor.ifEmpty { here.payee })}."
        4 -> (BillJoin.sum(here, there)?.takeIf { it.ok } ?: BillJoin.sum(there, here))?.let { s -> if (s.fees == 0L) "From the same sender, for the same amount." else "From the same sender, and it adds up: ${BillJoin.plain(s.open!!)} + ${BillJoin.plain(s.fees)} is ${BillJoin.plain(s.open + s.fees)}." } ?: ""
        else -> "It may follow this bill."
    }.let { if (rule > 2 && BillJoin.Differ.account in differs) "$it $OTHER_ACCOUNT".trim() else it }
    private const val OTHER_ACCOUNT = "The account is another one. Check it before you pay."
    /** What the page says for the question [q]. The doctor and the treatment stay out of it while one of the two papers is [under] the shut lock. */
    fun why(q: Compare, under: Set<Long>): String = if (q.rule != 3 || q.here.mail !in under && q.there.mail !in under) q.why else if (q.accounts) OTHER_ACCOUNT else ""

    /** The person's Done that closed the bill's step [e], the newest, or null. Not paid after all takes it out. */
    fun paidBy(state: FolderState, e: FolderEntry): FolderEntry? = state.paidBy(e)
    /** The word that closed the bill [c], or null when it is open or when papers alone paid it, so that there is no word to take back. */
    fun word(state: FolderState, c: BillCase): FolderEntry? = if (c.open || c.settledByPaper) null else state.bills.firstOrNull { it.first.id == c.id }?.let { paidBy(state, it.first) }

    /** A day as "21 Dec", with the year when it is not this year's. */
    fun short(d: LocalDate, today: LocalDate): String = d.format(if (d.year == today.year) DAY else DAY_YEAR)

    /** "Wednesday 30 December", with the year when it is not this year's. */
    private fun long(d: LocalDate, today: LocalDate) = d.format(if (d.year == today.year) LONG else LONG_YEAR)

    /** Collapses groups that share an exact PDF hash or matching transaction/settled-invoice ID, keeping every paper. Never merges pairs explicitly marked separate. */
    private fun mergeExact(raw: List<BillJoin.Group>): List<BillJoin.Group> {
        if (raw.size < 2) return raw
        val merged = ArrayList<BillJoin.Group>(raw.size)
        val byHash = HashMap<String, MutableList<Int>>()
        val byTxn = HashMap<String, MutableList<Int>>()
        val byNum = HashMap<String, MutableList<Int>>()
        fun index(at: Int, g: BillJoin.Group) {
            for (item in g.all) {
                val i = item.info
                if (i.pdfHash.isNotEmpty()) byHash.getOrPut(i.pdfHash.lowercase()) { ArrayList(2) }.let { if (at !in it) it += at }
                if (i.paper != BillPaper.DEBIT && i.paid.isNotEmpty()) {
                    val txn = BillJoin.key(i.txnId)
                    if (txn.isNotEmpty()) byTxn.getOrPut(txn.lowercase()) { ArrayList(2) }.let { if (at !in it) it += at }
                    if (i.paper in BillPaper.settled) {
                        val num = BillJoin.key(i.number)
                        if (num.isNotEmpty()) byNum.getOrPut("${num.lowercase()}|${i.paid}") { ArrayList(2) }.let { if (at !in it) it += at }
                    }
                }
            }
        }
        fun candidates(g: BillJoin.Group): List<Int> {
            val found = HashSet<Int>()
            for (item in g.all) {
                val i = item.info
                if (i.pdfHash.isNotEmpty()) byHash[i.pdfHash.lowercase()]?.let(found::addAll)
                if (i.paper != BillPaper.DEBIT && i.paid.isNotEmpty()) {
                    val txn = BillJoin.key(i.txnId)
                    if (txn.isNotEmpty()) byTxn[txn.lowercase()]?.let(found::addAll)
                    if (i.paper in BillPaper.settled) {
                        val num = BillJoin.key(i.number)
                        if (num.isNotEmpty()) byNum["${num.lowercase()}|${i.paid}"]?.let(found::addAll)
                    }
                }
            }
            return if (found.size <= 1) found.toList() else found.sorted()
        }
        for (g in raw) {
            val at = candidates(g).firstOrNull { idx ->
                val earlier = merged[idx]
                val refused = g.all.any { p -> p.info.join == BillJoin.NEW && p.info.rule == BillJoin.TWICE && earlier.all.any { it.id == p.info.ask } } ||
                    earlier.all.any { p -> p.info.join == BillJoin.NEW && p.info.rule == BillJoin.TWICE && g.all.any { it.id == p.info.ask } }
                !refused && g.all.any { a -> earlier.all.any { b -> BillJoin.exactDuplicate(a.info, b.info) } }
            }
            if (at == null) {
                val idx = merged.size
                merged += g
                index(idx, g)
            } else {
                val combined = (merged[at].all + g.all).distinctBy { it.id }.sortedWith(compareBy({ it.at }, { it.id }))
                merged[at] = BillJoin.Group(combined)
                index(at, g)
            }
        }
        return merged
    }

    /** "189 euros 90" for the currencies with a word, "48.50 CHF" for the rest. Uses owner share or cash paid when applicable. */
    fun spokenAmount(i: FolderBill.Info): String? {
        val amt = i.payableAmount
        val currency = i.payableCurrency
        if (amt.isEmpty()) return null
        val cur = currency.uppercase()
        val word = WORDS[cur] ?: return listOf(amt, currency).filter(String::isNotEmpty).joinToString(" ")
        val units = amt.substringBeforeLast('.'); val cents = if ('.' in amt) amt.substringAfterLast('.') else ""
        val noun = if (units == "1") word.first else word.second
        return listOf(units, noun, cents.takeIf { it.isNotEmpty() && it.any { c -> c != '0' } }).filterNotNull().joinToString(" ")
    }

    /** Spoken amount from cents and currency code. Blank currency never guesses EUR. */
    fun spokenCents(cents: Long, currency: String): String {
        if (cents < 0) return ""
        val cur = currency.trim().uppercase()
        if (cur.isEmpty()) return "${BillTotals.text(BillTotals.Money("", cents))}, ${BillTotals.NO_COIN}"
        val word = WORDS[cur] ?: return app.caboose.shop.ShopText.money(cents, cur)
        val units = cents / 100
        val rem = cents % 100
        return "$units ${if (units == 1L) word.first else word.second}" + if (rem > 0) " $rem" else ""
    }

    private val WORDS = mapOf(
        "EUR" to ("euro" to "euros"),
        "USD" to ("dollar" to "dollars"),
        "GBP" to ("pound" to "pounds"),
        "INR" to ("rupee" to "rupees"),
    )
    private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val LONG = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    private val LONG_YEAR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
}
