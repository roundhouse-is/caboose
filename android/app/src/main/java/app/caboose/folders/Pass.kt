package app.caboose.folders

import com.google.zxing.BarcodeFormat
import com.google.zxing.common.BitMatrix
import kotlinx.serialization.json.*
import java.io.File
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipFile

/** A boarding pass or ticket as a pkpass file holds it. Nothing in it is followed or run: it is words, and the code to scan. */
class Pass(val from: String, val title: String, val fields: List<Pair<String, String>>, /** The words below the code, for a person to type. */ val alt: String, val format: BarcodeFormat?, val message: String, val style: String = "", val messageEncoding: String = "iso-8859-1") {
    private fun encodeStrict(message: String, charset: Charset): ByteArray? = runCatching {
        val buffer = charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(message))
        ByteArray(buffer.remaining()).also { buffer.get(it) }
    }.getOrNull()

    /** The code that is scanned at the gate. Null when the pass has none. */
    fun code(): BitMatrix? = format?.let { f ->
        val charset = runCatching { Charset.forName(messageEncoding) }.getOrDefault(Charsets.ISO_8859_1)
        val bytes = encodeStrict(message, charset)
            ?: encodeStrict(message, Charsets.ISO_8859_1)
            ?: message.toByteArray(Charsets.UTF_8)
        TravelCodeScanner.encodeRaw(
            bytes,
            f,
            if (f == BarcodeFormat.CODE_128 || f == BarcodeFormat.PDF_417) 900 else 0,
            if (f == BarcodeFormat.CODE_128) 1 else 0,
            0,
        )
    }

    /** The printable fields as plain lines, for the terms reader when a pass comes alone or its mail left terms out. */
    fun text(): String = (listOfNotNull(from.takeIf { it.isNotBlank() }, title.takeIf { it.isNotBlank() }) + fields.map { f -> listOf(f.first, f.second).filter { it.isNotBlank() }.joinToString(": ") }).joinToString("\n")

    companion object {
        const val NAME = "pass.json"
        private const val MAX = 1_000_000
        private val formats = mapOf("PKBarcodeFormatQR" to BarcodeFormat.QR_CODE, "PKBarcodeFormatPDF417" to BarcodeFormat.PDF_417, "PKBarcodeFormatAztec" to BarcodeFormat.AZTEC, "PKBarcodeFormatCode128" to BarcodeFormat.CODE_128)
        private val styles = listOf("boardingPass", "eventTicket", "generic", "storeCard", "coupon")
        private val line = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*;")

        /** Null when the file cannot be read. */
        fun of(f: File, language: String = Locale.getDefault().language): Pass? = runCatching { ZipFile(f).use { z ->
            fun bytes(name: String) = z.getEntry(name)?.let { e -> z.getInputStream(e).use { i -> val b = ByteArray(MAX); var n = 0; while (n < MAX) { val r = i.read(b, n, MAX - n); if (r < 0) break; n += r }; b.copyOf(n) } }
            val words = listOf(language, "en").firstNotNullOfOrNull { bytes("$it.lproj/pass.strings") }?.let { b -> line.findAll(String(b, if (b.size > 1 && (b[0].toInt() == -1 || b[0].toInt() == -2 || b[1].toInt() == 0)) Charsets.UTF_16 else Charsets.UTF_8)).associate { it.groupValues[1] to it.groupValues[2].replace("\\n", " ").replace("\\\"", "\"") } }.orEmpty()
            parse(String(bytes(NAME)!!, Charsets.UTF_8).removePrefix("\uFEFF"), words)
        } }.getOrNull()

        fun parse(json: String, words: Map<String, String> = emptyMap()): Pass? {
            val o = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
            fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty().let { Leg.clean(words[it] ?: it, 200) }
            val style = styles.firstOrNull { o[it] is JsonObject }.orEmpty()
            val body = style.takeIf { it.isNotEmpty() }?.let { o[it] as? JsonObject }
            val fields = listOf("headerFields", "primaryFields", "secondaryFields", "auxiliaryFields").flatMap { k -> (body?.get(k) as? JsonArray).orEmpty().mapNotNull { f -> (f as? JsonObject)?.let { it.s("label") to it.s("value") } } }.filter { it.second.isNotEmpty() }
            val code = ((o["barcodes"] as? JsonArray).orEmpty() + listOfNotNull(o["barcode"])).mapNotNull { it as? JsonObject }.firstOrNull { it.s("format") in formats }
            val encoding = ((code?.get("messageEncoding") as? JsonPrimitive)?.contentOrNull).orEmpty().ifBlank { "iso-8859-1" }
            return Pass(o.s("organizationName"), o.s("description").ifEmpty { o.s("logoText") }, fields, code?.s("altText").orEmpty(), code?.let { formats[it.s("format")] }, (code?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty(), style, encoding)
        }
    }
}
