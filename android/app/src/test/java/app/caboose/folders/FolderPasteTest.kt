package app.caboose.folders

import app.caboose.data.Message
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * A text pasted or written in a folder's chat is the source of a note: the day without a month comes from the folder when exactly one
 * future one fits, else it is asked, and one day with several sessions gives each its own entry. The cases are in folder-paste.json,
 * which the iPhone app reads too.
 */
class FolderPasteTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-paste.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun days(o: JsonObject, k: String = "days") = o[k]?.jsonArray?.map { LocalDate.parse(it.jsonPrimitive.content) }.orEmpty()
    private val day = LocalDate.parse(doc.s("day"))
    private val zone = ZoneId.of(doc.s("zone"))

    @Test fun aDayWithoutAMonthComesFromTheFolderOnlyWhenExactlyOneFutureOneFits() {
        for (c in doc["knownDays"]!!.jsonArray.map { it.jsonObject }) {
            val today = c.s("today").ifEmpty { doc.s("day") }.let(LocalDate::parse)
            val fixed = FolderDates.missingMonth(c.s("text"), days(c), today)
            assertEquals(c.s("about"), c["ask"]!!.jsonPrimitive.boolean, fixed.ask)
            assertEquals(c.s("about"), c.s("fits"), fixed.day?.toString().orEmpty())
        }
    }

    @Test fun theSessionPlanHasEachSessionOnItsDayThroughToldAndTell() {
        val c = doc["session"]!!.jsonObject
        val pasted = c.s("pasted")
        val at = OffsetDateTime.parse(c.s("day").ifEmpty { doc.s("day") } + "T09:00:00+01:00").toInstant().toEpochMilli()
        val known = days(c, "knownDays")
        val raw = buildJsonObject {
            put("entries", JsonArray(c["entries"]!!.jsonArray.map { e ->
                JsonObject(e.jsonObject - "fits" + ("mail" to JsonPrimitive("1")))
            }))
        }.toString()
        val mail = FolderMail(id = 1, folderId = 1, account = "", box = "", uid = 0, sender = "", senderName = "The person", subject = "", at = at, text = pasted, own = true)
        val told = FolderRead.told(raw, listOf(FolderRead.Piece(mail, pasted)), zone, known)!!
        assertFalse("no day is left to ask for", told.unclear)
        val expected = c["entries"]!!.jsonArray.associate { it.jsonObject.s("words") to it.jsonObject.s("fits") }
        assertEquals(expected, told.entries.associate { it.words to it.value })

        // The same through FolderWork.tell, into a kept folder named "New job".
        val dao = FakeFolders()
        val id = runBlocking { dao.insert(Folder(name = doc.s("folder"), state = Folder.KEPT, createdAt = at, checkedAt = at, said = Folder.NONE)) }
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> raw } }, { at }, zone, "English")
        val got = runBlocking { work.tell(id, ChatLine(1, at, pasted, true), known) }!!
        assertFalse(got.unclear)
        assertEquals(expected, got.entries.associate { it.words to it.value })
        assertEquals(expected.values.toSet(), runBlocking { dao.entriesOnce(id) }.map { it.value }.toSet())
    }

    @Test fun aBareDayIsOnlyAnOrdinalOrADottedDay() {
        assertEquals("a day that stands with its month is no bare day", emptyList<Int>(), FolderDates.bare("on 5 February"))
        assertEquals("a time is no day", emptyList<Int>(), FolderDates.bare("13.30 to 14.30"))
        assertEquals("a plain number is no day", emptyList<Int>(), FolderDates.bare("it is on the 5"))
        assertEquals("the day of a line of a table", listOf(5), FolderDates.bare("it would be the 5th: 9.00 to 12.00 IT"))
        assertEquals("a dotted day", listOf(5), FolderDates.bare("on 5."))
        assertEquals("an ordinal with e", listOf(5), FolderDates.bare("le 5e"))
    }

    @Test fun theMessageThatHoldsTheWordsIsTakenAndNoOther() {
        val l = listOf(
            ChatLine(1, 0, "Please put this into the folder.", true),
            ChatLine(2, 0, "it would be the 5th: 9.00 to 12.00 IT with A and B,\n13.30 to 14.30 software training", true),
            ChatLine(3, 0, "It was over chat", true),
        )
        assertEquals("a tidy copy of a part of a message finds it", 2L, FolderTool.saidMessage(l, "9.00 to 12.00 IT with A and B")?.id)
        assertEquals("the newest message when no words are given", 3L, FolderTool.saidMessage(l, "")?.id)
        assertNull("no message holds them: nothing is noted without a word", FolderTool.saidMessage(l, "the training was moved to March"))
    }

    @Test fun onlyPastedTextCountsAsThePersonsWords() {
        val pasted = DocText.ofLines("it would be the 5th: 9.00 to 12.00 IT with A and B").let {
            DocText(it.unit, it.pages, it.total, pasted = true)
        }
        val file = DocText.ofLines("A whole attached page from someone else on the 8th.")
        val content = DocMessage.compose(listOf(Triple("paste.txt", "doc-paste.txt", pasted), Triple("other.txt", "doc-other.txt", file)), 32_000)
        assertEquals("only the pasted text", listOf("paste.txt"), DocMessage.kept(content).map { it.first })
        val line = FolderTool.lines(listOf(Message(id = 1, conversationId = "c", role = "user", content = content, createdAt = 1))).single()
        assertTrue(line.text, "9.00 to 12.00" in line.text)
        assertFalse("an attached file is no word of the person", "8th" in line.text)
    }

    @Test fun theFolderListAndCardsAndFencesNameFoldersByNameOnly() {
        val f = Folder(id = 7, name = "New job", createdAt = 1, checkedAt = 2, state = Folder.KEPT)
        val w = FolderWhole(f, emptyList(), emptyList(), zone)
        val names = FolderAsk.names(listOf(w))
        assertTrue(names, "New job" in names)
        assertFalse("no folder id in the list", Regex("\\bf7\\b|\\bf\\d+\\b").containsMatchIn(names))
        val card = FolderAsk.card(w, 1_200)
        assertFalse("no folder id in the fence", "f7" in card || "id=\"7\"" in card)
        val tail = FolderTail(listOf(FolderTail.card(w, FolderTail.Why.Named, "", 32_000, true))).of(emptyList())
        assertTrue(tail, "call folder with the name New job" in tail)
        assertFalse("no folder id in the tail line", "f7" in tail)
    }

    @Test fun toldKeepsTheModelDayUnlessTheTextNamesNoMonthForIt() {
        for (c in doc["told"]!!.jsonArray.map { it.jsonObject }) {
            val today = LocalDate.parse(c.s("today"))
            val at = today.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            val text = c.s("text")
            val mail = FolderMail(id = 1, folderId = 1, account = "", box = "", uid = 0, sender = "", senderName = "The person", subject = "", at = at, text = text, own = true)
            val raw = buildJsonObject {
                put("entries", JsonArray(c["entries"]!!.jsonArray.map { e -> JsonObject(e.jsonObject + ("mail" to JsonPrimitive("1"))) }))
            }.toString()
            val told = FolderRead.told(raw, listOf(FolderRead.Piece(mail, text)), zone, days(c, "knownDays"))!!
            assertEquals(c.s("about") + " unclear", c["unclear"]!!.jsonPrimitive.boolean, told.unclear)
            val got = told.entries.map { mapOf("kind" to it.kind, "value" to it.value, "due" to it.due) }
            val want = c["expect"]!!.jsonArray.map { e -> e.jsonObject.let { o -> mapOf("kind" to o.s("kind"), "value" to o.s("value"), "due" to o.s("due")) } }
            assertEquals(c.s("about"), want, got)
        }
    }

    @Test fun knownDaysLeaveOutReplacedAndDoubtfulEntries() {
        val ok = FolderEntry(id = 1, folderId = 1, source = FolderEntry.MAIL, kind = "appointment", words = "A", value = "2027-01-05", quote = "A", at = 0)
        val replaced = ok.copy(id = 2, value = "2027-01-12", replacedBy = 1)
        val doubtful = ok.copy(id = 3, value = "2027-01-19", doubt = FolderEntry.COMPARE)
        val state = FolderState(emptyList(), listOf(ok, replaced, doubtful), zone)
        assertEquals(listOf(LocalDate.parse("2027-01-05")), FolderDates.known(state))
    }

    @Test fun twoFoldersWithOneNameShowTheirStateAndLastMailAndTakeThatLabel() {
        fun at(day: String) = LocalDate.parse(day).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        fun mail(id: Long, day: String) = FolderMail(id = id, folderId = 1, account = "", box = "", uid = 0, sender = "", senderName = "Sender", subject = "Mail", at = at(day), text = "Mail", place = FolderMail.IN)
        val open = FolderWhole(Folder(id = 1, name = "Laptop repair", createdAt = 1, checkedAt = 2, state = Folder.KEPT), listOf(mail(1, "2027-01-05")), emptyList(), zone)
        val closed = FolderWhole(Folder(id = 2, name = "Laptop repair", createdAt = 3, checkedAt = 4, state = Folder.CLOSED), listOf(mail(2, "2027-01-09")), emptyList(), zone)
        val all = listOf(open, closed)
        val names = FolderAsk.names(all)
        val lines = names.lines().filter { it.startsWith("Laptop repair") }
        assertEquals(names, 2, lines.size)
        assertTrue(names, lines.any { "open" in it && "5 January 2027" in it })
        assertTrue(names, lines.any { "closed" in it && "9 January 2027" in it })
        assertEquals("the open label picks only the open folder", listOf(1L), FolderAsk.pick(lines[0], all).map { it.folder.id })
        assertEquals("the closed label picks only the closed folder", listOf(2L), FolderAsk.pick(lines[1], all).map { it.folder.id })
        assertNotEquals("the two folders have different fence keys", FolderAsk.opens(open), FolderAsk.opens(closed))
    }

    @Test fun theToolTextCoversAPastedMessageWithoutAskingToKeepIt() {
        val d = FolderTool.def.description
        assertTrue("the text says it was pasted", "pasted" in d.lowercase() && "note" in d.lowercase())
        assertTrue("offers it to the folder", "offer" in d.lowercase())
        assertTrue("does not search mail for it", "do not search" in d.lowercase())
        assertFalse("not only when they ask to keep it", "asks to keep it" in d.lowercase())
    }

    @Test fun pastedWordsHaveNoPartMarkersAndSurviveALongPaste() {
        val short = DocText.ofLines("it would be the 5th: 9.00 to 12.00 IT").let { DocText(it.unit, it.pages, it.total, pasted = true) }
        val c1 = DocMessage.compose(listOf(Triple("paste.txt", "doc-a.txt", short)), 32_000)
        val kept1 = DocMessage.kept(c1).single().second
        assertTrue(kept1, "9.00 to 12.00" in kept1)
        assertFalse("no part marker in what is noted", "[part" in kept1)
        val long = "The plan starts here. " + "detail ".repeat(400) + "and ends with the safety talk at 15.00."
        val lt = DocText.ofLines(long).let { DocText(it.unit, it.pages, it.total, pasted = true) }
        val c2 = DocMessage.compose(listOf(Triple("paste.txt", "doc-b.txt", lt)), 2_000)
        val kept2 = DocMessage.kept(c2)
        assertTrue("a long paste is still words of the person", kept2.isNotEmpty())
        assertFalse("no part marker in a long paste", kept2.any { "[part" in it.second })
    }

    @Test fun monthFirstRangeKeepsBothDaysAndYearAndClockSharesRangeSuffix() {
        assertEquals(listOf(Triple(2027, 2, 9), Triple(2027, 2, 12)), FolderDates.find("Feb 9 - 12, 2027").map { Triple(it.year, it.month, it.day) })
        assertEquals(listOf(Triple(null, 2, 9)), FolderDates.find("Feb 9 - 12pm").map { Triple(it.year, it.month, it.day) })
        assertEquals(listOf(Triple(null, 2, 9), Triple(2027, 3, 12)), FolderDates.find("Feb 9 - 12 Mar 2027").map { Triple(it.year, it.month, it.day) })
        assertEquals(java.time.DayOfWeek.TUESDAY, FolderDates.find("Tue Feb 9 - 12, 2027").first().weekday)
        // Repro: FolderCheck.clock must read "11 - 12pm" as 11:00 and not 23:00, and share the suffix for "9 - 10pm".
        assertTrue(FolderCheck.clock("11 - 12pm", java.time.LocalTime.of(11, 0)))
        assertFalse(FolderCheck.clock("11 - 12pm", java.time.LocalTime.of(23, 0)))
        assertTrue(FolderCheck.clock("9 - 10pm", java.time.LocalTime.of(21, 0)))
        assertFalse(FolderCheck.clock("9 - 10pm", java.time.LocalTime.of(9, 0)))
    }
}
