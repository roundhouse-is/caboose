package app.caboose.docs

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/** A generated PDF with an invented two-row table, written cell by cell in column order like a rail reservation. */
@RunWith(AndroidJUnit4::class)
class PdfRowsUiTest {
    private fun pdf(cells: List<Triple<String, Int, Int>>): ByteArray {
        val body = cells.joinToString("") { (text, x, y) -> "BT /F1 12 Tf 1 0 0 1 $x $y Tm (${text.replace("(", "\\(").replace(")", "\\)")}) Tj ET\n" }
        val stream = body.toByteArray(Charsets.ISO_8859_1)
        val objs = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(),
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>".toByteArray(),
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>".toByteArray(),
            "<< /Length ${stream.size} >>\nstream\n".toByteArray() + stream + "endstream".toByteArray(),
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".toByteArray(),
        )
        val out = ByteArrayOutputStream(); out.write("%PDF-1.4\n".toByteArray())
        val at = IntArray(objs.size)
        objs.forEachIndexed { i, o -> at[i] = out.size(); out.write("${i + 1} 0 obj\n".toByteArray()); out.write(o); out.write("\nendobj\n".toByteArray()) }
        val xref = out.size()
        out.write("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n".toByteArray())
        at.forEach { out.write(String.format(Locale.ROOT, "%010d 00000 n \n", it).toByteArray()) }
        out.write("trailer\n<< /Size ${objs.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n".toByteArray())
        return out.toByteArray()
    }

    @Test fun pdfTextKeepsEachTableRowOnOneLine() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(ctx.cacheDir, "table-${System.nanoTime()}.pdf")
        val cells = listOf(
            Triple("Harrowmere Hbf", 30, 760), Triple("Berlin Hbf", 30, 732),
            Triple("17.12.", 160, 760), Triple("18.12.", 160, 732),
            Triple("ab 23:17", 230, 760), Triple("an 00:31", 230, 732),
            Triple("Platform 14", 320, 760), Triple("Platform 5", 320, 732),
            Triple("ICE 592", 420, 760),
        )
        file.writeBytes(pdf(cells))
        val text = try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfWords.read(fd) { _, _ -> }.pages.single() }
        } finally { file.delete() }
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val first = lines.firstOrNull { "Harrowmere Hbf" in it }.orEmpty()
        val second = lines.firstOrNull { "Berlin Hbf" in it }.orEmpty()
        assertTrue(text, "17.12." in first && "ab 23:17" in first && "Platform 14" in first && "ICE 592" in first)
        assertTrue(text, "18.12." in second && "an 00:31" in second && "Platform 5" in second)
        assertTrue(text, lines.indexOf(first) < lines.indexOf(second))
    }
}
