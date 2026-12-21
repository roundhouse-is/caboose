package app.caboose.mail

import java.net.URI
import java.net.URLDecoder

/** One carrier tracking link built from the number in a mail. */
data class TrackingLink(val carrier: String, val number: String, val url: String)

/**
 * The public tracking URL patterns of the carriers that shop and shipping mails name. One table, so a link is built the same way for
 * every mail and every caller. No network request is made here.
 */
object Tracking {
    class Carrier(val name: String, val aliases: List<String>, val hosts: List<String>, val number: Regex, val url: (String) -> String)

    val carriers: List<Carrier> = listOf(
        Carrier("DPD", listOf("dpd"), listOf("dpd.de", "dpd.com", "tracking.dpd.de"), Regex("\\b\\d{10,15}\\b")) { "https://tracking.dpd.de/status/en_US/parcel/$it" },
        Carrier("DHL", listOf("dhl"), listOf("dhl.com", "dhl.de"), Regex("\\b(?:\\d{10,14}|JJD[0-9A-Z]{10,20})\\b")) { "https://www.dhl.com/global-en/home/tracking.html?tracking-id=$it" },
        Carrier("Hermes", listOf("hermes", "evri"), listOf("myhermes.de", "hermesworld.com", "evri.com"), Regex("\\b\\d{10,16}\\b")) { "https://www.myhermes.de/empfangen/sendungsverfolgung/sendungsinformation/#$it" },
        Carrier("GLS", listOf("gls"), listOf("gls-group.eu", "gls-group.com"), Regex("\\b\\d{8,11}\\b")) { "https://gls-group.eu/EU/en/parcel-tracking?match=$it" },
        Carrier("UPS", listOf("ups"), listOf("ups.com"), Regex("\\b1Z[0-9A-Z]{16}\\b")) { "https://www.ups.com/track?tracknum=$it" },
        Carrier("Deutsche Post", listOf("deutsche post", "deutschepost", "einschreiben"), listOf("deutschepost.de"), Regex("\\b(?:R[A-Z0-9]{6,20}DE|\\d{12,14})\\b")) { "https://www.deutschepost.de/sendung/simpleQuery.html?locale=de_DE&form.barcode=$it" },
        Carrier("FedEx", listOf("fedex"), listOf("fedex.com"), Regex("\\b(?:\\d{12}|\\d{15}|\\d{20})\\b")) { "https://www.fedex.com/fedextrack/?trknbr=$it" },
    )

    /**
     * The carrier a parcel number typed by hand belongs to, by the formats of [carriers]: the number without spaces must match one
     * carrier's format as a whole. Blank when none or several match, so the person picks. Shared cases: `carrierGuess`.
     */
    fun guess(number: String): String {
        val flat = number.filterNot(Char::isWhitespace).uppercase()
        if (flat.isEmpty()) return ""
        val hits = carriers.filter { c -> c.number.findAll(flat).any { it.value == flat } }
        return hits.singleOrNull()?.name.orEmpty()
    }

    private val trackingWord = Regex("(?i)\\b(tracking|track|sendung|sendungsnummer|sendungsverfolgung|parcel|package|paket|shipment|barcode|einschreiben)\\b")
    private val urlInText = Regex("https?://[^\\s<>\"']+")

    /** Carrier links found in the words of [text] and in the [links] of the mail, each carrier and number once. */
    fun links(text: String, links: List<String> = emptyList()): List<TrackingLink> {
        val out = LinkedHashMap<Pair<String, String>, TrackingLink>()
        fun add(c: Carrier, number: String) {
            if (number.isBlank()) return
            out.getOrPut(c.name to number) { TrackingLink(c.name, number, c.url(number)) }
        }
        val lines = text.lines()
        for (i in lines.indices) {
            val line = lines[i]
            val around = listOf(lines.getOrNull(i - 1), line, lines.getOrNull(i + 1)).joinToString(" ")
            for (c in carriers) {
                val named = c.aliases.any { word(it, around) } || c.hosts.any { it in around.lowercase() }
                if (!named) continue
                val likely = trackingWord.containsMatchIn(line) || c.aliases.any { word(it, line) } || c.hosts.any { it in line.lowercase() }
                if (!likely) continue
                c.number.findAll(line).forEach { add(c, it.value) }
            }
        }
        val all = (links + urlInText.findAll(text).map { it.value }.toList()).distinct()
        for (raw in all) {
            val url = raw.trimEnd('.', ',', ';', ')', ']')
            val host = runCatching { URI(url).host }.getOrNull()?.lowercase() ?: continue
            val c = carriers.firstOrNull { x -> x.hosts.any { host == it || host.endsWith(".$it") } } ?: continue
            val decoded = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
            c.number.find(decoded)?.let { add(c, it.value) }
        }
        return out.values.toList()
    }

    private fun word(w: String, text: String) = Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(w) + "(?![\\p{L}\\p{N}])").containsMatchIn(text)
}

/** What an order or shipping mail states, in the app's own labels. No status is guessed from an address or from tracking. */
data class OrderFacts(val status: String = "", val address: String = "", val delivered: Boolean = false) {
    val lines: List<String> get() = listOfNotNull(
        status.takeIf { it.isNotBlank() }?.let { "Status: $it" },
        address.takeIf { it.isNotBlank() }?.let { (if (delivered) "Delivered to: " else "Ships to: ") + it },
    )
}

object OrderMail {
    private val statusLine = Regex("(?i)^\\s*(?:order|shipping|delivery|shipment|parcel|tracking|package|bestell|sendungs|liefer|versand)?\\s*(?:status|state)\\s*[:：\\-]\\s*(.+?)\\s*$")
    private val addressLine = Regex("(?i)^\\s*(?:(?:delivery|shipping|ship|ships|deliver|delivered|liefer|versand|zustell)(?:ing|ed|s)?\\s*(?:address|adresse|anschrift|to)|lieferadresse|versandadresse|lieferanschrift|versandanschrift)\\s*[:：]\\s*(.*?)\\s*$")
    private val fieldLine = Regex("(?i)^\\s*[\\p{L} ]{2,32}\\s*[:：]\\s*\\S")
    private val deliveredStatus = Regex("(?i)\\b(delivered|zugestellt|ausgeliefert)\\b")
    private val notDelivered = Regex("(?i)\\b(?:not|nicht|noch\\s+nicht|never|un)\\s*(?:yet\\s+)?(?:delivered|zugestellt|ausgeliefert)\\b")
    private val deliveredSentence = Regex("(?i)\\b(?:was|were|has\\s+been|have\\s+been|is|are)\\s+delivered\\b|\\b(?:wurde|ist)\\s+(?:erfolgreich\\s+)?zugestellt\\b")

    private fun saysDelivered(s: String) = deliveredStatus.containsMatchIn(s) && !notDelivered.containsMatchIn(s)

    fun of(text: String): OrderFacts {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').lines()
        var status = ""
        var address = ""
        var labelDelivered = false
        var delivered = false
        for (i in lines.indices) {
            val line = lines[i]
            if (status.isEmpty()) statusLine.matchEntire(line)?.let { status = it.groupValues[1].trim().take(160) }
            if (address.isEmpty()) addressLine.matchEntire(line)?.let { m ->
                labelDelivered = line.trimStart().lowercase().startsWith("delivered")
                val first = m.groupValues[1].trim()
                if (first.isNotEmpty()) address = first
                else {
                    val more = ArrayList<String>()
                    var j = i + 1
                    while (j < lines.size && more.size < 5) {
                        val next = lines[j].trim()
                        if (next.isEmpty() || fieldLine.containsMatchIn(next)) break
                        more += next
                        j++
                    }
                    address = more.joinToString(", ")
                }
            }
            if (!delivered && deliveredSentence.containsMatchIn(line) && !notDelivered.containsMatchIn(line)) delivered = true
        }
        if (status.isNotEmpty() && saysDelivered(status)) delivered = true
        if (labelDelivered && !notDelivered.containsMatchIn(lines.firstOrNull { addressLine.matches(it) }.orEmpty())) delivered = true
        return OrderFacts(status.take(120), address.take(300), delivered)
    }

    /** The lines the mail reader gives the model for an order or shipping mail, empty for any other mail. */
    fun block(text: String): String = of(text).lines.let { if (it.isEmpty()) "" else "order facts:\n" + it.joinToString("\n") }
}
