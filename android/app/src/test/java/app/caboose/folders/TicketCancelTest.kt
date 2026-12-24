package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Which ticket a mail cancels: the shared cases of ticket-cancels.json, which the iPhone app runs too, and the way through the store. */
class TicketCancelTest {
    private val zone = ZoneId.of("UTC")
    private val cases = Json.parseToJsonElement(javaClass.getResource("/ticket-cancels.json")!!.readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String) = this[k]?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject.all(k: String) = this[k]?.jsonArray?.map { it.jsonObject }.orEmpty()
    private fun JsonObject.keys() = this["cancelledKeys"]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun case(id: String) = cases.single { it.s("id") == id }

    private fun entry(e: JsonObject): FolderEntry {
        val plan = if (e.s("kind") == "plan") Leg(type = Leg.TRAIN, number = e.s("number"), booking = e.s("booking"), from = Spot(e.s("from")), to = Spot(e.s("to")), cancelled = e["cancelled"]?.jsonPrimitive?.booleanOrNull == true).text
        else TermFact(agreement_kind = e.s("kind"), agreement_id = e.s("agreement"), topic = e.s("topic"), effect = e.s("effect").ifEmpty { TermFact.BASE }, scope = e.s("scope").ifEmpty { TermFact.AGREEMENT }, leg = e.s("leg"),
            label = e.s("topic"), summary = e.s("summary"), detail = (e["detail"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty(), quote = e.s("summary")).text()
        return FolderEntry(id = e.n("id"), folderId = 1, kind = if (e.s("kind") == "plan") Leg.KIND else TermFact.KIND, words = "Train", value = e.s("start").ifEmpty { e.s("summary") }, quote = "q${e.n("id")}",
            sourceId = e.n("source"), at = e.n("at"), fix = e.s("fix"), plan = plan)
    }
    private fun told(c: JsonObject) = c.all("told").map { CancelTold(it.n("mail"), it.n("ticket"), it.s("order"), it["not"]?.jsonPrimitive?.booleanOrNull == true, it.s("by").ifEmpty { CancelTold.YOU }) }
    private fun marked(r: AgreementTerms.Result) = r.agreements.filter { it.cancelled }.map { it.key }
    private fun asks(r: AgreementTerms.Result) = r.cancels.map { a -> a.mail.id to a.tickets.map { it.paper } }

    @Test fun `the shared cases mark the right tickets and ask about the rest`() {
        val bad = cases.mapNotNull { c ->
            val r = AgreementTerms.of(c.all("entries").map(::entry), emptyList(), zone, told(c))
            val want = c.keys() to c.all("asks").map { a -> a.n("mail") to a["tickets"]!!.jsonArray.map { it.jsonPrimitive.long } }
            val got = marked(r) to asks(r)
            if (got == want) null else "${c.s("id")}: ${c.s("why")}: expected $want, got $got"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `every marked ticket says which mail cancels it`() {
        for (c in cases) for (a in AgreementTerms.of(c.all("entries").map(::entry), emptyList(), zone, told(c)).agreements) assertEquals(c.s("id"), a.cancelled, a.mark != null)
        val r = AgreementTerms.of(case("theReturnTripWithItsDayMarksThatTicket").all("entries").map(::entry), emptyList(), zone)
        assertEquals("Cancelled in: Paper, 1 Jan. Same booking code and day.", TicketCancel.why(r.agreements.single { it.cancelled }.mark!!))
    }

    private val dao = FakeFolders()
    private var asked = ArrayList<TicketCancel.Ask>()
    private var odds: Map<String, Double>? = null
    private val work = FolderWork(dao, { emptyList() }, { error("nothing is read by the model") }, clock = { 9_000 }, zone = zone, cancelled = { a, _ -> asked += a; odds })
    /** The folder of [c] with its mails read, so only the question about the ticket is left to do. */
    private suspend fun folder(c: JsonObject): Long {
        val id = dao.insert(Folder(name = "Trip", state = Folder.KEPT, createdAt = 1, said = Folder.NONE, kind = Folder.TRIP))
        val e = c.all("entries").map(::entry)
        for (s in e.map { it.sourceId }.distinct()) mail(id, s, e.first { it.sourceId == s }.at)
        dao.insertEntries(e.map { it.copy(folderId = id) })
        return id
    }
    private suspend fun mail(id: Long, s: Long, at: Long) = dao.insertMail(FolderMail(id = s, folderId = id, account = "1", box = "all", uid = s, messageId = "<$s@rail.example>", sender = "rail@rail.example", senderName = "Nordbahn", subject = "Mail $s", at = at, text = "Mail $s", place = FolderMail.IN, readAt = 1, termsAt = 1, hintAt = 1))
    private suspend fun now(id: Long) = FolderAsk.terms(FolderWhole(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id), zone))
    private val unclear get() = case("anotherCodeAndOtherSpelledStationsAsk")

    @Test fun `a sure model marks the ticket, and Undo asks the person`() = runBlocking {
        val id = folder(unclear); odds = mapOf("ticket_1" to 0.05, "ticket_2" to 0.93, "none" to 0.02)
        work.read(id)
        val r = now(id)
        assertEquals(listOf("train:K-1#2", "train:X-77"), marked(r)); assertEquals(emptyList<Any>(), r.cancels)
        assertEquals("Cancelled in: Nordbahn, 1 Jan. It fits this ticket best.", TicketCancel.why(r.agreements.first { it.key == "train:K-1#2" }.mark!!))
        assertTrue("the model gets what the folder knows: ${asked.single().tickets.map { it.facts }}", asked.single().tickets[1].facts.any { "ICE 9002" in it && "Nordhafen Hbf to Ammerfeld Hbf" in it } && asked.single().tickets[1].facts.first() == "booking code K-1")
        val old = work.stands(id, "train:K-1#2")
        assertEquals(listOf("train:X-77"), marked(now(id))); assertEquals(listOf(1L, 2L), asks(now(id)).single().second)
        work.read(id); assertEquals("the model is not asked again", 1, asked.size); assertEquals(1, now(id).cancels.size)
        work.undoCancels(id, old); assertEquals(listOf("train:K-1#2", "train:X-77"), marked(now(id)))
    }

    @Test fun `an unsure model asks once, and the answer stays`() = runBlocking {
        val id = folder(unclear); odds = mapOf("ticket_1" to 0.5, "ticket_2" to 0.45, "none" to 0.05)
        work.read(id); work.read(id)
        assertEquals(1, asked.size)
        val a = now(id).cancels.single()
        assertEquals("Ammerfeld Hbf to Nordhafen Hbf, Tue 9 Feb, K-1", a.tickets[0].label)
        val before = work.cancels(id, a.mail.id, a.tickets[0])
        assertEquals(listOf("train:K-1", "train:X-77"), marked(now(id))); assertEquals(0, now(id).cancels.size)
        // A later mail that says it again without saying which asks for itself, and takes nothing back.
        dao.insertEntries(listOf(entry(unclear.all("entries").first { it.s("effect") == "cancels" }).copy(id = 50, folderId = id, sourceId = 7, at = 8_000))); mail(id, 7, 8_000)
        work.read(id)
        assertTrue("train:K-1" in marked(now(id)))
        work.undoCancels(id, before); assertEquals(listOf("train:X-77"), marked(now(id)))
    }

    @Test fun `without a model the person is asked, and none of these ends it`() = runBlocking {
        val id = folder(unclear); work.read(id)
        val a = now(id).cancels.single(); assertTrue(a.fresh)
        work.cancels(id, a.mail.id, null); work.read(id)
        assertEquals(listOf("train:X-77"), marked(now(id))); assertEquals(0, now(id).cancels.size); assertEquals(1, asked.size)
    }

    @Test fun `Undo on a clear mark holds against a later mail`() = runBlocking {
        val id = folder(case("theReturnTripWithItsDayMarksThatTicket")); work.read(id)
        assertEquals(listOf("train:K-4#2"), marked(now(id))); assertEquals("a clear mail is no question", 0, asked.size)
        work.stands(id, "train:K-4#2"); assertEquals(emptyList<String>(), marked(now(id)))
        val again = case("theReturnTripWithItsDayMarksThatTicket").all("entries").map(::entry).last()
        mail(id, 7, 8_000); dao.insertEntries(listOf(again.copy(id = 50, folderId = id, sourceId = 7, at = 8_000)))
        work.read(id)
        assertEquals(emptyList<String>(), marked(now(id))); assertEquals(7L to listOf(2L), asks(now(id)).single())
    }

    @Test fun `what was said goes along to another folder`() = runBlocking {
        val id = folder(unclear); work.read(id); val a = now(id).cancels.single(); work.cancels(id, a.mail.id, a.tickets[1])
        val r = work.moveNew(id, listOf(1, 2, 3), name = "Another trip")!!
        assertEquals(listOf("train:K-1#2", "train:X-77"), marked(now(r.to))); assertEquals(0, now(r.to).cancels.size)
        val into = work.join(dao.insert(Folder(name = "Third trip", state = Folder.KEPT, createdAt = 1, kind = Folder.TRIP)), r.to)!!
        assertEquals(listOf("train:K-1#2", "train:X-77"), marked(now(into.from))); assertEquals(0, now(into.from).cancels.size)
    }

    @Test fun `a chance under the limit is no choice`() {
        val a = TicketCancel.Ask(AgreementTerms.SourceRef(3, "Nordbahn", "1 Jan", "1 Jan 2027", 1), emptyList(), listOf(TicketCancel.Ticket(1, "train:K-1", "train:K-1", "A", emptyList())), true)
        assertNull(TicketCancel.pick(a, mapOf("ticket_1" to 0.84))); assertEquals(1L, TicketCancel.pick(a, mapOf("ticket_1" to 0.85))?.paper); assertNull(TicketCancel.pick(a, mapOf("none" to 0.99)))
    }
}
