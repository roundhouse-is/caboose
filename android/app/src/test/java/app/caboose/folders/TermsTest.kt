package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Terms as the cases in terms.json say. The iPhone reads the same cases. */
class TermsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/terms.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("UTC")

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.strOrNull(k: String) = this[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull
    private fun JsonObject.bool(k: String, fallback: Boolean = false) = this[k]?.jsonPrimitive?.booleanOrNull ?: fallback
    private fun JsonObject.long(k: String, fallback: Long = 0) = this[k]?.jsonPrimitive?.longOrNull ?: fallback
    private fun JsonObject.detail() = (this["detail"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty()
    private fun JsonObject.strings(k: String) = (this[k] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
    private fun at(s: String) = Instant.parse(s).toEpochMilli()

    private fun mail(o: JsonObject, text: String = o.s("text")): FolderMail {
        val added = o.bool("added")
        return FolderMail(
            id = o.long("id", 1), folderId = 1, account = "1", box = "all", uid = o.long("id", 1),
            sender = o.s("sender"), senderName = o.s("senderName"), subject = o.s("subject"),
            at = if (o.s("at").contains('T')) at(o.s("at")) else o.long("at", 0), text = text,
            place = FolderMail.IN, paper = o.s("paper"), part = if (added) 0 else 1,
            reader = o.s("reader"), readAt = 1, termsWhy = o.s("termsWhy"),
        )
    }

    private fun fact(o: JsonObject) = TermFact(
        agreement_kind = o.s("kind").ifEmpty { o.s("agreement_kind") },
        agreement_id = o.s("agreement_id"), parties = o.s("parties"), topic = o.s("topic"),
        effect = o.s("effect").ifEmpty { "base" }, scope = o.s("scope").ifEmpty { "agreement" },
        leg = o.s("leg"), item = o.s("item"), label = o.s("label"), summary = o.s("summary"),
        detail = o.detail(), quote = o.s("quote"), terms_link = o.s("terms_link"),
    )

    private fun entry(o: JsonObject): FolderEntry {
        val f = fact(o)
        return FolderEntry(
            id = o.long("id"), folderId = 1, kind = TermFact.KIND, label = f.label, words = f.label, value = f.summary,
            quote = f.quote, source = o.s("source").ifEmpty { FolderEntry.MAIL }, sourceId = o.long("sourceId"), at = o.long("at"),
            doubt = o.s("doubt"), fix = o.s("fix"), plan = f.text(),
        )
    }

    private fun lineKey(f: TermFact): String =
        if (f.scope == "leg" && f.leg.isNotEmpty()) "${f.topic}@${f.leg}=${f.summary}" else "${f.topic}=${f.summary}"

    private fun checkCases(cases: List<JsonObject>) {
        for (c in cases) {
            val id = c.s("id"); val text = c.s("text")
            val raw = c.getValue("answer").toString()
            val got = TermsRead.parsed(raw, text, 1, 1, 1_700_000_000_000L, zone)
            val want = (c["expect"] as JsonArray).map { it.jsonObject }
            assertEquals("$id topics=" + got?.mapNotNull { TermFact.of(it)?.topic }, want.size, got?.size ?: 0)
            got.orEmpty().forEachIndexed { i, e ->
                val w = want[i].jsonObject; val f = TermFact.of(e)!!
                assertEquals("$id [$i] topic", w.s("topic"), f.topic)
                assertEquals("$id [$i] label", w.s("label"), f.label)
                assertEquals("$id [$i] summary", w.s("summary"), f.summary)
                assertEquals("$id [$i] quote", w.s("quote"), f.quote)
                assertEquals("$id [$i] doubt", w.s("doubt"), e.doubt)
                assertEquals("$id [$i] terms_link", w.s("terms_link"), f.terms_link)
            }
        }
    }

    @Test fun sourcesNeverShowAnEmailAddress() {
        for (c in all.getValue("sources").jsonArray.map { it.jsonObject }) {
            val id = c.s("id"); val kind = c.s("kind")
            val got: String; val full: String
            when (kind) {
                "web" -> {
                    val read = LocalDate.parse(c.s("read"))
                    got = SourceLabel.web(c.s("url"), read, zone); full = SourceLabel.web(c.s("url"), read, zone, year = true)
                }
                "edit" -> { got = SourceLabel.edit(at(c.s("at")), zone); full = SourceLabel.edit(at(c.s("at")), zone, year = true) }
                else -> {
                    val m = mail(c)
                    got = SourceLabel.of(m, zone); full = SourceLabel.full(m, zone)
                }
            }
            assertEquals(id, c.s("expect"), got)
            assertEquals(id, c.s("expectFull"), full)
            assertFalse("$id has an email address", "@" in got || "@" in full)
        }
    }

    @Test fun everyCheckedEntryNeedsItsVerbatimQuoteAndKeepsCompareOnMismatch() {
        checkCases(all.getValue("check").jsonArray.map { it.jsonObject })
    }

    @Test fun laterPapersLinkByNumberLegAndOnlyWhenDecided() {
        for (c in all.getValue("link").jsonArray.map { it.jsonObject }) {
            val id = c.s("id")
            val terms = c.getValue("entries").jsonArray.map { entry(it.jsonObject) }
            val legs = (c["legs"] as? JsonArray).orEmpty().map { x ->
                val o = x.jsonObject
                val l = Leg(type = o.s("type"), number = o.s("number"), booking = o.s("booking"))
                FolderEntry(id = o.long("id"), folderId = 1, kind = Leg.KIND, value = o.s("start"), quote = "", at = o.long("at"), plan = l.text)
            }
            val mails = (c["mails"] as? JsonArray).orEmpty().map { mail(it.jsonObject) }
            val decision = c.strOrNull("decision")?.toBooleanStrictOrNull()
            val res = AgreementTerms.of(terms + legs, mails, zone) { _, _ -> decision }
            val want = c.getValue("expect").jsonObject
            val groups = want.getValue("groups").jsonObject.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.content }.sorted() }.toMap()
            val gotGroups = res.agreements.associate { a -> a.id to a.effective.map { lineKey(it.fact) }.sorted() }
            assertEquals(id, groups, gotGroups)
            assertEquals(id, want.strings("unlinked").sorted(), res.unlinked.map { lineKey(it.fact) }.sorted())
        }
    }

    private fun mergeCase(c: JsonObject, id: String = c.s("id")) {
        val entries = c.getValue("entries").jsonArray.map { entry(it.jsonObject) }
        val res = AgreementTerms.of(entries, emptyList(), zone)
        val e = c.getValue("expect").jsonObject
        val effective = res.agreements.flatMap { it.effective }
        assertEquals(id, e.strings("effective").sorted(), effective.map { lineKey(it.fact) }.sorted())
        assertEquals(id, e.strings("before").sorted(), effective.flatMap { l -> l.before.map { "${l.fact.topic}:${it.fact.summary}->${l.fact.summary}" } }.sorted())
        assertEquals(id, e.strings("conflicts").sorted(), res.agreements.flatMap { it.conflicts }.map { x -> "${x.first.fact.topic}:" + listOf(x.first.fact.summary, x.second.fact.summary).sorted().joinToString("|") }.sorted())
        assertEquals(id, e.strings("asks").sorted(), res.agreements.flatMap { it.asks }.map { lineKey(it.fact) }.sorted())
        assertEquals(id, e.strings("removed").sorted(), res.agreements.flatMap { it.removed }.map { lineKey(it.fact) }.sorted())
        assertEquals(id, e.bool("cancelled"), res.agreements.any { it.cancelled })
        assertEquals(id, e.strings("unlinked").sorted(), res.unlinked.map { lineKey(it.fact) }.sorted())
    }

    @Test fun mergeIsDeterministicAndKeepsPersonEditsAddonsHistoryAndCompare() {
        for (c in all.getValue("merge").jsonArray.map { it.jsonObject }) mergeCase(c)
    }

    @Test fun theTwoLanguageBoardingPassKeepsTheFareAndTheTwentyThreeKiloBag() {
        val c = all.getValue("swedish_en").jsonObject
        checkCases(listOf(c))
        val got = TermsRead.parsed(c.getValue("answer").toString(), c.s("text"), 1, 1, 1_700_000_000_000L, zone).orEmpty()
        val facts = got.mapNotNull { TermFact.of(it) }
        assertTrue("fare", facts.any { it.topic == "plan_tier" && it.summary == "Economy Light" })
        assertTrue("checked bag", facts.any { it.topic == "allowance.bag_checked" && it.summary == "1 bag, 23 kg" })
        assertTrue("verbatim bilingual quote", facts.any { "Incheckat bagage / Checked baggage: 1 x 23 kg" in it.quote })
        val pass = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "confirmations@airline.example", senderName = "Beispiel Air", subject = "Boarding pass.pdf", at = 1_700_000_000_000L, text = c.s("text"), paper = FolderMail.ATTACHED, part = 1, place = FolderMail.IN, readAt = 1, filesAt = 1)
        val whole = FolderWhole(Folder(id = 1, name = "Nordhavn trip", state = Folder.KEPT, createdAt = 1, checkedAt = 1), listOf(pass), got.map { it.copy(folderId = 1) }, zone)
        val card = FolderAsk.card(whole, 1_200)
        assertTrue(card, "Checked bag: 1 bag, 23 kg" in card)
        assertTrue(card, "Fare: Economy Light" in card)
    }

    @Test fun germanPapersIncludingTheGymPriceChange() {
        for (c in all.getValue("german").jsonArray.map { it.jsonObject }) {
            checkCases(listOf(c))
            (c["merge"] as? JsonObject)?.let { mergeCase(it, c.s("id") + "/merge") }
        }
    }

    @Test fun englishEventTicket() {
        checkCases(all.getValue("english").jsonArray.map { it.jsonObject })
    }

    @Test fun chatCardsCarryTermsCleanSourcesAndFailedReads() {
        for (c in all.getValue("chat").jsonArray.map { it.jsonObject }) {
            val id = c.s("id")
            val mails = c.getValue("mails").jsonArray.map { mail(it.jsonObject) }
            val entries = c.getValue("entries").jsonArray.map { entry(it.jsonObject) }.map { it.copy(folderId = 1) }
            val w = FolderWhole(Folder(id = 1, name = "Nordhavn trip", state = Folder.KEPT, createdAt = 1, checkedAt = 1), mails, entries, zone)
            val card = FolderAsk.card(w, c.long("room", 1200).toInt())
            for (s in c.strings("contains")) assertTrue("$id missing: $s\n$card", s in card)
            for (s in c.strings("absent")) assertFalse("$id has: $s\n$card", s in card)
        }
    }

    @Test fun theFlightCardCountsDaysInCodeAndKeepsTheAdaptiveRowOrder() {
        for (c in all.getValue("view").jsonArray.map { it.jsonObject }) {
            val id = c.s("id"); val today = LocalDate.parse(c.s("today")); val kind = c.s("kind")
            val entries = c.getValue("entries").jsonArray.map { entry(it.jsonObject) }
            val mails = (c["mails"] as? JsonArray).orEmpty().map { mail(it.jsonObject) }
            val res = AgreementTerms.of(entries, mails, zone)
            val card = TermsView.card(res.agreements.single(), kind, today)
            val e = c.getValue("expect").jsonObject
            assertEquals(id, e.s("main"), card.deadline?.main)
            assertEquals(id, e.s("deadline"), card.deadline?.days)
            assertEquals(id, e.s("level"), card.deadline?.level)
            assertEquals(id, e.strings("keys"), card.rows.map { it.label })
            assertEquals(id, e.long("count", 0).toInt(), card.count)
        }
    }
}
