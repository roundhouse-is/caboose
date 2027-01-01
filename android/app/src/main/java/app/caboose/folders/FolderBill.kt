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
     * is the section of Your bills and [how] says how it came, see [BillSections]; both are blank until one is chosen. [check] when the person has
     * to look at the sum, so that no total counts it, and [why] the reason, see [reason]. A bill of an earlier version has the first without the second, see [rechecked].
     */
    @Serializable
    data class Info(val payee: String = "", val amount: String = "", val currency: String = "", val due: String = "", val counted: Boolean = false, val account: String = "", val reference: String = "",
        val section: String = "", val how: String = "", val check: Boolean = false, val why: String = "",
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
        val paid: String = "",
        /** The texts of the payment codes on the paper, and the link of the sender's own domain where it can be paid. Both are shown, never opened or paid by themselves. */
        val codes: List<String> = emptyList(), val link: String = "",
        /** What the person typed because it could not be read: [AMOUNT], [CURRENCY], [DAY]. [noDay] when they said that the bill has no day to pay by. */
        val typed: List<String> = emptyList(), val noDay: Boolean = false,
        /** The person said that it is not paid yet, so it is open however old it is. */
        val owed: Boolean = false,
        /** The person said that the direct debit of the same sum did not pay it, see [BillJoin.collected]. They are asked that once. */
        val apart: Boolean = false,
        /** The accounts of the bills of which the person said that this paper is not one of them, see [BillJoin.toldApart]. */
        val refused: List<String> = emptyList(),
        /** What the paper itself said, where the words of the person about the bill of its mail stand now, see [carry]. */
        val held: Held? = null,
        /** The words of a bill to pay say that there may be nothing to pay: [Bill.CREDIT] or [Bill.COLLECTED], else blank. */
        val noPay: String = "",
        /** The account that the person took where the print and the code of the paper name two, so that the payment card does not ask again. */
        val chosen: String = "",
        /** Who has to pay the paper, as it names them. */
        val billedTo: String = "",
        /** What the person answered to "Did you send this invoice?", see [BillSide]: [BillSide.SENT] or [BillSide.PAYS], blank when nobody asked. */
        val side: String = "",
        /** The model was asked whose bill it is and whether its money was taken, or the person said something of it, see [BillSide]. */
        val looked: Boolean = false,
        /** Kept by a version that keeps every word of the person on the bill. Of an older one nobody knows whether they said that it is not paid after all. */
        val marked: Boolean = false,
        /** Nothing shows that the mail of it went to somebody else, so an answer about another invoice of its issuer is not enough to call it sent, see [BillSide.answered]. */
        val direct: Boolean = false,
        /** The papers of this invoice that the person sent were under the lock as those of a medical bill, or of what may be one, see [BillCases.medical]. */
        val lock: Boolean = false,
        /** What the person answered about this very bill, see [BillVendor]. That there is no day to pay by stands in [noDay]. */
        val told: String = "",
        /** The answer about another bill of the same company that this one has too, see [BillVendor.follow], blank for most. [was] is what the bill said before an answer changed it. */
        val follows: String = "", val was: BillVendor.Was? = null,
        /** The answer about this bill counts for no other one: the person took it back there. */
        val alone: Boolean = false,
        /** It stood beside another one when the person said of that one that it is no bill, so that word does not hide it, see [BillVendor.besides]. */
        val beside: Boolean = false,
        /** The name that the person typed for the bill, blank for most. It is the name that is shown, whatever is read later. The one who owns the account stays [payee], which the check of a payment looks at. */
        val named: String = "",
        /** What the look at the paper said of the money, see [BillSide.Said.money]. */
        val money: String = "",
        /** The step of the bill that this receipt paid a part of, 0 for none. [join] stays [BillJoin.NEW], so that an earlier version shows the bill as open. */
        val part: Long = 0,
        /** The parts of it that the person said they paid. An earlier version asks for the whole sum. */
        val parts: List<Part> = emptyList(),
        /** SHA-256 hex digest of the attached or shared PDF bytes, when known, for exact duplicate detection. */
        val pdfHash: String = "",
        /** Payment or receipt transaction id printed on a paid paper, when distinct from the invoice [number]. */
        val txnId: String = "",
        /** Masked payment method label (e.g. "Google Pay", "Card ··4417", "SEPA debit"). Never holds a full card number. */
        val paymentMethod: String = "",
        /** True when this bill is known or marked to be paid by auto-pay / direct debit. */
        val autoPay: Boolean = false,
        /** True when a direct debit or auto-pay charge failed, bounced, or was declined. Bounces to To pay next. */
        val autoPayFailed: Boolean = false,
        /** Whole bill sum when an insurer/co-pay split or full-pay refund applies; blank on legacy bills (use [wholeBill]). */
        val totalAmount: String = "",
        /** Explicitly stated share the person pays (deductible, excess, Selbstbeteiligung, co-pay, retainer). Never inferred or calculated, and never reused for refunds. */
        val ownerShare: String = "",
        /** Currency code of [ownerShare] as explicitly stated on the source text. */
        val ownerShareCurrency: String = "",
        /** Verbatim sentence from the paper or mail stating [ownerShare] or insurer involvement. */
        val shareQuote: String = "",
        /** Source [FolderMail.id] that states [ownerShare] or insurer involvement (0 when unknown or not stated). */
        val shareSourceMail: Long = 0,
        /** True when a mail or paper indicates an insurer/third-party payer or deductible/excess/co-pay/retainer clause is involved. */
        val insurerInvolved: Boolean = false,
        /** True only when [ownerShare] was explicitly stated and verified against [shareQuote]. */
        val shareStated: Boolean = false,
        /** Name of the insurer involved when printed on the paper or mail, else blank. */
        val insurerName: String = "",
        /** True when the person paid the full bill upfront and expects an insurer refund. Stored separately from partial share fields. */
        val paidFull: Boolean = false,
        /** Full cash amount paid upfront when [paidFull] is true. Never mixed with [ownerShare] or [refundExpected]. */
        val cashPaid: String = "",
        /** Currency code of [cashPaid]. */
        val cashPaidCurrency: String = "",
        /** Expected refund amount from the insurer when explicitly stated. Never reuses [ownerShare]. */
        val refundExpected: String = "",
        /** Currency code of [refundExpected]. */
        val refundCurrency: String = "",
        /** Insurer name expected to issue the refund, else blank. */
        val refundInsurer: String = "",
        /** Verbatim sentence stating the full-payment/refund expectation. */
        val refundQuote: String = "",
        /** Source [FolderMail.id] that states the refund expectation (0 when unknown or not stated). */
        val refundSourceMail: Long = 0,
        /** Refund lifecycle state: blank (none), [REFUND_EXPECTED], [REFUND_UNSTATED], or [REFUND_RECEIVED]. */
        val refundState: String = "",
        /** Where an answered/corrected owner share came from: blank (paper/mail extraction) or [SHARE_PERSON]. */
        val shareSource: String = "",
        /** ISO day when the person marked the insurer refund received, else blank. */
        val refundReceivedDay: String = "") {
        /** Whole bill sum: [totalAmount] when set, else [amount] (keeps legacy bills unchanged). */
        val wholeBill: String get() = totalAmount.ifEmpty { amount }
        /** True when an insurer/clause is involved and no verified owner share sum is stated (and not a paid-full refund case). */
        val unstatedShare: Boolean get() = insurerInvolved && !shareStated && !paidFull && refundState.isEmpty()
        /** True when both whole bill and stated owner share have explicit, differing currencies. */
        val shareCurrencyMismatch: Boolean get() = shareStated && currency.isNotEmpty() && ownerShareCurrency.isNotEmpty() && !currency.equals(ownerShareCurrency, ignoreCase = true)
        /** True for a full-payment-then-refund case, kept separate from partial share. */
        val isRefundCase: Boolean get() = paidFull || refundState.isNotEmpty()
        /** True when a partial-share state is recorded with a non-empty owner share. */
        val isPartialShare: Boolean get() = shareStated && !isRefundCase && ownerShare.isNotEmpty()
        /** True when the insurer pays 100% of the bill (owner share is explicitly 0.00 in matching currency). */
        val isInsurerPaysAll: Boolean get() = isPartialShare && !shareCurrencyMismatch && BillTotals.cents(ownerShare) == 0L
        /** True when the owner pays a positive sum strictly less than the whole bill in matching currency. */
        val isSplitShare: Boolean get() {
            if (!isPartialShare || shareCurrencyMismatch) return false
            val shareCents = BillTotals.cents(ownerShare) ?: return false
            val totalCents = BillTotals.cents(wholeBill) ?: return false
            return shareCents > 0L && shareCents < totalCents
        }
        /** True when the owner explicitly pays the full whole bill amount. */
        val isAllByOwner: Boolean get() {
            if (!isPartialShare || shareCurrencyMismatch) return false
            val shareCents = BillTotals.cents(ownerShare) ?: return false
            val totalCents = BillTotals.cents(wholeBill) ?: return false
            return shareCents == totalCents
        }
        /** Amount that belongs to the owner (owner share for partial share, full cash paid for refund case, else [amount]). */
        val payableAmount: String get() = when {
            isRefundCase -> cashPaid.ifEmpty { amount }
            isPartialShare && !shareCurrencyMismatch -> ownerShare
            else -> amount
        }
        /** Currency of [payableAmount]. */
        val payableCurrency: String get() = when {
            isRefundCase -> cashPaidCurrency.ifEmpty { currency }
            isPartialShare && !shareCurrencyMismatch -> ownerShareCurrency.ifEmpty { currency }
            else -> currency
        }
        /** True when [refundExpected] and [cashPaid] have explicit, differing currencies. */
        val refundCurrencyMismatch: Boolean get() = isRefundCase && refundExpected.isNotEmpty() && cashPaidCurrency.isNotEmpty() && refundCurrency.isNotEmpty() && !cashPaidCurrency.equals(refundCurrency, ignoreCase = true)
        /**
         * Computed insurer rest when [shareStated] is true, both [wholeBill] and [ownerShare] parse as cents,
         * both currencies are non-empty and match, and owner share does not exceed whole bill.
         * Never subtracts across currencies or invents a sum; returns blank otherwise.
         */
        val insurerRest: String get() {
            if (!shareStated || paidFull || refundState.isNotEmpty() || currency.isEmpty() || ownerShareCurrency.isEmpty() || !currency.equals(ownerShareCurrency, ignoreCase = true)) return ""
            val totalCents = BillTotals.cents(wholeBill) ?: return ""
            val shareCents = BillTotals.cents(ownerShare) ?: return ""
            if (shareCents > totalCents) return ""
            return BillJoin.money(totalCents - shareCents)
        }
        /** Returns [shareQuote] only when unlocked, so locked medical bills keep treatment/diagnosis sentences hidden. */
        fun visibleShareQuote(locked: Boolean): String = if (locked) "" else shareQuote
        /** Returns [refundQuote] only when unlocked, so locked medical bills keep treatment/diagnosis sentences hidden. */
        fun visibleRefundQuote(locked: Boolean): String = if (locked) "" else refundQuote
        /** Whom the bill is from, as it is shown. */
        val from: String get() = named.ifEmpty { payee }
        /** All the ways to pay that stand on it, the best first: [ACCOUNT], [CODE], [LINK], and always [PAPER]. */
        val ways: List<String> get() = listOfNotNull(ACCOUNT.takeIf { account.isNotEmpty() }, CODE.takeIf { codes.isNotEmpty() }, LINK.takeIf { link.isNotEmpty() }, PAPER)
        /** What a bill to pay does not say, never guessed: [AMOUNT], [DAY]. */
        val missing: List<String> get() = if (paper in BillPaper.settled) emptyList() else listOfNotNull(AMOUNT.takeIf { amount.isEmpty() }, DAY.takeIf { due.isEmpty() && !noDay })
        /** What the case says of a bill to pay that names no account, blank for any other. */
        val noAccount: String get() = if (account.isNotEmpty() || paper !in setOf("", BillPaper.PAY)) "" else "$NO_ACCOUNT. " + when (ways.first()) {
            CODE -> "It has a code to pay with."
            LINK -> "It is paid at ${runCatching { java.net.URI(link).host }.getOrNull().orEmpty()}."
            else -> "See the paper for how to pay."
        }
    }
    /** A part of a bill: its [amount], the [day] it was paid and when the person said so, in ms. */
    @Serializable
    data class Part(val amount: String, val day: String = "", val at: Long = 0)
    /** What [carry] put something else in place of: the fields that came from the bill of the mail, and what the paper said there. */
    @Serializable
    data class Held(val fields: List<String> = emptyList(), val amount: String = "", val currency: String = "", val due: String = "", val counted: Boolean = false, val check: Boolean = false, val why: String = "", /** The bill of the mail that this was said of. */ val of: Of? = null)
    /** The bill of a mail that something was said of, to find it again among the bills of its papers. [loose] when its sum was typed, missing or doubtful, so another sum says nothing against a paper. */
    @Serializable
    data class Of(val number: String = "", val amount: String = "", val currency: String = "", val loose: Boolean = false)
    fun mark(i: Info) = Of(i.number, i.amount, i.currency, AMOUNT in i.typed || i.check || BillTotals.cents(i.amount) == null)
    const val NO_DAY = "noDay"; const val OWED = "owed"; const val SIDE = "side"
    /** The reason of [Info.why] and [Info.noPay] when a bill may be paid already, see [BillSide.filled]. */
    const val PAID = "paid"
    const val ACCOUNT = "account"; const val CODE = "code"; const val LINK = "link"; const val PAPER = "paper"
    const val AMOUNT = "amount"; const val DAY = "day"
    /** The reasons of [Info.why], besides [Bill.CREDIT], [Bill.COLLECTED], [Bill.SEVERAL] and [ACCOUNT]: two readings with other sums or currencies, a paper with several totals, and one with other sums that the one to pay does not explain, or with something paid before. */
    const val READINGS = "readings"; const val CURRENCY = "currency"; const val TOTALS = "totals"; const val SUMS = "sums"
    /** Refund lifecycle states stored in [Info.refundState], kept separate from partial share fields. */
    const val REFUND_EXPECTED = "expected"; const val REFUND_UNSTATED = "unstated"; const val REFUND_RECEIVED = "received"
    val refundStates = setOf(REFUND_EXPECTED, REFUND_UNSTATED, REFUND_RECEIVED)
    /** Values for [Info.shareSource] and the unstated-share prompt answers. */
    const val SHARE_PERSON = "person"
    const val SHARE_ALL = "all"; const val SHARE_PART = "part"; const val SHARE_NONE = "none"
    const val NO_ACCOUNT = "No account on the paper"
    private val list = kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>())
    /** The codes of a paper as [FolderMail.codes] keeps them. An empty list says that there are none, a blank text that nobody looked. */
    fun keepCodes(l: List<String>): String = Json.encodeToString(list, l.distinct())
    /** The payment codes of the paper or mail [m]: those of its pages, and those that its text writes as a link. */
    fun codes(m: FolderMail): List<String> = ((if (m.codes.isEmpty()) emptyList() else runCatching { Json.decodeFromString(list, m.codes) }.getOrDefault(emptyList())) +
        m.text.split(Regex("\\s+")).filter { it.startsWith("upi://", true) }).distinct().filter { t -> app.caboose.bills.BillCode.read(t)?.misread == false }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    const val DEFAULT_NAME = "New folder"
    /** The name of the folder of all bills, see [FolderWork.bills]. */
    const val YOURS = "Your bills"

    /**
     * The bill on [text], or null when the model said it is no bill. A paper is a bill when the model said so ([said], see [BillPaper]) and
     * the code checked what it gave against the page. A bill to pay needs an amount, and a payee or a day; one whose amount is not on it is
     * kept with the amount [Info.missing]. An account is one way to pay, others are in [Info.ways]. A direct debit, a paid invoice and a receipt need no
     * account either. Without a model's word, only a bill to pay with an account and an amount counts. [codes] are the payment codes on it.
     */
    fun read(text: String, today: LocalDate, said: BillPaper.Read? = null, codes: List<String> = emptyList(), alone: Boolean = false): Bill? {
        val rule = ruled(text, codes, today)
        if (said?.kind == BillPaper.OTHER) return null
        val kind = said?.kind?.takeIf { it in BillPaper.kinds }
        // Without a kind from the model, the bill's own rule still decides: a bill to pay only, with account and amount. A name that it lacks is the model's.
        if (said == null || kind == null) return rule.takeIf { it.kind == Bill.PAY && it.account != null && it.amount != null }?.let(::bank)?.let { b -> if (b.payee != null) b else b.copy(payee = who(said?.payee?.value.orEmpty()).ifEmpty { null }) }
        val (modelAmount, modelCurrency) = BillMail.splitMoney(said.amount.value)
        val currencyModel = said.currency.value.trim().ifEmpty { modelCurrency }
        if (kind != BillPaper.PAY) {
            // A direct debit, a paid invoice and a receipt name no account to pay into.
            // What the model left out is taken from the page only where that says one total, or names the payee as such.
            val sum = if (modelAmount.isEmpty()) total(text) else null
            return Bill(kind = Bill.PAY, payee = who(said.payee.value).ifEmpty { rule.payee }, amount = modelAmount.ifEmpty { sum?.first },
                currency = (sum?.second ?: currencyModel).ifEmpty { coin(text, modelAmount) }.ifEmpty { null }, reference = said.reference.value.ifEmpty { null }, due = said.due.value.ifEmpty { null })
        }
        val sum = if (modelAmount.isEmpty() && rule.amount == null) total(text) else null
        val currency = currencyModel.ifEmpty { rule.currency.orEmpty() }.ifEmpty { sum?.second ?: coin(text, modelAmount) }.ifEmpty { null }
        val account = said.account.value.filterNot(Char::isWhitespace).uppercase().ifEmpty { bank(rule).account }
        val otherDay = said.due.value.isNotEmpty() && said.due.value != rule.due
        val bill = rule.copy(
            marks = rule.marks.copy(due = if (otherDay) Mark.printed else rule.marks.due),
            kind = Bill.PAY,
            payee = who(said.payee.value).ifEmpty { rule.payee },
            account = account,
            amount = modelAmount.ifEmpty { rule.amount ?: sum?.first },
            currency = currency,
            reference = said.reference.value.ifEmpty { rule.reference },
            due = said.due.value.ifEmpty { rule.due },
        )
        // Nothing is made up: a bill without an account or an amount is kept as such, and says so. One without an amount needs a payee and a day or a way to pay.
        // The sum [alone] is enough in Your bills, where the model is asked once more about each bill, see [BillSide].
        val way = bill.account != null || codes.isNotEmpty() || said.link.value.isNotEmpty()
        return bill.takeIf { if (it.amount != null) it.account != null || it.payee != null || it.due != null || alone else it.payee != null && (it.due != null || way) }
    }

    /** The one total that [text] names, with its currency, or null when it names none or several. */
    private fun total(text: String): Pair<String, String>? {
        val cents = BillRead.sums(text).totals.singleOrNull()?.takeIf { it > 0 } ?: return null
        val amount = "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
        return amount to coin(text, amount)
    }
    /** The currency that stands at the sum [amount] in [text], or blank. */
    private fun coin(text: String, amount: String): String {
        val cents = BillTotals.cents(amount) ?: return ""
        return text.lines().flatMap(app.caboose.scan.Amounts::of).firstOrNull { it.currency != null && BillTotals.cents(it.text) == cents }?.currency.orEmpty()
    }

    /** The name in [raw] alone, where a whole address came with it: what stands before the first part with a number in it. A name with a number, such as 1&1, is one all the same. */
    fun who(raw: String): String {
        val l = raw.split(Regex("[\\n|·•,]|\\s{2,}")).map { it.trim() }.filter { it.isNotEmpty() }
        val at = l.drop(1).indexOfFirst { p -> p.any(Char::isDigit) }
        return if (at < 0) raw.trim() else l.take(at + 1).joinToString(", ")
    }

    /** What the rules read on [text]. */
    private fun ruled(text: String, codes: List<String>, today: LocalDate): Bill = BillRead.read(listOf(text), codes.map { app.caboose.bills.Found(1, it) }, today).let { b -> if (codes.isNotEmpty()) b else if (b.amount == null) b.copy(currency = null) else b.copy(amount = BillRead.gross(text) ?: b.amount) }

    /**
     * Why the person has to look at the sum [amount] of the bill on [text] before any money goes, or blank. Two readings that agree are enough. When
     * the [server] read no sum, that of the rules is enough only when the paper explains each other sum on it. It is null for a kept bill, of which
     * nobody knows. With [answered], the reason that the person just answered, only what comes after it counts. The cases are in bills-check.json.
     */
    fun reason(text: String, codes: List<String>, amount: String, currency: String, server: Boolean?, answered: String = ""): String {
        // The rules read a credit note or a direct debit where the model read a bill to pay.
        if (answered.isEmpty()) BillRead.noPay(text).ifEmpty { null }?.let { return it }
        val rule = ruled(text, codes, LocalDate.ofEpochDay(0))
        if (rule.kind == Bill.SEVERAL) return Bill.SEVERAL
        if (answered != ACCOUNT && rule.differs.any { it.field == "account" }) return ACCOUNT
        if (server == false && rule.sums.isNotEmpty()) return READINGS
        val sum = BillTotals.cents(amount) ?: return ""; val ruled = rule.amount?.let(BillTotals::cents); val paper = BillRead.sums(text)
        val coded = codes.mapNotNull { app.caboose.bills.BillCode.read(it)?.amount?.let(BillTotals::cents) }
        // Of several totals with the same words the server may read a larger one than the rules. A smaller one can be a sum before tax.
        if (ruled != null && ruled != sum && (coded.isNotEmpty() || sum !in paper.totals || sum < ruled) || paper.net(sum)) return READINGS
        // A sign such as € or a short form such as Fr. is not a code, so it is no other currency.
        if (ruled != null && currency.length == 3 && currency.all(Char::isLetter) && rule.currency != null && !currency.equals(rule.currency, true)) return CURRENCY
        if (paper.before(sum)) return SUMS
        // Also when both readings agree: of several totals only the largest is sure to be the one with tax.
        if (paper.smaller(sum)) return TOTALS
        if (server != true && rule.differs.any { it.field == "amount" }) return TOTALS
        // A code for the total of the paper is a second reading of it.
        if (server != false || sum in coded && sum in paper.totals) return ""
        return when (paper.open(sum)) { null -> ""; true -> TOTALS; false -> SUMS }
    }

    /** The two accounts between which the person has to choose on the bill on [text]: the one in print and the one in the code. Null when they are the same. */
    fun accounts(text: String, codes: List<String>): Pair<String, String>? = ruled(text, codes, LocalDate.ofEpochDay(0)).differs.firstOrNull { it.field == "account" }?.let { it.print to it.code }

    /**
     * [i] after the person said that it has to be paid, or which [account] is right. What they said is not asked again, and what else is in doubt on
     * [text] is the next question.
     */
    fun answered(i: Info, text: String, codes: List<String>, account: String = ""): Info {
        val why = if (text.isBlank()) "" else reason(text, codes, i.amount, i.currency, server = null, answered = if (account.isEmpty()) i.why.ifEmpty { Bill.CREDIT } else ACCOUNT)
        return i.copy(account = account.ifEmpty { i.account }, chosen = account.ifEmpty { i.chosen }, check = why.isNotEmpty(), why = why, noPay = "")
    }

    /** [i] after the person said that the money is taken by itself: a direct debit on its day. */
    fun taken(i: Info): Info = i.copy(paper = BillPaper.DEBIT, paid = i.due, check = false, why = "", noPay = "", codes = emptyList(), link = "")

    /**
     * True when the server's model called the paper of [i] an invoice, a reminder or another paper about a debt. The rules alone take any paper with
     * an account and a sum for a bill, such as an insurance letter of last year, and that is too little to call it late.
     */
    fun owed(i: Info): Boolean = i.paper.isNotEmpty() || i.kind.isNotEmpty()

    /** The bill of an entry that [FolderPapers.fit] made history of because its day had passed, and that nobody touched since. Null for any other entry. */
    fun turnedAway(e: FolderEntry): Info? = if (e.kind != "event" || e.label.isNotEmpty() || e.source != FolderEntry.MAIL || e.plan.isEmpty() || e.fix.isNotEmpty() || e.confirmed) null
        else runCatching { json.decodeFromString<Info>(e.plan) }.getOrNull()?.takeIf { owed(it) && it.paper != BillPaper.OTHER && (it.payee.isNotEmpty() || it.amount.isNotEmpty()) && runCatching { LocalDate.parse(it.due) }.isSuccess }

    /** True for a bill with a check that was kept without its reason. */
    fun unsaid(i: Info): Boolean = i.check && i.why.isEmpty() || i.held?.let { it.check && it.why.isEmpty() } == true

    /**
     * The bills of [entries] whose check was kept without its reason, by a version that asked about every sum that nothing else on the paper
     * confirms, as they are by the rules of now. Each one loses its check or gets its reason, so it is looked at once. Without its paper there is
     * no reason to show, except what its words said against paying.
     */
    fun rechecked(entries: List<FolderEntry>, mails: List<FolderMail>): List<FolderEntry> {
        val there by lazy { mails.associateBy { it.id } }
        return entries.mapNotNull { e ->
            val i = of(e)?.takeIf(::unsaid) ?: return@mapNotNull null
            val m = there[e.sourceId]?.takeIf { e.source == FolderEntry.MAIL && it.text.isNotBlank() }
            fun why(amount: String, currency: String) = if (m == null) i.noPay else reason(m.text, codes(m), amount, currency, server = null)
            val why = if (i.check && i.why.isEmpty()) why(i.amount, i.currency) else i.why
            val held = i.held?.let { h -> if (h.check && h.why.isEmpty()) why(h.amount, h.currency).let { h.copy(check = it.isNotEmpty(), why = it) } else h }
            e.copy(plan = write(i.copy(check = why.isNotEmpty(), why = why, held = held, noPay = i.noPay.ifEmpty { why.takeIf { it == Bill.CREDIT || it == Bill.COLLECTED }.orEmpty() })))
        }
    }

    /** The account that the rules read on [text] as the one to pay into, or blank. */
    fun account(text: String): String = bank(ruled(text, emptyList(), LocalDate.ofEpochDay(0))).account.orEmpty()

    /** What a UPI code names is no bank account: it stays in the code, which is the way to pay. */
    private fun bank(b: Bill) = if (b.scheme == Bill.UPI) b.copy(account = null) else b

    private fun carryInsurer(i: Info, b: Info): Info {
        val iRefund = i.paidFull || i.refundState.isNotEmpty()
        val bRefund = b.paidFull || b.refundState.isNotEmpty()
        val iHasShare = i.shareStated
        val bHasShare = b.shareStated
        val conflict = (iHasShare && bRefund) || (iRefund && bHasShare)
        val copyShare = !iHasShare && bHasShare && !iRefund
        val copyRefund = !iRefund && bRefund && !iHasShare && (i.paper in BillPaper.settled || i.paidFull || b.paidFull)
        val copyCash = i.cashPaid.isEmpty() && b.cashPaid.isNotEmpty() && !iHasShare && (i.paidFull || copyRefund)
        val copyShareQuote = !copyShare && i.shareQuote.isEmpty() && !iRefund && !copyRefund && !bRefund && b.shareQuote.isNotEmpty()
        val copyTotal = i.totalAmount.isEmpty() && b.totalAmount.isNotEmpty() && !conflict && (copyShare || copyRefund || b.insurerInvolved)
        return i.copy(
            totalAmount = if (copyTotal) b.totalAmount else i.totalAmount,
            insurerInvolved = i.insurerInvolved || (b.insurerInvolved && !conflict && (!bRefund || copyRefund || iRefund)),
            insurerName = i.insurerName.ifEmpty { if (conflict) "" else b.insurerName },
            ownerShare = if (copyShare) b.ownerShare else i.ownerShare,
            ownerShareCurrency = if (copyShare) b.ownerShareCurrency else i.ownerShareCurrency,
            shareQuote = if (copyShare || copyShareQuote) b.shareQuote else i.shareQuote,
            shareSourceMail = if (copyShare || copyShareQuote) b.shareSourceMail else i.shareSourceMail,
            shareStated = i.shareStated || copyShare,
            shareSource = if (copyShare) b.shareSource else i.shareSource,
            paidFull = i.paidFull || (copyRefund && b.paidFull),
            cashPaid = if (copyCash) b.cashPaid else i.cashPaid,
            cashPaidCurrency = if (copyCash) b.cashPaidCurrency else i.cashPaidCurrency,
            refundExpected = if (copyRefund) b.refundExpected else i.refundExpected,
            refundCurrency = if (copyRefund) b.refundCurrency else i.refundCurrency,
            refundInsurer = if (copyRefund) b.refundInsurer else i.refundInsurer,
            refundQuote = if (copyRefund) b.refundQuote else i.refundQuote,
            refundSourceMail = if (copyRefund) b.refundSourceMail else i.refundSourceMail,
            refundState = if (copyRefund) b.refundState else i.refundState,
            refundReceivedDay = if (copyRefund) b.refundReceivedDay else i.refundReceivedDay,
        )
    }

    /**
     * What the person said of the bill [old] of a mail, on [new]: the bill that its paper gave after that. What they typed holds, that there is
     * no day only while the paper names none. Insurer share and refund fields carry across mail-to-paper replacement without mixing states.
     */
    fun carried(new: Info, old: Info): Info {
        val moved = (if (old.how == BillSections.PERSON) new.copy(section = old.section, how = old.how) else new).copy(named = old.named, beside = old.beside).let { if (CURRENCY in old.typed && it.currency.isEmpty()) it.copy(currency = old.currency, typed = it.typed + CURRENCY) else it }
        val withIns = carryInsurer(moved, old)
        if (new.paper in BillPaper.settled) return withIns
        val sum = if (AMOUNT in old.typed) withIns.copy(amount = old.amount, currency = old.currency, check = false, why = "") else withIns
        val day = if (DAY in old.typed) sum.copy(due = old.due, counted = false) else if (old.noDay && old.follows.isEmpty() && sum.due.isEmpty()) sum.copy(noDay = true) else sum
        return day.copy(typed = old.typed, owed = old.owed, apart = old.apart, parts = old.parts).let { if (old.side.isEmpty()) it else it.copy(side = old.side, looked = true) }
    }
    /** [carried] for the paper that has the bill of its mail, see [one], with what it said itself kept for [released]. [alone] is false for any other: nobody knows whether a sum, a day or a word was about it. */
    fun carry(new: Info, old: Info, alone: Boolean, of: Of = mark(old)): Info {
        val i = carried(new, old)
        if (!alone) return new.copy(section = i.section, how = i.how)
        val fields = listOfNotNull(AMOUNT.takeIf { it in i.typed }, DAY.takeIf { it in i.typed }, NO_DAY.takeIf { i.noDay && !new.noDay }, OWED.takeIf { i.owed }, SIDE.takeIf { i.side.isNotEmpty() })
        return i.copy(held = if (fields.isEmpty()) null else Held(fields, new.amount, new.currency, new.due, new.counted, new.check, new.why, of))
    }

    /** What the bill [i] of a paper holds of the words about the bill of its mail, and nothing that was said of [i] itself. */
    fun heldOf(i: Info): Info { val f = i.held?.fields.orEmpty(); return i.copy(typed = i.typed.filter { it in f }, noDay = i.noDay && NO_DAY in f, owed = i.owed && OWED in f, side = if (SIDE in f) i.side else "") }
    /** [i] as its paper said it, when another bill has more of the bill of the mail. What the person said of [i] itself after that stays. */
    fun released(i: Info): Info {
        val h = i.held ?: return i
        var o = i.copy(held = null)
        if (AMOUNT in h.fields) o = o.copy(amount = h.amount, currency = h.currency, check = h.check, why = h.why, typed = o.typed - AMOUNT)
        if (DAY in h.fields || NO_DAY in h.fields) o = o.copy(due = h.due, counted = h.counted, noDay = false, typed = o.typed - DAY)
        if (SIDE in h.fields) o = o.copy(side = "", looked = false)
        return if (OWED in h.fields) o.copy(owed = false) else o
    }
    /** [i] after the person said something of its [fields] themselves. */
    fun own(i: Info, vararg fields: String): Info = i.held?.let { h -> i.copy(held = h.copy(fields = h.fields - fields.toSet()).takeIf { it.fields.isNotEmpty() }) } ?: i

    /** The same words on both, or on one of them only. */
    private fun fits(a: String, b: String) = a.isEmpty() || b.isEmpty() || a.equals(b, true)
    /** True for two papers of one mail that are one bill, such as an invoice twice or with its payment slip: the same sum, and nothing that one says against the other. */
    fun twins(a: Info, b: Info): Boolean = BillTotals.cents(a.amount) != null && BillTotals.cents(a.amount) == BillTotals.cents(b.amount) && a.kind == b.kind && a.paper == b.paper && a.noPay == b.noPay &&
        fits(a.currency, b.currency) && fits(BillJoin.key(a.number), BillJoin.key(b.number)) && fits(BillJoin.key(a.reference), BillJoin.key(b.reference)) && fits(a.due, b.due) && fits(a.account, b.account) && fits(a.treated, b.treated) && fits(a.doctor, b.doctor) &&
        (BillJoin.sender(a, b) || a.payee.isEmpty() || b.payee.isEmpty())
    /** [i] with what only its twin [b] says. A sum that one of them is sure of needs no look. */
    fun filled(i: Info, b: Info): Info = carryInsurer(
        i.copy(payee = i.payee.ifEmpty { b.payee }, named = i.named.ifEmpty { b.named }, currency = i.currency.ifEmpty { b.currency }, number = i.number.ifEmpty { b.number }, reference = i.reference.ifEmpty { b.reference }, account = i.account.ifEmpty { b.account },
            due = i.due.ifEmpty { b.due }, counted = if (i.due.isEmpty()) b.counted else i.counted, noDay = i.noDay && b.due.isEmpty(), check = i.check && b.check, why = if (b.check) i.why else "", doctor = i.doctor.ifEmpty { b.doctor }, treated = i.treated.ifEmpty { b.treated },
            codes = (i.codes + b.codes).distinct(), link = i.link.ifEmpty { b.link }, parts = i.parts.ifEmpty { b.parts }, pdfHash = i.pdfHash.ifEmpty { b.pdfHash }, txnId = i.txnId.ifEmpty { b.txnId }, paymentMethod = i.paymentMethod.ifEmpty { b.paymentMethod }, autoPay = i.autoPay || b.autoPay, autoPayFailed = i.autoPayFailed || b.autoPayFailed,
            held = i.held?.let { h -> if (h.due.isEmpty()) h.copy(due = b.due, counted = b.counted) else h }),
        b,
    )
    /**
     * The place in [bills], all that came with one mail, of the one that is the bill [of] of that mail: the only one with its number, else the only
     * one with its sum. Null when none or several fit, and when they add up to its sum: then the mail was about all of them. With [paid] a
     * single bill of another sum is not taken for it either, nor one that the person said is not paid. Papers of one number are one bill, and the last of them stands for it.
     */
    fun one(of: Of, bills: List<Info>, paid: Boolean): Int? {
        val l = bills.map(::released); val sum = BillTotals.cents(of.amount)
        fun coin(i: Info) = fits(i.currency, of.currency)
        val groups = l.indices.filter { l[it].paper !in BillPaper.settled }.ifEmpty { l.indices.toList() }.groupBy { BillJoin.key(l[it].number).ifEmpty { " $it" } }.values
        if (groups.size > 1 && sum != null && groups.all { coin(l[it.last()]) } && groups.map { BillTotals.cents(l[it.last()].amount) }.let { s -> null !in s && s.sumOf { it!! } == sum }) return null
        val number = BillJoin.key(of.number); val free = if (paid) groups.filter { g -> g.none { l[it].owed } } else groups.toList()
        val fit = free.filter { g -> number.isNotEmpty() && BillJoin.key(l[g.last()].number) == number }
            .ifEmpty { free.filter { g -> sum != null && g.any { BillTotals.cents(l[it].amount) == sum && coin(l[it]) } } }
        return (if (fit.isEmpty() && (of.loose || !paid)) free.singleOrNull() else fit.singleOrNull())?.last()
    }

    /** False for two bills of one mail that ask for different things on the same day: other numbers, or other sums as their papers say them. */
    fun sameBill(a: FolderEntry, b: FolderEntry): Boolean {
        val x = of(a)?.let(::released) ?: return true; val y = of(b)?.let(::released) ?: return true
        val n = BillJoin.key(x.number); val m = BillJoin.key(y.number)
        return if (n.isNotEmpty() && m.isNotEmpty()) n == m else x.amount == y.amount
    }

    /** [e] as it is when the steps have the numbers in [to]. A bill whose case did not come along is matched again. */
    fun renumbered(e: FolderEntry, to: Map<Long, Long>): FolderEntry {
        val i = of(e)?.takeIf { l -> named(l).any { it != 0L } } ?: return e
        val new = named(i).map { if (it == 0L) 0L else to[it] }
        return e.copy(plan = write(if (null in new) unmatched(i) else i.copy(into = new[0]!!, ask = new[1]!!, part = new[2]!!)))
    }
    /** The other bills that [i] names. */
    private fun named(i: Info) = listOf(i.into, i.ask, i.part)
    /** After two folders became one: what names a bill that another one took the place of names the one that stays. */
    fun toTwins(l: List<FolderEntry>): List<FolderEntry> {
        val byId = l.associateBy { it.id }
        val to = l.filter { it.replacedBy != null && of(it) != null }.mapNotNull { e ->
            var at = e; val seen = hashSetOf(e.id)
            while (true) at = at.replacedBy?.takeIf(seen::add)?.let(byId::get)?.takeIf { of(it) != null } ?: break
            (e.id to at.id).takeIf { at.id != e.id }
        }.toMap()
        if (to.isEmpty()) return l
        return l.map { e ->
            val p = BillMail.paidOf(e); val i = if (p == null) of(e) else null
            when {
                p != null && (p.step in to || p.asks.any { it in to }) -> e.copy(plan = BillMail.writePaid(p.copy(step = to[p.step] ?: p.step, asks = p.asks.map { to[it] ?: it }.distinct())))
                i != null && named(i).any { it in to } -> { val new = named(i).map { to[it] ?: it }
                    e.copy(plan = write(if (e.id in new) unmatched(i) else i.copy(into = new[0], ask = new[1], part = new[2]))) }
                else -> e
            }
        }
    }
    internal fun unmatched(i: Info) = i.copy(join = "", into = 0, ask = 0, rule = 0, part = 0)

    /**
     * The [entries] of one folder from a backup of before the links between bills went along: one that names something else than a bill of the
     * same payee or number is matched again, also when only the payee fits though a number decided, as with a bill of every month, and a word that a bill is paid names no mail that is another one.
     */
    fun mended(entries: List<FolderEntry>, mails: List<FolderMail>): List<FolderEntry> {
        val bills = entries.filter { !it.gone }.mapNotNull { e -> of(e)?.let { e.id to it } }.toMap(); val there = mails.associateBy { it.id }
        fun fits(i: Info, head: Info) = i.rule !in 1..2 && BillJoin.sender(i, head) || BillJoin.key(head.number).let { n -> n.isNotEmpty() && (n == BillJoin.key(i.number) || n == BillJoin.key(i.names)) }
        return entries.map { e ->
            val i = of(e)?.takeIf { l -> named(l).any { it != 0L } }; val p = if (i == null) BillMail.paidOf(e) else null
            when {
                i != null -> if (named(i).all { n -> n == 0L || n != e.id && bills[n]?.let { fits(i, it) } == true }) e else e.copy(plan = write(unmatched(i)))
                p != null && p.mail != 0L && there[p.mail]?.let { m -> p.who.isEmpty() || BillMail.cleanWho(m.senderName) == p.who } != true -> e.copy(plan = BillMail.writePaid(p.copy(mail = 0)))
                else -> e
            }
        }
    }

    /** [i] as it is kept on its step. */
    fun write(i: Info): String = json.encodeToString(Info.serializer(), i)

    /** What the plan of [e] holds of a bill, whatever [e] is. */
    fun kept(e: FolderEntry): Info? = if (e.plan.isEmpty()) null else runCatching { json.decodeFromString<Info>(e.plan) }.getOrNull()
    /** The bill of a step that this reading made, or null for any other entry. */
    fun of(e: FolderEntry): Info? = if (e.kind != "step" || e.label != PAY) null else kept(e)?.takeIf { it.paper != BillPaper.OTHER }

    private fun sourceMailId(paper: FolderMail, quote: String, mails: List<FolderMail>): Long {
        if (quote.isEmpty()) return 0L
        if (FolderCheck.find(paper.text, quote) != null) return paper.id
        if (mails.isNotEmpty()) {
            val related = mails.filter { it.id != paper.id && (it.part == paper.id || (paper.part != 0L && it.id == paper.part)) }
            return related.firstOrNull { FolderCheck.find(it.text, quote) != null }?.id ?: 0L
        }
        return if (paper.part != 0L) paper.part else paper.id
    }

    /**
     * What the folder keeps of [paper]: the bill's own step and account take the place of what the model read for them, since they were
     * checked by rule. Everything else the model read stays. [link] is where the mail of the paper said that it is paid.
     * [mails] allows attributing insurer share/refund quotes that came from a covering mail or attached paper.
     */
    fun merge(paper: FolderMail, model: List<FolderEntry>, bill: Bill?, saidPaper: BillPaper.Read? = null, link: String = "", pdfHash: String = "", mails: List<FolderMail> = emptyList()): List<FolderEntry> {
        if (bill == null) return model.filterNot { it.kind == BillJoin.KIND || it.kind == BillPaper.KIND }
        val lines = paper.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val due = bill.due?.let(LocalDate::parse)
        val visit = BillVisit.of(model, paper.id); val said = BillJoin.read(model, paper.id); val subs = BillSubs.read(model, paper.id, paper.sender)
        val why = if (saidPaper?.kind in BillPaper.settled) "" else if (saidPaper?.doubted == true) PAID else reason(paper.text, codes(paper), bill.amount.orEmpty(), bill.currency.orEmpty(), server = saidPaper != null && BillMail.splitMoney(saidPaper.amount.value).first.isNotEmpty())
        val refundFlow = saidPaper != null && !saidPaper.doubted && (saidPaper.paidFull || (saidPaper.kind in BillPaper.settled && saidPaper.refundState.isNotEmpty()))
        val isInsurerCase = saidPaper?.let { it.insurerInvolved || it.shareStated || refundFlow } == true
        val totalSplit = BillPaper.normalizeMoney(saidPaper?.totalAmount?.value.orEmpty())
        val totalAmt = totalSplit.ifEmpty { if (isInsurerCase) bill.amount.orEmpty() else "" }
        val shareOk = saidPaper != null && saidPaper.shareStated && !refundFlow
        val shareAmount = if (shareOk) BillPaper.normalizeMoney(saidPaper!!.ownerShare.value) else ""
        val shareStated = shareOk && shareAmount.isNotEmpty()
        val shareCur = if (shareStated) saidPaper!!.shareCurrency.value.trim().uppercase() else ""
        val shareQuoteStr = if (shareStated || (saidPaper?.insurerInvolved == true && !refundFlow)) saidPaper!!.shareQuote else ""
        val shareSrc = sourceMailId(paper, shareQuoteStr, mails)
        val cashAmount = if (refundFlow) BillPaper.normalizeMoney(saidPaper!!.cashPaid.value).ifEmpty {
            if (saidPaper.kind in setOf(BillPaper.RECEIPT, BillPaper.PAID)) bill.amount.orEmpty() else ""
        } else ""
        val cashCur = if (refundFlow) {
            if (saidPaper!!.cashPaid.value.isNotEmpty()) saidPaper.cashPaidCurrency.value.trim().uppercase()
            else if (cashAmount.isNotEmpty()) bill.currency.orEmpty().trim().uppercase()
            else ""
        } else ""
        val refundAmt = if (refundFlow) BillPaper.normalizeMoney(saidPaper!!.refundExpected.value) else ""
        val refundCur = if (refundFlow && refundAmt.isNotEmpty()) saidPaper!!.refundCurrency.value.trim().uppercase() else ""
        val refundQuoteStr = if (refundFlow) saidPaper!!.refundQuote else ""
        val refundSrc = sourceMailId(paper, refundQuoteStr, mails)
        val info = Info(bill.payee.orEmpty(), bill.amount.orEmpty(), bill.currency.orEmpty(), bill.due.orEmpty(), bill.marks.due == Mark.counted, bill.account.orEmpty(), bill.reference.orEmpty(), check = why.isNotEmpty(), why = why,
            noPay = if (saidPaper?.kind in BillPaper.settled) "" else if (saidPaper?.doubted == true) PAID else BillRead.noPay(paper.text),
            doctor = visit?.doctor.orEmpty(), treated = visit?.day.orEmpty(),
            kind = if (saidPaper?.doubted == true) "" else said.kind, word = said.word, number = said.number, names = said.names, collector = said.collector, lines = said.lines, sub = subs,
            billedTo = who(saidPaper?.billedTo?.value.orEmpty()), marked = true,
            paper = saidPaper?.kind.orEmpty(), paperWord = saidPaper?.word.orEmpty(),
            paid = saidPaper?.takeIf { it.kind in BillPaper.settled }?.day.orEmpty(),
            codes = if (saidPaper?.kind in BillPaper.settled) emptyList() else codes(paper), link = if (saidPaper?.kind in BillPaper.settled) "" else BillSubs.url(saidPaper?.link?.value.orEmpty(), paper.sender).ifEmpty { link }, pdfHash = pdfHash,
            txnId = if (saidPaper?.kind in setOf(BillPaper.RECEIPT, BillPaper.PAID)) BillPaper.extractTxnId(paper.text) else "",
            paymentMethod = BillCategories.extractMethod(paper.text),
            autoPay = saidPaper?.kind == BillPaper.DEBIT,
            autoPayFailed = BillCategories.isFailedDebit(paper.text),
            totalAmount = totalAmt,
            ownerShare = if (shareStated) shareAmount else "",
            ownerShareCurrency = shareCur,
            shareQuote = shareQuoteStr,
            shareSourceMail = shareSrc,
            insurerInvolved = isInsurerCase,
            shareStated = shareStated,
            insurerName = saidPaper?.insurerName?.value.orEmpty().let(::who),
            paidFull = refundFlow && saidPaper!!.paidFull,
            cashPaid = cashAmount,
            cashPaidCurrency = cashCur,
            refundExpected = refundAmt,
            refundCurrency = refundCur,
            refundInsurer = if (refundFlow) who(saidPaper!!.refundInsurer.value) else "",
            refundQuote = refundQuoteStr,
            refundSourceMail = refundSrc,
            refundState = if (refundFlow) saidPaper!!.refundState else "")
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
    fun pay(i: Info): String = when {
        i.isRefundCase -> listOfNotNull("Paid", i.from.ifEmpty { null }?.let { "$it," }, sum(i)).joinToString(" ")
        i.isInsurerPaysAll -> listOfNotNull(i.from.ifEmpty { null }?.let { "$it," }, "insurer pays ${BillTotals.shown(i.wholeBill, i.currency)}").joinToString(" ")
        i.unstatedShare -> listOfNotNull("Check who pays", i.from.ifEmpty { null }).joinToString(" ")
        i.paper == BillPaper.DEBIT -> listOfNotNull("Collected", i.from.ifEmpty { null }?.let { "$it," }, sum(i)).joinToString(" ")
        i.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) -> listOfNotNull("Paid", i.from.ifEmpty { null }?.let { "$it," }, sum(i)).joinToString(" ")
        else -> listOfNotNull("Pay", i.from.ifEmpty { null }?.let { "$it," }, sum(i) ?: "the bill").joinToString(" ")
    }

    /** "84.20 EUR", or null when the paper gives no sum. Uses owner share when a partial share is stated. */
    fun sum(i: Info) = i.payableAmount.ifEmpty { null }?.let { listOf(it, i.payableCurrency).filter(String::isNotEmpty).joinToString(" ") }

    /** The line that names the pay-by day, else the one that says how many days, else the one with the amount. */
    private fun quote(lines: List<String>, due: LocalDate?, amount: String?): String =
        due?.let { d -> lines.firstOrNull { l -> app.caboose.bills.BillCheck.dates(l).contains(d) && PAYING.containsMatchIn(l) } ?: lines.lastOrNull { l -> app.caboose.bills.BillCheck.dates(l).contains(d) } }
            ?: lines.firstOrNull { DAYS.containsMatchIn(it) }
            ?: amount?.let { a -> lines.firstOrNull { app.caboose.scan.Amounts.of(it).any { m -> m.text == a } } }
            ?: lines.first()

    /** True when the folder reads a mailbox: one is turned on for it, or a mail is in it. A folder of papers only has no mail to look for. */
    fun readsMail(f: Folder, mails: List<FolderMail>): Boolean = f.boxIds().isNotEmpty() || mails.any { !it.isPaper }

    /** The newest bill of the folder whose step is not taken out. */
    fun newest(state: FolderState): Pair<FolderEntry, Info>? = state.bills.lastOrNull()?.let { (e, i) ->
        // A receipt of a part is about its bill, with what is left of it.
        state.groups.firstOrNull { g -> g.rest != null && g.all.any { it.id == e.id } }?.let { g -> state.bills.first { it.first.id == g.newest.id }.first to g.owed } ?: (e to i)
    }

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
        val head = (i.from.ifEmpty { null }?.let { "A bill from $it" } ?: "A bill") + (sum(i)?.let { ", $it" } ?: "")
        if (BillSide.asks(i)) return "$head. It is not known whether you sent it."
        if (state.askedBills.any { it.id == e.id }) return "$head. It is not known whether it is paid."
        val open = state.stepCards.any { it.id == e.id }
        val due = i.due.ifEmpty { null }?.let(LocalDate::parse)
        val paid = i.paid.ifEmpty { null }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return when {
            i.paper == BillPaper.DEBIT -> "$head, " + (paid?.let { d ->
                if (d < today) "collected ${BillCases.short(d, today)}, not checked." else "collected on ${BillCases.short(d, today)}."
            } ?: "collected.")
            i.paper in setOf(BillPaper.RECEIPT, BillPaper.PAID) -> "$head, " + (paid?.let { "paid ${BillCases.short(it, today)}, by mail." } ?: "paid, by mail.")
            !open -> "$head, paid" + if (state.paidBy(e) == null) "." else ", you said."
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
