package app.caboose.folders

import app.caboose.mail.MailText
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the receipt mail itself gave for its details page: the purchase time, the place and the full text. */
data class ReceiptInfo(val bought: String = "", val place: String = "", val text: String = "")

/** What the receipt details page shows. [title] is the merchant when known, else the mail subject. */
data class ReceiptDetails(
    val merchant: String,
    val whenText: String,
    val amount: String,
    val place: String,
    val subject: String,
    val sender: String,
    val text: String,
) {
    val title: String get() = merchant.ifBlank { subject.ifBlank { "Receipt" } }
}

/**
 * The words and order of the trip receipts picker: one title, line, spoken label and details per receipt,
 * the checkbox label, the running total of the ticked ones, and oldest-first ordering.
 * Shared cases are in `receipt-picker.json`.
 */
object ReceiptPicker {
    const val INSTRUCTION = "Tick the receipts that belong to this trip."
    const val OPEN_MAIL = "Open the mail"
    const val CHOICE = "Counts for this trip"
    private const val TITLE_MAX = 48
    private const val UNKNOWN_SENDER = "Unknown sender"
    private val shortDay = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val longDay = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.ENGLISH)
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val email = Regex("[A-Za-z0-9._%+'-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val relay = Regex("\\s*\\[via [^\\]]+\\]\\s*$", RegexOption.IGNORE_CASE)
    private val spaces = Regex("\\s+")
    private val words = Regex("[\\p{L}\\p{N}]+")
    private val placeLine = Regex("(?im)^\\s*(?:place|location|venue|where)\\s*:\\s*(.+?)\\s*$")
    private val isoTime = Regex("(?<!\\d)(\\d{4})-(\\d{1,2})-(\\d{1,2})[T ](\\d{1,2})[:.](\\d{2})(?::\\d{2})?(?!\\d)")
    private val namedTime = Regex("(?i)(?<!\\d)(\\d{1,2})\\s+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+(\\d{4})[\\s,]+(?:(?:at|um|uhr)\\s+)?(\\d{1,2})[:.](\\d{2})(?:\\s*([ap])\\.?m\\.?)?")
    private val months = mapOf("jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12)
    private val kinds = listOf(
        "ride" to "Ride",
        "taxi" to "Ride",
        "flight" to "Flight",
        "train" to "Train",
        "rail" to "Train",
        "ferry" to "Ferry",
        "bus" to "Bus",
        "hotel" to "Stay",
        "stay" to "Stay",
        "parking" to "Parking",
        "fuel" to "Fuel",
        "restaurant" to "Meal",
        "dinner" to "Meal",
        "lunch" to "Meal",
        "breakfast" to "Meal",
        "meal" to "Meal",
        "cafe" to "Cafe",
        "coffee" to "Coffee",
        "bakery" to "Bakery",
        "newsletter" to "Newsletter",
        "books" to "Books",
        "book" to "Books",
        "subscription" to "Subscription",
        "booking" to "Booking",
        "kiosk" to "Kiosk",
        "shop" to "Shop",
        "order" to "Order",
        "ticket" to "Ticket",
    )

    /** Who was paid, or the mail subject when no merchant name is known. Never a placeholder. */
    fun title(o: ReceiptOffer): String = cut(merchant(o).ifBlank { MailText.header(o.subject).trim() }.ifBlank { "Receipt" }, TITLE_MAX)

    /** A merchant name, or blank when only an address or no name is known. Never an address or a relay tag. */
    fun merchant(o: ReceiptOffer): String {
        val name = MailText.header(o.senderName).trim()
        val clean = relay.replace(name, "").trim()
        if (clean.isEmpty() || clean.contains('@') || email.containsMatchIn(clean)) return ""
        return spaces.replace(clean, " ")
    }

    /** Short word for what was paid, skipping any word already in the merchant name. */
    fun what(o: ReceiptOffer): String {
        val subjectStems = stems(MailText.header(Conversations.subject(o.subject)))
        if (subjectStems.isEmpty()) return ""
        val merchantStems = stems(merchant(o))
        for ((needle, label) in kinds) {
            if (stem(needle) in subjectStems && stem(label.lowercase(Locale.ENGLISH)) !in merchantStems) return label
        }
        return ""
    }

    /** What was paid, the purchase time when the mail gives one (else when the mail came), and the amount. */
    fun line(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo = ReceiptInfo()): String =
        listOf(what(o), shortWhen(o, zone, info), amount(o)).filter { it.isNotEmpty() }.joinToString(", ")

    /** What a screen reader reads for the row, separate from its checkbox. */
    fun spoken(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo = ReceiptInfo()): String =
        listOf(title(o), what(o), amount(o), longWhen(o, zone, info)).filter { it.isNotEmpty() }.joinToString(", ")

    /** Offers ordered by when each receipt happened (purchase time when known, else mail time), oldest first. */
    fun sorted(offers: List<ReceiptOffer>, zone: ZoneId, infos: Map<String, ReceiptInfo> = emptyMap()): List<ReceiptOffer> =
        offers.sortedWith(compareBy<ReceiptOffer> { happenedAt(it, zone, infos[it.key] ?: ReceiptInfo()) }.thenBy { it.at }.thenBy { it.key })

    /** Keys ticked when the picker first opens: only those the model judged a trip receipt. */
    fun defaultKeys(offers: List<ReceiptOffer>): Set<String> = offers.filter { it.ticked }.map { it.key }.toSet()

    fun checkbox(counted: Boolean): String = "$CHOICE, ${if (counted) "ticked" else "not ticked"}"

    fun details(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo = ReceiptInfo()): ReceiptDetails {
        val merchant = merchant(o)
        val subject = MailText.header(o.subject).ifBlank { "No subject" }
        return ReceiptDetails(
            merchant = merchant,
            whenText = longWhen(o, zone, info),
            amount = amount(o),
            place = MailText.header(info.place).trim(),
            subject = subject,
            sender = merchant.ifBlank { UNKNOWN_SENDER },
            text = MailText.clean(info.text),
        )
    }

    /** Reads the purchase time and place from a receipt mail's text. */
    fun read(text: String, place: String = ""): ReceiptInfo {
        val clean = MailText.clean(text)
        if (clean.isEmpty()) return ReceiptInfo(place = MailText.header(place).trim())
        val found = boughtAt(clean)
        val parsedPlace = placeLine.find(clean)?.groupValues?.get(1)?.trim().orEmpty()
        return ReceiptInfo(
            bought = found?.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)?.take(16).orEmpty(),
            place = MailText.header(place.ifBlank { parsedPlace }).trim(),
            text = clean,
        )
    }

    private fun stem(word: String): String = if (word.length >= 4 && word.endsWith('s')) word.dropLast(1) else word

    private fun stems(text: String): Set<String> = words.findAll(text.lowercase(Locale.ENGLISH)).map { stem(it.value) }.toSet()

    fun total(offers: List<ReceiptOffer>): String {
        val count = offers.size
        val head = if (count == 1) "1 receipt" else "$count receipts"
        if (count == 0) return head
        val sums = LinkedHashMap<String, BigDecimal>()
        for (o in offers) {
            val amount = FolderCheck.amount(o.amount) ?: continue
            val currency = FolderExpenses.currency(o.amount)
            sums[currency] = (sums[currency] ?: BigDecimal.ZERO) + amount
        }
        if (sums.isEmpty()) return head
        return (listOf(head) + sums.map { (currency, sum) -> FolderExpenses.shownAmount(sum, currency) }).joinToString(", ")
    }

    private fun amount(o: ReceiptOffer): String = MailText.header(o.amount).trim()

    private fun happenedAt(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo): Instant =
        boughtInstant(info.bought, zone) ?: Instant.ofEpochMilli(o.at)

    private fun boughtInstant(value: String, zone: ZoneId): Instant? {
        val v = value.trim()
        if (v.isEmpty()) return null
        runCatching { LocalDateTime.parse(v).atZone(zone).toInstant() }.getOrNull()?.let { return it }
        runCatching { Instant.parse(v) }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(v).toInstant() }.getOrNull()?.let { return it }
        return null
    }

    private fun moment(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo): LocalDateTime =
        boughtAtFromValue(info.bought, zone) ?: Instant.ofEpochMilli(o.at).atZone(zone).toLocalDateTime()

    private fun shortWhen(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo): String =
        moment(o, zone, info).let { it.format(shortDay) + ", " + it.format(clock) }

    private fun longWhen(o: ReceiptOffer, zone: ZoneId, info: ReceiptInfo): String =
        moment(o, zone, info).let { it.format(longDay) + ", " + it.format(clock) }

    private fun boughtAtFromValue(value: String, zone: ZoneId): LocalDateTime? {
        val v = value.trim()
        if (v.isEmpty()) return null
        runCatching { LocalDateTime.parse(v) }.getOrNull()?.let { return it }
        runCatching { Instant.parse(v).atZone(zone).toLocalDateTime() }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(v).atZoneSameInstant(zone).toLocalDateTime() }.getOrNull()?.let { return it }
        return null
    }

    private fun boughtAt(text: String): LocalDateTime? {
        data class Hit(val at: Int, val value: LocalDateTime)
        val hits = ArrayList<Hit>()
        for (m in isoTime.findAll(text)) {
            val (y, mo, d, h, mi) = listOf(1, 2, 3, 4, 5).map { m.groupValues[it].toIntOrNull() ?: return@map -1 }
            val day = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: continue
            if (h !in 0..23 || mi !in 0..59) continue
            hits += Hit(m.range.first, day.atTime(h, mi))
        }
        for (m in namedTime.findAll(text)) {
            val d = m.groupValues[1].toIntOrNull() ?: continue
            val mo = months[m.groupValues[2].take(3).lowercase()] ?: continue
            val y = m.groupValues[3].toIntOrNull() ?: continue
            val day = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: continue
            var h = m.groupValues[4].toIntOrNull() ?: continue
            val mi = m.groupValues[5].toIntOrNull() ?: continue
            when (m.groupValues[6].lowercase().take(1)) {
                "p" -> if (h < 12) h += 12
                "a" -> if (h == 12) h = 0
            }
            if (h !in 0..23 || mi !in 0..59) continue
            hits += Hit(m.range.first, day.atTime(h, mi))
        }
        return hits.minByOrNull { it.at }?.value
    }

    /** Cuts between words when room is short, with an ellipsis. */
    private fun cut(text: String, most: Int): String {
        if (text.length <= most) return text
        val head = text.take(most)
        val whole = if (text[most].isWhitespace()) head
        else head.substringBeforeLast(' ').takeIf { it.length >= most / 2 } ?: head
        return whole.trimEnd(' ', ',', ';', ':', '.', '-') + "\u2026"
    }
}
