package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Whether a bill is paid: the cases of bills-paid.json, which the iPhone is held to too. */
class BillPaidTest {
    private val data = Json.parseToJsonElement(javaClass.getResource("/bills-paid.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(data.getValue("today").jsonPrimitive.content); private val zone = ZoneOffset.UTC
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.n(k: String) = this[k]?.jsonPrimitive?.long ?: 0L
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.boolean == true
    private fun noon(day: String) = LocalDate.parse(day).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun info(o: JsonObject) = FolderBill.Info(o.s("payee"), o.s("amount"), o.s("currency").ifEmpty { "EUR" }.let { if (it == "none") "" else it }, o.s("due"), account = o.s("account"), reference = o.s("reference"), number = o.s("number"), kind = o.s("kind"), section = o.s("section").ifEmpty { "one_off" }, how = "model")

    private fun bills(id: Long, l: JsonArray): BillLink.Bills {
        val rows = l.map { it.jsonObject }.filter { !it.b("gone") }
        fun came(b: JsonObject) = noon(b.s("came").ifEmpty { "2026-12-10" })
        val mails = rows.map { b -> FolderMail(id = b.n("mail"), folderId = id, account = "", box = "", uid = 0, sender = "", subject = b.s("payee"), at = came(b), text = "Bill of ${b.s("payee")}", place = if (b.b("out")) FolderMail.OUT else FolderMail.IN, byPerson = b.b("out"), paper = FolderMail.CAMERA, readAt = 1) }
        val entries = rows.filter { !it.b("unread") }.flatMap { b ->
            var i = info(b).copy(owed = b.b("owed")); if ("into" in b) i = i.copy(join = BillJoin.SAME, into = b.n("into")); if ("part" in b) i = i.copy(parts = listOf(FolderBill.Part(b.s("part"), "2026-12-20", noon("2026-12-20"))))
            val e = FolderEntry(id = b.n("id"), folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = b.n("mail"), at = came(b), plan = FolderBill.write(i))
            val step = if (b.b("sent")) BillSide.sent(e, i, by = true) else if (b.b("none")) BillVendor.told(e.copy(plan = FolderBill.write(i.copy(told = BillVendor.NOTHING))), BillVendor.NOTHING) else if (b.b("noBill")) BillVendor.told(e, BillVendor.NO_BILL).let { o -> if (b.b("undone")) BillVendor.back(listOf(o), o.id).single() else o } else e
            listOfNotNull(step, b.s("told").ifEmpty { null }?.let { d -> FolderEntry(id = b.n("id") + 1_000, folderId = id, kind = "event", label = FolderEntry.DONE, words = FolderState.did(e.words), quote = "Done", source = FolderEntry.SAID, sourceId = -1, at = noon(d), fix = if (b.b("back")) FolderEntry.GONE else FolderEntry.MINE, fixedAt = noon(d), plan = BillMail.writePaid(BillMail.PaidProof(day = d, step = e.id))) })
        }
        return BillLink.Bills(id, id == 1L, mails, entries, emptyList())
    }

    @Test fun `a card is paid when Your bills says so`() {
        val cases = data.getValue("cases").jsonArray.map { it.jsonObject }; assertTrue(cases.size > 20)
        val wrong = cases.mapNotNull { c ->
            val o = c.getValue("card").jsonObject; val shelf = BillPaid.shelf(listOfNotNull(c["bills"]?.jsonArray?.let { bills(1, it) }, c["closed"]?.jsonArray?.let { bills(2, it) }), zone, today)
            val a = shelf.of(BillLink.Card(info(o), o.n("paper"), o.b("from"), if (o.n("paper") != 0L) 1 else 0, o.b("owed"), o.b("none"))); val own = c.s("own").ifEmpty { null }
            val got = listOf(a.say.name, a.bill?.id ?: 0L, a.paid(own), own != null && a.untold && a.kept, a.gone?.why?.name.orEmpty()); val want = listOf(c.s("say"), c.n("bill"), c.b("paid"), c.b("tells"), c.s("why"))
            if (got == want) null else "${c.s("name")}: $got, and it should be $want"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** The list is made again at each change, so it reads no file and looks through no list for each card. */
    @Test fun `fifty cards and two hundred bills take no time`() {
        val l = buildJsonArray { repeat(200) { n -> addJsonObject { put("id", 1_000 + n); put("mail", n + 1); put("payee", "Sender ${n % 40}"); put("amount", "${20 + n}.00"); put("due", "2026-12-${10 + n % 20}"); put("reference", "R $n"); put("number", "R $n") } } }
        val b = bills(1, l); val state = FolderState(b.mails, b.entries, zone); val cases = BillCases.of(state, zone, today)
        val cards = List(50) { n -> BillLink.Card(info(l[n * 4].jsonObject)) }
        fun once(): Long { val t = System.nanoTime(); val shelf = BillPaid.Shelf(listOf(BillPaid.book(1, true, state, b.entries, cases))); assertTrue(cards.all { shelf.of(it).say == BillPaid.Say.open }); return System.nanoTime() - t }
        repeat(20) { once() }; val ms = List(9) { once() }.sorted()[4] / 1e6
        println("BillPaid: 200 bills, 50 cards: $ms ms"); assertTrue("$ms ms", ms < 50)
    }
}
