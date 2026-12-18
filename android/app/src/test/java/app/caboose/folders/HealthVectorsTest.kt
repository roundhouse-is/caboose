package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Every case of health.json, the shared cases both phones run. All names and values are invented. */
class HealthVectorsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/health.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.o(k: String) = getValue(k).jsonObject
    private fun JsonObject.a(k: String) = getValue(k).jsonArray.map { it.jsonObject }
    private fun JsonObject.strList(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.num(k: String): BigDecimal? = when (val v = this[k]) {
        null -> null
        is JsonNull -> null
        is JsonPrimitive -> if (v.isString) v.content.takeIf { it.isNotEmpty() }?.toBigDecimalOrNull() else v.content.toBigDecimalOrNull()
        else -> null
    }
    private fun JsonObject.strOrNull(k: String): String? = when (val v = this[k]) {
        null -> null
        is JsonNull -> null
        is JsonPrimitive -> v.content.takeIf { it.isNotEmpty() }
        else -> null
    }
    private fun JsonObject.boolean(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun date(o: JsonObject, k: String): LocalDate? = o.strOrNull(k)?.let(LocalDate::parse)

    @Test fun ordersMatchTheSharedCases() {
        for (c in doc.o("orders").a("cases")) {
            val med = c.o("medicine"); val name = med.s("name"); val region = c.s("region")
            val info = HealthOrders.parseInfo(med.toString())
            val got = HealthOrders.order(name, info, region)
            val want = c.o("expect")
            assertEquals(c.s("name") + " runs_out", date(want, "runs_out"), got.runsOut)
            assertEquals(c.s("name") + " order_by", date(want, "order_by"), got.orderBy)
            assertEquals(c.s("name") + " early", date(want, "early"), got.early)
            assertEquals(c.s("name") + " line", want.strOrNull("line"), got.line)
            val t = want["turn"] as? JsonObject
            if (t == null) assertNull(c.s("name") + " turn", got.turn)
            else {
                assertNotNull(c.s("name") + " turn", got.turn)
                assertEquals(c.s("name") + " title", t.s("title"), got.turn!!.title)
                assertEquals(c.s("name") + " due", date(t, "due"), got.turn!!.due)
            }
        }
        val col = doc.o("orders").o("collected")
        val before = HealthOrders.parseInfo(col.o("before").toString())
        val after = HealthOrders.collected(before, LocalDate.parse(col.s("on")))
        val wantAfter = HealthOrders.parseInfo(col.o("after").toString())
        assertEquals(wantAfter, after)
        val o = HealthOrders.order(col.o("after").s("name"), after, "GB")
        val expect = col.o("expect")
        assertEquals(date(expect, "runs_out"), o.runsOut)
        assertEquals(date(expect, "order_by"), o.orderBy)
        assertEquals(date(expect, "early"), o.early)
    }

    @Test fun orderWordsMatchTheSharedCases() {
        for (c in doc.o("words").a("cases")) {
            val m = c.o("medicine")
            val got = HealthOrders.words(m.s("name"), m.s("strength"), m.strOrNull("pack").orEmpty(), c.s("region"), c.boolean("ordered_this_quarter"))
            assertEquals(c.s("name") + " " + c.s("region"), c.strList("lines"), got.lines)
            assertEquals(c.s("region"), c.strOrNull("card"), got.card)
        }
    }

    @Test fun readsKeepOnlyWhatStandsOnThePaper() {
        for (c in doc.o("reads").a("cases")) {
            val got = HealthCheck.of(c.s("page"), c.o("said").toString(), LocalDate.parse("2026-12-01"), "GB")
            assertNotNull(c.s("name"), got)
            val expect = c.o("expect")
            assertEquals(c.s("name") + " date", expect.strOrNull("date")?.let(LocalDate::parse), got!!.date)
            val wantMeds = expect.a("medicines"); assertEquals(c.s("name") + " medicines", wantMeds.size, got.medicines.size)
            wantMeds.zip(got.medicines).forEach { (w, g) ->
                assertEquals(c.s("name") + " name", w.s("name"), g.name)
                assertEquals(c.s("name") + " strength", w.s("strength"), g.strength)
                assertEquals(c.s("name") + " per_day", w.num("per_day"), g.perDay)
                assertEquals(c.s("name") + " as_needed", w.boolean("as_needed"), g.asNeeded)
                assertEquals(c.s("name") + " pack", w.strOrNull("pack"), g.pack)
                assertEquals(c.s("name") + " links", w.getValue("links").jsonArray.map { it.jsonPrimitive.int }, g.links)
            }
            val wantDiags = expect.a("diagnoses"); assertEquals(c.s("name") + " diagnoses", wantDiags.size, got.diagnoses.size)
            wantDiags.zip(got.diagnoses).forEach { (w, g) ->
                assertEquals(c.s("name") + " words", w.s("words"), g.words)
                assertEquals(c.s("name") + " translation", w.s("translation"), g.translation)
                assertEquals(c.s("name") + " code", w.s("code"), g.code)
                assertEquals(c.s("name") + " certainty", w.s("certainty"), g.certainty)
                assertEquals(c.s("name") + " side", w.s("side"), g.side)
                assertEquals(c.s("name") + " chronic", w.boolean("chronic"), g.chronic)
            }
        }
    }

    @Test fun instructionsAreTheFixedTextWithTheLanguageLine() {
        val text = HealthRead.instructions("German")
        assertTrue(text, text.contains("""translation: the same in German, in plain words."""))
        assertTrue(text.endsWith("\n" + app.caboose.data.PersonLanguage.line("German")))
        assertFalse(text, text.contains("{language}"))
        // The same bytes every time.
        assertEquals(text, HealthRead.instructions("German"))
    }

    @Test fun diagnosesRowsFollowTheSharedCases() {
        val r = doc.o("diagnoses")
        val zone = ZoneOffset.UTC
        val entries = r.a("kept").mapIndexed { i, k ->
            val date = LocalDate.parse(k.s("date"))
            val info = DiagnosisInfo(code = k.s("code"), certainty = k.s("certainty"), chronic = k.s("chronic"), date = k.s("date"))
            FolderEntry(id = i + 1L, folderId = 1, kind = "diagnosis", value = k.s("words"), words = "", quote = "",
                source = FolderEntry.ADDED, sourceId = 0, at = date.atStartOfDay(zone).toInstant().toEpochMilli(), confirmed = true,
                plan = HealthOrders.encodeDiagnosis(info))
        }
        val rows = HealthRead.diagnoses(entries, zone)
        val want = r.a("rows")
        assertEquals(want.size, rows.size)
        want.zip(rows).forEach { (w, g) ->
            assertEquals(w.s("words"), g.words)
            assertEquals(w.s("status"), g.status)
            assertEquals(w.strOrNull("timeline"), g.timeline)
        }
        val cert = r.o("certainty")
        for ((k, v) in cert) assertEquals(v.jsonPrimitive.content, HealthRead.certaintyWords(k))
        for (c in r.a("links")) {
            val wantLine = c.s("line")
            val got = HealthOrders.linkPhrase(c.s("by"), c.s("date"))
            assertEquals(wantLine, got)
        }
    }

    @Test fun healthFolderTailIsMeantOnlyByName() {
        for (c in doc.o("tail").a("cases")) {
            val kind = c.s("kind")
            val id = 1L
            val mails = listOf(FolderMail(folderId = id, account = "1", box = "all", uid = 1, sender = c.strList("senders").firstOrNull().orEmpty(),
                subject = "x", at = 1, text = "x", number = c.strList("numbers").firstOrNull().orEmpty(), place = FolderMail.IN))
            val w = FolderWhole(Folder(id = id, name = c.s("name"), createdAt = 1, kind = kind), mails, emptyList())
            val got = FolderAsk.meant(c.s("text"), listOf(w))[id] ?: false
            assertEquals(c.s("name") + " " + c.s("text"), c.boolean("meant"), got)
        }
    }

    @Test fun explainGuideAskNoteCardsAndWordsAreTheSharedOnes() {
        val ex = doc.o("explain")
        assertEquals(ex.s("ask"), HealthWords.EXPLAIN_ASK)
        assertEquals(ex.s("guide"), HealthWords.EXPLAIN_GUIDE)
        assertEquals(ex.s("note"), HealthWords.EXPLAIN_NOTE)
        for (c in ex.a("cards")) {
            val got = HealthWords.explainCard(c.s("region")).map { listOf(it.first, it.second) }
            val want = c.getValue("rows").jsonArray.map { row -> row.jsonArray.map { e -> if (e is JsonNull) null else e.jsonPrimitive.content } }
            assertEquals(c.s("region"), want, got)
        }
        // Every fixed visible health string avoids the never words, as whole words or phrases.
        val never = doc.o("never").strList("words")
        for (s in HealthWords.visible()) for (w in never) {
            val r = Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(w) + "(?![\\p{L}\\p{N}])")
            assertFalse("\"$w\" in \"$s\"", r.containsMatchIn(s))
        }
    }

    @Test fun twoRemindersForTheFirstMedicineAtNine() {
        val zone = ZoneId.of("Europe/London")
        val started = LocalDate.parse("2026-11-24")
        val e = FolderEntry(id = 7, folderId = 1, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = started.atStartOfDay(zone).toInstant().toEpochMilli(), fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = started.toString())))
        val s = FolderState(emptyList(), listOf(e), zone)
        val r = FolderRemind(s, FolderTold(), 0, ZonedDateTime.of(2026, 12, 1, 8, 0, 0, 0, zone), region = "GB")
        val meds = r.all.filter { it.kind == Nudge.Kind.Medicine }
        val early = meds.single { it.key == "med:7:2026-12-14:early" }
        val day = meds.single { it.key == "med:7:2026-12-14:day" }
        assertEquals(ZonedDateTime.of(2026, 12, 9, 9, 0, 0, 0, zone), early.at)
        assertEquals(ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, zone), day.at)
        assertEquals("Order Ramipril by Monday", r.words(day))
        assertEquals("Order Ramipril by Monday", r.words(early))
    }
}
