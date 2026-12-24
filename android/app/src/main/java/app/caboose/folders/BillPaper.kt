package app.caboose.folders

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

    /** The fields that a paper may give, besides its kind. */
    val FIELDS = setOf("payee", "amount", "currency", "due", "paid", "account", "number", "reference", "pay_url")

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
    ) {
        /** The day the paper gives for what it is: taken for a direct debit, paid for a receipt or a paid invoice, else the pay-by day. */
        val day: String get() = when (kind) {
            DEBIT -> paid.value.ifEmpty { due.value }
            RECEIPT, PAID -> paid.value.ifEmpty { due.value }
            else -> due.value
        }
    }

    /** Appended statically after [BillJoin.READING], so the prompt prefix stays byte-stable. */
    const val READING = "For the same entries of kind bill, the paper's kind is one of invoice (a bill to pay), reminder (it asks again for an earlier bill), final (the last paper before collection, court or other steps), collector (an agency writes for the creditor), debit (money taken by direct debit), receipt (a payment was made), paid_invoice (an invoice already paid) or not_bill (not a bill: a statement, a contract, an advert or general terms). Give the paper's fields too, each with its own quote: " +
        "payee (who the money goes to, or who was paid), amount and currency (what is owed or what was paid, like 189.90 EUR), " +
        "due (the day it has to be paid, as YYYY-MM-DD), paid_day (the day it was paid, or for a debit the day the money is taken, as YYYY-MM-DD), " +
        "account (the account the money is paid into), number (the invoice number), reference (what a transfer has to state), pay_url (the web address where this bill can be paid, when it is printed). " +
        "For a debit or a receipt give the day as paid_day, and for a receipt also the number of the invoice it pays when it is printed. " +
        "Copy every value sign by sign from one whole sentence, and give that sentence as its quote. Never work out a day or an amount, and give nothing that the paper does not say."

    /** The entries of kind [KIND] of the paper [paper] that the checks of the reading kept. */
    fun read(entries: List<FolderEntry>, paper: Long): Read {
        val mine = entries.filter { it.kind == KIND && it.sourceId == paper && it.doubt.isEmpty() && !it.gone }
        val what = mine.firstOrNull { it.label in kinds }
        fun field(label: String) = mine.firstOrNull { it.label == label && it.value.isNotBlank() }?.let { Field(it.value.trim(), it.quote) } ?: Field()
        return Read(what?.label.orEmpty(), what?.value?.trim().orEmpty(), field("payee"), field("amount"), field("currency"),
            field("due"), field("paid_day"), field("account"), field("number"), field("reference"), field("pay_url"))
    }

    /**
     * True when [e], a field of a paper, agrees with the sentence it quotes: its amount is one of the amounts there, its day one of the days
     * there, its account one of the accounts there that check out, and every other value stands in it. The kind entry itself needs no value.
     */
    fun right(e: FolderEntry, sent: java.time.LocalDate = java.time.LocalDate.ofEpochDay(0), said: Boolean = e.said): Boolean = when (e.label) {
        in kinds -> e.value.isEmpty() || FolderCheck.find(e.quote, e.value) != null || e.quote.contains(e.value, true)
        "amount", "paid" -> FolderCheck.amount(e.value)?.let { v -> FolderCheck.amounts(e.quote).any { it.compareTo(v) == 0 } } == true
        "due", "paid_day" -> FolderCheck.day(e.value, e.quote, sent, said)
        "account" -> {
            val a = e.value.filter { it.isLetterOrDigit() }.uppercase()
            a.isNotEmpty() && app.caboose.bills.BillCheck.accounts(e.quote).good.any { it == a }
        }
        else -> FolderCheck.has(e.quote, e.value) || e.value.isNotEmpty() && e.quote.contains(e.value, true)
    }
}
