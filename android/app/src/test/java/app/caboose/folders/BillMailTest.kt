package app.caboose.folders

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

    @Test fun mailLineMatchesVectors() {
        for (e in all.getValue("mailLine").jsonArray) {
            val o = e.jsonObject
            val today = LocalDate.parse(o.str("today"))
            val mail = FolderMail(id = 7, account = "a", box = "INBOX", uid = 1, sender = "billing@stromwerk.example", subject = "Mail", at = 1,
                text = "Zahlungserinnerung\nInvoice 2026-118804\n187.40 + 2.50 = 189.90 EUR\nDue 31.12.2026", failed = o.bool("failed"))
            val entries = buildList {
                (o["bill"] as? JsonObject)?.let { b ->
                    val info = FolderBill.Info(kind = b.str("kind"), amount = b.str("amount"), currency = b.str("currency"), due = b.str("due"))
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
}
