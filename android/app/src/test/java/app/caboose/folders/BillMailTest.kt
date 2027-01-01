package app.caboose.folders

import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Shared vectors for bill mail triage, paid receipts, wording, and re-ask drafts (bills-mail.json). */
class BillMailTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills-mail.json")!!.readText()).jsonObject
    private val zone = ZoneId.of("UTC")

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.strOrNull(k: String) = (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull ?: 0L

    private fun caseFrom(o: JsonObject): BillCase {
        val info = FolderBill.Info(
            payee = o.str("payee"),
            amount = o.str("amount"),
            currency = o.str("currency"),
            number = o.str("number"),
            reference = o.str("reference"),
        )
        return BillCases.case(o.long("id"), info, paid = if (o.bool("open")) null else LocalDate.of(2026, 12, 10), today = LocalDate.of(2026, 12, 19), open = o.bool("open"))
    }

    @Test fun sinceDateMatchesVectors() {
        for (e in all.getValue("since").jsonArray) {
            val o = e.jsonObject
            val got = BillMail.sinceDate(LocalDate.parse(o.str("today")), o["months"]!!.jsonPrimitive.int).toString()
            assertEquals(o.str("id"), o.str("expect"), got)
        }
    }

    @Test fun triageMatchesVectors() {
        for (e in all.getValue("triage").jsonArray) {
            val o = e.jsonObject
            val odds = (o["odds"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.double }
            assertEquals(o.str("id"), o.strOrNull("expect"), BillMail.triage(odds))
        }
    }

    @Test fun cleanWhoNeverShowsEmailAddress() {
        for (e in all.getValue("cleanWho").jsonArray) {
            val o = e.jsonObject
            assertEquals(o.str("id"), o.str("expect"), BillMail.cleanWho(o.str("raw"), o.str("fallback")))
        }
    }

    @Test fun noQuestionCarriesTheAddressOfTheSender() {
        for (o in all.getValue("senderWho").jsonArray.map { it.jsonObject }) {
            val id = o.str("id"); val name = o.str("name"); val sender = o.str("sender"); val want = o.str("expect")
            assertEquals(id, want, BillMail.who(name, sender))
            val mail = BillMail.state(BillMail.MailFacts(BillMail.who(name, sender), "Invoice", emptyList(), "Amount 84.00 EUR"))
            assertEquals(id, want, mail["sender"]!!.jsonPrimitive.content)
            val senders = BillMail.sendersState(listOf(BillMail.senderFacts(listOf(MailHead(1, "g1", 1, sender, name, "Invoice", 1)), listOf("Invoice"))))
            assertEquals(id, want, senders["senders"]!!.jsonObject["s1"]!!.jsonObject.str("name"))
            assertTrue(id, "$mail$senders".none { it in "@＠﹫" })
        }
        // A name of an older mail is better than the domain.
        val l = listOf(MailHead(1, "g1", 2, "a@cafe.example", "a@cafe.example", "Two", 2), MailHead(1, "g1", 1, "a@cafe.example", "Café Straße", "One", 1))
        assertEquals("Café Straße", BillMail.senderFacts(l, listOf("Two")).name)
    }

    @Test fun paidReadMatchesVectors() {
        for (e in all.getValue("paidRead").jsonArray) {
            val o = e.jsonObject
            val mo = o.getValue("mail").jsonObject
            val at = Instant.parse(mo.str("at")).toEpochMilli()
            val mail = FolderMail(
                id = mo.long("id"), account = if (mo.bool("isPaper")) "" else "acc", box = if (mo.bool("isPaper")) FolderPapers.BOX else "INBOX", uid = 1,
                sender = mo.str("sender"), senderName = mo.str("senderName"), subject = "Mail", at = at, text = mo.str("text"),
                own = mo.bool("own"), failed = mo.bool("failed"), paper = if (mo.bool("isPaper")) FolderMail.ATTACHED else "",
            )
            val entries = o.getValue("entries").jsonArray.map { en ->
                val eo = en.jsonObject
                FolderEntry(folderId = 1, kind = BillJoin.KIND, label = eo.str("label"), value = eo.str("value"), quote = eo.str("quote"), sourceId = mail.id, at = at, doubt = eo.str("doubt"))
            }
            val got = BillMail.readPaid(entries, mail, zone)
            val want = o["expect"] as? JsonObject
            if (want == null) assertNull(o.str("id"), got)
            else {
                assertNotNull(o.str("id"), got)
                assertEquals(o.str("id"), want.str("how"), got!!.how)
                assertEquals(o.str("id"), want.str("who"), got.who)
                assertEquals(o.str("id"), want.str("amount"), got.amount)
                assertEquals(o.str("id"), want.str("currency"), got.currency)
                assertEquals(o.str("id"), want.str("number"), got.number)
                assertEquals(o.str("id"), want.str("day"), got.day)
                assertEquals(o.str("id"), want.str("title"), got.title)
            }
        }
    }

    @Test fun paidMatchMatchesVectors() {
        for (e in all.getValue("paidMatch").jsonArray) {
            val o = e.jsonObject
            val ro = o.getValue("read").jsonObject
            val read = BillMail.PaidRead(ro.str("how"), ro.str("who"), ro.str("amount"), ro.str("currency"), ro.str("number"), ro.str("day"), ro.str("title"), "", ro.long("mailId"))
            val cases = o.getValue("cases").jsonArray.map { caseFrom(it.jsonObject) }
            val want = (o["expect"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.longOrNull
            assertEquals(o.str("id"), want, BillMail.matchPaid(read, cases))
        }
    }

    @Test fun paidWordsMatchVectors() {
        for (e in all.getValue("paidWords").jsonArray) {
            val o = e.jsonObject
            val day = o.strOrNull("day")?.let(LocalDate::parse)
            val proof = BillMail.PaidProof(how = o.str("how"), who = o.str("who"), day = o.strOrNull("day").orEmpty(), title = o.str("title"))
            val today = LocalDate.parse(o.str("today"))
            val got = BillMail.paidWords(proof, day, today, o.str("caseName"))
            assertEquals(o.str("id"), o.str("expect"), got)
            assertFalse("${o.str("id")} leaked @: $got", '@' in got)
        }
    }

    @Test fun againWordsMatchVectors() {
        for (e in all.getValue("againWords").jsonArray) {
            val o = e.jsonObject
            val day = LocalDate.parse(o.str("day"))
            val proof = BillMail.PaidProof(how = o.str("how"), day = o.str("day"))
            val today = LocalDate.parse(o.str("today"))
            assertEquals(o.str("id"), o.str("expect"), BillMail.againWords(o.str("caseName"), proof, day, today))
        }
    }

    @Test fun againMailDraftMatchesVectors() {
        for (e in all.getValue("againMail").jsonArray) {
            val o = e.jsonObject
            val info = FolderBill.Info(payee = o.str("payee"), amount = o.str("amount"), currency = o.str("currency"), reference = o.str("reference"), number = o.str("number"))
            val c = BillCases.case(1L, info, paid = LocalDate.parse(o.str("paidDay")), today = LocalDate.parse(o.str("today")))
            val proof = BillMail.PaidProof(how = BillMail.HOW_YOU, day = o.str("paidDay"))
            val draft = BillMail.paidDraft(c, proof, LocalDate.parse(o.str("paidDay")), o.str("replyTo"), LocalDate.parse(o.str("today")))
            assertEquals(o.str("replyTo"), draft.to)
            assertEquals(o.str("expectSubject"), draft.subject)
            for (part in o.getValue("expectContains").jsonArray) {
                assertTrue("${o.str("id")} missing ${part.jsonPrimitive.content} in ${draft.body}", part.jsonPrimitive.content in draft.body)
            }
        }
    }

    @Test fun stepMailSourceNeverExposesEmail() {
        val withName = FolderMail(account = "a", box = "INBOX", uid = 1, sender = "billing@stromwerk.example", senderName = "Stromwerk Beispiel", subject = "Receipt", at = 1, text = "x")
        val withEmail = FolderMail(account = "a", box = "INBOX", uid = 2, sender = "billing@stromwerk.example", senderName = "billing@stromwerk.example", subject = "Receipt", at = 1, text = "x")
        assertEquals("Mail from Stromwerk Beispiel", BillMail.stepMailSource(withName))
        assertEquals("Mail", BillMail.stepMailSource(withEmail))
        assertFalse('@' in BillMail.stepMailSource(withEmail))
    }

    @Test fun mailFactsStateOmitsRawEmailAddress() {
        val s1 = BillMail.state(BillMail.MailFacts("Stromwerk Beispiel", "Invoice", listOf("inv.pdf"), "Amount 84.00 EUR"))
        assertEquals("Stromwerk Beispiel", s1["sender"]!!.jsonPrimitive.content)
        val s2 = BillMail.state(BillMail.MailFacts("billing@stromwerk.example", "Invoice", emptyList(), "Amount 84.00 EUR"))
        assertFalse('@' in s2["sender"]!!.jsonPrimitive.content)
    }

    @Test fun senderNameDisplayDropsTemplateLeftover() {
        val mail = FolderMail(account = "a", box = "INBOX", uid = 1, sender = "service@stromwerk.example", senderName = "{NoReply} Stromwerk Beispiel", subject = "Receipt", at = 1, text = "x")
        assertEquals("Stromwerk Beispiel", app.caboose.ui.FolderWords.from(mail))
    }

    @Test fun unsureMailWithNoDisplayNameShowsOnlyItsDay() {
        val mail = FolderMail(account = "a", box = "INBOX", uid = 1, sender = "service@stromwerk.example", senderName = "", subject = "Receipt", at = 1, text = "x")
        val line = app.caboose.ui.FolderWords.byline(mail, "It does not say clearly what it is about")
        assertEquals(app.caboose.ui.FolderWords.day(mail.at), line)
        assertFalse('@' in line)
        val named = mail.copy(senderName = "{NoReply} Stromwerk Beispiel")
        assertEquals("Stromwerk Beispiel, ${app.caboose.ui.FolderWords.day(mail.at)}", app.caboose.ui.FolderWords.byline(named, "From a sender that is new to this folder"))
        assertEquals("service@stromwerk.example, ${app.caboose.ui.FolderWords.day(mail.at)}", app.caboose.ui.FolderWords.byline(mail, ""))
    }

    @Test fun senderWithoutDisplayNameShowsTheAddress() {
        val mail = FolderMail(account = "a", box = "INBOX", uid = 1, sender = "service@stromwerk.example", senderName = "", subject = "Receipt", at = 1, text = "x")
        assertEquals("service@stromwerk.example", app.caboose.ui.FolderWords.from(mail))
        val placeholder = mail.copy(senderName = "{NoReply}")
        assertEquals("service@stromwerk.example", app.caboose.ui.FolderWords.from(placeholder))
    }

    @Test fun splitMoneyReadsGroupedAmountsAndCurrencySigns() {
        assertEquals("1234.56" to "EUR", BillMail.splitMoney("1 234,56 EUR"))
        assertEquals("12.99" to "EUR", BillMail.splitMoney("12,99 \u20AC"))
        assertEquals("12.99" to "EUR", BillMail.splitMoney("\u20AC12.99"))
        assertEquals("12.99" to "GBP", BillMail.splitMoney("\u00A312.99"))
        assertEquals("5.00" to "USD", BillMail.splitMoney("$5.00"))
        assertEquals("48.50" to "CHF", BillMail.splitMoney("CHF 48.50"))
    }

    @Test fun unreadableMailOrPaperDoesNotSayNoBillFound() {
        val today = LocalDate.parse("2026-12-20")
        val unreadable = FolderMail(id = 7, account = "a", box = "INBOX", uid = 1, sender = "billing@stromwerk.example", subject = "Mail", at = 1,
            text = "", place = FolderMail.IN, readAt = 1, why = FolderMail.UNREADABLE)
        assertEquals("", BillMail.mailLine(unreadable, emptyList(), today))
        val emptyPaper = FolderMail(id = 8, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Scan", at = 1,
            text = "", place = FolderMail.IN, paper = FolderMail.CAMERA, readAt = 1)
        assertEquals("", BillMail.mailLine(emptyPaper, emptyList(), today))
        val readPaper = emptyPaper.copy(text = "Your statement")
        assertEquals(BillMail.NO_BILL, BillMail.mailLine(readPaper, emptyList(), today))
    }

    @Test fun mailLineReadsTheMailPapersToo() {
        val today = LocalDate.parse("2026-12-20")
        val mail = FolderMail(id = 7, account = "a", box = "INBOX", uid = 1, sender = "billing@stromwerk.example", subject = "Invoice R-100", at = 1,
            text = "See the attached invoice", place = FolderMail.IN, readAt = 1)
        val paper = FolderMail(id = 8, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "billing@stromwerk.example", subject = "invoice.pdf", at = 2,
            text = "Invoice", place = FolderMail.IN, paper = FolderMail.ATTACHED, part = mail.id, readAt = 1)
        val info = FolderBill.Info(payee = "Stromwerk Beispiel", amount = "84.00", currency = "EUR", due = "2026-12-30")
        val step = FolderEntry(folderId = 1, kind = "step", label = FolderBill.PAY, words = FolderBill.pay(info), quote = "Invoice", source = FolderEntry.MAIL, sourceId = paper.id, at = 2,
            plan = FolderBill.write(info))
        assertEquals("Invoice, 84.00 EUR, pay by 30 Dec", BillMail.mailLine(mail, listOf(step), today, listOf(mail, paper)))
    }

    /** An answer that cannot be read is no answer: the chat model is asked, as without a decision model, and the look goes on. */
    @Test fun anUnreadableAnswerAsksTheChatModelInstead() = runBlocking {
        val f = BillMail.MailFacts("Stromwerk", "Invoice 88", emptyList(), "Please pay 84.00 EUR")
        val l = List(3) { BillMail.SenderFacts("Shop $it", "shop$it.example", 2, listOf("Order"), false) }
        for (a in listOf(Scored.Unread, Scored.Missing)) {
            assertEquals("$a", 1.0, BillMail.said(f, a) { q, _ -> if (q == BillMail.WORD) Word.Yes else Word.Unclear }!!.getValue(BillMail.TRIAGE_BILL), 0.0)
            assertEquals("$a, of a sender whose mails were judged before", "${BillMail.WORD} ${BillMail.SAID}", buildString { BillMail.said(f.copy(said = listOf(BillMail.Said("Shop", "Order", false))), a) { q, _ -> append(q); Word.No } })
            var asked = 0
            assertEquals("$a, one word for each sender", listOf(1.0, 0.0, null), BillMail.sendersSaid(l, a) { _, _ -> listOf(Word.Yes, Word.No, Word.Unclear)[asked++] })
            assertNull("$a, nobody answers", BillMail.said(f, a) { _, _ -> null }); assertNull("$a, nobody answers", BillMail.sendersSaid(l, a) { _, _ -> null })
        }
        // A server that is late or busy is asked again later. It is not a reason to ask another model.
        assertNull(BillMail.said(f, Scored.Silent) { _, _ -> error("asked") }); assertNull(BillMail.sendersSaid(l, Scored.Silent) { _, _ -> error("asked") })
        val said = Scored.Of(Json.parseToJsonElement("""{"s1":{"noul":0.9},"s2":{"noul":0.1}}""").jsonObject)
        assertEquals(listOf(0.9, 0.1, null), BillMail.sendersSaid(l, said) { _, _ -> error("asked") })
    }

    /** Without a decision model a payment that arrived is no bill, and a bill that speaks of an earlier payment stays one. Only a mail about a bill or a payment takes a second word. */
    @Test fun theChatModelTellsAPaymentFromABill() = runBlocking {
        val f = BillMail.MailFacts("Halden Mobile", "We received your payment", emptyList(), "Thank you, your payment of 19.00 EUR arrived.")
        for (row in all.getValue("mailWords").jsonArray.map { it.jsonObject }) {
            val words = row.getValue("words").jsonArray.map { w -> w.jsonPrimitive.contentOrNull?.let { Word.valueOf(it.replaceFirstChar(Char::uppercase)) } }
            val asked = mutableListOf<String>()
            val odds = BillMail.said(f, Scored.Missing) { q, _ -> asked += q; words[asked.size - 1] }
            assertEquals("$row", row.str("triage"), BillMail.triage(odds).orEmpty())
            assertEquals("$row", words.size, asked.distinct().size); assertEquals("$row", BillMail.WORD, asked.first())
        }
    }

    @Test fun mailLineMatchesVectors() {
        for (e in all.getValue("mailLine").jsonArray) {
            val o = e.jsonObject
            val today = LocalDate.parse(o.str("today"))
            val mail = FolderMail(id = 7, account = "a", box = "INBOX", uid = 1, sender = "billing@stromwerk.example", subject = "Mail", at = 1,
                text = "Zahlungserinnerung\nInvoice 2026-118804\n187.40 + 2.50 = 189.90 EUR\nDue 31.12.2026", failed = o.bool("failed"), readAt = if (o.bool("read")) 1 else 0,
                paper = if (o.bool("isPaper")) FolderMail.CAMERA else "")
            val entries = buildList {
                (o["bill"] as? JsonObject)?.let { b ->
                    val info = FolderBill.Info(kind = b.str("kind"), amount = b.str("amount"), currency = b.str("currency"), due = b.str("due"), paper = b.str("paper"), paid = b.str("paid"))
                    add(FolderEntry(folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(info), quote = "", source = FolderEntry.MAIL, sourceId = mail.id, at = 1, doubt = o.str("doubt"), plan = FolderBill.write(info)))
                }
                if (o.containsKey("paidDay")) {
                    val proof = BillMail.PaidProof(how = BillMail.HOW_MAIL, day = o.str("paidDay"), mail = mail.id)
                    add(FolderEntry(folderId = 1, kind = "event", label = FolderEntry.DONE, words = "Done: Pay", quote = "", source = FolderEntry.MAIL, sourceId = mail.id, at = 2, doubt = o.str("doubt"), plan = BillMail.writePaid(proof)))
                }
            }
            assertEquals(o.str("id"), o.str("expect"), BillMail.mailLine(mail, entries, today))
        }
    }

    @Test fun shouldAskMatchesVectors() {
        for (e in all.getValue("shouldAsk").jsonArray) {
            val o = e.jsonObject
            val odds = (o["odds"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.double }
            assertEquals(o.str("id"), o.bool("expect"), BillMail.shouldAsk(odds, o.bool("hasAmount")))
        }
    }

    @Test fun forwardedFactsMatchVectors() {
        for (e in all.getValue("forwardedFacts").jsonArray) {
            val o = e.jsonObject
            val want = o.getValue("expect").jsonObject
            val mail = FolderMail(
                id = 1, account = "a", box = "INBOX", uid = 1,
                sender = o.str("sender"), senderName = o.str("senderName"),
                subject = o.str("subject"), at = 1, text = o.str("text"),
            )
            val files = o.getValue("files").jsonArray.map { it.jsonPrimitive.content }
            val facts = BillMail.mailFacts(mail, files)
            val state = BillMail.state(facts)
            val id = o.str("id")
            assertEquals(id, want.bool("forwarded"), facts.forwarded)
            assertEquals(id, want.str("sender"), facts.senderName)
            assertEquals(id, want.str("subject"), facts.subject)
            val snippetHas = want.str("snippetHas")
            if (snippetHas.isNotEmpty()) assertTrue("$id: ${facts.snippet}", snippetHas in facts.snippet)
            else if (want.bool("emptySnippet")) assertEquals(id, "", facts.snippet)
            for (ex in want.getValue("snippetExcludes").jsonArray) {
                assertFalse("$id leaked ${ex.jsonPrimitive.content}: ${facts.snippet}", ex.jsonPrimitive.content in facts.snippet)
            }
            assertEquals(id, want.bool("forwarded"), state["forwarded"]?.jsonPrimitive?.booleanOrNull ?: false)
            assertTrue("$id leaked @: $state", state.toString().none { it in "@＠﹫" })
        }
    }

    @Test fun examplesUseOriginalSenderForForwardedMails() {
        val fwdInv = FolderMail(
            id = 1, account = "a", box = "INBOX", uid = 1,
            sender = "pat@family.example", senderName = "Pat Partner",
            subject = "Fwd: Invoice R-100", at = 2, place = FolderMail.IN, byPerson = true,
            text = "Here.\n\n---------- Forwarded message ---------\nFrom: Stromwerk Beispiel <billing@stromwerk.example>\nSubject: Invoice R-100\n\nPlease pay 84.00 EUR.",
        )
        val fwdNews = FolderMail(
            id = 2, account = "a", box = "INBOX", uid = 2,
            sender = "pat@family.example", senderName = "Pat Partner",
            subject = "Fwd: Weekly digest", at = 3, place = FolderMail.OUT, byPerson = true,
            text = "FYI.\n\n---------- Forwarded message ---------\nFrom: Weekly Digest <digest@stats.example>\nSubject: Weekly digest\n\nSummary.",
        )
        val examples = BillMail.examples(listOf(fwdInv, fwdNews))
        assertEquals(
            listOf(
                BillMail.Said("Stromwerk Beispiel", "Invoice R-100", true),
                BillMail.Said("Weekly Digest", "Weekly digest", false),
            ),
            examples,
        )
    }
}
