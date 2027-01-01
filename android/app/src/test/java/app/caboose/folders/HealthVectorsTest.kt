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

    @Test fun courseCasesMatchTheSharedCases() {
        for (c in doc.o("orders").a("course_cases")) {
            val n = c.s("name")
            val med = c.o("medicine")
            val name = med.s("name")
            val region = c.s("region")
            val info = HealthOrders.parseInfo(med.toString())
            val want = c.o("expect")
            assertEquals("$n effective_course", want.s("effective_course"), HealthOrders.effectiveCourse(info))
            assertEquals("$n repeats", want.boolean("repeats"), HealthOrders.repeats(info))
            val got = HealthOrders.order(name, info, region)
            assertEquals("$n runs_out", date(want, "runs_out"), got.runsOut)
            assertEquals("$n order_by", date(want, "order_by"), got.orderBy)
            assertEquals("$n early", date(want, "early"), got.early)
            val t = want["turn"] as? JsonObject
            if (t == null) assertNull("$n turn", got.turn)
            else {
                assertNotNull("$n turn", got.turn)
                assertEquals("$n title", t.s("title"), got.turn!!.title)
                assertEquals("$n due", date(t, "due"), got.turn!!.due)
            }
            val row = HealthOrders.rowLine(FolderEntry(kind = "medicine", value = name, words = med.s("strength"), quote = ""), info, region, LocalDate.parse("2026-12-14"))
            assertEquals("$n row_line", want.s("row_line"), row)
        }
    }

    @Test fun iOrderedMakesItCollectFromThatDay() {
        val c = doc.o("orders").o("ordered")
        val got = HealthOrders.ordered(HealthOrders.parseInfo(c.o("before").toString()), LocalDate.parse(c.s("on")))
        assertEquals(HealthOrders.parseInfo(c.o("after").toString()), got)
    }

    @Test fun shortLinesMatchTheSharedCases() {
        val l = doc.o("lines")
        for (c in l.a("explain_title")) assertEquals(c.s("expect"), HealthWords.explainTitle(c.s("paper")))
        for (c in l.a("call")) assertEquals(c.s("expect"), HealthWords.call(c.s("number")))
        for (c in l.a("page_fail")) assertEquals(c.s("expect"), HealthWords.pageFailLine(c.s("day")))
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
            expect["paper_kind"]?.jsonPrimitive?.contentOrNull?.let { assertEquals(c.s("name") + " paper_kind", it, got.paperKind) }
            val wantMeds = expect.a("medicines"); assertEquals(c.s("name") + " medicines", wantMeds.size, got.medicines.size)
            wantMeds.zip(got.medicines).forEach { (w, g) ->
                assertEquals(c.s("name") + " name", w.s("name"), g.name)
                assertEquals(c.s("name") + " strength", w.s("strength"), g.strength)
                assertEquals(c.s("name") + " per_day", w.num("per_day"), g.perDay)
                assertEquals(c.s("name") + " as_needed", w.boolean("as_needed"), g.asNeeded)
                assertEquals(c.s("name") + " pack", w.strOrNull("pack"), g.pack)
                assertEquals(c.s("name") + " links", w.getValue("links").jsonArray.map { it.jsonPrimitive.int }, g.links)
                w.strOrNull("course")?.let { assertEquals(c.s("name") + " course", it, g.course) }
                if ("duration_days" in w) assertEquals(c.s("name") + " duration_days", w["duration_days"]?.jsonPrimitive?.intOrNull, g.durationDays)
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
            (expect["findings"] as? JsonArray)?.map { it.jsonObject }?.let { wantFindings ->
                assertEquals(c.s("name") + " findings", wantFindings.size, got.findings.size)
                wantFindings.zip(got.findings).forEach { (w, g) ->
                    assertEquals(c.s("name") + " finding words", w.s("words"), g.words)
                    assertEquals(c.s("name") + " finding translation", w.s("translation"), g.translation)
                    assertEquals(c.s("name") + " finding side", w.s("side"), g.side)
                    assertEquals(c.s("name") + " finding area", w.s("area"), g.area)
                }
            }
            (expect["care_steps"] as? JsonArray)?.map { it.jsonObject }?.let { wantCare ->
                assertEquals(c.s("name") + " care_steps", wantCare.size, got.careSteps.size)
                wantCare.zip(got.careSteps).forEach { (w, g) ->
                    assertEquals(c.s("name") + " care kind", w.s("kind"), g.kind)
                    assertEquals(c.s("name") + " care words", w.s("words"), g.words)
                    assertEquals(c.s("name") + " care due", date(w, "due"), g.due)
                }
            }
            val wantRefs = (expect["referrals"] as? JsonArray)?.map { it.jsonObject }.orEmpty()
            assertEquals(c.s("name") + " referrals", wantRefs.size, got.referrals.size)
            wantRefs.zip(got.referrals).forEach { (w, g) ->
                assertEquals(c.s("name") + " referral kind", w.s("kind"), g.kind)
                assertEquals(c.s("name") + " referral reason", w.s("reason"), g.reason)
                assertEquals(c.s("name") + " referral code", w.s("code"), g.code)
                assertEquals(c.s("name") + " referral quote", w.s("quote"), g.quote)
            }
        }
    }

    @Test fun aPictureMakesOneWaitingEntryPerMedicineAndChecksItsNumbers() {
        for (c in doc.o("photo").a("cases")) {
            val n = c.s("name")
            val read = HealthCheck.of(c.s("page"), c.o("said").toString(), LocalDate.parse("2026-12-01"), "DE")
            assertNotNull(n, read)
            val phone = (c["phone"] as? JsonPrimitive)?.contentOrNull
            val got = HealthPhoto.medicines(read!!, 7L, 9L, 1_000L, phone)
            val want = c.o("expect").a("medicines")
            assertEquals("$n count", want.size, got.size)
            want.zip(got).forEach { (w, e) ->
                val info = HealthOrders.parseInfo(e)
                assertEquals("$n name", w.s("name"), e.value)
                assertEquals("$n strength", w.s("strength"), e.words)
                assertEquals("$n per_day", w.s("per_day"), info.per_day)
                assertEquals("$n as_needed", w.boolean("as_needed"), info.as_needed)
                assertEquals("$n pack", w.s("pack"), info.pack)
                assertEquals("$n prescriber", w.s("prescriber"), info.prescriber)
                assertEquals("$n written", w.s("written"), info.written)
                assertEquals("$n unsure", w.o("unsure").mapValues { it.value.jsonPrimitive.content }, info.unsure)
                assertEquals("$n waits", FolderEntry.AWAITS, e.doubt)
                assertEquals("$n paper", 9L, e.sourceId)
                assertEquals("$n folder", 7L, e.folderId)
            }
        }
    }

    @Test fun instructionsAreTheFixedTextWithTheLanguageLine() {
        val want = doc.o("reads").s("instructions").replace("{language}", "German") + "\n" + app.caboose.data.PersonLanguage.line("German")
        val text = HealthRead.instructions("German")
        assertEquals(want, text)
        assertTrue(text, text.contains("""translation: the same in German, in plain words."""))
        assertFalse(text, text.contains("{language}"))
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
        assertEquals(ex.strList("headings"), ExplainParse.CANONICAL_HEADINGS.map { it.title })
        assertEquals(ex.s("tail_separator"), "\n\n")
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

    @Test fun explainParseMatchesSharedVectors() {
        for (c in doc.o("explain").a("parse_cases")) {
            val n = c.s("name")
            val got = ExplainParse.parse(c.s("text"), streaming = c.boolean("streaming"))
            val want = c.o("expect")
            assertEquals("$n structured", want.boolean("structured"), got.structured)
            assertEquals("$n urgent", want.strOrNull("urgent"), got.urgent)
            assertEquals("$n section_keys", want.strList("section_keys"), got.sections.map { it.key })
            assertEquals("$n refs", want.getValue("refs").jsonArray.map { it.jsonPrimitive.int }, got.refs)
            assertEquals("$n check_banner", want.strOrNull("check_banner"), got.checkBanner)
            (want["counts"] as? JsonObject)?.forEach { (k, v) ->
                assertEquals("$n count $k", v.jsonPrimitive.int, got.section(k)?.count)
            }
            want.strOrNull("words_preview")?.let { assertEquals("$n words_preview", it, got.wordsExplained?.preview) }
            want.strOrNull("bottom_line_body")?.let { assertEquals("$n bottom_line_body", it, got.bottomLine?.body) }
            want.strOrNull("fallback_contains")?.let { assertTrue("$n fallback", got.fallbackText.contains(it)) }
        }
    }

    @Test fun healthEpisodesMatchSharedVectors() {
        val zone = ZoneOffset.UTC
        for (c in doc.o("episodes").a("cases")) {
            val n = c.s("name")
            val papers = c.a("papers").map { p ->
                val d = LocalDate.parse(p.s("at"))
                FolderMail(id = p["id"]!!.jsonPrimitive.long, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = p.s("subject"), title = p.s("title"), at = d.atStartOfDay(zone).toInstant().toEpochMilli(), text = "x", place = FolderMail.IN, paper = FolderMail.DOC)
            }
            val entries = c.a("entries").mapIndexed { idx, e ->
                val kind = e.s("kind")
                val date = e.s("date")
                val pk = e.s("paper_kind")
                val plan = when (kind) {
                    "medicine" -> HealthOrders.encodeInfo(MedicineInfo(course = e.s("course"), written = date))
                    "care_step", "safety_net" -> HealthOrders.encodeCareStep(CareStepInfo(kind = e.s("label"), date = date, paper_kind = pk))
                    "finding" -> HealthOrders.encodeFinding(FindingInfo(date = date, paper_kind = pk))
                    else -> ""
                }
                FolderEntry(id = idx + 1L, folderId = 1, kind = kind, label = e.s("label"), value = e.s("value"), quote = e.s("value"), source = FolderEntry.MAIL, sourceId = e["source_id"]!!.jsonPrimitive.long, at = LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli(), plan = plan)
            }
            val got = HealthEpisodes.group(papers, entries, zone)
            val want = c.a("expect")
            assertEquals("$n count", want.size, got.size)
            want.zip(got).forEach { (w, g) ->
                assertEquals("$n source_id", w["source_id"]!!.jsonPrimitive.long, g.sourceId)
                assertEquals("$n title", w.s("title"), g.title)
                assertEquals("$n paper_kind", w.s("paper_kind"), g.paperKind)
                assertEquals("$n date", LocalDate.parse(w.s("date")), g.date)
                assertEquals("$n medicines", w["medicines"]!!.jsonPrimitive.int, g.medicines.size)
                assertEquals("$n care_steps", w["care_steps"]!!.jsonPrimitive.int, g.careSteps.size)
                assertEquals("$n safety_nets", w["safety_nets"]!!.jsonPrimitive.int, g.safetyNets.size)
                assertEquals("$n findings", w["findings"]!!.jsonPrimitive.int, g.findings.size)
                assertEquals("$n diagnoses", w["diagnoses"]!!.jsonPrimitive.int, g.diagnoses.size)
            }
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
    @Test fun holidaysMatchEachRegionAndYearAndOrderDaysStepOverThem() {
        val h = doc.o("holidays")
        for ((region, years) in h.o("days")) for ((year, list) in years.jsonObject) {
            val want = list.jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) }
            assertEquals("$region $year", want, Holidays.days(region, year.toInt()))
        }
        for (c in h.a("cases")) {
            val med = c.o("medicine"); val name = med.s("name"); val region = c.s("region")
            val info = HealthOrders.parseInfo(med.toString())
            val got = HealthOrders.order(name, info, region)
            val want = c.o("expect")
            assertEquals(c.s("name") + " runs_out", date(want, "runs_out"), got.runsOut)
            assertEquals(c.s("name") + " order_by", date(want, "order_by"), got.orderBy)
            assertEquals(c.s("name") + " early", date(want, "early"), got.early)
        }
    }

    @Test fun closuresMoveOrderDaysEarlierAndStayThere() {
        val cl = doc.o("closures")
        for (c in cl.a("cases")) {
            val region = c.s("region"); val med = c.o("medicine"); val name = med.s("name")
            val info = HealthOrders.parseInfo(med.toString())
            val closed = c.getValue("closed").jsonArray.map { x -> val o = x.jsonObject
                HealthOrders.Closed(LocalDate.parse(o.s("from")), LocalDate.parse(o.s("to")), o.s("words"))
            }
            val got = HealthOrders.order(name, info, region, closed)
            val want = c.o("expect")
            assertEquals(c.s("name") + " runs_out", date(want, "runs_out"), got.runsOut)
            assertEquals(c.s("name") + " order_by", date(want, "order_by"), got.orderBy)
            assertEquals(c.s("name") + " early", date(want, "early"), got.early)
            val row = HealthOrders.rowLine(FolderEntry(kind = "medicine", value = name, words = med.s("strength"), quote = ""), info, region, LocalDate.parse("2027-01-05"), closed)
            assertEquals(c.s("name") + " line", want.strOrNull("line"), row)
        }
        val cleared = cl.o("cleared")
        val info = HealthOrders.parseInfo(cleared.o("medicine").toString())
        val ordered = HealthOrders.ordered(info, LocalDate.parse(cleared.s("ordered_on")))
        assertEquals("", ordered.earliest)
        val collected = HealthOrders.collected(info, LocalDate.parse(cleared.s("collected_on")))
        assertEquals("", collected.earliest)
    }

    @Test fun practiceInstructionsMatchTheSharedText() {
        val pr = doc.o("practice")
        assertEquals(pr.s("pick"), HealthWords.PRACTICE_PICK)
        assertEquals(pr.s("page_pick"), HealthWords.PRACTICE_PAGE)
        assertEquals(pr.s("page_read"), HealthWords.PAGE_READ)
        assertEquals(pr.s("pick") + "\n" + app.caboose.data.PersonLanguage.line("German"), HealthRead.practicePick("German"))
        assertEquals(pr.s("page_pick") + "\n" + app.caboose.data.PersonLanguage.line("German"), HealthRead.practicePage("German"))
        assertEquals(pr.s("page_read").replace("{today}", "2026-12-14").replace("{language}", "German") + "\n" + app.caboose.data.PersonLanguage.line("German"),
            HealthRead.pageRead("2026-12-14", "German"))
    }

    @Test fun practiceFinderKeepsOnlyQuotedRowsAndSitesFromTheResults() {
        val pr = doc.o("practice")
        for (c in pr.a("find")) {
            val got = HealthCheck.practice(c.s("results"), c.o("said").toString())
            val want = c.a("expect")
            assertEquals(c.s("name"), want.size, got.size)
            want.zip(got).forEach { (w, g) ->
                assertEquals(w.s("name"), g.name)
                assertEquals(w.s("address"), g.address)
                assertEquals(w.s("site"), g.site)
                assertEquals(w.s("quote"), g.quote)
            }
        }
    }

    @Test fun practicePageChoiceMustBeOneSentLinkOnTheSiteHost() {
        for (c in doc.o("practice").a("page_choice")) {
            val links = c.getValue("links").jsonArray.map { it.jsonPrimitive.content }
            val got = HealthCheck.pageChoice(links, c.s("site"), c.o("said").toString())
            assertEquals(c.s("name"), c.strOrNull("expect") ?: "", got)
        }
    }

    @Test fun practicePageKeepsOnlyWhatStandsOnThePage() {
        for (c in doc.o("practice").a("notices")) {
            val got = HealthCheck.page(c.s("page"), c.o("said").toString(), LocalDate.parse(c.s("today")))
            val want = c.o("expect")
            val wN = want.a("notices"); assertEquals(c.s("name") + " notices", wN.size, got.notices.size)
            wN.zip(got.notices).forEach { (w, g) ->
                assertEquals(w.s("kind"), g.kind); assertEquals(w.s("from"), g.from); assertEquals(w.s("to"), g.to)
                assertEquals(w.s("doctor"), g.doctor); assertEquals(w.s("text"), g.text); assertEquals(w.s("quote"), g.quote)
            }
            assertEquals(c.s("name") + " ways", want.strList("ways"), got.order.ways)
            assertEquals(c.s("name") + " order_quote", want.s("order_quote"), got.order.quote)
            assertEquals(c.s("name") + " order_mail", want.s("order_mail"), got.orderMail)
            assertEquals(c.s("name") + " phone", want.s("phone"), got.phone)
            assertEquals(c.s("name") + " phone_quote", want.s("phone_quote"), got.phoneQuote)
        }
    }

    @Test fun collectInGermanySaysPickUpByAndCertaintyIsPlainWords() {
        val info = MedicineInfo(per_day = "1", pack = "28", began = "2026-11-28", needs = "5", stage = "collect", ordered = "2026-12-14")
        val e = FolderEntry(kind = "medicine", value = "Ramipril", words = "5 mg", quote = "")
        val line = HealthOrders.rowLine(e, info, "DE", LocalDate.parse("2026-12-14"))
        assertEquals("1 a day. Pick up by Mon 21 Dec", line)
        assertEquals("Confirmed", HealthRead.certaintyWords("G"))
        assertEquals("Suspected", HealthRead.certaintyWords("V"))
        assertEquals("Pick up by", HealthWords.MED_REDEEM)
    }

    @Test fun practiceReadMinuteIsInsideTheMorningWindowAndDueAfterTwelveHours() {
        val info = PracticeInfo(page = "https://praxis-beispiel.example/", checked = 1_000_000L, minute = 0)
        val zone = ZoneId.of("Europe/Berlin")
        val now = java.time.Instant.ofEpochMilli(1_000_000L).atZone(zone).toLocalDateTime()
        val next = HealthPage.nextRun(now, 420)
        assertEquals(java.time.LocalTime.of(7, 0), next.toLocalTime())
        assertTrue(next.isAfter(now))
        val dueLater = 1_000_000L + 13 * 3_600_000L
        assertTrue(HealthPage.due(info, dueLater, zone))
        assertFalse(HealthPage.due(info, 1_000_000L + 60_000L, zone))
        val minute = HealthPage.minuteFor()
        assertTrue(minute in 420..599)
    }

    @Test fun orderWaysAndMainButtonMatchSharedVectors() {
        val ow = doc.o("order_ways")
        for (c in ow.a("effective")) {
            val practice = PracticeInfo(ways = c.strList("practice_ways"), mail = c.s("practice_mail"))
            assertEquals(c.s("name"), c.s("expect"), HealthOrders.effectiveWay(c.s("medicine_way"), practice))
        }
        for (c in ow.a("buttons")) {
            val p = c.o("practice")
            val practice = PracticeInfo(
                phone = p.s("phone"),
                page = p.s("page"),
                form = p.s("form"),
                mail = p.s("mail"),
                app = p.s("app"),
                appName = p.s("app_name"),
                hours = p.s("hours"),
            )
            val got = HealthOrders.orderMainAction(
                way = c.s("way"),
                practice = practice,
                hasMailbox = c.boolean("has_mailbox"),
                canDial = c.boolean("can_dial"),
                appInstalled = c.boolean("app_installed"),
                isAndroid = c.boolean("is_android"),
            )
            assertEquals(c.s("name") + " button", c.strOrNull("expect_button"), got.button)
            assertEquals(c.s("name") + " note", c.strOrNull("expect_note"), got.note)
        }
        val d = ow.o("draft")
        val draft = HealthOrders.mailDraft(d.s("to"), d.strList("lines"))
        assertEquals(d.s("to"), draft.to)
        assertEquals(d.s("subject"), draft.subject)
        assertEquals(d.s("body"), draft.body)
    }

    @Test fun redeemMatchesSharedVectors() {
        val r = doc.o("redeem")
        for (c in r.a("android")) {
            val installed = c.strList("installed").toSet()
            val got = HealthRedeem.android(
                savedPkg = c.s("saved_pkg"),
                savedName = c.s("saved_name"),
                isInstalled = { it in installed },
            )
            assertEquals(c.s("name") + " pkg", c.strOrNull("expect_pkg"), got.pkg)
            assertEquals(c.s("name") + " button", c.strOrNull("expect_button"), got.button)
            assertEquals(c.s("name") + " line", c.s("expect_line"), got.line)
        }
        assertEquals("https://erezept.gematik.de/open", HealthRedeem.GEMATIK_URL)
        assertEquals("de.gematik.ti.erp.app", HealthRedeem.GEMATIK_PKG)
    }

    @Test fun coverMatchesSharedVectorsAndCoversPrintout() {
        val cv = doc.o("cover")
        for (c in cv.a("boxes")) {
            val pts = (c["points"] as kotlinx.serialization.json.JsonArray).map { el ->
                val pair = el as kotlinx.serialization.json.JsonArray
                pair[0].toString().toFloat() to pair[1].toString().toFloat()
            }
            val got = HealthCover.box(pts, c.num("width")!!.toInt(), c.num("height")!!.toInt())
            val wantEl = c["expect"]
            if (wantEl == null || wantEl is kotlinx.serialization.json.JsonNull) {
                assertNull(c.s("name"), got)
            } else {
                val want = wantEl.jsonObject
                assertEquals(
                    c.s("name"),
                    HealthCover.Box(want.num("left")!!.toInt(), want.num("top")!!.toInt(), want.num("right")!!.toInt(), want.num("bottom")!!.toInt()),
                    got,
                )
            }
        }
        val stream = javaClass.classLoader!!.getResourceAsStream("health-printout.png")!!
        val img = javax.imageio.ImageIO.read(stream)
        val w = img.width; val h = img.height
        val argb = IntArray(w * h)
        img.getRGB(0, 0, w, h, argb, 0, w)
        val grey = HealthCover.luminance(argb)
        assertTrue("should find Data Matrix in health-printout.png", HealthCover.findBoxes(grey, w, h).isNotEmpty())
        val (covered, changed) = HealthCover.coverPixels(argb, w, h)
        assertTrue("should report covered = true", changed)
        assertTrue("should find no Data Matrix after covering", HealthCover.findBoxes(HealthCover.luminance(covered), w, h).isEmpty())
    }

    @Test fun mailSearchTermsAndTailExclusionMatchSharedVectors() {
        val ms = doc.o("mail_search")
        for (c in ms.a("cases")) {
            val entries = c.a("entries").mapIndexed { i, e ->
                FolderEntry(
                    id = (i + 1).toLong(),
                    kind = e.s("kind"),
                    label = e.s("label"),
                    value = e.s("value"),
                    quote = "",
                    confirmed = true,
                )
            }
            val got = HealthMail.searchTerms(c.s("folder_name"), entries)
            assertEquals(c.s("name"), c.strList("expect_terms"), got)
        }
        val sn = ms.o("since")
        assertEquals(LocalDate.parse(sn.s("expect")), HealthMail.sinceDate(LocalDate.parse(sn.s("today"))))
        // Tail exclusion still holds when a health folder contains mails.
        val healthFolder = Folder(id = 9, name = "Your health", state = Folder.KEPT, createdAt = 1_000_000L, kind = Folder.HEALTH)
        val mail = FolderMail(
            id = 1,
            folderId = 9,
            account = "a",
            box = "INBOX",
            uid = 1,
            sender = "rezepte@praxis-beispiel.example",
            senderName = "Praxis Beispiel",
            subject = "Ihr Rezept",
            at = 1_000_000L,
            text = "Abholbereit",
            place = FolderMail.IN,
        )
        val whole = FolderWhole(healthFolder, listOf(mail), emptyList(), ZoneOffset.UTC)
        assertTrue(FolderAsk.meant("when is Praxis Beispiel open?", listOf(whole)).isEmpty())
        assertEquals(mapOf(9L to true), FolderAsk.meant("check Your health please", listOf(whole)))
    }

    @Test fun someoneElsePatientVectorsMatchSharedSpec() {
        val pv = doc.o("patient")
        pv.a("folder_title").forEach { c ->
            assertEquals(c.s("expect"), HealthWords.someoneHealth(c.s("patient")))
        }
        pv.a("turn_titles").forEach { c ->
            val med = c.s("med"); val patient = c.s("patient"); val region = c.s("region")
            val got = if (c.s("stage") == "collect") {
                val info = MedicineInfo(stage = "collect", ordered = "2026-12-14", needs = "5")
                HealthOrders.order(med, info, region, patient = patient).turn?.title
            } else {
                val info = MedicineInfo(stage = "order", per_day = "1", pack = "28", began = "2026-12-01", needs = "5")
                HealthOrders.order(med, info, region, patient = patient).turn?.title
            }
            assertEquals(c.s("expect"), got)
        }
        pv.a("order_sheet").forEach { c ->
            assertEquals(c.s("expect_title"), HealthWords.orderTitle(c.s("med"), c.s("patient")))
            val note = if (c.s("patient").isBlank()) "" else HealthWords.SAY_WHOSE_RX
            assertEquals(c.s("expect_note"), note)
        }
        pv.a("explain_ask").forEach { c ->
            assertEquals(c.s("expect"), HealthWords.explainAsk(c.s("patient")))
        }
        // Patient entry stays out of numbers and timeline, exposes FolderState.patient, and lock covers the folder.
        val patientEntry = FolderEntry(id = 1, kind = "person", label = "patient", value = "Mum", quote = "", confirmed = true, at = 1_000L)
        val phoneEntry = FolderEntry(id = 2, kind = "number", label = "phone", value = "0221 5550100", quote = "", confirmed = true, at = 2_000L)
        val medEntry = FolderEntry(
            id = 3,
            kind = "medicine",
            value = "Ramipril",
            words = "5 mg",
            quote = "",
            confirmed = true,
            at = 3_000L,
            plan = HealthOrders.encodeInfo(MedicineInfo(stage = "order", per_day = "1", pack = "28", began = "2026-12-01", needs = "5")),
        )
        val state = FolderState(emptyList(), listOf(patientEntry, phoneEntry, medEntry), ZoneOffset.UTC)
        assertEquals("Mum", state.patient)
        assertEquals(listOf(2L), state.numbers.map { it.id })
        assertTrue(state.timeline.none { it.id == 1L })
        val orderDay = HealthOrders.order("Ramipril", HealthOrders.parseInfo(medEntry), "DE", patient = "Mum").orderBy!!
        val dueTodayState = FolderState(emptyList(), listOf(patientEntry, medEntry), ZoneOffset.UTC)
        val remindBefore = FolderRemind(dueTodayState, FolderTold(), 0L, orderDay.minusDays(3).atStartOfDay(ZoneOffset.UTC), region = "DE")
        val nudge = remindBefore.all.first { it.kind == Nudge.Kind.Medicine }
        assertTrue(remindBefore.words(nudge).startsWith("Order Ramipril for Mum by "))
        val remindDue = FolderRemind(dueTodayState, FolderTold(), 0L, orderDay.atStartOfDay(ZoneOffset.UTC), region = "DE")
        val nudgeDue = remindDue.all.first { it.kind == Nudge.Kind.Medicine }
        assertEquals("Order Ramipril for Mum today", remindDue.words(nudgeDue))
        val mumsFolder = Folder(id = 12, name = HealthWords.someoneHealth("Mum"), state = Folder.KEPT, createdAt = 1_000L, kind = Folder.HEALTH)
        assertTrue(FolderTool.isHealth(mumsFolder))
        assertEquals("Mum's health, locked", HealthWords.lockedLibrary(mumsFolder.name))
        assertEquals("Mum's health is locked", HealthWords.lockedTitle(mumsFolder.name))
        assertEquals("This chat is locked with Mum's health.", HealthWords.lockedChat(mumsFolder.name))
    }

    @Test fun bringPapersVectorsMatchSharedSpec() {
        val bv = doc.o("bring")
        bv.a("needs_notice").forEach { c ->
            assertEquals(c.boolean("expect"), HealthBring.needsNotice(c.s("seen"), c.s("current")))
        }
        val nt = bv.o("notice_text")
        assertEquals(nt.s("expect"), HealthWords.bringNotice(nt.s("server")))
        bv.a("reading_line").forEach { c ->
            assertEquals(c.s("expect"), HealthWords.readingProgress(c.num("current")!!.toInt(), c.num("total")!!.toInt()))
        }
        bv.a("end_line").forEach { c ->
            assertEquals(c.s("expect"), HealthWords.broughtIn(c.num("added")!!.toInt(), c.num("skipped")!!.toInt()))
        }
        val dd = bv.o("dedupe")
        val res = HealthBring.dedupe(dd.strList("existing").toSet(), dd.strList("incoming"))
        assertEquals(dd["expect_kept"]!!.jsonArray.map { it.jsonPrimitive.int }, res.kept)
        assertEquals(dd.num("expect_skipped")!!.toInt(), res.skipped)
        // Real SHA-256 hashing catches identical bytes and distinguishes different bytes.
        val h1 = HealthBring.sha256("invented report alpha".toByteArray())
        val h2 = HealthBring.sha256("invented report alpha".toByteArray())
        val h3 = HealthBring.sha256("invented report beta".toByteArray())
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
        assertEquals(64, h1.length)
        // Resume unread health papers whose id is not in told.health.
        val ur = bv.o("unread_resume")
        val mails = ur.a("papers").map { p ->
            FolderMail(
                id = p.num("id")!!.toLong(),
                folderId = 1L,
                account = "",
                box = "",
                uid = 0L,
                sender = "",
                senderName = "",
                subject = "Paper",
                at = 1_000L,
                text = "",
                place = FolderMail.IN,
                paper = FolderMail.SHARED,
                file = if (p.boolean("has_file")) p.num("id")!!.toLong() else 0L,
            )
        }
        val told = ur["told_health"]!!.jsonArray.map { it.jsonPrimitive.long }.toSet()
        assertEquals(ur["expect_ids"]!!.jsonArray.map { it.jsonPrimitive.long }, HealthBring.unreadPaperIds(mails, told))
    }

}
