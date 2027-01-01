package app.caboose.folders

import app.caboose.data.PersonLanguage
import app.caboose.mail.MailText
import app.caboose.mail.MailView
import kotlinx.serialization.Serializable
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

    fun doctorFacts(kind: String, language: String): String =
        HealthWords.DOCTOR_FACTS.replace("{kind}", kind) + "\n" + PersonLanguage.line(language)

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
        /** The dose as printed, like 1-0-1, when it stands in the quote. */
        val doseWords: String = "",
        /** Resolved course: ongoing, short_term, as_needed, or unknown. Never inferred ongoing silently. */
        val course: String = HealthOrders.COURSE_SHORT_TERM,
        val durationDays: Int? = null,
        val endDate: LocalDate? = null,
        val durationQuote: String = "",
    )

    data class ReadFinding(
        val words: String,
        val translation: String,
        val side: String,
        val area: String,
        val quote: String,
    )

    data class ReadCareStep(
        val kind: String,
        val words: String,
        val translation: String,
        val due: LocalDate?,
        val durationQuote: String,
        val quote: String,
    )

    data class ReadReferral(val kind: String, val reason: String, val code: String, val quote: String)

    data class Read(
        val date: LocalDate?,
        val medicines: List<ReadMedicine>,
        val diagnoses: List<ReadDiagnosis>,
        val referrals: List<ReadReferral> = emptyList(),
        /** Who wrote a prescription, when it stands on the paper. */
        val prescriber: String = "",
        val findings: List<ReadFinding> = emptyList(),
        val careSteps: List<ReadCareStep> = emptyList(),
        val paperKind: String = "",
    )

    private val paperKinds = setOf("er_report", "discharge", "imaging", "prescription", "letter", "lab")
    private val careKinds = setOf("self_care", "device", "follow_up", "appointment", "safety_net")
    private val longTermHint = Regex("(?iu)\\b(dauermedik\\p{L}*|dauerhaft|langzeit\\p{L}*|ongoing|long[- ]?term|repeat(?:\\s+prescription)?|folgerezept|chronic|chronisch)\\b")
    private val safetyNetPattern = Regex(
        "(?iu)(\\bseek immediate\\b|\\bimmediate(?:ly)?\\s+(?:medical\\s+)?(?:help|attention|care|evaluation|review)\\b|" +
            "\\bgo to\\s+(?:the\\s+)?(?:er|emergency|a&e)\\b|\\bcall\\s+(?:an ambulance|emergency|911|999|112)\\b|" +
            "\\bemergency\\s+(?:department|room|care|help)\\b|\\bred[- ]flag\\b|" +
            "\\bif\\b[^.]{0,80}\\b(?:worsens?|worse|severe|fever|numbness|weakness|trouble breathing|shortness of breath|chest pain|neuro(?:logical)?\\s+symptoms?)\\b|" +
            "\\b(?:worsening|new)\\s+(?:neuro(?:logical)?\\s+)?symptoms?\\b|" +
            "\\bbei\\s+(?:einer\\s+)?verschlechterung\\b|\\bbei\\s+verschlimmerung\\b|" +
            "\\bwenn\\b[^.]{0,80}\\b(?:schlimmer|st[äa]rker|verschlechter\\p{L}*|fieber|taubheit|l[äa]hmung|atemnot|brustschmerz|neurologisch\\p{L}*)\\b|" +
            "\\bsofort(?:ige)?\\b[^.]{0,40}\\b(?:hilfe|[äa]rztlich\\p{L}*|arzt|notaufnahme|klinik|krankenhaus|vorstellung|abkl[äa]rung)\\b|" +
            "\\bnotaufnahme\\b|\\bnotfall\\b|\\bnotarzt\\b|\\balarmzeichen\\b|\\bwarnzeichen\\b|" +
            "\\bunverz[üu]glich\\b[^.]{0,40}\\b(?:arzt|klinik|notaufnahme|vorstellen)\\b)"
    )

    /** True when wording states conditional urgent or red-flag precautions that must never become a task. */
    fun isSafetyNet(text: String): Boolean = text.isNotBlank() && safetyNetPattern.containsMatchIn(text)

    /** Resolves a medicine's course from extracted fields. Ongoing requires explicit long-term wording in verified quote or duration_quote; finite duration and unclear values default to short_term. */
    fun resolveCourse(
        rawCourse: String,
        asNeeded: Boolean,
        durationDays: Int?,
        endDate: LocalDate?,
        durationQuote: String,
        paperKind: String,
        quote: String,
    ): String {
        val norm = rawCourse.trim().lowercase()
        if (asNeeded || norm == HealthOrders.COURSE_AS_NEEDED) return HealthOrders.COURSE_AS_NEEDED
        if (durationDays != null || endDate != null || norm == HealthOrders.COURSE_SHORT_TERM) return HealthOrders.COURSE_SHORT_TERM
        if (norm == HealthOrders.COURSE_ONGOING) {
            val explicitLong = longTermHint.containsMatchIn(durationQuote) || longTermHint.containsMatchIn(quote)
            return if (explicitLong) HealthOrders.COURSE_ONGOING else HealthOrders.COURSE_SHORT_TERM
        }
        if (norm == HealthOrders.COURSE_UNKNOWN) return HealthOrders.COURSE_UNKNOWN
        return HealthOrders.COURSE_SHORT_TERM
    }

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
        val paperKindRaw = str(o, "paper_kind").lowercase()
        val paperKind = if (paperKindRaw in paperKinds) paperKindRaw else ""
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
            val asNeeded = bool(m, "as_needed") || str(m, "course").equals(HealthOrders.COURSE_AS_NEEDED, ignoreCase = true)
            val doseRaw = str(m, "dose_words")
            val doseKept = doseRaw.takeIf { it.isNotEmpty() && stands(quote, it) }.orEmpty()
            val doseSum = doseKept.takeIf { it.isNotEmpty() }?.let(::doseSum)
            val modelPer = str(m, "per_day")
            val perDay = if (asNeeded) null else when {
                doseSum != null -> doseSum
                modelPer.isNotEmpty() && (tokenStands(quote, modelPer) || stands(quote, modelPer)) -> parseNumber(modelPer)
                else -> null
            }?.stripTrailingZeros()
            val packRaw = str(m, "pack")
            val pack = if (packRaw.isNotEmpty() && (tokenStands(quote, packRaw) || stands(quote, packRaw))) (parseNumber(packRaw)?.stripTrailingZeros()?.toPlainString() ?: packRaw) else null
            val durationQuoteRaw = str(m, "duration_quote")
            val durationQuote = if (durationQuoteRaw.isNotEmpty() && FolderCheck.find(page, durationQuoteRaw) != null) durationQuoteRaw else ""
            val durationHay = if (durationQuote.isNotEmpty()) durationQuote else quote
            val daysRaw = str(m, "duration_days")
            val durationDays = daysRaw.toIntOrNull()?.takeIf { it > 0 && tokenStands(durationHay, it.toString()) }
            val endDate = checkedDate(page, str(m, "end_date"), durationHay) ?: checkedDate(page, str(m, "end_date"), quote)
            val course = resolveCourse(str(m, "course"), asNeeded, durationDays, endDate, durationQuote, paperKind, quote)
            val links = ArrayList<Int>()
            val forRaw = str(m, "for")
            val forN = forRaw.toIntOrNull()
            val forQuote = str(m, "for_quote")
            if (forN != null && forQuote.isNotEmpty() && FolderCheck.find(quote, forQuote) != null) {
                keptByRaw[forN]?.let { links += it }
            }
            medicines += ReadMedicine(name, strength, perDay, asNeeded, pack, links, quote, doseKept, course, durationDays, endDate, durationQuote)
        }
        val findings = ArrayList<ReadFinding>()
        (o["findings"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.forEach { f ->
            val quote = str(f, "quote")
            if (quote.isEmpty() || FolderCheck.find(page, quote) == null || MailText.suspicious(quote)) return@forEach
            val wordsRaw = str(f, "words")
            if (wordsRaw.isEmpty() || !stands(quote, wordsRaw)) return@forEach
            val sideRaw = str(f, "side")
            val side = if (sideRaw.isNotEmpty() && stands(quote, sideRaw)) sideRaw else ""
            val areaRaw = str(f, "area")
            val area = if (areaRaw.isNotEmpty() && stands(quote, areaRaw)) areaRaw else ""
            findings += ReadFinding(wordsRaw, str(f, "translation"), side, area, quote)
        }
        val careSteps = ArrayList<ReadCareStep>()
        (o["care_steps"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.forEach { c ->
            val quote = str(c, "quote")
            if (quote.isEmpty() || FolderCheck.find(page, quote) == null || MailText.suspicious(quote)) return@forEach
            val wordsRaw = str(c, "words")
            if (wordsRaw.isEmpty() || !stands(quote, wordsRaw)) return@forEach
            val translation = str(c, "translation")
            val rawKind = str(c, "kind").lowercase()
            if (rawKind !in careKinds) return@forEach
            val kind = if (rawKind == "safety_net" || isSafetyNet(quote) || isSafetyNet(wordsRaw) || isSafetyNet(translation)) "safety_net" else rawKind
            val durationQuoteRaw = str(c, "duration_quote")
            val durationQuote = if (durationQuoteRaw.isNotEmpty() && FolderCheck.find(page, durationQuoteRaw) != null) durationQuoteRaw else ""
            val due = if (kind == "safety_net") null else checkedDate(page, str(c, "due"), quote)
            careSteps += ReadCareStep(kind, wordsRaw, translation, due, durationQuote, quote)
        }
        val referrals = ArrayList<ReadReferral>()
        val digits12 = Regex("^\\d{12}$")
        (o["referrals"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.forEach { r ->
            val quote = str(r, "quote")
            if (quote.isEmpty() || FolderCheck.find(page, quote) == null) return@forEach
            val kindRaw = str(r, "kind")
            if (kindRaw.isEmpty() || !stands(quote, kindRaw)) return@forEach
            val codeRaw = str(r, "code")
            val code = if (codeRaw.isEmpty()) "" else if (digits12.matches(codeRaw) && tokenStands(quote, codeRaw)) codeRaw else return@forEach
            val reasonRaw = str(r, "reason")
            val reason = if (reasonRaw.isNotEmpty() && FolderCheck.find(page, reasonRaw) != null) reasonRaw else ""
            referrals += ReadReferral(kindRaw, reason, code, quote)
        }
        val prescriber = str(o, "prescriber").takeIf { it.isNotEmpty() && FolderCheck.find(page, it) != null }.orEmpty()
        return Read(date, medicines, diagnoses, referrals, prescriber, findings, careSteps, paperKind)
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
        "G" -> HealthWords.CONFIRMED
        "V" -> HealthWords.SUSPECTED
        "A" -> HealthWords.RULED_OUT
        "Z" -> HealthWords.PAST_CONDITION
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


    // Practice search and page reading instructions and checks.

    /** Rows of a practice search, parsed and checked against the web results. */
    @Serializable
    data class PracticeHit(val name: String, val address: String, val site: String, val quote: String)

    data class PageNotice(val kind: String, val from: String, val to: String, val doctor: String, val text: String, val quote: String)

    data class PageOrder(val ways: List<String>, val quote: String)

    data class PageResult(val notices: List<PageNotice>, val order: PageOrder, val orderMail: String, val phone: String, val phoneQuote: String)

    fun practicePick(language: String): String = HealthWords.PRACTICE_PICK + "\n" + PersonLanguage.line(language)
    fun practicePage(language: String): String = HealthWords.PRACTICE_PAGE + "\n" + PersonLanguage.line(language)
    fun pageRead(today: String, language: String): String =
        HealthWords.PAGE_READ.replace("{today}", today).replace("{language}", language) + "\n" + PersonLanguage.line(language)

    fun practiceInput(results: String): String = MailText.wrap(MailView("practice-search", "Web search results", "", "", results))
    fun linksInput(links: String): String = MailText.wrap(MailView("practice-links", "The links of the practice's site", "", "", links))
    fun pageInput(text: String): String = MailText.wrap(MailView("practice-page", "The practice's page", "", "", text))
    fun doctorInput(kind: String, text: String): String = MailText.wrap(MailView("doctor-page", "A doctor's page", kind, "", text))


}

/** Pure checks on what a health paper says, named as in the spec. */
object HealthCheck {
    fun of(page: String, answer: String, added: LocalDate, region: String = Locale.getDefault().country): HealthRead.Read? =
        HealthRead.read(page, answer, added, region)

    fun doseWords(s: String): BigDecimal? = HealthRead.doseSum(s)
    fun certaintyWords(c: String): String = HealthRead.certaintyWords(c)
    fun diagnoses(all: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): List<HealthRead.DiagnosisRow> = HealthRead.diagnoses(all, zone)

    private fun objectOf(answer: String): JsonObject? {
        val a = answer.indexOf('{'); val b = answer.lastIndexOf('}')
        if (a < 0 || b < a) return null
        return runCatching { Json.parseToJsonElement(answer.substring(a, b + 1)).jsonObject }.getOrNull()
    }
    private fun str(o: JsonObject, k: String): String = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    fun practice(results: String, answer: String): List<HealthRead.PracticeHit> {
        val o = objectOf(answer) ?: return emptyList()
        val out = ArrayList<HealthRead.PracticeHit>()
        for (el in (o["practices"] as? JsonArray).orEmpty()) {
            val p = el as? JsonObject ?: continue
            val quote = str(p, "quote")
            val name = str(p, "name")
            if (quote.isEmpty() || name.isEmpty() || FolderCheck.find(results, quote) == null) continue
            if (!quote.contains(name, ignoreCase = true)) continue
            val address = str(p, "address").let { if (it.isNotEmpty() && quote.contains(it, ignoreCase = true)) it else "" }
            val rawSite = str(p, "site")
            val site = if (rawSite.isNotEmpty() && results.contains(rawSite) && (rawSite.startsWith("http://") || rawSite.startsWith("https://"))) rawSite else ""
            if (out.any { it.name.equals(name, true) && it.address.equals(address, true) }) continue
            out += HealthRead.PracticeHit(name, address, site, quote)
            if (out.size >= 3) break
        }
        return out
    }

    private fun host(url: String): String? = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull()?.takeIf { it.isNotEmpty() }
    private fun schemeOk(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    fun pageChoice(links: List<String>, site: String, answer: String): String {
        val o = objectOf(answer) ?: return ""
        val page = str(o, "page")
        if (page.isEmpty() || page !in links || !schemeOk(page)) return ""
        val sh = host(site) ?: return ""
        val ph = host(page) ?: return ""
        return if (ph == sh || ph.endsWith(".$sh")) page else ""
    }

    private val emailShape = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    private fun looksMail(s: String) = emailShape.matches(s)
    private fun stands(hay: String, needle: String): Boolean = needle.isNotBlank() && hay.contains(needle, ignoreCase = false)

    fun page(page: String, answer: String, today: LocalDate): HealthRead.PageResult {
        val o = objectOf(answer)
            ?: return HealthRead.PageResult(emptyList(), HealthRead.PageOrder(emptyList(), ""), "", "", "")
        val notices = ArrayList<HealthRead.PageNotice>()
        val noticeQuotes = ArrayList<String>()
        for (el in (o["notices"] as? JsonArray).orEmpty()) {
            val n = el as? JsonObject ?: continue
            val quote = str(n, "quote")
            if (quote.isEmpty() || FolderCheck.find(page, quote) == null) continue
            val kind = str(n, "kind").lowercase()
            if (kind !in setOf("closed", "away", "offer")) continue
            val text = str(n, "text")
            val doctor = str(n, "doctor")
            if (kind == "offer") {
                notices += HealthRead.PageNotice("offer", "", "", "", text, quote)
                noticeQuotes += quote
            } else {
                val from = FolderCheck.date(str(n, "from")) ?: continue
                val to = FolderCheck.date(str(n, "to")) ?: continue
                if (to < from || to > today.plusYears(1)) continue
                notices += HealthRead.PageNotice(kind, from.toString(), to.toString(), doctor, text, quote)
                noticeQuotes += quote
            }
        }
        val ord = o["order"] as? JsonObject
        val orderQuoteRaw = ord?.let { str(it, "quote") }.orEmpty()
        val orderQuote = if (orderQuoteRaw.isNotEmpty() && FolderCheck.find(page, orderQuoteRaw) != null) orderQuoteRaw else ""
        val allowed = listOf("app", "form", "phone", "mail", "in_person")
        val ways = if (orderQuote.isEmpty()) emptyList() else (ord?.get("ways") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
            .filter { it in allowed }.distinct()
        val mailRaw = str(o, "order_mail")
        val quotes = noticeQuotes + listOfNotNull(orderQuote.takeIf { it.isNotEmpty() })
        val mail = if (looksMail(mailRaw) && quotes.any { stands(it, mailRaw) }) mailRaw else ""
        val phoneRaw = str(o, "phone")
        val phoneQuoteRaw = str(o, "phone_quote")
        val phoneOk = phoneRaw.isNotEmpty() && phoneQuoteRaw.isNotEmpty() &&
            FolderCheck.find(page, phoneQuoteRaw) != null && phoneQuoteRaw.contains(phoneRaw, ignoreCase = true)
        return HealthRead.PageResult(
            notices,
            HealthRead.PageOrder(ways, orderQuote),
            mail,
            if (phoneOk) phoneRaw else "",
            if (phoneOk) phoneQuoteRaw else "",
        )
    }
}

/** Pure visit/source-paper grouping helper for health episodes. UI lanes read these groups directly. */
object HealthEpisodes {
    data class Episode(
        val sourceId: Long,
        val title: String,
        val paperKind: String,
        val date: LocalDate?,
        val paper: FolderMail?,
        val medicines: List<FolderEntry>,
        val careSteps: List<FolderEntry>,
        val safetyNets: List<FolderEntry>,
        val findings: List<FolderEntry>,
        val diagnoses: List<FolderEntry>,
        val referrals: List<FolderEntry>,
        val entries: List<FolderEntry>,
    )

    fun paperKindTitle(kind: String): String = when (kind.trim().lowercase()) {
        "er_report" -> HealthWords.EPISODE_ER_REPORT
        "discharge" -> HealthWords.EPISODE_DISCHARGE
        "imaging" -> HealthWords.EPISODE_IMAGING
        "prescription" -> HealthWords.EPISODE_PRESCRIPTION
        "letter" -> HealthWords.EPISODE_LETTER
        "lab" -> HealthWords.EPISODE_LAB
        else -> ""
    }

    private fun entryPaperKind(e: FolderEntry): String = when (e.kind) {
        "care_step", "safety_net" -> HealthOrders.parseCareStep(e).paper_kind
        "finding" -> HealthOrders.parseFinding(e).paper_kind
        "diagnosis" -> HealthOrders.parseDiagnosis(e).paper_kind
        else -> ""
    }

    private fun entryDate(e: FolderEntry): LocalDate? = when (e.kind) {
        "diagnosis" -> FolderCheck.date(HealthOrders.parseDiagnosis(e).date)
        "finding" -> FolderCheck.date(HealthOrders.parseFinding(e).date)
        "care_step", "safety_net" -> FolderCheck.date(HealthOrders.parseCareStep(e).date)
        "medicine" -> FolderCheck.date(HealthOrders.parseInfo(e).written)
        else -> null
    }

    /** Groups non-gone visit entries by source paper/mail ID. Longitudinal ongoing and as-needed medicines stay outside episodes. */
    fun group(mails: List<FolderMail>, entries: List<FolderEntry>, zone: ZoneId = ZoneId.systemDefault()): List<Episode> {
        val mailById = mails.associateBy { it.id }
        val grouped = LinkedHashMap<Long, MutableList<FolderEntry>>()
        for (e in entries) {
            if (e.gone || e.source != FolderEntry.MAIL || e.sourceId <= 0L) continue
            val eligible = when (e.kind) {
                "medicine" -> {
                    val c = HealthOrders.effectiveCourse(HealthOrders.parseInfo(e))
                    c == HealthOrders.COURSE_SHORT_TERM || c == HealthOrders.COURSE_UNKNOWN
                }
                "care_step", "safety_net", "finding", "diagnosis" -> true
                "person" -> e.label == "referral"
                else -> false
            }
            if (!eligible) continue
            grouped.getOrPut(e.sourceId) { ArrayList() } += e
        }
        return grouped.map { (sourceId, list) ->
            val paper = mailById[sourceId]
            val paperKind = list.firstNotNullOfOrNull { entryPaperKind(it).takeIf(String::isNotEmpty) }.orEmpty()
            val date = list.firstNotNullOfOrNull(::entryDate)
                ?: paper?.let { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
            val title = paper?.title?.trim().orEmpty()
                .ifEmpty { paperKindTitle(paperKind) }
                .ifEmpty { paper?.subject?.trim().orEmpty() }
            val meds = list.filter { it.kind == "medicine" }
            val care = list.filter { it.kind == "care_step" }
            val safety = list.filter { it.kind == "safety_net" }
            val findings = list.filter { it.kind == "finding" }
            val diags = list.filter { it.kind == "diagnosis" }
            val refs = list.filter { it.kind == "person" && it.label == "referral" }
            Episode(sourceId, title, paperKind, date, paper, meds, care, safety, findings, diags, refs, list)
        }.sortedWith(compareByDescending<Episode> { it.date ?: LocalDate.MIN }.thenByDescending { it.sourceId })
    }
}
