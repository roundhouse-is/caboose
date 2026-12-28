package app.caboose.folders

import app.caboose.calendar.MomentCard
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** What a boarding pass alone gives the card of a flight, by flight-card.json, which the iPhone app reads too. */
class FlightCardTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/flight-card.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.s("zone"))
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.l(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    /** The folder as the reading of the pass leaves it. */
    private fun state(c: JsonObject): FolderState {
        val at = LocalDateTime.parse(c.s("at")).atZone(zone).toInstant().toEpochMilli()
        val m = FolderPapers.added(1, FolderMail.SHARED, "pass.pdf", at, c.s("text")).copy(id = 1, readAt = 1, file = 7, codes = BoardingCode.keep("", c.all("codes")).orEmpty())
        val read = FolderRead.parsed(c["answer"].toString(), listOf(FolderRead.Piece(m, m.text)), zone)!!
        fun terms(o: JsonObject, id: Long) = o.all("terms").map { t -> FolderEntry(folderId = 1, source = FolderEntry.MAIL, sourceId = id, kind = TermFact.KIND, words = t, value = t, quote = t, at = at,
            plan = TermFact(agreement_kind = "flight", agreement_id = "K7PXQ2", topic = "bring", summary = t, quote = t).text()) }
        // The mail of the booking beside the pass.
        val mail = c["mail"]?.jsonObject?.let { o -> FolderMail(id = 2, folderId = 1, account = "1", box = "all", uid = 2, sender = "tickets@nordvind.example", subject = "Your booking", at = if (o["later"] != null) at + 3_600_000 else at - 86_400_000, text = o.s("text"), place = FolderMail.IN, readAt = 1) to o }
        val told = mail?.let { (n, o) -> FolderRead.parsed(o["answer"].toString(), listOf(FolderRead.Piece(n, n.text)), zone)!! + terms(o, 2) }.orEmpty()
        val mails = listOfNotNull(mail?.first, m)
        val all = (told + BoardingCode.join(m, read, told, zone) + terms(c, 1)).mapIndexed { i, e -> e.copy(id = i + 1L) }
        val held = FolderState.settle(all, mails, zone); val fix = c.s("fix")
        // What the person writes on the sheet of the booking.
        return FolderState(mails, if (fix.isEmpty()) held else held.map { e -> if (e.kind != Leg.KIND) e else e.copy(value = fix, plan = PlanTime.of(Leg.of(e)!!, e.value, fix, m, zone).text, was = e.value, fix = FolderEntry.MINE, fixedAt = at + 1) }, zone)
    }

    /** What stays when the person writes another day or time. */
    @Test fun aChangedTimeKeepsWhatStillHolds() {
        val wrong = doc.l("retimed").mapNotNull { c ->
            val m = FolderPapers.added(1, FolderMail.SHARED, "pass.pdf", LocalDateTime.parse("2026-12-27T12:00").atZone(zone).toInstant().toEpochMilli(), c.s("text"))
            val l = PlanTime.of(Leg(c.s("type"), "NV 0731", boards = c.s("boards"), closes = c.s("closes"), end = c.s("end"), from = Spot("Trondheim", "TRD", zone = "Europe/Oslo"), to = Spot("Porto", "OPO", zone = "Europe/Lisbon")), c.s("was"), c.s("now"), m, zone)
            val want = c["expect"]!!.jsonObject; val got = mapOf("boards" to l.boards, "closes" to l.closes, "end" to l.end)
            if (got.all { (k, v) -> want.s(k) == v }) null else "${c.s("id")}: $got"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** A row of labels over a row of times: what the reading leaves without the code of the pass, with it, and when the code is found later. */
    @Test fun aTableIsReadByItsColumns() {
        val wrong = doc.l("tables").flatMap { c ->
            val m = FolderPapers.added(1, FolderMail.SHARED, "pass.pdf", LocalDateTime.parse(c.s("at")).atZone(zone).toInstant().toEpochMilli(), c.s("text")).copy(id = 1, readAt = 1, file = 7)
            val pass = m.copy(codes = BoardingCode.keep("", c.all("codes")).orEmpty())
            val read = FolderRead.parsed(c["answer"].toString(), listOf(FolderRead.Piece(m, m.text)), zone)!!
            mapOf("plain" to read, "coded" to BoardingCode.join(pass, read, emptyList(), zone), "later" to BoardingCode.known(listOf(pass), read, zone)).filter { read.isNotEmpty() || it.key == "coded" }.mapNotNull { (k, l) ->
                val e = l.single(); val leg = Leg.of(e)!!; val want = (c[k] ?: c["coded"])!!.jsonObject
                val got = mapOf("value" to e.value, "doubt" to e.doubt, "boards" to leg.boards, "end" to leg.end, "gate" to leg.from.gate, "seat" to leg.people.joinToString { it.seat },
                    "check" to if (k == "plain") "" else BoardingCode.differs(pass, leg.number, FolderCheck.date(e.value)!!, zone))
                if (got.all { (x, v) -> want.s(x) == v }) null else "${c.s("id")} $k: ${got.filter { (x, v) -> want.s(x) != v }}"
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** What a pass says of itself, whatever a model took it for: without the code, with it, found later, and when nothing but the code was read. */
    @Test fun nothingWrongIsShownAsSure() {
        val wrong = doc.l("layouts").flatMap { c ->
            val m = FolderPapers.added(1, FolderMail.SHARED, "pass.pdf", LocalDateTime.parse(c.s("at")).atZone(zone).toInstant().toEpochMilli(), c.s("text")).copy(id = 1, readAt = 1, file = 7)
            val pass = m.copy(codes = BoardingCode.keep("", c.all("codes")).orEmpty()); val truth = c["truth"]!!.jsonObject
            val read = FolderRead.parsed(c["answer"].toString(), listOf(FolderRead.Piece(m, m.text)), zone)!!
            mapOf("plain" to read, "coded" to BoardingCode.join(pass, read, emptyList(), zone), "later" to BoardingCode.known(listOf(pass), read, zone), "alone" to BoardingCode.join(pass, emptyList(), emptyList(), zone)).mapNotNull { (k, l) ->
                val e = l.firstOrNull() ?: return@mapNotNull null; val leg = Leg.of(e)!!
                val got = mapOf("leaves" to e.value.drop(11), "boards" to leg.boards, "closes" to leg.closes, "lands" to leg.end.substringAfter('T'), "gate" to leg.from.gate, "seat" to leg.people.joinToString { it.seat })
                val bad = got.filter { (x, v) -> v.isNotEmpty() && v != truth.s(x) }
                val says = (listOf(if (e.doubt.isEmpty()) "sure" else "asks") + got.filterValues { it.isNotEmpty() }.keys.sorted()).joinToString(" ")
                if (bad.isNotEmpty() && e.doubt.isEmpty() || says != c["expect"]!!.jsonObject.s(k)) "${c.s("id")} $k: $says $bad" else null
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun thePassGivesTheCard() {
        val wrong = doc.l("cases").mapNotNull { c -> runCatching { one(c) }.exceptionOrNull()?.let { "${c.s("id")}: ${it.message}" } }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun onlyWhatThePersonBringsOrDoes() {
        for (c in doc.l("bring")) assertEquals(c.s("left"), BringSame.task(c.s("line")))
    }

    private fun one(c: JsonObject) {
        val s = state(c); val now = LocalDateTime.parse(c.s("now")).atZone(zone); val terms = AgreementTerms.of(s.given, s.mails, zone)
        val card = FolderTrip.of(s, zone, 1)?.let { MomentCard.of(it, terms, now.toInstant(), now.toLocalDate()) }
        if ("none" in c["expect"]!!.jsonObject) return assertTrue("a card of ${card?.day}", card == null && Ahead.of(s, zone).none { it.card.past > now.toInstant() })
        assertNotNull("no card of ${s.given.map { "${it.kind} ${it.value} doubt=${it.doubt} gone=${it.gone}" }}, plans ${s.plans.size}, stops ${FolderTrip.of(s, zone, 1)?.stops?.map { it.day }}", card); val want = c["expect"]!!.jsonObject; val leg = Leg.of(s.given.first { it.id == card!!.entryId })!!
        val has = mapOf("day" to "${card!!.day}", "clock" to card.clock, "title" to card.title, "zoneId" to card.zoneId, "gateLine" to card.gateLine, "map" to card.map, "booking" to card.booking, "doubtful" to "${card.doubtful}", "boarding" to "${card.boarding}", "check" to card.check, "both" to card.both,
            "due" to "${Leave.due(card, zone)?.atZone(zone)?.toLocalDateTime()}")
        for ((k, v) in has) if (k in want) assertEquals(k, want.s(k), v)
        assertEquals("seats", want.all("seats"), if ("seats" in want) leg.people.map { "${it.name} ${it.seat}".trim() } else emptyList<String>())
        if ("people" in want) assertEquals("people", want.all("people"), card.people)
        // The card of the day comes, and so does the notice of the evening before.
        val day = LocalDate.parse(want.s("day").ifEmpty { c.s("now").take(10) }); val ahead = Ahead.of(s, zone)
        val say = Ahead.eveningOf(ahead, day, zone); assertNotNull("no notice for the day", say)
        // The notice is of the departure, and knows its name of the time when only boarding was known.
        val bell = ahead.first { it.card.role == "departure" }
        if ("notice" in want) assertEquals("notice", want.s("notice"), bell.card.clock)
        if ("noticeDue" in want) assertEquals("noticeDue", want.s("noticeDue"), "${Leave.due(bell.card, zone)?.atZone(zone)?.toLocalDateTime()}")
        if ("was" in want) {
            assertEquals("was", want.s("was"), bell.card.boards?.atZone(zone)?.toLocalDateTime()?.toString().orEmpty())
            val alone = Ahead.of(state(JsonObject(c - "mail" - "fix")), zone).single()
            assertEquals("no second notice", setOf(alone.key, bell.key), Ahead.carried(ahead, setOf(alone.key)))
        }
        if ("evening" in want) assertEquals("evening", want.s("evening"), "${say!!.title}\n${say.text}")
        if ("head" in want) assertEquals("the one title of an iPhone", want.s("head"), say!!.head)
        if ("bring" in want) assertEquals("bring", want.all("bring"), card.bring)
        assertNotNull("not on the list of the day", ahead.firstOrNull { it.card.day == day && now.toInstant() < it.card.past })
    }
}
