package app.caboose.folders

import android.content.Context
import app.caboose.documents.Csv
import app.caboose.mail.MailText
import app.caboose.scan.Amounts
import app.caboose.share.ChatPdf
import app.caboose.share.Paper
import app.caboose.share.PdfSheet
import app.caboose.share.Piece
import kotlinx.serialization.json.*
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Trip expenses: photo two-reading verification, mail receipt window, mail+photo deduplication,
 * per-currency and per-day summaries, CSV export, and claim PDF generation.
 */
object FolderExpenses {
    data class PhotoCheck(val agreed: Boolean, val serverValue: String, val otherAmount: String)
    data class ExpenseItem(
        val id: Long,
        val entry: FolderEntry,
        val amount: BigDecimal,
        val currency: String,
        val day: LocalDate,
        val merchant: String,
        val paidWith: String,
        val otherAmount: String,
        val needsCompare: Boolean,
        val sourceLabel: String,
        val isPaper: Boolean,
        val isMail: Boolean,
        val mailId: Long,
        val fileId: Long,
        val duplicateNote: String = "",
        val refund: Boolean = false,
        /** The entries that this row speaks for besides its own. */
        val with: List<Long> = emptyList(),
        /** The person typed or said the same payment, and it is this row. */
        val alsoTyped: Boolean = false,
    ) {
        val counted: Boolean get() = !needsCompare && !refund
        val shown: String get() = shownAmount(amount, currency)
        val line: String get() = listOf(merchant.ifBlank { "Expense" }, shown, FolderTrip.on(day)).joinToString(", ")
        /** Only the person says that it was paid, no mail and no receipt. */
        internal val typed get() = (entry.added || entry.said) && !isMail && !isPaper
        internal val read get() = (isMail || isPaper) && !alsoTyped
    }

    /** A payment that the person typed or said and one from a mail or a receipt that may be the same. */
    class Twin(val typed: ExpenseItem, val read: ExpenseItem) {
        /** Under this the answer is kept in [FolderTold.movedSame]. */
        val key: String get() = FolderState.pairKey(typed.id, read.id)
    }

    data class CurrencyTotal(val currency: String, val total: BigDecimal) {
        val shown: String get() = shownAmount(total, currency)
    }

    data class DayExpenses(val day: LocalDate, val items: List<ExpenseItem>, val totals: List<CurrencyTotal>)

    private val json = Json { ignoreUnknownKeys = true }
    private val totalLabel = Regex("\\b(total|summe|gesamt|betrag|zu\\s+zahlen|amount\\s+due|total\\s+due|paid|balance\\s+due)\\b", RegexOption.IGNORE_CASE)
    private val receiptQuery = listOf("receipt", "invoice", "uber", "bolt", "taxi", "ride", "hotel", "stay", "booking", "reservation", "rail", "flight", "train", "restaurant", "parking", "fuel", "bus", "rechnung", "quittung")
    private val dayFmt = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

    fun parseInfo(e: FolderEntry): ExpenseInfo =
        if (e.plan.isBlank() || !e.plan.trimStart().startsWith('{')) ExpenseInfo()
        else runCatching { json.decodeFromString(ExpenseInfo.serializer(), e.plan) }.getOrDefault(ExpenseInfo())

    fun encodeInfo(info: ExpenseInfo): String =
        if (info == ExpenseInfo()) "" else json.encodeToString(ExpenseInfo.serializer(), info)

    fun currency(value: String): String {
        val upper = value.trim().uppercase()
        Regex("\\b([A-Z]{3})\\b").find(upper)?.groupValues?.get(1)?.let { return it }
        return when {
            "€" in value || "EUR" in upper -> "EUR"
            "£" in value || "GBP" in upper -> "GBP"
            "CHF" in upper || "FR." in upper -> "CHF"
            "$" in value || "USD" in upper -> "USD"
            else -> "EUR"
        }
    }

    fun shownAmount(amount: BigDecimal, currency: String): String =
        "${amount.setScale(2, RoundingMode.HALF_UP).toPlainString()} $currency"

    /**
     * Checks a server-read amount [serverValue] against the phone's own reading of [ocrText].
     * When the phone finds a total and both agree on the amount (and currency if both specify one), returns agreed = true.
     * Otherwise agreed = false with [PhotoCheck.otherAmount] set to what the phone read (if any).
     */
    fun verifyPhotoAmount(serverValue: String, ocrText: String): PhotoCheck {
        val serverAmount = FolderCheck.amount(serverValue) ?: return PhotoCheck(false, serverValue, "")
        val serverCur = currency(serverValue)
        val lines = ocrText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val lineAmounts = lines.map { Amounts.of(it) }
        val totalCandidates = ArrayList<app.caboose.scan.Money>()
        for (i in lines.indices) {
            if (!totalLabel.containsMatchIn(lines[i])) continue
            val m = lineAmounts[i].lastOrNull()
                ?: lineAmounts.getOrNull(i + 1)?.singleOrNull()?.takeIf { lines[i + 1].count(Char::isLetter) <= 6 }
            if (m != null) totalCandidates += m
        }
        val picked = totalCandidates.lastOrNull() ?: lineAmounts.flatten().maxByOrNull { it.value }
        if (picked == null) return PhotoCheck(false, serverValue, "")
        val sameAmount = picked.value.compareTo(serverAmount) == 0
        val sameCurrency = picked.currency == null || picked.currency.equals(serverCur, ignoreCase = true)
        if (sameAmount && sameCurrency) return PhotoCheck(true, serverValue, "")
        val other = "${picked.value.setScale(2, RoundingMode.HALF_UP).toPlainString()} ${picked.currency ?: serverCur}"
        return PhotoCheck(false, serverValue, other)
    }

    private fun normMerchant(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Extracts live paid expenses from [state], deduplicating when a mail receipt and a photo receipt share
     * day + merchant + amount. Items marked Compare are excluded from totals until resolved. A typed payment and one that was read are one
     * row only when the person said so in [same], see [FolderTold.movedSame] and [twins].
     */
    fun items(state: FolderState, zone: ZoneId, same: Map<String, Boolean> = emptyMap()): List<ExpenseItem> {
        // A trip counts what is dated from its first day to the day after its last. What the person typed or said they paid always
        // counts: people pay before and after a trip.
        val tripWindow = state.trip?.let(::tripWindow)
        val raw = state.timeline.mapNotNull { e ->
            if (e.kind != "money") return@mapNotNull null
            val refund = e.label == "refund"
            val paid = e.label == "paid" || (e.label.isEmpty() && (e.said || e.added))
            if (!refund && !paid) return@mapNotNull null
            val amt = FolderCheck.amount(e.value) ?: return@mapNotNull null
            val cur = currency(e.value)
            val info = parseInfo(e)
            val day = FolderCheck.date(info.day) ?: Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()
            val own = paid && (e.added || e.said)
            if (!own && tripWindow != null && day !in tripWindow) return@mapNotNull null
            val m = state.mail(e)
                val merchant = info.merchant.ifBlank {
                    m?.takeIf { !it.isPaper && !it.own }?.let { it.senderName.ifBlank { it.sender } }
                        ?: e.words
                }.trim()
                val isPaper = m?.isPaper == true
                val isMail = m != null && !m.isPaper
                val srcLabel = when {
                    e.added -> "Added by hand"
                    e.said -> "You said this"
                    isPaper -> m.subject.ifBlank { "Photo receipt" }
                    m != null -> m.senderName.ifBlank { m.subject.ifBlank { "Mail" } }
                    else -> "Added by hand"
                }
                ExpenseItem(
                    id = e.id,
                    entry = e,
                    amount = amt,
                    currency = cur,
                    day = day,
                    merchant = merchant,
                    paidWith = info.paidWith,
                    otherAmount = info.otherAmount,
                    needsCompare = e.doubt == FolderEntry.COMPARE && !e.sure,
                    sourceLabel = srcLabel,
                    isPaper = isPaper,
                    isMail = isMail,
                    mailId = m?.id ?: 0L,
                    fileId = m?.file ?: 0L,
                    refund = refund,
                )
            }.sortedWith(compareBy({ it.day }, { it.id }))

        val out = ArrayList<ExpenseItem>(raw.size)
        for (item in raw) {
            val mNorm = normMerchant(item.merchant)
            val dupIndex = out.indexOfFirst { existing ->
                existing.day == item.day &&
                    existing.currency == item.currency &&
                    existing.amount.compareTo(item.amount) == 0 &&
                    (existing.isMail && item.isPaper || existing.isPaper && item.isMail) &&
                    mNorm.isNotEmpty() && normMerchant(existing.merchant).let { en -> en.isNotEmpty() && (en == mNorm || en in mNorm || mNorm in en) }
            }
            if (dupIndex < 0) {
                out += item
            } else {
                val prev = out[dupIndex]
                // Prefer mail-sourced (or agreed) row as primary, note the matched paper/mail.
                val preferNew = (!prev.isMail && item.isMail) || (prev.needsCompare && !item.needsCompare)
                val kept = if (preferNew) item else prev
                val extra = if (preferNew) prev else item
                val note = if (extra.isPaper) "Also matched photo: ${extra.sourceLabel}" else "Also matched mail: ${extra.sourceLabel}"
                out[dupIndex] = kept.copy(
                    isPaper = kept.isPaper || extra.isPaper,
                    isMail = kept.isMail || extra.isMail,
                    duplicateNote = note,
                    fileId = if (kept.fileId != 0L) kept.fileId else extra.fileId,
                    refund = kept.refund || extra.refund,
                    with = kept.with + extra.id + extra.with,
                )
            }
        }
        for (typed in out.filter { it.typed }) {
            val i = out.indexOfFirst { it.read && samePayment(typed, it) && said(typed, it, same) == true }
            if (i < 0) continue
            val read = out[i]; val with = read.with + typed.id
            // While the amount of the receipt is not checked, what the person typed counts.
            out[i] = if (read.needsCompare) typed.copy(isPaper = read.isPaper, isMail = read.isMail, mailId = read.mailId, fileId = read.fileId, alsoTyped = true, with = read.with + read.id,
                duplicateNote = "Also matched ${if (read.isMail) "mail" else "photo"}: ${read.sourceLabel}")
            else read.copy(paidWith = read.paidWith.ifBlank { typed.paidWith }, alsoTyped = true, with = with,
                duplicateNote = listOf(read.duplicateNote, if (typed.entry.said) "You said this too" else "Added by hand too").filter { it.isNotEmpty() }.joinToString(" · "))
            out.removeAll { it === typed }
        }
        return out
    }

    /** Days between which a typed payment and one that was read may be the same: a mail often comes later, or the person typed another day. */
    private const val NEAR = 3L

    private fun samePayment(a: ExpenseItem, b: ExpenseItem) = a.currency == b.currency && a.amount.compareTo(b.amount) == 0 && !a.refund && !b.refund
    /** What the person said about two rows, by any of the entries that they speak for. Null when nothing. */
    private fun said(a: ExpenseItem, b: ExpenseItem, same: Map<String, Boolean>): Boolean? {
        val l = (a.with + a.id).flatMap { x -> (b.with + b.id).mapNotNull { y -> same[FolderState.pairKey(x, y)] } }
        return if (l.isEmpty()) null else l.any { it }
    }

    /**
     * What the person is asked about: a typed and a read payment that both count, of one sum and one seller and near in time, about which
     * they said nothing yet in [same]. Only the person can tell, since two rides can cost the same.
     */
    fun twins(items: List<ExpenseItem>, same: Map<String, Boolean>): List<Twin> = items.filter { it.typed && it.counted }.mapNotNull { t ->
        val name = normMerchant(t.merchant)
        items.firstOrNull { r ->
            r.read && r.counted && samePayment(t, r) && Math.abs(java.time.temporal.ChronoUnit.DAYS.between(t.day, r.day)) <= NEAR && said(t, r, same) == null &&
                normMerchant(r.merchant).let { m -> name.isEmpty() || m.isEmpty() || m in name || name in m }
        }?.let { Twin(t, it) }
    }

    fun totals(items: List<ExpenseItem>): List<CurrencyTotal> {
        val map = LinkedHashMap<String, BigDecimal>()
        for (it in items) {
            if (!it.counted) continue
            map[it.currency] = (map[it.currency] ?: BigDecimal.ZERO) + it.amount
        }
        return map.entries.map { CurrencyTotal(it.key, it.value) }
    }

    fun byDay(items: List<ExpenseItem>): List<DayExpenses> =
        items.groupBy { it.day }.toSortedMap().entries.map { (day, list) ->
            DayExpenses(day, list, totals(list))
        }

    /**
     * When [trip] is running or ended within the past 7 days at [today], returns the date window
     * `firstDay..lastDay.plusDays(1)` for searching mail receipts; null otherwise.
     */
    fun receiptWindow(trip: FolderTrip?, today: LocalDate): Pair<LocalDate, LocalDate>? {
        val t = trip ?: return null
        val allDays = t.days.map { it.day } + t.stops.flatMap { listOfNotNull(it.day, it.endDay) }
        val first = allDays.minOrNull() ?: return null
        val last = allDays.maxOrNull() ?: return null
        if (today.isBefore(first) || today.isAfter(last.plusDays(7))) return null
        return first to last.plusDays(1)
    }

    /** The trip's days from its first day to the day after its last. */
    fun tripWindow(trip: FolderTrip): ClosedRange<LocalDate>? {
        val days = trip.days.map { it.day } + trip.stops.flatMap { listOfNotNull(it.day, it.endDay) }
        val first = days.minOrNull() ?: return null
        val last = days.maxOrNull() ?: return null
        return first..last.plusDays(1)
    }

    /** The day an expense form starts with: [today] on a trip, else its first day while it is to come and its last day once it is over. */
    fun formDay(folder: Folder, state: FolderState, today: LocalDate): LocalDate {
        val frame = if (folder.kind == Folder.TRIP) state.frame(TripData.of(folder.trip), folder.shown, today)?.takeIf { !it.month } else null
        val first = frame?.first
        val days = if (first != null) first..(frame.last ?: first) else state.trip?.let(::tripWindow)?.let { it.start..it.endInclusive.minusDays(1) }
        return days?.let { today.coerceIn(it) } ?: today
    }

    /**
     * Whether an expense of the folder already is what [offer] would add: the same amount and currency,
     * a day within the trip and, when both name a merchant, the same one. Expenses with no paper link
     * cannot take the receipt, so such an offer is not shown.
     */
    fun covered(offer: ReceiptOffer, items: List<ExpenseItem>, trip: FolderTrip, zone: ZoneId): Boolean {
        val amount = FolderCheck.amount(offer.amount) ?: return false
        val cur = currency(offer.amount)
        val window = tripWindow(trip) ?: return false
        if (Instant.ofEpochMilli(offer.at).atZone(zone).toLocalDate() !in window) return false
        val name = normMerchant(offer.senderName)
        return items.any { it ->
            it.day in window && it.currency == cur && it.amount.compareTo(amount) == 0 && !it.refund &&
                normMerchant(it.merchant).let { m -> name.isEmpty() || m.isEmpty() || m == name || m in name || name in m }
        }
    }

    /** The key that "Not these" keeps, also when the mail has no Message-ID. */
    fun receiptKey(m: FolderMail): String = m.messageId.ifBlank { "${m.account}:${m.uid}" }

    /** What the decision model is shown for one candidate receipt mail. */
    fun receiptAsk(m: FolderMail, trip: FolderTrip, window: Pair<LocalDate, LocalDate>, zone: ZoneId): JsonObject {
        val places = LinkedHashSet<String>()
        for (s in trip.stops) {
            for (p in listOf(s.leg.from, s.leg.to)) {
                listOf(p.name, p.code, p.address).filter { it.isNotBlank() }.forEach { places += it }
            }
            if (s.leg.name.isNotBlank()) places += s.leg.name
        }
        return buildJsonObject {
            put("trip_days", buildJsonArray { trip.days.map { it.day }.distinct().sorted().forEach { add(it.toString()) } })
            put("window", buildJsonObject { put("from", window.first.toString()); put("to", window.second.toString()) })
            put("places", buildJsonArray { places.take(24).forEach { add(it) } })
            put("mail", buildJsonObject {
                put("date", Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate().toString())
                put("sender", m.sender)
                put("sender_name", m.senderName)
                put("subject", m.subject)
                put("text", MailText.clean(FolderRead.fresh(m.text)).take(1_500))
            })
            put("receipt", buildJsonObject {
                put("merchant", m.senderName.ifBlank { m.sender })
                put("place", "")
                put("day", Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate().toString())
                put("amount", Amounts.of(m.text).maxByOrNull { it.value }?.let { "${it.text} ${it.currency ?: "EUR"}" }.orEmpty())
            })
        }
    }

    fun queryTerms(): List<String> = receiptQuery

    fun csv(items: List<ExpenseItem>): String {
        val header = listOf("Day", "Merchant", "Amount", "Currency", "Paid with", "Source", "Status")
        val rows = items.map { it ->
            listOf(
                it.day.toString(),
                it.merchant,
                it.amount.setScale(2, RoundingMode.HALF_UP).toPlainString(),
                it.currency,
                it.paidWith,
                it.sourceLabel,
                when {
                    it.refund -> "Money back (not counted)"
                    it.needsCompare -> "Compare (${it.otherAmount.ifEmpty { "check amount" }})"
                    else -> "Counted"
                },
            )
        }
        return Csv.format(listOf(header) + rows)
    }

    /** Writes an expense claim PDF (summary by currency, per-day list, and attached receipts). */
    fun writeClaimPdf(
        ctx: Context,
        folderName: String,
        items: List<ExpenseItem>,
        files: List<FolderFile>,
        out: File,
        today: LocalDate = LocalDate.now(),
        alive: () -> Unit = {},
    ): String {
        val receiptFiles = ArrayList<Pair<Int, FolderMail>>()
        val fileById = files.associateBy { it.id }
        val rowNumbers = HashMap<Long, String>()
        var n = 0
        for (item in items) {
            val f = fileById[item.fileId]
            if (item.fileId != 0L && f != null && f.mime != FolderFile.PASS) {
                n += 1
                rowNumbers[item.id] = "#$n"
                receiptFiles += n to FolderMail(
                    folderId = item.entry.folderId, account = "", box = FolderPapers.BOX, uid = 0,
                    sender = "", subject = item.merchant.ifBlank { "Receipt #$n" }, at = item.entry.at,
                    text = "", paper = FolderMail.SHARED, file = f.id,
                )
            }
        }
        val totalsList = totals(items)
        val byDayList = byDay(items)
        val pieces = buildList {
            add(Piece.Head("$folderName - Expense claim", 1))
            add(Piece.Words("Prepared with Caboose on ${today.format(dayFmt)}.", quiet = true))
            if (totalsList.isNotEmpty()) {
                add(Piece.Head("Totals by currency", 2))
                add(Piece.Table(listOf("Currency", "Total"), totalsList.map { listOf(it.currency, it.shown) }))
            }
            val uncounted = items.count { it.needsCompare }
            if (uncounted > 0) {
                add(Piece.Words("$uncounted item(s) still marked Compare were not included in totals.", quiet = true))
            }
            if (byDayList.isNotEmpty()) {
                add(Piece.Head("Expenses", 2))
                val tableRows = byDayList.flatMap { d ->
                    d.items.map { it ->
                        listOf(
                            d.day.toString(),
                            MailText.header(it.merchant.ifBlank { "Expense" }),
                            if (it.refund) "Money back: ${it.shown}" else it.shown,
                            it.paidWith,
                            rowNumbers[it.id] ?: MailText.header(it.sourceLabel),
                        )
                    }
                }
                add(Piece.Table(listOf("Day", "Merchant", "Amount", "Paid with", "Receipt"), tableRows))
            }
        }
        return FolderPdf.writeSheets(ctx, "$folderName - Expense claim", pieces, receiptFiles, files, out, alive)
    }
}
