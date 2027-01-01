package app.caboose.folders

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a paper is, as the server's model says it (docs/design/bills-folder.md, "What a paper is"): a bill to pay, a direct debit, a paid
 * invoice, a receipt, or not a bill, with each field and the sentence it stands in. It reads the entries of kind [BillJoin.KIND], as
 * [BillJoin] does, each taking its own labels. Code keeps only what stands on the page: the amount among its amounts, the day among its
 * days, the account among its checked accounts, and every other value in its quote. No word list decides what a paper is. The cases are
 * under `papers` in bills.json, which both apps are held to. Pure.
 */
object BillPaper {
    const val KIND = BillJoin.KIND
    /** A bill that has to be paid. The same word as the model's label. */
    const val PAY = "invoice"
    const val DEBIT = BillJoin.DEBIT
    const val PAID = BillJoin.PAID
    const val RECEIPT = BillJoin.RECEIPT
    const val OTHER = "not_bill"

    /** The kinds of paper, as the model labels them. */
    val kinds = setOf(PAY, DEBIT, PAID, RECEIPT, OTHER)

    /** A paper that settles its case by itself: the money is taken or was already paid. */
    val settled = setOf(DEBIT, PAID, RECEIPT)

    /** The base fields that a paper may give, besides its kind. */
    private val BASE_FIELDS = setOf("payee", "billed_to", "amount", "currency", "due", "paid_day", "account", "number", "reference", "pay_url")
    /** Insurer share, involvement and full-pay-then-refund fields extracted as keys on a bill entry. */
    val INSURER_FIELDS = setOf(
        "total_amount", "owner_share", "share_currency", "share_quote", "insurer_involved", "insurer_name",
        "paid_full", "cash_paid", "cash_paid_currency", "refund_expected", "refund_currency", "refund_insurer", "refund_quote", "refund_state",
    )
    /** The fields that a paper may give, besides its kind. */
    val FIELDS = BASE_FIELDS + INSURER_FIELDS

    /** One value with the sentence it stands in. Blank when the model gave none. */
    data class Field(val value: String = "", val quote: String = "")

    /**
     * What the model said of one paper. [kind] is one of [kinds], blank when it said nothing, and [word] is the paper's own word for it.
     * [payee] is who the money goes to or who was paid, [amount] what is owed or was paid, [due] the day to pay by or the day the money is
     * taken, [paid] the day it was paid, and [account] the account to pay into.
     */
    data class Read(
        val kind: String = "", val word: String = "", val payee: Field = Field(), val amount: Field = Field(), val currency: Field = Field(),
        val due: Field = Field(), val paid: Field = Field(), val account: Field = Field(), val number: Field = Field(), val reference: Field = Field(),
        /** Where the paper says that it can be paid. Used only when it is on the sender's own domain, see [BillSubs.url]. */
        val link: Field = Field(),
        /** Who has to pay the paper, as it names them. */
        val billedTo: Field = Field(),
        /** The model called it paid, and the paper speaks against that, see [BillUnpaid]. So it is one to pay, and the person is asked. */
        val doubted: Boolean = false,
        /** Whole bill sum when extracted separately from [amount]. */
        val totalAmount: Field = Field(),
        /** Explicitly stated owner share (deductible, excess, Selbstbeteiligung, co-pay, retainer) and its verbatim quote. Never reused for refunds. */
        val ownerShare: Field = Field(),
        /** Explicit currency of [ownerShare] as printed in [ownerShare]'s quote. */
        val shareCurrency: Field = Field(),
        /** Verbatim sentence establishing insurer involvement or owner share (blank on refund-only papers). */
        val shareQuote: String = "",
        /** True when the paper or mail indicates an insurer or third-party payer or clause is involved. */
        val insurerInvolved: Boolean = false,
        /** Insurer company name when printed. */
        val insurerName: Field = Field(),
        /** True only when [ownerShare] was explicitly stated and verified against its quote. */
        val shareStated: Boolean = false,
        /** True when the text explicitly states the person paid the full bill upfront and expects a refund. */
        val paidFull: Boolean = false,
        /** Full cash amount paid upfront when [paidFull] is true. */
        val cashPaid: Field = Field(),
        /** Explicit currency of [cashPaid]. */
        val cashPaidCurrency: Field = Field(),
        /** Expected refund amount from the insurer when explicitly stated. Never reused as [ownerShare]. */
        val refundExpected: Field = Field(),
        /** Explicit currency of [refundExpected]. */
        val refundCurrency: Field = Field(),
        /** Insurer name expected to pay the refund. */
        val refundInsurer: Field = Field(),
        /** Verbatim sentence establishing the paid-full or refund expectation. */
        val refundQuote: String = "",
        /** Refund state: blank, [FolderBill.REFUND_EXPECTED], [FolderBill.REFUND_UNSTATED], or [FolderBill.REFUND_RECEIVED]. */
        val refundState: String = "",
    ) {
        /** The day the paper gives for what it is: taken for a direct debit, paid for a receipt or a paid invoice, else the pay-by day. */
        val day: String get() = when (kind) {
            DEBIT -> paid.value.ifEmpty { due.value }
            RECEIPT, PAID -> paid.value.ifEmpty { due.value }
            else -> due.value
        }
    }

    /**
     * Shared static wording for insurer involvement, explicit owner share (deductible, excess, Selbstbeteiligung, co-pay, retainer),
     * and separate full-payment-then-refund extraction. Appended after [BillSubs.READING] in [FolderRead.entries] so the earlier
     * prompt prefix stays byte-stable. Keep byte-for-byte identical with iOS `BillPaper.insurerReading`.
     */
    const val INSURER_READING = "When an insurer or third-party payer is involved, or the paper or mail mentions a deductible, excess, Selbstbeteiligung, co-pay or retainer, also give these keys on the bill entry when printed: " +
        "total_amount (the whole bill sum with tax, like 1840.00 EUR), " +
        "insurer_involved (true when an insurer or third-party payer is mentioned or a deductible, excess, Selbstbeteiligung, co-pay or retainer clause applies), " +
        "insurer_name (the insurer company name alone, without an address), " +
        "owner_share and share_currency (the person's own fixed amount to pay, like 150.00 EUR, ONLY when a sentence explicitly states that exact amount; never give a percentage, never calculate or guess a share, and never convert currency; leave out when no exact sum is stated), " +
        "share_quote (that exact whole sentence stating the insurer involvement or owner share, copied sign by sign). " +
        "When the person paid the full bill upfront and expects a refund from an insurer, keep refund facts separate and never put them in owner_share: " +
        "paid_full (true when the text explicitly states the bill was paid in full upfront), " +
        "cash_paid and cash_paid_currency (the full cash amount paid upfront, like 420.00 EUR), " +
        "refund_expected and refund_currency (the exact refund amount expected from the insurer, like 336.00 EUR, ONLY when explicitly stated; never calculate from a percentage), " +
        "refund_insurer (the insurer name expected to pay the refund), " +
        "refund_quote (that exact whole sentence stating the full payment or expected refund, copied sign by sign), " +
        "refund_state (expected when an exact refund sum is stated, unstated when a refund is expected with no stated sum, or received when the refund arrived)."

    /**
     * Appended statically after [BillJoin.READING], so the prompt prefix stays byte-stable. The fields are keys of the one entry of the paper,
     * which is how models answer: asked for an entry of its own for each field, they gave the keys all the same.
     */
    const val READING = "The entry that says what the paper is has the fields of the paper as keys of its own, beside value: " +
        "payee (the name of the company or person that wrote the bill and gets the money, or was paid, the name alone without an address), billed_to (the name of the company or person that has to pay it, the name alone), " +
        "amount and currency (what is owed or what was paid, with tax, like 189.90 EUR), due (the day it has to be paid, as YYYY-MM-DD), paid_day (the day it was paid, or for a debit the day the money is taken, as YYYY-MM-DD), " +
        "account (the bank account the money is paid into, never a card), number (the invoice number of the paper, or of the bill it asks for again or that was paid, never a customer, contract or account number), reference (what a transfer has to state), " +
        "pay_url (the web address where this bill can be paid, when it is printed). Copy every value from the paper. Never work out a day or an amount, and give nothing that the paper does not say."

    /**
     * The number in [mails] of the paper that the entry [o] is about, which the model gave for the one with the number [n]: a mail and its papers
     * are read as one, and what is said for the mail belongs to the paper of it on which more of the fields stand.
     */
    fun home(o: JsonObject, n: Int, mails: List<FolderMail>, sent: java.time.LocalDate): Int {
        val m = mails[n]; if (m.isPaper || mails.none { it.part == m.id }) return n
        fun stand(x: FolderMail) = (BASE_FIELDS - "currency" + "value").count { k -> (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { where(if (k == "value") PAY else k, it, x.text, sent) } != null }
        return mails.indices.filter { mails[it].part == m.id }.maxBy { stand(mails[it]) }.takeIf { stand(mails[it]) > stand(m) } ?: n
    }

    /** The words of the paper or mail [m] and of the [mails] that it belongs with: an invoice and the mail that brought it are read as one. */
    fun together(m: FolderMail, mails: List<FolderMail>): String = (listOf(m) + mails.filter { it.id != m.id && (it.part == m.id || m.part != 0L && it.id == m.part) }).joinToString("\n") { it.text }

    /**
     * The entry [o] of a paper as the checks take it, and after it its [fields]. The word of the paper often stands beside the sentence that was
     * quoted, so the line that has it is the quote then; a sentence that stands nowhere in [from], the paper [together] with its mail, says nothing.
     * The word of a bill may be in the language of the mail and stand nowhere: it is left out, and the paper is an open one until [BillSide]
     * looked at its money. A paper that was paid on a day after it came, [sent], is one whose money is still to be taken.
     */
    fun entries(o: JsonObject, text: String, sent: java.time.LocalDate, from: String = text): List<JsonObject> {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val said = s("label").lowercase().let { if (it == FolderBill.PAY) PAY else it }
        if (said !in kinds && said !in BillJoin.WHAT) return listOf(o) + fields(o, text, sent, from, said)
        val later = said == PAID && FolderCheck.date(s("paid_day").take(10))?.isAfter(sent) == true && where("paid_day", s("paid_day").take(10), text, sent) != null
        val stands = FolderCheck.find(s("quote"), s("value")) != null || s("quote").contains(s("value"), true)
        val line = if (s("value").isEmpty() || FolderCheck.find(from, s("quote")) == null || stands && FolderCheck.find(text, s("quote")) != null) null else where(said, s("value"), text, sent)
        if (line == null && !stands && !later && said in kinds && said != OTHER && s("quote").isNotEmpty()) {
            val here = if (FolderCheck.find(text, s("quote")) != null) s("quote") else if (FolderCheck.find(from, s("quote")) == null) null else listOf("number", "amount").firstNotNullOfOrNull { k -> s(k).ifEmpty { null }?.let { where(k, it, text, sent) } }
            if (here != null) return listOf(JsonObject(o + mapOf("label" to JsonPrimitive(PAY), "value" to JsonPrimitive(""), "quote" to JsonPrimitive(here)))) + fields(o, text, sent, from, PAY)
        }
        val effectiveKind = if (later) DEBIT else said
        return listOf(JsonObject(o + ("label" to JsonPrimitive(effectiveKind)) + (line?.let { mapOf("quote" to JsonPrimitive(it)) } ?: emptyMap()))) + fields(o, text, sent, from, effectiveKind)
    }

    /**
     * The fields that stand as keys on the entry [o] of a paper, each as an entry of its own with the line of [text] it stands in, for the same
     * checks as any other entry. One that stands nowhere on the page is left out. Insurer share and refund fields verify against [from]
     * (the paper together with its mail) and preserve their exact verbatim quote.
     */
    private fun fields(o: JsonObject, text: String, sent: java.time.LocalDate, from: String, effectiveKind: String = ""): List<JsonObject> {
        val label = (o["label"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
        if (label in FIELDS || label in BillJoin.AMOUNTS || label == "earlier") return emptyList()
        val mail = o["mail"] ?: return emptyList()
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        fun emit(k: String, v: String, q: String) = JsonObject(mapOf("mail" to mail, "kind" to JsonPrimitive(KIND), "label" to JsonPrimitive(k), "value" to JsonPrimitive(v), "quote" to JsonPrimitive(q)))
        val base = (BASE_FIELDS - "currency").mapNotNull { k ->
            val v = s(k).ifEmpty { return@mapNotNull null }
            emit(k, v, where(k, v, text, sent) ?: return@mapNotNull null)
        }
        val rawShareQuote = s("share_quote")
        val rawRefundQuote = s("refund_quote")
        val shareQuote = rawShareQuote.takeIf { it.isNotEmpty() && it.length <= QUOTE && FolderCheck.find(from, it) != null }.orEmpty()
        val refundQuote = rawRefundQuote.takeIf { it.isNotEmpty() && it.length <= QUOTE && FolderCheck.find(from, it) != null }.orEmpty()
        val mainQuote = s("quote").takeIf { it.isNotEmpty() && it.length <= QUOTE && FolderCheck.find(from, it) != null }.orEmpty()
        val extra = ArrayList<JsonObject>()
        s("total_amount").ifEmpty { null }?.let { v ->
            val q = mainQuote.takeIf { it.isNotEmpty() && verifyMoneyInQuote(v, it) } ?: where("total_amount", v, text, sent) ?: where("total_amount", v, from, sent)
            if (q != null) extra += emit("total_amount", v, q)
        }
        s("insurer_involved").lowercase().takeIf { it in BOOLS }?.let { rawBool ->
            val q = when {
                shareQuote.isNotEmpty() -> shareQuote
                refundQuote.isNotEmpty() -> refundQuote
                rawShareQuote.isEmpty() && rawRefundQuote.isEmpty() -> mainQuote
                else -> ""
            }
            if (q.isNotEmpty()) extra += emit("insurer_involved", if (rawBool in TRUES) "true" else "false", q)
        }
        s("insurer_name").ifEmpty { null }?.let { v ->
            val q = listOf(shareQuote, mainQuote, refundQuote).firstOrNull { it.isNotEmpty() && whole(v, it) } ?: where("insurer_name", v, from, sent)
            if (q != null) extra += emit("insurer_name", v, q)
        }
        s("owner_share").ifEmpty { null }?.let { v ->
            val hint = s("share_currency")
            if (shareQuote.isNotEmpty() && verifyMoneyInQuote(v, shareQuote, allowZero = true, currencyHint = hint)) {
                val cur = currencyOfField(v, hint, shareQuote)
                val stored = if (cur.isNotEmpty() && currencyFrom(v).isEmpty()) "$v $cur" else v
                extra += emit("owner_share", stored, shareQuote)
                if (cur.isNotEmpty()) extra += emit("share_currency", cur, shareQuote)
            }
        }
        val paidFull = s("paid_full").lowercase() in TRUES && refundQuote.isNotEmpty()
        val allowRefund = paidFull || effectiveKind in settled
        if (paidFull) extra += emit("paid_full", "true", refundQuote)
        if (allowRefund) {
            s("cash_paid").ifEmpty { null }?.let { v ->
                val hint = s("cash_paid_currency")
                val q = listOf(refundQuote, if (paidFull) mainQuote else "").firstOrNull { it.isNotEmpty() && verifyMoneyInQuote(v, it, allowZero = false, currencyHint = hint) }
                if (q != null) {
                    val cur = currencyOfField(v, hint, q)
                    val stored = if (cur.isNotEmpty() && currencyFrom(v).isEmpty()) "$v $cur" else v
                    extra += emit("cash_paid", stored, q)
                    if (cur.isNotEmpty()) extra += emit("cash_paid_currency", cur, q)
                }
            }
            var validRefund = false
            s("refund_expected").ifEmpty { null }?.let { v ->
                val hint = s("refund_currency")
                if (refundQuote.isNotEmpty() && verifyMoneyInQuote(v, refundQuote, allowZero = false, currencyHint = hint)) {
                    val cur = currencyOfField(v, hint, refundQuote)
                    val stored = if (cur.isNotEmpty() && currencyFrom(v).isEmpty()) "$v $cur" else v
                    extra += emit("refund_expected", stored, refundQuote)
                    if (cur.isNotEmpty()) extra += emit("refund_currency", cur, refundQuote)
                    validRefund = true
                }
            }
            s("refund_insurer").ifEmpty { null }?.let { v ->
                val q = listOf(refundQuote, mainQuote).firstOrNull { it.isNotEmpty() && whole(v, it) } ?: where("refund_insurer", v, from, sent)
                if (q != null) extra += emit("refund_insurer", v, q)
            }
            val rawRefundState = s("refund_state").lowercase()
            if (refundQuote.isNotEmpty()) {
                val state = when {
                    rawRefundState == FolderBill.REFUND_RECEIVED -> FolderBill.REFUND_RECEIVED
                    validRefund -> FolderBill.REFUND_EXPECTED
                    paidFull || rawRefundState == FolderBill.REFUND_UNSTATED -> FolderBill.REFUND_UNSTATED
                    else -> ""
                }
                if (state.isNotEmpty()) extra += emit("refund_state", state, refundQuote)
            }
        }
        return base + extra
    }

    /**
     * The line of [text] that says the value [v] of the field [label], or the two lines when it runs over a line break. Of several, one that has
     * nothing but words before it is as good as any other, so the first is taken; a day is taken from the last, where the terms of payment stand.
     */
    fun where(label: String, v: String, text: String, sent: java.time.LocalDate): String? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        fun says(quote: String) = (label !in NAMES && label !in NUMBERS || whole(v, quote, label in NUMBERS)) && right(FolderEntry(folderId = 0, kind = KIND, label = label, value = v, words = "", quote = quote, source = FolderEntry.MAIL, sourceId = 0, at = 0), sent)
        val one = lines.filter { it.length <= QUOTE && says(it) }
        return (if (label == "due") one.lastOrNull() else one.firstOrNull()) ?: lines.zipWithNext { a, b -> "$a\n$b" }.firstOrNull { it.length <= QUOTE && says(it) }
    }
    private const val QUOTE = 600
    private val NAMES = setOf("payee", "billed_to", "pay_url", "insurer_name", "refund_insurer"); private val NUMBERS = setOf("number", "reference")
    private val TRUES = setOf("true", "yes")
    private val BOOLS = setOf("true", "yes", "false", "no")
    private val QUOTE_MONEY = Regex("\\d[\\d.,'\u00a0]*")
    private val PERCENT_VALUE = Regex("(?i)%|\\b(?:percent|per\\s+cent|prozent|pourcent|pct|vom\\s+hundert)\\b|v\\.\\s*h\\.(?![\\p{L}\\p{N}])")
    private val PERCENT_AFTER = Regex("(?i)^\\s*(?:%|percent\\b|per\\s+cent\\b|prozent\\b|pourcent\\b|pct\\b|v\\.\\s*h\\.(?![\\p{L}\\p{N}])|vom\\s+hundert\\b)")
    private val ISO_CURRENCIES = setOf(
        "EUR", "USD", "GBP", "CHF", "INR", "JPY", "CAD", "AUD", "NZD",
        "SEK", "NOK", "DKK", "PLN", "CZK", "HUF", "RON", "BGN", "HRK",
        "RSD", "TRY", "CNY", "HKD", "SGD", "KRW", "MXN", "BRL", "ZAR",
        "ILS", "AED", "SAR",
    )
    private const val ISO_ALT = "EUR|USD|GBP|CHF|INR|JPY|CAD|AUD|NZD|SEK|NOK|DKK|PLN|CZK|HUF|RON|BGN|HRK|RSD|TRY|CNY|HKD|SGD|KRW|MXN|BRL|ZAR|ILS|AED|SAR"
    private const val CURRENCY_PATTERN = "(?:$ISO_ALT)(?![\\p{L}\\p{N}])|(?i:euros?)(?![\\p{L}\\p{N}])|(?i:s?fr\\.|rs\\.)(?![\\p{L}])"
    private val CURRENCY_WORD = Regex("(?<![\\p{L}\\p{N}])(?:$CURRENCY_PATTERN)|[€£$₹]")
    private val CURRENCY_START = Regex("^(?:(?:$CURRENCY_PATTERN)|[€£$₹])")
    private val CURRENCY_END = Regex("(?:(?<![\\p{L}\\p{N}])(?:(?:$ISO_ALT)|(?i:euros?)|(?i:s?fr\\.|rs\\.))|[€£$₹])$")
    private val LEADING_TRIM = charArrayOf(' ', '\t', '\u00a0', '(', '[', ':', '-', ',')
    private val TRAILING_NO_DOT = charArrayOf(' ', '\t', '\u00a0', ')', ']', ':', ';', ',', '!', '?')
    private val LEADING_NEGATIVE = Regex("(?<![\\p{L}\\p{N}])[-\\u2212]\\s*\\d")

    /** Canonical ISO-4217 currency code for uppercase ISO codes, dot-terminated abbreviations, and symbols, else blank. */
    internal fun currencyCode(raw: String): String {
        val keptDot = raw.trim().trim(*TRAILING_NO_DOT).trim(*LEADING_TRIM)
        val t = keptDot.trimEnd('.')
        if (t.isEmpty()) return ""
        val upper = t.uppercase()
        return when {
            t in ISO_CURRENCIES -> t
            keptDot.equals("Fr.", ignoreCase = true) || keptDot.equals("SFr.", ignoreCase = true) -> "CHF"
            keptDot.equals("Rs.", ignoreCase = true) -> "INR"
            t == "€" || upper == "EURO" || upper == "EUROS" -> "EUR"
            t == "£" -> "GBP"
            t == "$" -> "USD"
            t == "₹" -> "INR"
            else -> ""
        }
    }

    internal fun currencyFrom(raw: String): String =
        CURRENCY_WORD.find(raw)?.value?.let(::currencyCode).orEmpty()

    internal fun currencyInQuote(cur: String, quote: String): Boolean {
        val target = currencyCode(cur)
        if (target.isEmpty()) return false
        return CURRENCY_WORD.findAll(quote).any { currencyCode(it.value) == target }
    }

    internal fun currencyNear(quote: String, range: IntRange): String {
        val after = quote.substring(range.last + 1, minOf(quote.length, range.last + 9)).trimStart(' ', '\t', '\u00a0', '(', '[')
        val before = quote.substring(maxOf(0, range.first - 8), range.first).trimEnd(' ', '\t', '\u00a0', ')', ']')
        return CURRENCY_START.find(after)?.value?.let(::currencyCode).orEmpty()
            .ifEmpty { CURRENCY_END.find(before)?.value?.let(::currencyCode).orEmpty() }
    }

    internal fun currencyOfField(rawValue: String, hint: String, quote: String): String {
        val fromVal = currencyFrom(rawValue)
        if (fromVal.isNotEmpty()) return fromVal
        val fromHint = currencyCode(hint)
        if (fromHint.isNotEmpty()) return fromHint
        val parsed = FolderCheck.amount(rawValue) ?: return ""
        return QUOTE_MONEY.findAll(quote)
            .filter { m -> FolderCheck.amount(m.value)?.compareTo(parsed) == 0 && !PERCENT_AFTER.containsMatchIn(quote.substring(m.range.last + 1)) }
            .map { currencyNear(quote, it.range) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
    }

    /** Normalizes a single non-negative money token extracted from [raw], stripping trailing punctuation so `"150.00 EUR."` yields `"150.00"`. */
    internal fun normalizeMoney(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || LEADING_NEGATIVE.containsMatchIn(trimmed) || FolderCheck.amounts(trimmed).size != 1) return ""
        val token = QUOTE_MONEY.find(trimmed)?.value?.trimEnd('.', ',', '\'', '\u00a0') ?: return ""
        return BillMail.normalizeAmount(token).orEmpty()
    }

    /**
     * Verifies that [rawValue] is a single non-percentage decimal amount appearing verbatim in [quote]
     * (never followed by `%`/`percent`/`per cent`/`Prozent`/`pourcent`/`v. H.`/`vom Hundert`), with no currency contradicting the quote or hint.
     */
    internal fun verifyMoneyInQuote(rawValue: String, quote: String, allowZero: Boolean = true, currencyHint: String = ""): Boolean {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty() || quote.isBlank()) return false
        if (PERCENT_VALUE.containsMatchIn(trimmed)) return false
        if (LEADING_NEGATIVE.containsMatchIn(trimmed)) return false
        val nums = FolderCheck.amounts(trimmed)
        if (nums.size != 1) return false
        val parsed = nums[0]
        if (if (allowZero) parsed.signum() < 0 else parsed.signum() <= 0) return false
        val matches = QUOTE_MONEY.findAll(quote).filter { m ->
            FolderCheck.amount(m.value)?.compareTo(parsed) == 0 &&
                !PERCENT_AFTER.containsMatchIn(quote.substring(m.range.last + 1))
        }.toList()
        if (matches.isEmpty()) return false
        val valCur = currencyFrom(trimmed)
        val rawHint = currencyHint.trim()
        val hintCur = currencyCode(rawHint)
        if (rawHint.isNotEmpty() && hintCur.isEmpty()) return false
        if (valCur.isNotEmpty() && hintCur.isNotEmpty() && valCur != hintCur) return false
        val rawCur = valCur.ifEmpty { hintCur }
        if (rawCur.isNotEmpty()) {
            val nearCurs = matches.map { currencyNear(quote, it.range) }.filter { it.isNotEmpty() }
            if (nearCurs.isNotEmpty()) {
                if (rawCur !in nearCurs) return false
            } else {
                val quoteCurs = CURRENCY_WORD.findAll(quote).map { currencyCode(it.value) }.filter { it.isNotEmpty() }.toSet()
                if (quoteCurs != setOf(rawCur)) return false
            }
        }
        return true
    }
    private val TXN_ID = Regex("""(?i)\b(?:(?:transaction|transaktions|payment|zahlungs)[-_\s]*(?:id|no\.?|nr\.?|number|nummer)|txn(?:[-_\s]*(?:id|no\.?|nr\.?|number|nummer))?)\s*[:#.]?\s*([A-Z0-9][A-Z0-9/_-]{3,39})\b""")

    /** Extracts a labeled transaction id printed on a settled paper, requiring at least one digit. */
    fun extractTxnId(text: String): String =
        TXN_ID.findAll(text)
            .map { it.groupValues[1].trim() }
            .firstOrNull { id -> id.any(Char::isDigit) }
            .orEmpty()
    /** True when [v] stands in [text] as whole words, and as a whole [number]: not 17 out of 2217 or 2026-17, and not Ann out of Annahme. */
    internal fun whole(v: String, text: String, number: Boolean = false): Boolean {
        val w = v.trim(); if (w.isEmpty()) return false
        val before = if (!w.first().isLetterOrDigit()) "" else "(?<![\\p{L}\\p{N}])" + if (number) "(?<![\\p{L}\\p{N}][-/_])(?<!\\p{N}\\.)" else ""
        val after = if (!w.last().isLetterOrDigit()) "" else "(?![\\p{L}\\p{N}]" + (if (number) "|[-/_][\\p{L}\\p{N}]|\\.\\p{N}" else "") + ")"
        return Regex(before + Regex.escape(w) + after, RegexOption.IGNORE_CASE).containsMatchIn(text)
    }

    /** The entries of kind [KIND] of the paper [paper] with the words [text] that the checks of the reading kept. [mail]: one brought it. */
    fun read(entries: List<FolderEntry>, paper: Long, text: String = "", mail: Boolean = false): Read {
        val mine = entries.filter { it.kind == KIND && it.sourceId == paper && it.doubt.isEmpty() && !it.gone }
        val what = mine.firstOrNull { it.label in kinds }
        fun field(label: String) = mine.firstOrNull { it.label == label && it.value.isNotBlank() }?.let { Field(it.value.trim(), it.quote) } ?: Field()
        val kind = what?.label.orEmpty()
        val doubted = (kind == PAID || kind == RECEIPT) && BillUnpaid.against(text, what!!.quote.takeIf { kind == RECEIPT || BillUnpaid.speaks(it) }.orEmpty(), BillMail.splitMoney(field("amount").value).first, field("number").value, receipt = kind == RECEIPT, mail = mail)
        val totalAmount = field("total_amount")
        val rawOwnerShare = field("owner_share")
        val rawShareCur = field("share_currency")
        val rawInsurerInvolved = field("insurer_involved")
        val insurerName = field("insurer_name")
        val rawPaidFull = field("paid_full")
        val rawCashPaid = field("cash_paid")
        val rawCashCur = field("cash_paid_currency")
        val rawRefundExpected = field("refund_expected")
        val rawRefundCur = field("refund_currency")
        val rawRefundInsurer = field("refund_insurer")
        val rawRefundState = field("refund_state")
        val rawShareQuote = field("share_quote")
        val rawRefundQuote = field("refund_quote")

        val paidFull = !doubted && rawPaidFull.value.lowercase() in TRUES && rawPaidFull.quote.isNotBlank()
        val allowRefund = !doubted && (paidFull || kind in settled)
        val refundValid = allowRefund && rawRefundExpected.value.isNotEmpty() && verifyMoneyInQuote(rawRefundExpected.value, rawRefundExpected.quote, allowZero = false, currencyHint = rawRefundCur.value)
        val refundExpected = if (refundValid) rawRefundExpected else Field()
        val refundCurrency = if (refundValid) Field(currencyOfField(rawRefundExpected.value, rawRefundCur.value, rawRefundExpected.quote), rawRefundExpected.quote) else Field()
        val cashValid = allowRefund && rawCashPaid.value.isNotEmpty() && verifyMoneyInQuote(rawCashPaid.value, rawCashPaid.quote, allowZero = false, currencyHint = rawCashCur.value)
        val cashPaid = if (cashValid) rawCashPaid else Field()
        val cashPaidCurrency = if (cashValid) Field(currencyOfField(rawCashPaid.value, rawCashCur.value, rawCashPaid.quote), rawCashPaid.quote) else Field()
        val explicitRefundState = rawRefundState.value.lowercase()
        val refundState = if (!allowRefund) "" else when {
            explicitRefundState == FolderBill.REFUND_RECEIVED && rawRefundState.quote.isNotEmpty() -> FolderBill.REFUND_RECEIVED
            refundValid -> FolderBill.REFUND_EXPECTED
            paidFull || explicitRefundState == FolderBill.REFUND_UNSTATED && rawRefundState.quote.isNotEmpty() -> FolderBill.REFUND_UNSTATED
            else -> ""
        }
        val validRefundQuote = rawRefundQuote.quote.takeIf { rawRefundQuote.value.isNotEmpty() && FolderCheck.find(it, rawRefundQuote.value) != null }.orEmpty()
        val refundQuote = if (!allowRefund) "" else refundExpected.quote.ifEmpty { rawRefundState.quote }.ifEmpty { rawPaidFull.quote }.ifEmpty { validRefundQuote }
        val refundInsurer = if (allowRefund) rawRefundInsurer else Field()
        val isRefundFlow = allowRefund && (paidFull || refundState.isNotEmpty())

        val shareValid = !isRefundFlow && rawOwnerShare.value.isNotEmpty() && verifyMoneyInQuote(rawOwnerShare.value, rawOwnerShare.quote, allowZero = true, currencyHint = rawShareCur.value)
        val ownerShare = if (shareValid) rawOwnerShare else Field()
        val shareCurrency = if (shareValid) Field(currencyOfField(rawOwnerShare.value, rawShareCur.value, rawOwnerShare.quote), rawOwnerShare.quote) else Field()
        val validShareQuote = rawShareQuote.quote.takeIf { rawShareQuote.value.isNotEmpty() && FolderCheck.find(it, rawShareQuote.value) != null }.orEmpty()
        val shareQuote = if (isRefundFlow) "" else ownerShare.quote.ifEmpty { validShareQuote }.ifEmpty { if (rawInsurerInvolved.value.lowercase() in TRUES) rawInsurerInvolved.quote else "" }
        val insurerInvolved = rawInsurerInvolved.value.lowercase() in TRUES || shareValid || isRefundFlow
        return Read(if (doubted) PAY else kind, what?.value?.trim().orEmpty(), field("payee"), field("amount"), field("currency"),
            field("due"), field("paid_day"), field("account"), field("number"), field("reference"), field("pay_url"), field("billed_to"), doubted,
            totalAmount, ownerShare, shareCurrency, shareQuote, insurerInvolved, insurerName, shareValid,
            paidFull, cashPaid, cashPaidCurrency, refundExpected, refundCurrency, refundInsurer, refundQuote, refundState)
    }

    /**
     * True when [e], a field of a paper, agrees with the sentence it quotes: its amount is one of the amounts there, its day one of the days
     * there, its account one of the accounts there that check out, and every other value stands in it. The kind entry itself needs no value.
     */
    fun right(e: FolderEntry, sent: java.time.LocalDate = java.time.LocalDate.ofEpochDay(0), said: Boolean = e.said): Boolean = when (e.label) {
        in kinds -> e.value.isEmpty() || FolderCheck.find(e.quote, e.value) != null || e.quote.contains(e.value, true)
        "amount", "paid" -> FolderCheck.amount(e.value)?.let { v -> FolderCheck.amounts(e.quote).any { it.compareTo(v) == 0 } } == true
        "total_amount" -> verifyMoneyInQuote(e.value, e.quote)
        "owner_share" -> verifyMoneyInQuote(e.value, e.quote, allowZero = true)
        "cash_paid", "refund_expected" -> verifyMoneyInQuote(e.value, e.quote, allowZero = false)
        "share_currency", "cash_paid_currency", "refund_currency" -> currencyCode(e.value).isNotEmpty() && currencyInQuote(e.value, e.quote)
        "insurer_involved", "paid_full" -> e.value.lowercase() in BOOLS && e.quote.isNotBlank()
        "insurer_name", "refund_insurer" -> whole(e.value, e.quote)
        "share_quote", "refund_quote" -> e.value.isNotBlank() && e.quote.isNotBlank() && FolderCheck.find(e.quote, e.value) != null
        "refund_state" -> e.value.lowercase() in FolderBill.refundStates && e.quote.isNotBlank()
        "due", "paid_day" -> FolderCheck.day(e.value, e.quote, sent, said)
        "account" -> {
            val a = e.value.filter { it.isLetterOrDigit() }.uppercase()
            a.isNotEmpty() && app.caboose.bills.BillCheck.accounts(e.quote).good.any { it == a }
        }
        else -> FolderCheck.has(e.quote, e.value) || e.value.isNotEmpty() && e.quote.contains(e.value, true)
    }
}
