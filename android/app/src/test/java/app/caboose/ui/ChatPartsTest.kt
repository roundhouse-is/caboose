package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatPartsTest {
    @Test fun classifiesByMimeThenExtension() {
        assertEquals(FileKind.Image, classify("image/png", "a.png"))
        assertEquals(FileKind.Pdf, classify("application/pdf", "a"))
        assertEquals(FileKind.Pdf, classify(null, "scan.PDF"))
        assertEquals(FileKind.Text, classify("text/plain", "a.txt"))
        assertEquals(FileKind.Text, classify("application/json", "a.json"))
        assertEquals(FileKind.Text, classify("application/octet-stream", "notes.md"))
        assertEquals(FileKind.Unsupported, classify("application/zip", "a.zip"))
        assertEquals(FileKind.Unsupported, classify("application/vnd.ms-excel", "a.xls"))
    }

    @Test fun docsRoundTripThroughTheStoredMessage() {
        val stored = withDocs("summarise these", listOf(Attachment.Doc("a.txt", "one\ntwo", false), Attachment.Doc("b.csv", "x,y", true)))
        val (typed, names) = splitDocs(stored)
        assertEquals("summarise these", typed)
        assertEquals(listOf("a.txt", "b.csv"), names)
        assertTrue(stored.contains("one\ntwo"))
    }

    @Test fun plainTextHasNoDocs() {
        assertEquals("hello" to emptyList<String>(), splitDocs("hello"))
    }

    @Test fun routeLabelNamesAliasesAuto() {
        assertEquals("auto", routeLabel(true, "fast"))
        assertEquals("qwen3-30b", routeLabel(false, "qwen3-30b"))
        assertEquals("mystery", routeLabel(null, "mystery"))
    }

    @Test fun receiptReadsAsOneLine() {
        assertEquals("Event opened in your calendar app to save, once", receiptText("calendar.add", "once"))
        assertEquals("Alarm handed to the clock app, always allowed", receiptText("alarm.set", "always"))
        assertEquals("acme/tool done, once", receiptText("acme/tool", "once"))
    }

    @Test fun aReceiptForAnActionThatNeedsATapSaysSo() =
        assertEquals("Not done yet. Tap the notification to set an alarm for 07:30.", receiptText("alarm.set", "once", app.caboose.surfaces.PhoneStart.pending("set an alarm for 07:30")))
}
