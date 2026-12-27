package app.caboose.mail

import java.math.BigInteger
import java.net.URI

/**
 * Whether what a mail or a model gave as a parcel number can be one, and whether an order number is one to show. Both go by the shape of
 * the number and by where it stands in the mail. Shared cases are in `parcel-numbers.json`.
 */
object ParcelNumber {
    private val link = Regex("https?://[^\\s<>\"']+")
    private val allowed = Regex("[A-Za-z0-9 \\u00a0.\\-]+")
    private val gap = Regex("[ \\u00a0.\\-]+")
    /** What is written like a number but is a day, a phone number with its country, or a tax number. */
    private val none = Regex("\\d{1,4}[.\\- ]\\d{1,2}[.\\- ]\\d{2,4}|20[2-4]\\d(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])|00[1-9][\\d ]{8,16}|DE\\d{9}|ATU\\d{8}")
    private val iban = Regex("[A-Z]{2}\\d{2}[A-Z0-9]{11,30}")
    /** Formats that only a carrier gives out: they count wherever they stand. */
    private val known = listOf("[A-Z]{2}\\d{9}[A-Z]{2}", "1Z[0-9A-Z]{16}", "J[JV]D\\d{10,20}", "00340\\d{15}", "TBA\\d{10,14}", "3S[A-Z0-9]{2,6}\\d{6,10}", "LP\\d{14}", "4PX\\d{10,16}(?:CN)?", "99\\d{16}").map(::Regex)
    /** A short code of letters and digits, such as the Track ID of GLS. It counts only where the mail says what it is. */
    private val code = Regex("(?=.*\\d)[A-Z0-9]{8}")

    // The words beside a number only decide where its shape leaves a doubt.
    private val parcelWords = listOf("track", "sendung", "parcel", "paket", "pakket", "package", "shipment", "consignment", "waybill", "einschreiben", "zustell", "identcode", "identnum", "colis", "suivi", "zending", "paquete", "seguimiento", "pacco", "spedizione", "paczk", "przesy")
    private val orderWords = listOf("order", "bestell", "auftrag", "commande", "pedido", "ordine")
    private val otherWords = listOf("telefon", "phone", "mobil", "hotline", "invoice", "rechnung", "kunden", "customer", "artikel", "article", "item", "konto", "account", "steuer", "gutschein", "voucher")
    private val otherShort = setOf("tel", "fax", "sku", "ean", "gtin", "isbn", "iban", "vat", "ust", "ustid")
    /** A number with a name of its own right before it: "Kundennummer", "Kd.-Nr.:". The first group is the name without the word for number. */
    private val named = Regex("(\\p{L}{2,}?)(?:s?(?:nummer|number|nr)|(?:\\.\\s?-?|-)(?:nummer|number|nr|no))[.:#\\s]*$")
    private val toOrder = Regex("\\p{L}+[#\\s]*$")
    private val sentence = Regex("(?<=[?!])\\s+|(?<=\\p{L}{4}\\.)\\s+(?=\\p{Lu})")
    private val word = Regex("[\\p{L}]+|[\\p{N}][\\p{N}.\\-]*")

    private enum class Label { PARCEL, ORDER, OTHER }

    fun flat(s: String): String = s.filter { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }.uppercase()

    /** Whether [number] is a parcel number of the mail [text]. [text] is blank when the mail is not there any more; [order] is the order number. */
    fun good(number: String, text: String, order: String = ""): Boolean {
        val raw = number.trim(); val flat = flat(raw)
        if (!allowed.matches(raw) || flat.length !in 8..35 || none.matches(raw)) return false
        if (known.any { it.matches(flat) }) return true
        if (isIban(flat)) return false
        val short = code.matches(raw) && raw.any(Char::isLetter)
        if (!short && !shape(raw, flat)) return false
        val links = link.findAll(text).map { it.value }.filter { flat in flat(it) }.toList()
        if (links.any(::carriers)) return true
        if (flat == flat(order)) return false
        val strong = !short && flat.count(Char::isDigit) >= 12 && '-' !in raw && '.' !in raw
        if (text.isBlank()) return !short
        val spots = spots(text, flat)
        if (spots.isEmpty()) return if (links.isEmpty()) strong else links.any { l -> parcelWords.any { it in l.lowercase() } }
        val labels = spots.map { label(it) }
        return Label.PARCEL in labels || strong && labels.any { it == null }
    }

    /** One run of letters and digits, mostly digits: every group of it holds a digit, but for a few capitals at its start or end. */
    private fun shape(raw: String, flat: String): Boolean {
        if (raw.any { it in 'a'..'z' }) return false
        val groups = raw.split(gap).filter { it.isNotEmpty() }
        val whole = groups.withIndex().all { (i, g) -> g.any(Char::isDigit) || (i == 0 || i == groups.lastIndex) && g.length <= 4 && g.all { it in 'A'..'Z' } }
        val turns = flat.zipWithNext().count { (a, b) -> a.isDigit() != b.isDigit() }
        // A token out of a link is mostly digits too, but changes between letters and digits all the time.
        return whole && flat.count(Char::isDigit) * 2 >= flat.length && turns <= 5 && Regex("[A-Z]{7}").find(flat) == null
    }

    private fun isIban(flat: String): Boolean {
        if (!iban.matches(flat)) return false
        val digits = (flat.drop(4) + flat.take(4)).map { if (it.isDigit()) it.toString() else (it - 'A' + 10).toString() }.joinToString("")
        return BigInteger(digits).mod(BigInteger.valueOf(97)).toInt() == 1
    }

    private fun carriers(url: String): Boolean {
        val host = runCatching { URI(url.trimEnd('.', ',', ';', ')', ']')).host }.getOrNull()?.lowercase() ?: return false
        return Tracking.carriers.any { c -> c.hosts.any { host == it || host.endsWith(".$it") } }
    }

    /** What stands before the number at each of its places outside of links: its line up to there, or the line above when it begins its line. */
    private fun spots(text: String, flat: String): List<String> {
        val find = Regex("(?<![\\p{L}\\p{N}])" + flat.toCharArray().joinToString("[ \\t\\u00a0.\\-]{0,3}") + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        val lines = text.replace(link, " ").lines().filter { it.isNotBlank() }
        return lines.flatMapIndexed { i, l -> find.findAll(l).map { m ->
            val before = l.take(m.range.first)
            if (before.any(Char::isLetter)) before else lines.getOrNull(i - 1).orEmpty() + " " + before
        }.toList() }
    }

    /** What the words before a number call it. A number in between takes the word before it: "for order 4711". */
    private fun label(text: String): Label? {
        val before = (text.split(sentence).lastOrNull { it.any(Char::isLetter) } ?: text).lowercase()
        named.find(before)?.let { return kind(it.groupValues[1]) ?: Label.OTHER }
        val open = ArrayList<Label>()
        for (w in word.findAll(before).map { it.value }) {
            if (w[0].isDigit()) { if (w.count(Char::isDigit) >= 3) open.removeLastOrNull() } else kind(w)?.let { open += it }
        }
        // "Tracking number of your order: ..." names the parcel, "your parcel for order ..." the order.
        val order = toOrder.find(before)?.let { kind(it.value.trim(' ', '#')) } == Label.ORDER
        return if (open.lastOrNull() == Label.ORDER && Label.PARCEL in open && !order) Label.PARCEL else open.lastOrNull()
    }
    private fun kind(w: String): Label? = when {
        parcelWords.any { it in w } || Tracking.carriers.any { c -> w in c.aliases } -> Label.PARCEL
        orderWords.any { w.startsWith(it) } -> Label.ORDER
        w in otherShort || otherWords.any { w.startsWith(it) } -> Label.OTHER
        else -> null
    }

    /**
     * Whether the order number [number] is one to show. A token that stands only in a link of the mails [texts] is none, and a long run of
     * mixed letters and digits needs words beside it. Such a number still joins the mails of an order.
     */
    fun showsOrder(number: String, texts: List<String>): Boolean {
        val flat = flat(number); if (flat.isEmpty()) return false
        val spots = texts.flatMap { spots(it, flat) }
        val token = flat.length >= 20 && flat.any(Char::isDigit) && flat.any(Char::isLetter)
        if (token) return spots.any { s -> Regex("\\p{L}{3,}").containsMatchIn(s) && s.trim().length <= 80 }
        return spots.isNotEmpty() || texts.none { t -> link.findAll(t).any { flat in flat(it.value) } }
    }
}
