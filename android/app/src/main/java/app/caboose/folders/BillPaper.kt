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

    /** The fields that a paper may give, besides its kind. */
    val FIELDS = setOf("payee", "billed_to", "amount", "currency", "due", "paid_day", "account", "number", "reference", "pay_url")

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
    ) {
        /** The day the paper gives for what it is: taken for a direct debit, paid for a receipt or a paid invoice, else the pay-by day. */
        val day: String get() = when (kind) {
            DEBIT -> paid.value.ifEmpty { due.value }
            RECEIPT, PAID -> paid.value.ifEmpty { due.value }
            else -> due.value
        }
    }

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
        fun stand(x: FolderMail) = (FIELDS - "currency" + "value").count { k -> (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { where(if (k == "value") PAY else k, it, x.text, sent) } != null }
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
        if (said !in kinds && said !in BillJoin.WHAT) return listOf(o) + fields(o, text, sent)
        val later = said == PAID && FolderCheck.date(s("paid_day").take(10))?.isAfter(sent) == true && where("paid_day", s("paid_day").take(10), text, sent) != null
        val stands = FolderCheck.find(s("quote"), s("value")) != null || s("quote").contains(s("value"), true)
        val line = if (s("value").isEmpty() || FolderCheck.find(from, s("quote")) == null || stands && FolderCheck.find(text, s("quote")) != null) null else where(said, s("value"), text, sent)
        if (line == null && !stands && !later && said in kinds && said != OTHER && s("quote").isNotEmpty()) {
            val here = if (FolderCheck.find(text, s("quote")) != null) s("quote") else if (FolderCheck.find(from, s("quote")) == null) null else listOf("number", "amount").firstNotNullOfOrNull { k -> s(k).ifEmpty { null }?.let { where(k, it, text, sent) } }
            if (here != null) return listOf(JsonObject(o + mapOf("label" to JsonPrimitive(PAY), "value" to JsonPrimitive(""), "quote" to JsonPrimitive(here)))) + fields(o, text, sent)
        }
        return listOf(JsonObject(o + ("label" to JsonPrimitive(if (later) DEBIT else said)) + (line?.let { mapOf("quote" to JsonPrimitive(it)) } ?: emptyMap()))) + fields(o, text, sent)
    }

    /**
     * The fields that stand as keys on the entry [o] of a paper, each as an entry of its own with the line of [text] it stands in, for the same
     * checks as any other entry. One that stands nowhere on the page is left out.
     */
    private fun fields(o: JsonObject, text: String, sent: java.time.LocalDate): List<JsonObject> {
        val label = (o["label"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
        if (label in FIELDS || label in BillJoin.AMOUNTS || label == "earlier") return emptyList()
        return (FIELDS - "currency").mapNotNull { k ->
            val v = (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            JsonObject(mapOf("mail" to (o["mail"] ?: return@mapNotNull null), "kind" to JsonPrimitive(KIND), "label" to JsonPrimitive(k), "value" to JsonPrimitive(v), "quote" to JsonPrimitive(where(k, v, text, sent) ?: return@mapNotNull null)))
        }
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
    private val NAMES = setOf("payee", "billed_to", "pay_url"); private val NUMBERS = setOf("number", "reference")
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
        return Read(if (doubted) PAY else kind, what?.value?.trim().orEmpty(), field("payee"), field("amount"), field("currency"),
            field("due"), field("paid_day"), field("account"), field("number"), field("reference"), field("pay_url"), field("billed_to"), doubted)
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
