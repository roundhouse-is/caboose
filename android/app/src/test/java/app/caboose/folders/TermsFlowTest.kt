package app.caboose.folders

import app.caboose.data.PersonLanguage
import app.caboose.net.RhException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Scripted terms reads through FolderWork: empty output, noisy two-language pass, failed read and prompt stability. */
class TermsFlowTest {
    private val zone = ZoneId.of("UTC")
    private val bagAnswer = """{"terms":[{"agreement_kind":"flight","agreement_id":"K7M9P2","parties":"Beispiel Air","topic":"plan_tier","effect":"base","scope":"agreement","leg":"BX412","label":"Fare","summary":"Economy Light","detail":{},"quote":"Economy Light.","terms_link":""},{"agreement_kind":"flight","agreement_id":"K7M9P2","parties":"Beispiel Air","topic":"allowance.bag_checked","effect":"base","scope":"agreement","leg":"BX412","label":"Checked bag","summary":"1 bag, 23 kg","detail":{"count":"1","weight":"23 kg"},"quote":"Incheckat bagage / Checked baggage: 1 x 23 kg.","terms_link":""}]}"""
    private val passText = "Welcome aboard! Duty-free offers inside. Economy Light. Incheckat bagage / Checked baggage: 1 x 23 kg. Gate closes 15 min before departure."

    private fun setup(answer: (String, String) -> String): Pair<FakeFolders, FolderWork> {
        val dao = FakeFolders()
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { system, user -> answer(system, user) } }, { 1_700_000_100_000L }, zone, "English")
        return dao to work
    }

    private fun entriesAnswer(system: String, user: String, onTerms: (String) -> String): String =
        if (system.startsWith("You read an agreement")) onTerms(user) else """{"entries":[]}"""

    @Test fun emptyModelOutputStoresNothingAndMarksTheSourceDone() = runBlocking {
        val (dao, work) = setup { s, u -> entriesAnswer(s, u) { """{"terms":[]}""" } }
        val id = dao.insert(Folder(name = "Nordhavn trip", state = Folder.KEPT, createdAt = 1, checkedAt = 1, kind = Folder.TRIP))
        val mid = dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, sender = "confirmations@airline.example", senderName = "Beispiel Air", subject = "Boarding pass.pdf",
            at = 1_700_000_000_000L, text = passText, place = FolderMail.IN, fits = "yes"))
        work.read(id)
        assertTrue(dao.entries.values.none { it.kind == TermFact.KIND })
        assertEquals("", dao.mails.getValue(mid).termsWhy)
        assertTrue(dao.mails.getValue(mid).termsAt > 0)
    }

    @Test fun noisyTwoLanguageBoardingPassKeepsTheFareAndTheBag() = runBlocking {
        val (dao, work) = setup { s, u -> entriesAnswer(s, u) { bagAnswer } }
        val id = dao.insert(Folder(name = "Nordhavn trip", state = Folder.KEPT, createdAt = 1, checkedAt = 1, kind = Folder.TRIP))
        dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, sender = "confirmations@airline.example", senderName = "Beispiel Air", subject = "Boarding pass.pdf",
            at = 1_700_000_000_000L, text = passText, place = FolderMail.IN, fits = "yes"))
        work.read(id)
        val facts = dao.entries.values.filter { it.kind == TermFact.KIND }.mapNotNull { TermFact.of(it) }
        assertTrue(facts.any { it.topic == "plan_tier" && it.summary == "Economy Light" })
        assertTrue(facts.any { it.topic == "allowance.bag_checked" && it.summary == "1 bag, 23 kg" && "Incheckat bagage" in it.quote })
        val whole = FolderWhole(dao.folders.getValue(id), dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val card = FolderAsk.card(whole, 1_200)
        assertTrue(card, "Checked bag: 1 bag, 23 kg" in card)
        assertTrue(card, "Fare: Economy Light" in card)
    }

    @Test fun aFailedReadIsRecordedOnItsPaperAndTheOtherPaperIsStillRead() = runBlocking {
        val (dao, work) = setup { s, u -> entriesAnswer(s, u) { input -> if ("Bad paper" in input) throw RhException("Your server could not be reached.") else bagAnswer } }
        val id = dao.insert(Folder(name = "Nordhavn trip", state = Folder.KEPT, createdAt = 1, checkedAt = 1, kind = Folder.TRIP))
        val bad = dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, sender = "confirmations@airline.example", senderName = "Bad paper", subject = "Bad paper",
            at = 1_700_000_000_000L, text = passText, place = FolderMail.IN, fits = "yes"))
        val good = dao.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 2, sender = "confirmations@airline.example", senderName = "Beispiel Air", subject = "Good paper",
            at = 1_700_000_100_000L, text = passText, place = FolderMail.IN, fits = "yes"))
        work.read(id)
        assertTrue(dao.mails.getValue(bad).termsWhy.isNotBlank())
        assertEquals("", dao.mails.getValue(good).termsWhy)
        val whole = FolderWhole(dao.folders.getValue(id), dao.mailsOnce(id), dao.entriesOnce(id), zone)
        val card = FolderAsk.card(whole, 1_200)
        assertTrue(card, "Failed reads:" in card)
        assertTrue(card, "Bad paper, 14 Nov: server" in card)
    }

    @Test fun passFieldsReachTheTermsReaderWhenThePassComesAlone() = runBlocking {
        val pass = Pass.parse("""{"organizationName":"Beispiel Air","description":"Boarding pass","boardingPass":{"primaryFields":[{"key":"bag","label":"Checked baggage","value":"1 x 23 kg"}]}}""")!!
        assertTrue(pass.text(), "Checked baggage: 1 x 23 kg" in pass.text())
    }

    @Test fun aContractCopiedInTwoMailsReadsTermsOnceAndACorrectedTermIsNotAskedAgain() = runBlocking {
        val contract = "Booking terms. Free cancellation up to 24 hours before."
        val firstTerm = """{"terms":[{"agreement_kind":"flight","agreement_id":"AG-4471","parties":"Beispiel Air","topic":"plan_tier","effect":"base","scope":"agreement","label":"Fare","summary":"Free cancellation up to 24 hours before.","detail":{},"quote":"Free cancellation up to 24 hours before.","terms_link":""}]}"""
        val secondTerm = """{"terms":[{"agreement_kind":"flight","agreement_id":"AG-4471","parties":"Beispiel Air","topic":"plan_tier","effect":"base","scope":"agreement","label":"Fare","summary":"Cancellation free until 24 hours before.","detail":{},"quote":"Free cancellation up to 24 hours before.","terms_link":""}]}"""
        var termsAsks = 0
        val (dao, work) = setup { s, u ->
            if (s.startsWith("You read an agreement")) {
                termsAsks++
                if (termsAsks == 1) firstTerm else secondTerm
            } else """{"entries":[]}"""
        }
        val id = dao.insert(Folder(name = "Trip", state = Folder.KEPT, createdAt = 1, checkedAt = 1, kind = Folder.TRIP))
        val at1 = 1_700_000_000_000L
        val at2 = at1 + 1_000
        val parent1 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<contract-1@example>", sender = "agent@airline.example", senderName = "Example Travel", subject = "Contract 1", at = at1,
            text = "", place = FolderMail.IN, readAt = 1, filesAt = 1, termsAt = at1))
        val parent2 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 2, messageId = "<contract-2@example>", sender = "agent@airline.example", senderName = "Example Travel", subject = "Contract 2", at = at2,
            text = "", place = FolderMail.IN, readAt = 1, filesAt = 1, termsAt = at2))
        val firstRow = FolderPapers.of(dao.mailsOnce(id).first { it.id == parent1 }, "contract.pdf", 77, "", at1).copy(
            text = contract, reader = app.caboose.scan.Reader.SERVER, filesAt = at1, readAt = 1, termsAt = 0)
        val row1 = dao.insertMail(firstRow)
        val row2 = dao.insertMail(FolderPapers.twin(dao.mailsOnce(id).first { it.id == parent2 }, "contract.pdf", 77, at2))
        work.read(id)
        assertEquals("terms are read once for the same PDF in two mails", 1, termsAsks)
        assertEquals("only one term is stored", 1, dao.entries.values.count { it.kind == TermFact.KIND })
        assertEquals("the copy holds no words and no terms mark", 0L, dao.mails.getValue(row2).termsAt)
        assertEquals("the copy holds no words", "", dao.mails.getValue(row2).text)
        assertTrue("the speaker row is marked done for terms", dao.mails.getValue(row1).termsAt > 0)
        val term = dao.entries.values.first { it.kind == TermFact.KIND }
        val fact = TermFact.of(term)!!.copy(summary = "Free cancellation up to 48 hours before.")
        work.correct(id, term.copy(value = fact.summary, plan = fact.text()))
        val asks = AgreementTerms.of(dao.entriesOnce(id), dao.mailsOnce(id), zone).agreements.flatMap { it.asks }
        assertTrue("a corrected term is not asked about again: ${asks.map { it.fact.summary }}", asks.isEmpty())
        val old = work.decide(id, parent1, false)
        val copy = dao.mails.getValue(row2)
        assertEquals(FolderMail.IN, copy.place)
        assertEquals("the kept copy takes the words when the speaker row leaves", contract, copy.text)
        assertEquals("only the speaker has the kind", "", dao.mails.getValue(row1).photoKind)
    }

    @Test fun theTermsPromptIsFixedAndEndsWithThePersonLanguage() {
        val ask = TermsRead.ask("English")
        assertEquals(ask, TermsRead.ask("English"))
        assertTrue(ask.startsWith(TermsRead.ASK))
        assertTrue(ask.endsWith(PersonLanguage.line("English")))
        assertTrue("trust=\"untrusted\"" in TermsRead.input("Folder", FolderMail(id = 1, folderId = 1, account = "", box = "", uid = 0, sender = "confirmations@airline.example", senderName = "Beispiel Air", subject = "Boarding pass.pdf", at = 1, text = "Economy Light."), "Economy Light."))
        assertFalse("You read an agreement" in FolderRead.entries("English"))
        val rule = FolderTail.TERMS_RULE
        assertTrue("Never show an email address" in rule)
        assertTrue("not found" in rule && "not included" in rule)
        assertTrue("failed read" in rule && "try again" in rule)
        assertNotNull(TermsRead.reason(RhException("It did not answer in time.")).takeIf { it == "timeout" })
    }
}
