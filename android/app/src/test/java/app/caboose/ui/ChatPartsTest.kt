package app.caboose.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertEquals("some apps call a .csv that", FileKind.Text, classify("application/vnd.ms-excel", "a.csv"))
        assertEquals(FileKind.Word, classify("application/octet-stream", "Letter.docx")); assertEquals(FileKind.Unsupported, classify("application/msword", "a.doc"))
        assertEquals(FileKind.Sheet, classify("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "a")); assertEquals(FileKind.Html, classify("text/html", "a")); assertEquals(FileKind.Rich, classify("text/rtf", "a"))
    }

    @Test fun plainTextHasNoDocs() {
        assertEquals("hello" to emptyList<Pair<String, String>>(), splitDocs("hello"))
    }

    @Test fun liveSaysOnlyTheWaitItMeasured() {
        assertEquals("", liveWait("opus", 2_000, busy = false))
        assertEquals("a tool took the time", "", liveWait("opus", 20_000, busy = true))
        assertEquals("qwen took 12 seconds to begin. You can pick another chat model in Settings, Models.", liveWait("qwen", 12_400, busy = false))
    }

    @Test fun receiptReadsAsOneLine() {
        assertEquals("Event opened in your calendar app to save", receiptText("calendar.add", "once"))
        assertEquals("Alarm handed to the clock app, always allowed", receiptText("alarm.set", "always"))
        assertEquals("Read page: done", receiptText("acme/read_page", "once"))
    }

    @Test fun aReceiptForAnActionThatNeedsATapSaysSo() =
        assertEquals("Not done yet. Tap the notification to set an alarm for 07:30.", receiptText("alarm.set", "once", app.caboose.surfaces.PhoneStart.pending("set an alarm for 07:30")))

    /** The voice once said "around 1." and then "6 million residents". */
    @Test fun aNumberIsNotSplitWhileItComesIn() {
        fun speak(vararg pieces: String): List<String> {
            val out = mutableListOf<String>(); val b = StringBuilder()
            fun take(done: Boolean) { while (true) { val n = breath(b, done); if (n <= 0) break; out += b.substring(0, n).trim(); b.delete(0, n) } }
            pieces.forEach { b.append(it); take(false) }; take(true)
            return out
        }
        assertEquals(listOf("It has around 1.6 million people.", "That is a lot."), speak("It has around 1", ".", "6 million people", ".", " That is", " a lot."))
        assertEquals(listOf("**Yes.**", "Go"), speak("**Yes", ".", "**", " Go"))
        assertEquals(listOf("1. Pack the bag.", "2. Go."), speak("1", ". ", "Pack the bag.", "\n2. ", "Go."))
        assertEquals(listOf("\u4ECA\u5929\u3002", "\u597D"), speak("\u4ECA\u5929\u3002\u597D"))
        assertTrue(speak("word ".repeat(100)).size > 1)
        assertEquals(emptyList<String>(), speak(" "))
    }
    @Test fun liveShowsTheSentenceTheVoiceIsAt() {
        val said = "**Helsinki** has 694,000 people. The region has 1.3 million. It is"
        assertEquals("Helsinki has 694,000 people.", liveCaption(said, "", voice = true))
        assertEquals("The region has 1.3 million.", liveCaption(said, "The region has 1.3 million.", voice = true))
        assertEquals("Helsinki has", liveCaption("**Helsinki** has", "", voice = true))
        assertEquals(spoken(said), liveCaption(said, "", voice = false))
    }
    @Test fun aLongLiveCaptionStartsWithAWholeWord() {
        assertEquals("Leaves at seven", lastWords("Leaves at seven", 20))
        assertEquals("… at seven", lastWords("The sleeper leaves at seven", 11))
        assertEquals("… seven", lastWords("leaves at seven", 5))
    }

    @Test fun `a card does not say the name of its tool twice`() {
        assertTrue(saysTool("Start a 20 minute timer", "Start a timer"))
        assertFalse(saysTool("Dentist, Thursday 15:00", "Add an event"))
    }

    @Test fun `an approval card never shows a raw tool identifier`() {
        assertNull(gateToolLine("Use the built-in search instead of Kagi?", "app.change"))
        assertNull(gateToolLine("Use the built-in search instead of Kagi?", "app_change"))
        assertNull(gateToolLine("Something else", "unknown.tool_name"))
        assertEquals("Start a timer", gateToolLine("Timer", "timer.set"))
        assertNull(gateToolLine("Start a 20 minute timer", "timer.set"))
    }

    @Test fun `an answer offers what Android kept from it`() {
        fun step(result: String, decision: String = "") = app.caboose.agent.ToolStep("1", "calendar.read", status = "failed", result = result, decision = decision)
        val calendar = step(app.caboose.calendar.CalendarAccess.MISSING)
        assertEquals(Kept.Calendar, keptFrom(listOf(calendar)))
        assertEquals(Kept.Location, keptFrom(listOf(step(app.caboose.place.LocationAccess.MISSING))))
        assertNull(keptFrom(listOf(step("It did not work."))))
        // To answer again would do the approved step twice.
        assertNull(keptFrom(listOf(calendar, step("Sent", "once"))))
    }
}
