package app.caboose.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import app.caboose.folders.FolderDates
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds printed expiry dates that have passed in text read from a photo, and builds a short note
 * to attach beside the image. The iPhone app has the same rules in MedicineExpiry.swift, and both
 * read medicine-expiry.json.
 */
object MedicineExpiry {
    private const val MAX_OCR_EDGE = 1600
    private const val MAX_PRINTED = 48
    private const val OCR_TIMEOUT_MS = 5_000L

    private val ocrBusy = AtomicBoolean(false)
    private val ocrExecutor: ExecutorService by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "medicine-expiry-ocr").apply { isDaemon = true } }
    }

    data class Found(
        val printed: String,
        val lastValid: LocalDate,
        val monthYear: Boolean = false,
        val ambiguous: Boolean = false,
        val labelled: Boolean = true,
    )

    private sealed interface Label {
        data class Expiry(val text: String, val punct: Boolean = false) : Label
        data object Excluded : Label
        data object None : Label
    }

    private data class Candidate(
        val start: Int,
        val end: Int,
        val raw: String,
        val dates: List<LocalDate>,
        val monthYear: Boolean,
        val spaceMonthYear: Boolean = false,
        val shortUnlabelledYear: Boolean = false,
        val dotMonthTwo: Boolean = false,
    )

    private val briefFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val shortFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    private val extraMonths = mapOf(
        "sept" to 9,
        "mrz" to 3,
        "mär" to 3,
        "märz" to 3,
        "marz" to 3,
        "fév" to 2,
        "févr" to 2,
        "fev" to 2,
        "fevr" to 2,
        "août" to 8,
        "aout" to 8,
        "okt" to 10,
        "dez" to 12,
        "avr" to 4,
    )
    private val proseWords = setOf("ago", "set", "out")

    private const val EXPIRY_NAMES =
        "do not use after" +
            "|mindestens haltbar bis|mind\\.?\\s*haltbar bis" +
            "|da consumarsi preferibilmente entro|da consumarsi entro" +
            "|consumir preferentemente antes de|usar antes de" +
            "|najlepiej spo[zż]y[cć] przed|termin wa[zż]no[sś]ci|wa[zż]ne do" +
            "|[aà] consommer avant(?: fin)?|[aà] utiliser avant(?: fin)?|utiliser jusqu['’]au" +
            "|ten minste houdbaar tot|te gebruiken tot|houdbaar tot" +
            "|fecha de vencimiento|fecha de caducidad" +
            "|data di scadenza|data de validade" +
            "|expiration date|expiry date|exp\\.?\\s*date|ex\\.?\\s*date" +
            "|best before end|best before|use before|use by" +
            "|verfallsdatum|verfalldatum|verwendbar bis|verw\\.?\\s*bis|verf\\.?\\s*bis|haltbar bis|haltbar" +
            "|utg[aå]ngsdatum|udl[oø]bsdato|utl[oø]psdato|b[aä]st f[oö]re|bedst f[oø]r|best f[oø]r" +
            "|expiration|expiry|expires|expire|verfall|verf|caducidad|vencimiento|vence|venc|scadenza|scad|validade|p[eé]remption" +
            "|p[eé]r(?=\\.|:)|pér|mhd|tht|ddm|dlc|bbe|b\\.b\\.|cad|val|exp|bb"

    private const val EXCLUDED_NAMES =
        "manufactured|manufacture|manuf|mfg|mfd|produced|prod|prd|dom|packed|pkg|pkd|bottled" +
            "|fabriqu[eé]|fabricado|fabr|fab|geproduceerd" +
            "|herstelldatum|hergestellt|herst" +
            "|batch|lot|ch\\.-?b|ch\\.b|b\\.no|bno|bn|l(?=\\s*[:.])" +
            "|ref|rev|stand|version|ver|edition|ed" +
            "|issued|issue|printed|print|dated|datum|date|prescribed|prescription|rezept" +
            "|zulassung|zul|art|pzn|gtin|ean|ndc|sku|reg" +
            "|copyright|invoice|receipt|order|born|dob|geb" +
            "|valid from|g[uü]ltig ab|valid through|valid thru|since|from|ab|von|effective|updated" +
            "|eur|usd|gbp|chf"

    private val ci = setOf(RegexOption.IGNORE_CASE, RegexOption.UNICODE_CASE)

    private val expirySuffix = Regex(
        "(?<!\\p{L})($EXPIRY_NAMES)(?:\\.?\\s*(?:date|datum)?\\s*[:=/-]?\\s*|\\s+)$",
        ci,
    )
    private val excludedSuffix = Regex(
        "(?:(?<!\\p{L})($EXCLUDED_NAMES)(?:\\.?\\s*(?:date|datum)?\\s*[:=/-]?\\s*|\\s+)|[©€£\\$]\\s*)$",
        ci,
    )
    private val expiryWhole = Regex("^\\s*($EXPIRY_NAMES)\\.?\\s*(?:date|datum)?\\s*[:=-]?\\s*$", ci)
    private val excludedWhole = Regex("^\\s*(?:($EXCLUDED_NAMES)\\.?\\s*(?:date|datum)?\\s*[:=-]?|©)\\s*$", ci)

    private val isoFull = Regex("(?<!\\d)(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?!\\d)")
    private val numericFull = Regex("(?<!\\d[./-])(?<!\\d)(\\d{1,2})\\s*([./-])\\s*(\\d{1,2})\\s*\\2\\s*(\\d{4}|\\d{2})(?!\\d)(?![./-]\\d)")
    private val dayMonthYear = Regex("(?<![\\p{L}\\d])(\\d{1,2})(?:st|nd|rd|th|er|\\.)?\\s+(?:of |de |d')?(\\p{L}{3,12})\\.?,?\\s+(\\d{4}|\\d{2})(?![\\p{L}\\d])", ci)
    private val monthDayYear = Regex("(?<!\\p{L})(\\p{L}{3,12})\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})(?!\\d)", ci)
    private val isoMonth = Regex("(?<!\\d[./-])(?<!\\d)(\\d{4})\\s*([./-])\\s*(\\d{2})(?!\\d)(?![./-]\\d)")
    private val monthYearFour = Regex("(?<!\\p{L})(\\p{L}{3,12})\\.?[\\s/-]+(\\d{4})(?![\\p{L}\\d])", ci)
    private val monthYearTwo = Regex("(?<!\\p{L})(\\p{L}{3,12})\\.?([\\s/-]+)(\\d{2})(?![\\p{L}\\d])", ci)
    private val numericMonthFour = Regex("(?<!\\d[./-])(?<!\\d)(\\d{1,2})\\s*([./-])\\s*(\\d{4})(?!\\d)(?![./-]\\d)")
    private val numericMonthSpace = Regex("(?<!\\d)(0[1-9]|1[0-2])\\s+(\\d{4})(?!\\d)")
    private val numericMonthTwo = Regex("(?<!\\d[./-])(?<!\\d)(0[1-9]|1[0-2])\\s*([./-])\\s*(\\d{2})(?!\\d)(?![./-]\\d)")

    private val unitAfter = Regex("^\\s*(?:mg|mcg|ug|µg|iu|ml|g|kg|mm|cm|hz|tablets?|tabletten?|capsules?|kapseln?|comprim[eé]s?|pastillas?|tabs?|caps?|pills?|hrs?|hours?|days?|wk|weeks?|pcs?|st|stk|x|%|eur|usd|gbp|chf|€|£|\\$)(?!\\p{L})", ci)
    private val medicineStrength = Regex("(?<!\\p{L})\\d+(?:[.,]\\d+)?\\s*(?:mg|mcg|µg|ug|iu)(?!\\p{L})", ci)
    private val medicineWords = Regex(
        "(?<!\\p{L})(?:tablets?|tabletten?|filmtabletten?|capsules?|kapseln?|g[eé]lules?|comprim[eé]s?|comprimidos?|compresse|pastillas?" +
            "|pills?|pillen?|blister|dosage|dose|dosis" +
            "|medicine|medication|medikamente?|arzneimittel|pharmaceutical|pharmacy|apotheke|pharma" +
            "|prescription|prescribed|rezept|rezeptfrei|rx|otc|wirkstoff|beipackzettel|retard" +
            "|syrup|drops|tropfen|ointment|salbe|inhaler|suppository|z[aä]pfchen|antibiotic|painkiller|schmerztablette" +
            "|ibuprofen|paracetamol|acetaminophen|aspirin|amoxicillin|omeprazole|metformin|lisinopril|atorvastatin|cetirizine|loratadine|pantoprazole|diclofenac|naproxen)(?!\\p{L})",
        ci,
    )
    private val spaces = Regex("\\s+")

    /** Expired printed dates found in [text] for [today]. [userText] only informs medicine-context fallback. */
    fun expired(text: String, userText: String = "", today: LocalDate, medicine: Boolean? = null): List<Found> {
        if (text.isBlank()) return emptyList()
        val labelledFound = ArrayList<Found>()
        val unlabelledFound = ArrayList<Found>()
        var sawExpiryLabel = false
        var pending: Label = Label.None

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val candidates = scanLine(line)
            if (candidates.isEmpty()) {
                pending = lineLabel(line)
                continue
            }
            var prevEnd = 0
            for (c in candidates) {
                val seg = line.substring(prevEnd, c.start)
                val label = resolveLabel(seg, prevEnd == 0, pending, c.dotMonthTwo)
                prevEnd = c.end
                if (c.spaceMonthYear && label !is Label.Expiry) continue
                when (label) {
                    is Label.Expiry -> {
                        sawExpiryLabel = true
                        val last = c.dates.maxOrNull() ?: continue
                        if (c.dates.all { today.isAfter(it) }) {
                            val printed = cleanPrinted("${label.text} ${c.raw}")
                            labelledFound += Found(printed, last, c.monthYear, ambiguous = c.dates.size > 1, labelled = true)
                        }
                    }
                    Label.Excluded -> Unit
                    Label.None -> {
                        if (!c.monthYear) continue
                        if (c.shortUnlabelledYear) continue
                        if (unitAfter.containsMatchIn(line.substring(c.end))) continue
                        val last = c.dates.maxOrNull() ?: continue
                        unlabelledFound += Found(cleanPrinted(c.raw), last, monthYear = true, ambiguous = false, labelled = false)
                    }
                }
            }
            pending = Label.None
        }

        if (sawExpiryLabel) return dedupe(labelledFound)
        if (!(medicine ?: isMedicine(text, userText)) || unlabelledFound.isEmpty()) return emptyList()
        // When OCR drops both MFG and EXP labels, the latest unlabelled month-year is the expiry.
        val latest = unlabelledFound.maxByOrNull { it.lastValid } ?: return emptyList()
        return if (today.isAfter(latest.lastValid)) listOf(latest) else emptyList()
    }

    /** Formats a tail note for one or more photos, or empty when no expired date was detected. */
    fun note(texts: List<String>, userText: String = "", today: LocalDate): String {
        val medicine = texts.any { isMedicine(it, userText) }
        val perPhoto = texts.mapIndexedNotNull { i, t ->
            val hits = expired(t, userText, today, medicine)
            if (hits.isEmpty()) null else (i + 1) to hits
        }
        if (perPhoto.isEmpty()) return ""
        val many = texts.size > 1
        val anyLabelled = perPhoto.any { (_, hits) -> hits.any { it.labelled } }
        val todayStr = today.format(briefFmt)
        val parts = perPhoto.map { (num, hits) ->
            val desc = hits.joinToString(" ") { f ->
                val kind = if (f.labelled) "Printed expiry date" else "Printed date"
                val whenStr = when {
                    f.ambiguous -> ""
                    f.monthYear -> " (ended ${f.lastValid.format(shortFmt)})"
                    else -> " (${f.lastValid.format(shortFmt)})"
                }
                "$kind \"${f.printed}\"$whenStr has passed (today is $todayStr)."
            }
            if (many) "Photo $num: $desc" else desc
        }
        val head = if (many) "Note from the photos: " else "Note from the photo: "
        val tail = if (anyLabelled) {
            "State clearly that this date has passed. If this is medicine, do not say it may be taken; advise asking a pharmacist or doctor."
        } else {
            "If it is the expiry or use-by date, state clearly that it has passed; for medicine, do not say it may be taken and advise asking a pharmacist or doctor."
        }
        return "\n\n[$head${parts.joinToString(" ")} $tail]"
    }

    /** Decodes base64 image bytes from a `data:image/...;base64,...` URL, or null otherwise. */
    fun dataImageBytes(url: String): ByteArray? {
        if (!url.startsWith("data:image/")) return null
        val marker = ";base64,"
        val idx = url.indexOf(marker)
        if (idx < 0) return null
        return runCatching { Base64.getDecoder().decode(url.substring(idx + marker.length)) }.getOrNull()
    }

    /** Reads text on this phone from each stored photo and returns the expiry tail note, or empty. */
    suspend fun tail(ctx: Context, files: List<File>, userText: String, today: LocalDate): String {
        if (files.isEmpty()) return ""
        val texts = ArrayList<String>(files.size)
        for (file in files) {
            currentCoroutineContext().ensureActive()
            texts += readText(ctx, file)
        }
        return note(texts, userText, today)
    }

    /** Reads text on this phone from encoded photo bytes and returns the expiry tail note, or empty. */
    suspend fun tailBytes(ctx: Context, photos: List<ByteArray>, userText: String, today: LocalDate): String {
        if (photos.isEmpty()) return ""
        val texts = ArrayList<String>(photos.size)
        for (bytes in photos) {
            currentCoroutineContext().ensureActive()
            texts += readText(ctx, bytes)
        }
        return note(texts, userText, today)
    }

    /** Reads text from a stored photo on this phone (reusing any LibraryRead sidecar first). */
    suspend fun readText(ctx: Context, file: File): String {
        val sidecar = withContext(Dispatchers.IO) {
            LibraryRead.of(file.path)?.pages?.joinToString("\n")?.takeIf { it.isNotBlank() }
                ?: if (!file.isFile) "" else null
        }
        if (sidecar != null) return sidecar
        return readBitmapText(ctx) { opts -> BitmapFactory.decodeFile(file.path, opts) }
    }

    /** Reads text from encoded photo bytes on this phone. */
    suspend fun readText(ctx: Context, bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return readBitmapText(ctx) { opts -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }
    }

    internal suspend fun readBounded(
        timeoutMs: Long = OCR_TIMEOUT_MS,
        gate: AtomicBoolean = ocrBusy,
        executor: ExecutorService = ocrExecutor,
        work: (remainingMs: Long) -> String,
    ): String {
        if (timeoutMs <= 0L || !gate.compareAndSet(false, true)) return ""
        val done = CompletableDeferred<String>()
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        try {
            executor.execute {
                val result = try {
                    val leftMs = TimeUnit.NANOSECONDS.toMillis((deadlineNs - System.nanoTime()).coerceAtLeast(0L))
                    if (leftMs <= 0L) "" else work(leftMs)
                } catch (_: Exception) {
                    ""
                } catch (_: OutOfMemoryError) {
                    ""
                } finally {
                    gate.set(false)
                }
                done.complete(result)
            }
        } catch (_: RejectedExecutionException) {
            gate.set(false)
            return ""
        }
        return withTimeoutOrNull(timeoutMs) { done.await() }.orEmpty()
    }

    private suspend fun readBitmapText(ctx: Context, decode: (BitmapFactory.Options) -> Bitmap?): String {
        if (ocrBusy.get()) return ""
        val grey = withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            decode(bounds)
            val long = maxOf(bounds.outWidth, bounds.outHeight)
            if (long <= 0) return@withContext null
            var sample = 1
            while (long / (sample * 2) >= MAX_OCR_EDGE) sample *= 2
            val bmp = try {
                decode(BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                })
            } catch (_: OutOfMemoryError) {
                return@withContext null
            } ?: return@withContext null
            try {
                PaperPages.grey(bmp)
            } finally {
                bmp.recycle()
            }
        } ?: return ""
        return readBounded { leftMs ->
            PageWords.readOnce(ctx, grey, forms = true, lockTimeoutMs = leftMs).pieces.joinToString("\n") { it.text }
        }
    }

    private fun scanLine(line: String): List<Candidate> {
        val out = ArrayList<Candidate>()
        fun overlaps(start: Int, end: Int) = out.any { it.start < end && start < it.end }
        fun add(
            start: Int,
            end: Int,
            raw: String,
            dates: List<LocalDate>,
            monthYear: Boolean,
            spaceMonthYear: Boolean = false,
            shortUnlabelledYear: Boolean = false,
            dotMonthTwo: Boolean = false,
        ) {
            if (dates.isEmpty() || overlaps(start, end)) return
            out += Candidate(start, end, raw, dates, monthYear, spaceMonthYear, shortUnlabelledYear, dotMonthTwo)
        }
        for (m in isoFull.findAll(line)) {
            val y = m.groupValues[1].toInt(); val mo = m.groupValues[2].toInt(); val d = m.groupValues[3].toInt()
            validDay(y, mo, d)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), false) }
        }
        for (m in numericFull.findAll(line)) {
            val a = m.groupValues[1].toInt(); val sep = m.groupValues[2]; val b = m.groupValues[3].toInt()
            val y = fullYear(m.groupValues[4]) ?: continue
            val dates = when {
                sep == "." || (a > 12 && b <= 12) -> listOfNotNull(validDay(y, b, a))
                b > 12 && a <= 12 -> listOfNotNull(validDay(y, a, b))
                a == b -> listOfNotNull(validDay(y, b, a))
                else -> listOfNotNull(validDay(y, b, a), validDay(y, a, b)).distinct()
            }
            add(m.range.first, m.range.last + 1, m.value, dates, false)
        }
        for (m in dayMonthYear.findAll(line)) {
            val d = m.groupValues[1].toInt()
            val mo = monthNumber(m.groupValues[2], allowProse = true) ?: continue
            val y = fullYear(m.groupValues[3]) ?: continue
            validDay(y, mo, d)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), false) }
        }
        for (m in monthDayYear.findAll(line)) {
            val mo = monthNumber(m.groupValues[1], allowProse = true) ?: continue
            val d = m.groupValues[2].toInt()
            val y = fullYear(m.groupValues[3]) ?: continue
            validDay(y, mo, d)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), false) }
        }
        for (m in isoMonth.findAll(line)) {
            val y = fullYear(m.groupValues[1]) ?: continue
            val mo = m.groupValues[3].toInt()
            endOfMonth(y, mo)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), true) }
        }
        for (m in monthYearFour.findAll(line)) {
            val mo = monthNumber(m.groupValues[1], allowProse = false) ?: continue
            val y = fullYear(m.groupValues[2]) ?: continue
            endOfMonth(y, mo)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), true) }
        }
        for (m in monthYearTwo.findAll(line)) {
            val sep = m.groupValues[2]
            val yy = m.groupValues[3].toInt()
            val hasSep = '/' in sep || '-' in sep
            if (!hasSep && yy < 20) continue
            val mo = monthNumber(m.groupValues[1], allowProse = false) ?: continue
            endOfMonth(2000 + yy, mo)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), true, shortUnlabelledYear = !hasSep) }
        }
        for (m in numericMonthFour.findAll(line)) {
            val mo = m.groupValues[1].toInt()
            val y = fullYear(m.groupValues[3]) ?: continue
            endOfMonth(y, mo)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), true) }
        }
        for (m in numericMonthSpace.findAll(line)) {
            val mo = m.groupValues[1].toInt()
            val y = fullYear(m.groupValues[2]) ?: continue
            endOfMonth(y, mo)?.let { add(m.range.first, m.range.last + 1, m.value, listOf(it), true, spaceMonthYear = true) }
        }
        for (m in numericMonthTwo.findAll(line)) {
            val mo = m.groupValues[1].toInt()
            val sep = m.groupValues[2]
            val yy = m.groupValues[3].toInt()
            val isDot = sep == "."
            endOfMonth(2000 + yy, mo)?.let {
                add(m.range.first, m.range.last + 1, m.value, listOf(it), true, shortUnlabelledYear = yy < 20 || isDot, dotMonthTwo = isDot)
            }
        }
        return out.sortedBy { it.start }
    }

    private fun resolveLabel(segment: String, atStart: Boolean, pending: Label, dotMonthTwo: Boolean): Label {
        expirySuffix.find(segment)?.let { m ->
            val name = cleanPrinted(m.groupValues[1])
            if (name.equals("cad", ignoreCase = true) && dotMonthTwo && ':' !in m.value && '.' !in m.value) {
                return Label.None
            }
            return Label.Expiry(name)
        }
        if (excludedSuffix.containsMatchIn(segment)) return Label.Excluded
        if (atStart && segment.all { it.isWhitespace() || it in ":=-." }) {
            if (pending is Label.Expiry && pending.text.equals("cad", ignoreCase = true) && dotMonthTwo && !pending.punct && ':' !in segment && '.' !in segment) {
                return Label.None
            }
            return pending
        }
        return Label.None
    }

    private fun lineLabel(line: String): Label {
        expiryWhole.find(line)?.let { return Label.Expiry(cleanPrinted(it.groupValues[1]), punct = ':' in line || '.' in line) }
        if (excludedWhole.containsMatchIn(line)) return Label.Excluded
        return Label.None
    }

    internal fun isMedicine(text: String, userText: String): Boolean {
        val combined = "$text\n$userText"
        return medicineStrength.containsMatchIn(combined) || medicineWords.containsMatchIn(combined)
    }

    private fun monthNumber(raw: String, allowProse: Boolean): Int? {
        val k = raw.lowercase().trimEnd('.')
        if (!allowProse && k in proseWords) return null
        FolderDates.month(k)?.let { return it }
        return extraMonths[k]
    }

    private fun fullYear(s: String): Int? {
        val n = s.toIntOrNull() ?: return null
        val y = if (s.length == 2) 2000 + n else n
        return y.takeIf { it in 2000..2099 }
    }

    private fun validDay(y: Int, m: Int, d: Int): LocalDate? =
        if (y !in 2000..2099 || m !in 1..12 || d !in 1..31) null else runCatching { LocalDate.of(y, m, d) }.getOrNull()

    private fun endOfMonth(y: Int, m: Int): LocalDate? =
        if (y !in 2000..2099 || m !in 1..12) null else YearMonth.of(y, m).atEndOfMonth()

    private fun cleanPrinted(s: String): String =
        s.replace('[', ' ').replace(']', ' ')
            .filter { it >= ' ' }
            .replace(spaces, " ")
            .trim()
            .take(MAX_PRINTED)

    private fun dedupe(items: List<Found>): List<Found> {
        val seen = LinkedHashSet<Triple<String, LocalDate, Boolean>>()
        return items.filter { seen.add(Triple(it.printed.lowercase(), it.lastValid, it.labelled)) }
    }
}
