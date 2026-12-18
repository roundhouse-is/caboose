package app.caboose.folders

import app.caboose.data.PersonLanguage
import app.caboose.mail.MailText
import app.caboose.mail.MailView
import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reading a paper of a health folder for medicines and diagnoses. The model says what a line means; [HealthCall] checks that
 * what is kept stands on the paper. Pure.
 */
object HealthRead {
    fun instructions(language: String): String =
        HealthWords.READ_INSTRUCTIONS.replace("{language}", language) + "\n" + PersonLanguage.line(language)

    fun input(text: String): String = MailText.wrap(MailView("health-paper", "A paper of the person's health folder", "", "", text))

    data class ReadDiagnosis(
        val words: String,
        val translation: String,
        val code: String,
        val certainty: String,
        val side: String,
        val chronic: Boolean,
        val chronicQuote: String,
        val quote: String,
    )

    data class ReadMedicine(
        val name: String,
        val strength: String,
        val perDay: BigDecimal?,
        val asNeeded: Boolean,
        val pack: String?,
        val links: List<Int>,
        val quote: String,
    )

    data class Read(
        val date: LocalDate?,
        val medicines: List<ReadMedicine>,
        val diagnoses: List<ReadDiagnosis>,
    )

    private val json = Json { ignoreUnknownKeys = true }

    private fun parseNumber(s: String): BigDecimal? = s.trim().replace(',', '.').let { t ->
        if (t.isEmpty()) null else runCatching { BigDecimal(t) }.getOrNull()
    }

    private val fractions = mapOf('½' to BigDecimal("0.5"), '¼' to BigDecimal("0.25"), '¾' to BigDecimal("0.75"), '⅓' to BigDecimal("0.333333"), '⅔' to BigDecimal("0.666667"))

    private fun fractionOrNumber(s: String): BigDecimal? {
        val t = s.trim()
        if (t.length == 1 && t[0] in fractions) return fractions.getValue(t[0])
        parseNumber(t)?.let { return it }
        // "1/2" and "1/4"
        val m = Regex("^(\\d+)\\s*/\\s*(\\d+)$").matchEntire(t) ?: return null
        val a = m.groupValues[1].toBigDecimal(); val b = m.groupValues[2].toBigDecimal()
        return if (b == BigDecimal.ZERO) null else a.divide(b, 6, java.math.RoundingMode.HALF_UP).stripTrailingZeros()
    }

    /** A dose like 1-0-1 or ½-0-½: the sum of the numbers joined by a hyphen. */
    fun doseSum(s: String): BigDecimal? {
        val parts = s.trim().split(Regex("\\s*-\\s*"))
        if (parts.size < 2) return null
        val values = parts.map { fractionOrNumber(it) ?: return null }
        return values.fold(BigDecimal.ZERO, BigDecimal::add).stripTrailingZeros()
    }

    private fun plain(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim()

    private fun stands(hay: String, needle: String): Boolean {
        if (needle.isBlank()) return true
        return plain(hay).contains(plain(needle))
    }

    private fun tokenStands(hay: String, needle: String): Boolean {
        if (needle.isBlank()) return false
        val n = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(needle.trim()) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        return n.containsMatchIn(hay)
    }

    private fun bool(o: JsonObject, k: String): Boolean {
        val p = o[k] as? JsonPrimitive ?: return false
        return if (p.isString) p.content.equals("true", true) else p.booleanOrNull ?: false
    }
    private fun str(o: JsonObject, k: String): String = ((o[k] as? JsonPrimitive)?.contentOrNull ?: "").trim()

    private val dateDot = Regex("(?<!\\d)(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})(?!\\d)")
    private val dateIso = Regex("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)")
    private val dateSlash = Regex("(?<!\\d)(\\d{1,2})/(\\d{1,2})/(\\d{4})(?!\\d)")

    /** Whether the paper itself names a country, so a slash date counts as day first. */
    private fun namesCountry(page: String): Boolean {
        val words = Regex("\\b(DE|GB|UK|AT|CH|FR|IT|ES|NL|BE|PL|EU|USA|US|Deutschland|Germany|Österreich|Austria|Schweiz|Switzerland|France|United Kingdom|England|Scotland|Ireland|Spanien|Spain|Italien|Italy|Niederlande|Netherlands|Belgien|Belgium|Polen|Poland)\\b", RegexOption.IGNORE_CASE)
        return words.containsMatchIn(page)
    }

    private fun datePrinted(quote: String, date: LocalDate, page: String): Boolean {
        for (m in dateDot.findAll(quote)) {
            val d = m.groupValues[1].toIntOrNull() ?: continue
            val mo = m.groupValues[2].toIntOrNull() ?: continue
            val y = m.groupValues[3].toIntOrNull() ?: continue
            if (runCatching { LocalDate.of(y, mo, d) }.getOrNull() == date) return true
        }
        for (m in dateIso.findAll(quote)) {
            val y = m.groupValues[1].toIntOrNull() ?: continue
            val mo = m.groupValues[2].toIntOrNull() ?: continue
            val d = m.groupValues[3].toIntOrNull() ?: continue
            if (runCatching { LocalDate.of(y, mo, d) }.getOrNull() == date) return true
        }
        if (namesCountry(page)) for (m in dateSlash.findAll(quote)) {
            val d = m.groupValues[1].toIntOrNull() ?: continue
            val mo = m.groupValues[2].toIntOrNull() ?: continue
            val y = m.groupValues[3].toIntOrNull() ?: continue
            if (runCatching { LocalDate.of(y, mo, d) }.getOrNull() == date) return true
        }
        return false
    }

    private fun checkedDate(page: String, said: String, quote: String): LocalDate? {
        val d = FolderCheck.date(said) ?: return null
        if (quote.isBlank() || FolderCheck.find(page, quote) == null) return null
        return d.takeIf { datePrinted(quote, it, page) }
    }

    private val codeShape = Regex("^[A-Za-z]\\d{2}(?:\\.\\d{1,2})?$")

    private fun codeStands(quote: String, code: String): Boolean {
        if (!codeShape.matches(code)) return false
        val r = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(code) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        return r.containsMatchIn(quote)
    }

    private fun certaintyAfter(quote: String, code: String): String {
        if (code.isEmpty()) return ""
        val m = Regex(Regex.escape(code), RegexOption.IGNORE_CASE).find(quote) ?: return ""
        var i = m.range.last + 1
        while (i < quote.length && quote[i].isWhitespace()) i++
        if (i >= quote.length) return ""
        val c = quote[i]
        if (c !in "GVAZ") return ""
        val next = quote.getOrNull(i + 1)
        if (next != null && (next.isLetterOrDigit())) return ""
        return c.toString()
    }

    /** The kept result for [page] against what the model [answer] said. Null when [answer] cannot be read. */
    fun read(page: String, answer: String, added: LocalDate, region: String = Locale.getDefault().country): Read? {
        val o = runCatching { Json.parseToJsonElement(answer.substring(answer.indexOf('{'), answer.lastIndexOf('}') + 1)).jsonObject }.getOrNull() ?: return null
        val date = checkedDate(page, str(o, "letter_date"), str(o, "date_quote"))
        val rawDiagnoses = (o["diagnoses"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val keptByRaw = HashMap<Int, Int>()
        val diagnoses = ArrayList<ReadDiagnosis>()
        rawDiagnoses.forEachIndexed { idx, d ->
            val quote = str(d, "quote")
            if (quote.isEmpty() || FolderCheck.find(page, quote) == null) return@forEachIndexed
            val codeRaw = str(d, "code")
            val code = if (codeStands(quote, codeRaw)) codeRaw else ""
            val certainty = certaintyAfter(quote, code)
            val sideRaw = str(d, "side")
            val side = if (sideRaw.isNotEmpty() && stands(quote, sideRaw)) sideRaw else ""
            val wordsRaw = str(d, "words")
            val words = if (wordsRaw.isNotEmpty() && stands(quote, wordsRaw)) wordsRaw else ""
            val cq = str(d, "chronic_quote")
            val chronic = cq.isNotEmpty() && FolderCheck.find(page, cq) != null
            val translation = str(d, "translation")
            keptByRaw[idx + 1] = diagnoses.size
            diagnoses += ReadDiagnosis(words, translation, code, certainty, side, chronic, if (chronic) cq else "", quote)
        }
        val medicines = ArrayList<ReadMedicine>()
        (o["medicines"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.forEach { m ->
            val quote = str(m, "quote")
            if (quote.isEmpty() || FolderCheck.find(page, quote) == null) return@forEach
            val nameRaw = str(m, "name")
            val name = if (nameRaw.isNotEmpty() && stands(quote, nameRaw)) nameRaw else ""
            val strengthRaw = str(m, "strength")
            val strength = if (strengthRaw.isNotEmpty() && stands(quote, strengthRaw)) strengthRaw else ""
            val doseRaw = str(m, "dose_words")
            val doseSum = doseRaw.takeIf { it.isNotEmpty() && stands(quote, it) }?.let(::doseSum)
            val modelPer = str(m, "per_day")
            val perDay = when {
                doseSum != null -> doseSum
                modelPer.isNotEmpty() && (tokenStands(quote, modelPer) || stands(quote, modelPer)) -> parseNumber(modelPer)
                else -> null
            }?.stripTrailingZeros()
            val asNeeded = bool(m, "as_needed")
            val packRaw = str(m, "pack")
            val pack = if (packRaw.isNotEmpty() && (tokenStands(quote, packRaw) || stands(quote, packRaw))) (parseNumber(packRaw)?.stripTrailingZeros()?.toPlainString() ?: packRaw) else null
            val links = ArrayList<Int>()
            val forRaw = str(m, "for")
            val forN = forRaw.toIntOrNull()
            val forQuote = str(m, "for_quote")
            if (forN != null && forQuote.isNotEmpty() && FolderCheck.find(quote, forQuote) != null) {
                keptByRaw[forN]?.let { links += it }
            }
            medicines += ReadMedicine(name, strength, perDay, asNeeded, pack, links, quote)
        }
        return Read(date, medicines, diagnoses)
    }

    /** The rows of the Diagnoses part from kept diagnosis entries. */
    data class DiagnosisRow(
        val words: String,
        val translation: String,
        val status: String,
        val timeline: String?,
        val chronic: Boolean,
        val chronicBy: String,
        val code: String,
        /** All entries of the row, newest first. */
        val entries: List<FolderEntry>,
    )

    fun certaintyWords(c: String): String = when (c) {
        "G" -> "${HealthWords.CONFIRMED} (G)"
        "V" -> "${HealthWords.SUSPECTED} (V)"
        "A" -> "${HealthWords.RULED_OUT} (A)"
        "Z" -> "${HealthWords.PAST_CONDITION} (Z)"
        else -> ""
    }

    private fun dayOf(e: FolderEntry, zone: ZoneId): LocalDate =
        FolderCheck.date(HealthOrders.parseDiagnosis(e).date) ?: java.time.Instant.ofEpochMilli(e.at).atZone(zone).toLocalDate()

    private val rowDay = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun diagnoses(all: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): List<DiagnosisRow> {
        val kept = all.filter { it.kind == "diagnosis" && !it.gone && (it.confirmed || it.mine || it.sure) }
        val groups = LinkedHashMap<String, MutableList<FolderEntry>>()
        for (e in kept) {
            val code = HealthOrders.parseDiagnosis(e).code
            val key = if (code.isNotEmpty()) "c:$code" else "e:${e.id}"
            groups.getOrPut(key) { ArrayList() } += e
        }
        val rows = groups.values.map { l ->
            val sorted = l.sortedWith(compareByDescending<FolderEntry> { dayOf(it, zone).toEpochDay() }.thenByDescending { it.id })
            val newest = sorted.first()
            val ni = HealthOrders.parseDiagnosis(newest)
            val words = newest.value.ifBlank { newest.words }
            val translation = newest.words
            val chronicEntry = sorted.firstOrNull { HealthOrders.parseDiagnosis(it).chronic.isNotEmpty() }
            val chronicBy = chronicEntry?.let { HealthOrders.parseDiagnosis(it).chronic }.orEmpty()
            val chronic = chronicBy.isNotEmpty()
            val cert = certaintyWords(ni.certainty)
            val status = buildList {
                if (cert.isNotEmpty()) add(cert)
                if (chronic) {
                    val cdate = chronicEntry?.let { dayOf(it, zone) }?.format(rowDay).orEmpty()
                    add(when (chronicBy) {
                        "person" -> HealthWords.CHRONIC_PERSON
                        else -> if (cdate.isNotEmpty()) HealthWords.chronicLetter(cdate) else ""
                    })
                }
            }.filter { it.isNotEmpty() }.joinToString(". ")
            val timeline = if (sorted.size >= 2) sorted.sortedBy { dayOf(it, zone).toEpochDay() }.joinToString(". ") { e ->
                val i = HealthOrders.parseDiagnosis(e)
                val certTxt = certaintyWords(i.certainty)
                val d = dayOf(e, zone).format(rowDay)
                if (certTxt.isNotEmpty()) "$certTxt, $d" else d
            } + "." else null
            DiagnosisRow(words, translation, status, timeline, chronic, chronicBy, ni.code, sorted)
        }
        return rows.sortedWith(compareBy<DiagnosisRow> { !it.chronic }.thenByDescending { r ->
            r.entries.maxOfOrNull { dayOf(it, zone).toEpochDay() } ?: Long.MIN_VALUE
        }.thenBy { it.words })
    }

    /** Link line from a medicine to its diagnoses. */
    fun medicineLinks(e: FolderEntry, diagnoses: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): String {
        val info = HealthOrders.parseInfo(e)
        if (info.links.isEmpty()) return HealthWords.MED_NO_LINK
        val byId = diagnoses.associateBy { it.id }
        val parts = info.links.mapNotNull { l ->
            val d = byId[l.diagnosis] ?: return@mapNotNull null
            val words = d.value.ifBlank { d.words }
            when {
                l.by == "person" -> "$words, linked by you"
                else -> {
                    val day = dayOf(d, zone).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
                    "$words, linked in the letter of $day"
                }
            }
        }
        return if (parts.isEmpty()) HealthWords.MED_NO_LINK else "For: " + parts.joinToString("; ") + "."
    }
}

/** Pure checks on what a health paper says, named as in the spec. */
object HealthCheck {
    fun of(page: String, answer: String, added: LocalDate, region: String = Locale.getDefault().country): HealthRead.Read? =
        HealthRead.read(page, answer, added, region)

    fun doseWords(s: String): BigDecimal? = HealthRead.doseSum(s)
    fun certaintyWords(c: String): String = HealthRead.certaintyWords(c)
    fun diagnoses(all: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): List<HealthRead.DiagnosisRow> = HealthRead.diagnoses(all, zone)
}
