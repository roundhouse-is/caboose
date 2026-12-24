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
    private suspend fun mail(id: Long, s: Long, at: Long, dao: FakeFolders = this.dao) = dao.insertMail(FolderMail(id = s, folderId = id, account = "1", box = "all", uid = s, messageId = "<$s@rail.example>", sender = "rail@rail.example", senderName = "Nordbahn", subject = "Mail $s", at = at, text = "Mail $s", place = FolderMail.IN, readAt = 1, termsAt = 1, hintAt = 1))
    private suspend fun now(id: Long) = FolderAsk.terms(FolderWhole(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id), zone))
    private val unclear get() = case("anotherCodeAndOtherSpelledStationsAsk")

    @Test fun `a sure model marks the ticket, and Undo asks the person`() = runBlocking {
        val id = folder(unclear); odds = mapOf("ticket_1" to 0.05, "ticket_2" to 0.93, "none" to 0.02)
        work.read(id)
        val r = now(id)
        assertEquals(listOf("train:K-1#2", "train:X-77"), marked(r)); assertEquals(emptyList<Any>(), r.cancels)
        assertEquals("Cancelled in: Mail from Nordbahn, 1 Jan. It fits this ticket best.", TicketCancel.why(r.agreements.first { it.key == "train:K-1#2" }.mark!!))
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
        assertEquals("Ammerfeld Hbf to Nordhafen Hbf, Tue\u00A09\u00A0Feb", a.tickets[0].label)
        val before = work.cancels(id, a.mail.id, a.tickets[0])
        assertEquals(listOf("train:K-1", "train:X-77"), marked(now(id))); assertEquals(0, now(id).cancels.size)
        // A later mail that says it again without saying which asks for itself, and takes nothing back.
        dao.insertEntries(listOf(entry(unclear.all("entries").first { it.s("effect") == "cancels" }).copy(id = 50, folderId = id, sourceId = 7, at = 8_000))); mail(id, 7, 8_000)
        work.read(id)
        assertTrue("train:K-1" in marked(now(id)))
        work.undoCancels(id, before); assertEquals(listOf("train:X-77"), marked(now(id)))
    }

    @Test fun `each of two tickets says its way and day, and the person's word is told as theirs`() = runBlocking {
        val id = folder(unclear); work.read(id)
        fun trips(r: AgreementTerms.Result) = r.agreements.associate { a -> a.key to TermsView.card(a, a.kind, java.time.LocalDate.of(2027, 1, 10)).trip }
        val a = now(id).questions.single(); val all = trips(now(id))
        assertEquals("Mail from Nordbahn, 1 Jan", TicketCancel.from(a.mail))
        assertEquals("Ammerfeld Hbf to Nordhafen Hbf, Tue\u00A09\u00A0Feb", all["train:K-1"]); assertEquals("Nordhafen Hbf to Ammerfeld Hbf, Sun\u00A014\u00A0Feb", all["train:K-1#2"])
        work.cancels(id, a.mail.id, a.tickets[0])
        assertEquals("You said so for: Mail from Nordbahn, 1 Jan.", TicketCancel.why(now(id).agreements.first { it.key == "train:K-1" }.mark!!))
        // One ticket needs no such line, and a day that the title has is not said twice.
        val first = unclear.all("entries").filter { it.n("source") == 1L }.map(::entry)
        assertEquals(listOf(""), trips(AgreementTerms.of(first, emptyList(), zone)).values.toList())
        val named = AgreementTerms.Agreement("k", "train", "K-1", "", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), false, "", emptyList(), emptyList(), "Way back, Sun 14 Feb", trip = listOf("Nordhafen Hbf to Ammerfeld Hbf", "Sun\u00A014\u00A0Feb"))
        assertEquals("Nordhafen Hbf to Ammerfeld Hbf", TermsView.card(named, "train", java.time.LocalDate.of(2027, 1, 10)).trip)
    }

    @Test fun `without a model the person is asked, and none of these ends it`() = runBlocking {
        val id = folder(unclear); work.read(id)
        val a = now(id).questions.single()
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

    @Test fun `what was said comes back with a backup, about the same mails`() = runBlocking {
        val id = folder(unclear); work.read(id); val a = now(id).cancels.single(); work.cancels(id, a.mail.id, a.tickets[1])
        val d = app.caboose.data.BackupDoc(createdAt = 1_700_000_000_000, conversations = emptyList(), messages = emptyList(), memories = emptyList(), automations = emptyList(),
            servers = emptyList(), chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "",
            toolOn = emptyMap(), toolPerm = emptyMap(), folders = FolderCopy(dao.allOnce(), dao.allMails(), dao.allEntries()))
        val bytes = app.caboose.data.BackupFiles.pack(d, app.caboose.data.BackupCodec.headerOf(d, 0, 0, false, true), emptyList(), "a good passphrase")
        val there = FakeFolders(); FolderWork.replace(there, app.caboose.data.BackupFiles.open(bytes, "a good passphrase").doc.folders!!)
        val f = there.allOnce().single(); val told = FolderTold.of(f).cancels.single(); val mails = there.mailsOnce(f.id)
        assertEquals("<3@rail.example>" to "<2@rail.example>", mails.single { it.id == told.mail }.messageId to mails.single { it.id == told.ticket }.messageId)
        val r = FolderAsk.terms(FolderWhole(f, mails, there.entriesOnce(f.id), zone))
        assertEquals(listOf("train:K-1#2", "train:X-77"), marked(r)); assertEquals(0, r.cancels.size)
    }

    /** The same ticket of the same mail in two folders, read with another day in the second one. */
    @Test fun `a ticket that stands twice after two folders are joined is one card with its mark`() = runBlocking {
        suspend fun ticket(name: String, first: Long, day: String): Long {
            val id = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = first, said = Folder.NONE, kind = Folder.TRIP)); mail(id, first, 500)
            dao.updateMails(listOf(dao.mails.getValue(first).copy(uid = 1, messageId = "<booking@rail.example>")))
            mail(id, first + 1, 500); dao.updateMails(listOf(dao.mails.getValue(first + 1).copy(messageId = "", paper = FolderMail.ATTACHED, part = first, subject = "ticket.pdf", text = "Ticket K-1")))
            dao.insertEntries(listOf("""{"id": ${first + 2}, "source": ${first + 1}, "at": 1000, "kind": "train", "agreement": "K-1", "topic": "dates_term", "summary": "Valid $day", "detail": {"start": "$day", "end": "$day"}}""",
                """{"id": ${first + 3}, "source": ${first + 1}, "at": 1100, "kind": "plan", "start": "${day}T13:14", "from": "Ammerfeld Hbf", "to": "Nordhafen Hbf", "number": "ICE 9001", "booking": "K-1"}""").map { entry(Json.parseToJsonElement(it).jsonObject).copy(folderId = id) })
            return id
        }
        val keep = ticket("Trip", 10, "2027-02-09"); val other = ticket("Second trip", 20, "2027-02-19")
        mail(other, 30, 3_000); dao.insertEntries(listOf(entry(unclear.all("entries").first { it.s("effect") == "cancels" }).copy(id = 31, folderId = other, sourceId = 30)))
        val a = now(other).cancels.single(); work.cancels(other, a.mail.id, a.tickets.single())
        assertEquals(listOf("train:K-1", "train:X-77"), marked(now(other)))
        val r = now(work.join(keep, other)!!.from)
        assertEquals("one card, and it has the mark", listOf("train:K-1", "train:X-77"), r.agreements.map { it.key }); assertEquals(listOf("train:K-1", "train:X-77"), marked(r))
    }

    /** Every row of the table with a sure model, a wrong one and none, through the store as the app does it. */
    @Test fun `the word of the person holds against what comes next, with any model`() = runBlocking {
        val doc = Json.parseToJsonElement(javaClass.getResource("/ticket-cancel-table.json")!!.readText()).jsonObject
        val base = doc.all("entries").map(::entry); val mails = doc.getValue("mails").jsonObject; val table = doc.all("cases"); val bad = ArrayList<String>()
        assertEquals(61, table.size)
        for (c in table) for ((name, paper) in listOf("sure" to 2L, "wrong" to 1L, "none" to 0L)) {
            val dao = FakeFolders(); var chosen = c.n("model"); val calls = ArrayList<Long>()
            // With a booking taken out one is left, which is no journey, so the model writes the sentences on top.
            val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } }, clock = { 9_000 }, zone = zone, cancelled = { a, _ ->
                calls += a.mail.id; if (chosen == 0L) null else a.tickets.withIndex().associate { (i, t) -> "ticket_${i + 1}" to if (t.paper == chosen) 0.93 else 0.02 }
            })
            val id = dao.insert(Folder(name = "Trip", state = Folder.KEPT, createdAt = 1, said = Folder.NONE, kind = Folder.TRIP))
            suspend fun come(s: Long, rows: List<FolderEntry>) { mail(id, s, rows.first().at, dao); dao.insertEntries(rows.map { it.copy(folderId = id) }) }
            suspend fun cancel(kind: String, s: Long) = come(s, mails.getValue(kind).let { it as? JsonArray ?: listOf(it) }.mapIndexed { i, x -> entry(x.jsonObject).copy(id = s * 10 + i, quote = "q$s$i", sourceId = s, at = s * 1_000) })
            suspend fun now() = FolderAsk.terms(FolderWhole(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id), zone))
            for ((s, rows) in base.groupBy { it.sourceId }) come(s, rows)
            c.getValue("first").jsonArray.forEachIndexed { i, k -> cancel(k.jsonPrimitive.content, 3L + i) }
            work.read(id)
            when (c.s("said")) {
                "tookOut" -> work.takeOut(id, 30)
                "corrected" -> work.correct(id, dao.entriesOnce(id).single { it.id == 30L }.copy(value = "Not cancelled"))
                "undo" -> work.stands(id, "train:K-1#2")
                "answered" -> work.cancels(id, 3, now().questions.single().tickets.single { it.paper == 1L })
                "none" -> work.cancels(id, 3, null)
            }
            calls.clear(); chosen = paper
            c.s("next").takeIf { it.isNotEmpty() }?.let { cancel(it, 9) }
            work.read(id); work.read(id)
            val want = c.getValue("expect").jsonObject.let { it[name]?.jsonObject ?: it }; val r = now()
            val wanted = Triple(want.getValue("marked").jsonArray.map { it.jsonPrimitive.content }, want.getValue("asks").jsonArray.map { a -> a.jsonArray.map { it.jsonPrimitive.long } }, want.n("calls").toInt())
            val got = Triple(marked(r).filter { it.startsWith("train:K-1") }, r.questions.map { a -> listOf(a.mail.id) + a.tickets.map { it.paper } }, calls.size)
            if (got != wanted) bad += "${c.s("id")}, $name: ${c.s("why")}: expected $wanted, got $got"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `what the person says while the model is asked holds`() = runBlocking {
        val id = folder(case("theReturnTripWithoutPrintedWaysAsks")); lateinit var w: FolderWork; var seen = -1
        w = FolderWork(dao, { emptyList() }, { error("nothing is read by the model") }, clock = { 9_000 }, zone = zone, cancelled = { _, _ -> seen = now(id).questions.size; w.takeOut(id, 5); mapOf("ticket_2" to 0.95) })
        w.read(id)
        assertEquals("the page asks nothing while the model is asked", 0, seen)
        assertEquals(emptyList<String>(), marked(now(id))); assertEquals(emptyList<Any>(), now(id).cancels)

        val answered = folder(unclear)
        FolderWork(dao, { emptyList() }, { error("nothing is read by the model") }, clock = { 9_000 }, zone = zone, cancelled = { a, _ -> work.cancels(answered, a.mail.id, null); mapOf("ticket_2" to 0.95) }).read(answered)
        assertEquals("none of these was said first", listOf("train:X-77"), marked(now(answered)))
    }

    @Test fun `a chance under the limit is no choice`() {
        val a = TicketCancel.Ask(AgreementTerms.SourceRef(3, "Nordbahn", "1 Jan", "1 Jan 2027", 1), emptyList(), listOf(TicketCancel.Ticket(1, "train:K-1", "train:K-1", "A", emptyList())), true)
        assertNull(TicketCancel.pick(a, mapOf("ticket_1" to 0.84))); assertEquals(1L, TicketCancel.pick(a, mapOf("ticket_1" to 0.85))?.paper); assertNull(TicketCancel.pick(a, mapOf("none" to 0.99)))
    }
}
