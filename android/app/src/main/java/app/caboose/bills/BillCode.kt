package app.caboose.bills

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.net.URLDecoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The sums inside account numbers and references. They find a misread digit. They do not say whose account it is. */
object Checks {
    /** Characters of an account number by country, from the registry of ISO 13616. */
    private val lengths = ("AD24 AE23 AL28 AT20 AZ28 BA20 BE16 BG22 BH22 CH21 CY28 CZ24 DE22 DK18 EE20 ES24 FI18 FO18 FR27 GB22 GE22 GI23 GL18 GR27 HR21 HU28 IE22 IL23 IS26 IT27 " +
        "KW30 KZ20 LB28 LI21 LT20 LU20 LV21 MC27 MD24 ME22 MK19 MT31 NL18 NO15 PL28 PT25 RO24 RS22 SA24 SE24 SI19 SK24 SM27 TR26 UA29 XK20").split(" ").associate { it.take(2) to it.drop(2).toInt() }
    /** Countries whose account numbers hold digits only, so that a word after a tax number is not taken for a part of one. */
    private val digitsOnly = "AT BE BA CZ DE DK EE ES FI FO GL HR HU IS LT ME NO PL PT RS SE SI SK XK".split(" ").toSet()

    fun compact(s: String): String = s.filterNot { it.isWhitespace() || it == ' ' || it == ' ' }.uppercase()
    fun length(country: String): Int? = lengths[country]
    private fun plain(c: Char) = c in '0'..'9' || c in 'A'..'Z'
    /** Length and kind of characters of the country, without the sum. */
    fun shaped(s: String): Boolean = s.length == lengths[s.take(2)] && s.all(::plain) && s[2].isDigit() && s[3].isDigit() && (s.take(2) !in digitsOnly || s.drop(4).all { it in '0'..'9' })
    fun account(s: String): Boolean = shaped(s) && mod97(s)
    /** A reference of ISO 11649. */
    fun creditor(s: String): Boolean = s.length in 5..25 && s.startsWith("RF") && s[2].isDigit() && s[3].isDigit() && s.all(::plain) && mod97(s)
    /** The 27 digits of a Swiss bill. */
    fun swiss(s: String): Boolean = s.length == 27 && s.all { it in '0'..'9' } && s.dropLast(1).fold(0) { c, d -> TEN[(c + (d - '0')) % 10] }.let { (10 - it) % 10 } == s.last() - '0'
    fun reference(s: String): Boolean = creditor(s) || swiss(s)

    private val TEN = intArrayOf(0, 9, 4, 6, 8, 2, 7, 1, 3, 5)
    private fun mod97(s: String): Boolean = (s.drop(4) + s.take(4)).fold(0) { r, c -> if (c.isDigit()) (r * 10 + (c - '0')) % 97 else (r * 100 + (c - 'A' + 10)) % 97 } == 1
}

/** What a payment code holds. [account] is null when its sum is wrong, and [wrong] is then what stands there. [raw] is the exact text, which a new picture of the code keeps. */
@Serializable
data class PayCode(
    val kind: String, val payee: String, val account: String?, val amount: String?, val currency: String, val reference: String?,
    val due: String? = null, val wrong: String? = null, val raw: String = "",
    /** A sum stands in the code and its standard does not allow how it is written. The code asks for money that no card can name, so it is never handed over. */
    val misread: Boolean = false,
) {
    /** Two codes on one bill often say the same in two formats. */
    internal val same get() = listOf(account ?: wrong, amount, reference)
    /** An app may open it as it is. */
    val link get() = raw.takeIf { !misread && (kind == BillCode.PAYME || kind == BillCode.BEZAHL || kind == BillCode.UPI) }
}

/** Reads the payment codes on a bill by the rules of their standards, and writes one. Every other code is null: a parcel, a web page, a contact. */
object BillCode {
    const val EPC = "epc"
    const val BEZAHL = "bezahlcode"
    const val SWISS = "swiss"
    const val PAYME = "payme"
    const val UPI = "upi"
    private const val MAX_BYTES = 331
    private val MOST = BigDecimal("999999999.99")

    fun read(text: String): PayCode? = runCatching {
        when {
            text.startsWith("BCD") -> epc(text)
            text.startsWith("SPC") -> swiss(text)
            text.startsWith("bank:", true) -> bezahl(text)
            text.startsWith("https://", true) -> payme(text)
            text.startsWith("upi://", true) -> upi(text)
            else -> null
        }
    }.getOrNull()

    private fun lines(t: String) = t.split("\r\n", "\n", "\r").map { it.trim() }

    private fun of(kind: String, payee: String, account: String, sum: String, currency: String, reference: String?, raw: String, due: String? = null): PayCode? {
        val amount = money(sum)
        val a = Checks.compact(account)
        if (payee.isBlank() || a.length < 5) return null
        val right = Checks.account(a)
        return PayCode(kind, payee.trim().take(140), a.takeIf { right }, amount, currency, reference?.trim()?.ifEmpty { null }?.take(140), due, a.takeIf { !right }?.take(40), raw, misread = amount == null && sum.isNotBlank())
    }

    /** "12.3" and "5,99" become "12.30" and "5.99". Null when it is no amount of money. */
    private fun money(s: String): String? = s.trim().replace(',', '.').takeIf { Regex("\\d{1,9}(\\.\\d{1,2})?").matches(it) }?.let(::BigDecimal)?.takeIf { it.signum() > 0 }?.setScale(2)?.toPlainString()

    /** EPC069-12, versions 1 and 2. */
    private fun epc(t: String): PayCode? {
        val l = lines(t)
        if (l[0] != "BCD" || l[1] !in setOf("001", "002") || l[3] != "SCT") return null
        fun at(i: Int) = l.getOrElse(i) { "" }
        val sum = at(7)
        if (sum.isNotEmpty() && !sum.startsWith("EUR")) return null
        val structured = Checks.compact(at(9))
        val reference = if (structured.isEmpty()) at(10) else structured.takeIf { !it.startsWith("RF") || Checks.creditor(it) }
        return of(EPC, at(5), at(6), sum.removePrefix("EUR"), "EUR", reference, t)
    }

    /** SIX, Swiss Implementation Guidelines QR-bill. */
    private fun swiss(t: String): PayCode? {
        val l = lines(t)
        if (l[0] != "SPC" || l.size < 28) return null
        val currency = l[19].takeIf { it == "CHF" || it == "EUR" } ?: return null
        fun at(i: Int) = l.getOrElse(i) { "" }
        val reference = when (at(27)) { "QRR" -> at(28).takeIf(Checks::swiss); "SCOR" -> at(28).takeIf(Checks::creditor); else -> at(29) }
        return of(SWISS, l[5], l[3], l[18], currency, reference, t)
    }

    private fun query(q: String): Map<String, String> = q.split('&').filter { '=' in it }.associate { it.substringBefore('=').lowercase() to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

    private fun bezahl(t: String): PayCode? {
        if (!t.startsWith("bank://singlepaymentsepa?", true)) return null
        val q = query(t.substringAfter('?'))
        return of(BEZAHL, q["name"].orEmpty(), q["iban"].orEmpty(), q["amount"].orEmpty(), q["currency"]?.ifBlank { null } ?: "EUR", q["reason"], t)
    }

    /** Payment Link Standard of the Slovak Banking Association. Another address that only looks like it is refused. */
    private fun payme(t: String): PayCode? {
        val host = t.drop(8).substringBefore('/').substringBefore('?').lowercase()
        if (host != "payme.sk" && !host.endsWith(".payme.sk") || host.any { it == '@' || it == ':' } || '?' !in t) return null
        val q = query(t.substringAfter('?').substringBefore('#'))
        val due = q["dt"]?.let { d -> runCatching { LocalDate.parse(d.filter(Char::isDigit), DateTimeFormatter.BASIC_ISO_DATE).toString() }.getOrNull() }
        return of(PAYME, q["cn"].orEmpty(), q["iban"].orEmpty(), q["am"].orEmpty(), q["cc"]?.ifBlank { null } ?: "EUR", q["pi"]?.ifBlank { null } ?: q["msg"], t, due)
    }

    /** UPI linking specification of NPCI, v1.6. The text is handed over byte for byte, never built from a printed VPA. */
    private fun upi(t: String): PayCode? {
        if (!t.startsWith("upi://", true) || '?' !in t) return null
        val rest = t.substringAfter("://")
        val host = rest.substringBefore('?').substringBefore('/').lowercase()
        if (host != "pay") return null
        val q = query(t.substringAfter('?').substringBefore('#'))
        val pa = q["pa"]?.trim().orEmpty(); val pn = q["pn"]?.trim().orEmpty()
        if (pa.isEmpty() || pn.isEmpty()) return null
        val cu = q["cu"]?.trim()
        if (!cu.isNullOrEmpty() && !cu.equals("INR", true)) return null
        val amount = q["am"]?.takeIf { it.isNotBlank() }?.let { money(it) ?: return null }
        val reference = q["tn"]?.trim()?.ifEmpty { null } ?: q["tr"]?.trim()?.ifEmpty { null }
        return PayCode(UPI, pn.take(140), pa.take(140), amount, "INR", reference?.take(140), raw = t)
    }

    /** The EPC code for a transfer in euros, or null when the standard has no place for it. Nothing is cut short or left out without a word. */
    fun make(payee: String, account: String?, amount: String?, currency: String?, reference: String?): String? {
        val name = payee.trim(); val ref = reference?.trim().orEmpty()
        if (currency != "EUR" || account == null || !Checks.account(account) || name.isEmpty() || name.length > 70 || ref.length > 140) return null
        // A line break would move every field after it.
        if ((name + ref).any { it.isISOControl() || it == ' ' || it == ' ' }) return null
        val sum = amount?.let { money(it) ?: return null }
        if (sum != null && BigDecimal(sum) > MOST) return null
        val structured = Checks.creditor(ref)
        return listOf("BCD", "002", "1", "SCT", "", name, account, sum?.let { "EUR$it" }.orEmpty(), "", if (structured) ref else "", if (structured) "" else ref)
            .joinToString("\n").trimEnd('\n').takeIf { it.toByteArray().size <= MAX_BYTES }
    }
}
