package app.caboose.shop

import app.caboose.folders.BillMail
import app.caboose.folders.BillTotals
import app.caboose.folders.FolderEntry
import app.caboose.scan.Amounts
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

/**
 * Pure multi-invoice PDF splitter and linker for ride and taxi receipts.
 * Splits PDFs when a new invoice header/number appears, extracts carrier (e.g. 7% VAT)
 * and intermediary fee (e.g. 19% VAT) invoices, links them by shared Tour/Fahrt ID,
 * and checks exact cent totals against the receipt mail without model arithmetic.
 */
object RidePdf {
    @Serializable
    enum class Role { CARRIER, INTERMEDIARY, UNKNOWN }

    @Serializable
    data class TaxInvoice(
        val invoiceNumber: String = "",
        val issuer: String = "",
        val role: Role = Role.UNKNOWN,
        val vatRate: String = "",
        val tourId: String = "",
        val amountCents: Long? = null,
        val currency: String = "",
        val paymentMethod: String = "",
        val from: String = "",
        val to: String = "",
        val pageStart: Int = 1,
        val pageEnd: Int = 1,
    ) {
        val amountText: String get() = if (amountCents != null) BillTotals.text(BillTotals.Money(currency, amountCents)) else ""
        val label: String get() = buildList {
            if (invoiceNumber.isNotEmpty()) add("Invoice $invoiceNumber")
            else add(if (role == Role.CARRIER) "Ride invoice" else if (role == Role.INTERMEDIARY) "Fee invoice" else "Tax invoice")
            if (vatRate.isNotEmpty()) add("$vatRate VAT")
        }.joinToString(" · ")
    }

    data class LinkedRide(
        val invoices: List<TaxInvoice>,
        val sumCents: Long?,
        val currency: String,
        val tourId: String,
        val paymentProof: String,
        val vatSummary: String,
        val needsCheck: Boolean,
        val checkReason: String,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val INVOICE_NO = Regex("""(?i)(?:rechnungs?(?:-?\s*nr\.?|nummer)|invoice\s*(?:no\.?|number|#)|belegnummer|receipt\s*#)\s*[:.]?\s*([A-Z0-9][A-Z0-9/_-]{2,})""")
    private val TOUR_ID = Regex("""(?i)(?:tour|fahrt|trip|ride|booking)\s*[-_]?\s*id\s*[:.]?\s*([A-Z0-9][A-Z0-9-]{3,})""")
    private val VAT_RATE = Regex("""(\d{1,2}(?:[.,]\d)?)\s*%?\s*(?:mwst\.?|ust\.?|vat|tax)|(?:mwst\.?|ust\.?|vat)\s*[:.]?\s*(\d{1,2}(?:[.,]\d)?)\s*%""", RegexOption.IGNORE_CASE)
    private val TOTAL_LINE = Regex("""(?i)\b(gesamt|total|endbetrag|summe|brutto|amount\s+paid|paid|zu\s+zahlen|fahrpreis)\b""")
    private val FROM_LINE = Regex("""(?i)^(?:from|von|pick-?up|start|abholung)\s*[:]\s*(.+)$""")
    private val TO_LINE = Regex("""(?i)^(?:to|nach|drop-?off|ziel|destination)\s*[:]\s*(.+)$""")
    private val FEE_HINT = Regex("""(?i)\b(service\s*fee|booking\s*fee|vermittlungs|servicegebühr|app\s*fee|intermediary|platform\s*fee|plattforme?ntgelt)\b""")
    private val CARRIER_HINT = Regex("""(?i)\b(personenbeförderung|passenger|beförderung|fahrtpreis|fahrpreis|taxiunternehmen|carrier|trip\s*fare)\b""")
    private val METHOD_TOKEN = Regex("""(?i)\b(google\s*pay|apple\s*pay|paypal|sepa(?:\s+debit|\s+lastschrift)?|direct\s+debit|lastschrift|visa|mastercard|amex)\b""")
    private val CARD_DIGITS = Regex("""(?i)\b(?:card|karte|visa|mastercard|amex|ending(?:\s+in)?|endend\s+auf)?\s*(?:[*•·xX]{2,}|\.\.\.|ending\s+in\s+|endend\s+auf\s+)\s*(\d{4})\b""")
    private val RAW_PAN = Regex("""\b(?:\d[ -]?){13,19}\b""")

    /** Masks payment methods to label + last 4 digits only. Never returns full card numbers. */
    fun maskMethod(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        val method = METHOD_TOKEN.find(text)?.value?.let { m ->
            when {
                m.equals("google pay", true) || m.replace(" ", "").equals("googlepay", true) -> "Google Pay"
                m.equals("apple pay", true) || m.replace(" ", "").equals("applepay", true) -> "Apple Pay"
                m.equals("paypal", true) -> "PayPal"
                m.contains("sepa", true) || m.contains("lastschrift", true) || m.contains("direct debit", true) -> "SEPA debit"
                else -> m.replaceFirstChar { it.uppercase(Locale.ENGLISH) }
            }
        }
        val panDigits = RAW_PAN.find(text)?.value?.filter(Char::isDigit)?.takeIf { it.length in 13..19 }?.takeLast(4)
        val last4 = CARD_DIGITS.find(text)?.groupValues?.get(1) ?: panDigits
        return when {
            last4 != null && method != null && method !in setOf("Google Pay", "Apple Pay", "PayPal", "SEPA debit") -> "Card ··$last4"
            last4 != null -> if (method != null) "$method ··$last4" else "Card ··$last4"
            method != null -> method
            else -> text.replace(RAW_PAN) { m -> "Card ··${m.value.filter(Char::isDigit).takeLast(4)}" }.take(40)
        }
    }

    /** Splits raw PDF text separated by form-feed into pages, or parses [pages] directly into distinct invoices. */
    fun splitText(text: String): List<TaxInvoice> {
        val pages = text.split('\u000C').map { it.trim() }.filter { it.isNotEmpty() }
        return splitPages(pages)
    }

    /** Splits extracted PDF [pages] into distinct [TaxInvoice] objects whenever invoice number/header changes. */
    fun splitPages(pages: List<String>): List<TaxInvoice> {
        if (pages.isEmpty()) return emptyList()
        val chunks = ArrayList<Triple<Int, Int, String>>()
        var curStart = 1
        var curEnd = 1
        var curText = StringBuilder()
        var curNo = ""

        fun flush() {
            val s = curText.toString().trim()
            if (s.isNotEmpty()) chunks += Triple(curStart, curEnd, s)
            curText = StringBuilder()
        }

        pages.forEachIndexed { idx, page ->
            val pNo = idx + 1
            val trimmed = page.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val no = INVOICE_NO.find(trimmed)?.groupValues?.get(1).orEmpty()
            val startsNew = curText.isNotEmpty() && (
                (no.isNotEmpty() && curNo.isNotEmpty() && !no.equals(curNo, true)) ||
                    (no.isNotEmpty() && curNo.isEmpty())
                )
            if (startsNew) {
                flush()
                curStart = pNo
                curEnd = pNo
                curNo = no
            } else {
                if (curText.isEmpty()) {
                    curStart = pNo
                    curNo = no
                }
                curEnd = pNo
            }
            if (curText.isNotEmpty()) curText.append('\n')
            curText.append(trimmed)
        }
        flush()
        return chunks.map { (start, end, body) -> parsePage(body, start, end) }
    }

    private fun parsePage(body: String, start: Int, end: Int): TaxInvoice {
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val invNo = INVOICE_NO.find(body)?.groupValues?.get(1).orEmpty()
        val tourId = TOUR_ID.find(body)?.groupValues?.get(1).orEmpty()
        val vatMatch = VAT_RATE.find(body)
        val vatRaw = vatMatch?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }.orEmpty()
        val vatRate = if (vatRaw.isEmpty()) "" else "${vatRaw.replace(',', '.').removeSuffix(".0")}%"
        val role = when {
            FEE_HINT.containsMatchIn(body) && !CARRIER_HINT.containsMatchIn(body) -> Role.INTERMEDIARY
            CARRIER_HINT.containsMatchIn(body) -> Role.CARRIER
            vatRate == "7%" -> Role.CARRIER
            vatRate == "19%" && tourId.isNotEmpty() -> Role.INTERMEDIARY
            else -> Role.UNKNOWN
        }
        val totalMoney = lines.filter { TOTAL_LINE.containsMatchIn(it) }.flatMap(Amounts::of).lastOrNull()
            ?: lines.flatMap(Amounts::of).maxByOrNull { it.value }
        val amountCents = totalMoney?.value?.movePointRight(2)?.toLong()
        val currency = totalMoney?.currency.orEmpty().ifEmpty {
            lines.map { BillMail.splitMoney(it).second }.firstOrNull { it.isNotEmpty() }.orEmpty()
        }
        val method = app.caboose.folders.BillCategories.extractMethod(body)
        val from = lines.firstNotNullOfOrNull { FROM_LINE.find(it)?.groupValues?.get(1)?.trim() }.orEmpty()
        val to = lines.firstNotNullOfOrNull { TO_LINE.find(it)?.groupValues?.get(1)?.trim() }.orEmpty()
        val issuer = lines.firstOrNull { l ->
            l.any(Char::isLetter) && !INVOICE_NO.containsMatchIn(l) && !TOUR_ID.containsMatchIn(l) && !TOTAL_LINE.containsMatchIn(l)
        }.orEmpty().take(80)
        return TaxInvoice(
            invoiceNumber = invNo,
            issuer = issuer,
            role = role,
            vatRate = vatRate,
            tourId = tourId,
            amountCents = amountCents,
            currency = currency,
            paymentMethod = method,
            from = from,
            to = to,
            pageStart = start,
            pageEnd = end,
        )
    }

    /**
     * Links [invoices] sharing a Tour/Fahrt ID and checks their exact cent sum against [mailTotalCents].
     * Never performs cross-currency arithmetic and flags Check when a single carrier page lacks its fee
     * invoice or totals do not match to the cent.
     */
    fun link(
        invoices: List<TaxInvoice>,
        mailTotalCents: Long? = null,
        mailCurrency: String = "",
        mailMethod: String = "",
    ): LinkedRide {
        val tour = invoices.map { it.tourId }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val linked = if (tour.isNotEmpty()) invoices.filter { it.tourId.equals(tour, true) || it.tourId.isEmpty() } else invoices
        val coins = (linked.map { it.currency.uppercase() }.filter { it.isNotEmpty() } + listOf(mailCurrency.uppercase()).filter { it.isNotEmpty() }).distinct()
        val singleCoin = coins.size <= 1
        val currency = coins.firstOrNull().orEmpty()
        val allHaveAmounts = linked.isNotEmpty() && linked.all { it.amountCents != null }
        val sumCents = if (allHaveAmounts && singleCoin) linked.sumOf { it.amountCents!! } else null
        val mailNorm = maskMethod(mailMethod)
        val pdfNorm = linked.map { it.paymentMethod }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val paymentProof = when {
            mailNorm.isNotEmpty() && pdfNorm.isNotEmpty() && mailNorm.equals(pdfNorm, true) -> "$mailNorm (mail + PDF)"
            mailNorm.isNotEmpty() && pdfNorm.isNotEmpty() -> "$mailNorm (mail) · $pdfNorm (PDF)"
            mailNorm.isNotEmpty() -> "$mailNorm (mail)"
            pdfNorm.isNotEmpty() -> "$pdfNorm (PDF)"
            else -> ""
        }
        val vatSummary = linked.filter { it.amountCents != null }.joinToString(" + ") { inv ->
            val money = BillTotals.text(BillTotals.Money(inv.currency.ifEmpty { currency }, inv.amountCents!!))
            if (inv.vatRate.isNotEmpty()) "$money (${inv.vatRate} VAT)" else money
        }
        val checkReason = when {
            !singleCoin -> "Invoices use different currencies"
            mailTotalCents != null && sumCents != null && sumCents != mailTotalCents -> {
                val got = BillTotals.text(BillTotals.Money(currency, sumCents))
                val want = BillTotals.text(BillTotals.Money(currency, mailTotalCents))
                "Invoices total $got vs receipt $want"
            }
            mailTotalCents == null && linked.size == 1 && linked.first().role == Role.CARRIER && tour.isNotEmpty() -> {
                "Only 1 ride invoice found; check for fee invoice"
            }
            else -> ""
        }
        return LinkedRide(
            invoices = linked,
            sumCents = sumCents,
            currency = currency,
            tourId = tour,
            paymentProof = paymentProof,
            vatSummary = vatSummary,
            needsCheck = checkReason.isNotEmpty(),
            checkReason = checkReason,
        )
    }

    /** Encodes a [TaxInvoice] into JSON for [FolderEntry.plan] with kind `invoice`, label `tax`. */
    fun encode(inv: TaxInvoice): String = json.encodeToString(TaxInvoice.serializer(), inv)

    /** Builds missing `route` (`from`/`to`) entries from parsed [invoices] without duplicating [existing] live route entries. */
    fun routeEntries(
        invoices: List<TaxInvoice>,
        existing: List<FolderEntry>,
        folderId: Long,
        sourceId: Long,
        at: Long,
    ): List<FolderEntry> {
        val out = ArrayList<FolderEntry>()
        val live = existing.filter { !it.gone && it.kind == "route" }
        if (live.none { it.label == "from" }) {
            invoices.map { it.from }.firstOrNull { it.isNotBlank() }?.let { from ->
                out += FolderEntry(folderId = folderId, kind = "route", label = "from", value = from, quote = from, source = FolderEntry.MAIL, sourceId = sourceId, at = at)
            }
        }
        if (live.none { it.label == "to" }) {
            invoices.map { it.to }.firstOrNull { it.isNotBlank() }?.let { to ->
                out += FolderEntry(folderId = folderId, kind = "route", label = "to", value = to, quote = to, source = FolderEntry.MAIL, sourceId = sourceId, at = at)
            }
        }
        return out
    }

    /** Decodes a stored tax invoice from [entry], or null when not a tax invoice entry. */
    fun decode(entry: FolderEntry): TaxInvoice? {
        if (entry.kind != "invoice" || entry.label != "tax" || entry.plan.isEmpty()) return null
        return runCatching { json.decodeFromString(TaxInvoice.serializer(), entry.plan) }.getOrNull()
    }
}
