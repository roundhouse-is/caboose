package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Your bills, one case per bill: the rows, their states and To pay next, as the cases of bills.json say. The iPhone reads the same cases. */
class BillCasesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    @Test fun `each bill is one case with its row, state and lamp`() = all.getValue("cases").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today"))
        val cases = o.getValue("bills").jsonArray.map { b -> b.jsonObject.let { x ->
            BillCases.case(x.getValue("id").jsonPrimitive.long, FolderBill.Info(x.str("payee"), x.str("amount"), x.str("currency"), x.str("due"), x["counted"]?.jsonPrimitive?.boolean ?: false,
                paper = x.str("paper"), paid = x.str("paidDay")),
                x.str("paid").ifEmpty { null }?.let(LocalDate::parse), today)
        } }
        val rows = BillCases.order(cases).map { k -> buildJsonObject {
            put("id", k.id); put("name", k.name); put("amount", k.amount); put("payBy", k.payBy); put("state", k.state); put("lamp", k.lamp.word); put("spoken", k.spoken)
        } }
        assertEquals(o.str("id"), o.getValue("rows"), JsonArray(rows))
        assertEquals(o.str("id"), o.getValue("next").jsonArray.map { it.jsonPrimitive.long }, BillCases.next(cases, 3).map { it.id })
    }

    @Test fun `a bill never takes the place of another`() {
        fun paper(id: Long, at: Long) = FolderMail(id = id, folderId = 1, account = "", box = "", uid = 0, sender = "", subject = "Scan", at = at, text = "Bill", place = FolderMail.IN, paper = FolderMail.CAMERA, readAt = at)
        fun bill(id: Long, paper: Long, at: Long, payee: String, amount: String, due: String) = FolderEntry(id = id, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person",
            words = FolderBill.pay(FolderBill.Info(payee, amount, "EUR")), due = due, quote = "Bill", source = FolderEntry.MAIL, sourceId = paper, at = at,
            plan = Json.encodeToString(FolderBill.Info.serializer(), FolderBill.Info(payee, amount, "EUR", due)))
        val first = bill(1, 1, 1_000, "Stromwerk Beispiel", "84.00", "2026-12-21"); val second = bill(2, 2, 5_000, "Funkwelle Mobil", "44.99", "2026-12-28")
        val done = FolderEntry(id = 3, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(second.words), quote = "Done", source = FolderEntry.SAID, sourceId = -6_000, at = 6_000, fix = FolderEntry.MINE, fixedAt = 6_000)
        val zone = java.time.ZoneOffset.UTC; val today = LocalDate.parse("2026-12-19")
        val papers = listOf(paper(1, 1_000), paper(2, 5_000)); val same = { _: FolderEntry, _: FolderEntry -> true }
        val cases = BillCases.of(FolderState(papers, FolderState.settle(listOf(first, done, second), papers, zone, same), zone), zone, today).associateBy { it.id }
        assertEquals(setOf(1L, 2L), cases.keys)
        assertEquals("Due Mon 21 Dec", cases.getValue(1).state)
        assertEquals("Paid 1 Jan 1970, you said", cases.getValue(2).state)
        val unpaid = BillCases.of(FolderState(papers, FolderState.settle(listOf(first, second), papers, zone, same), zone), zone, today).map { it.state }
        assertEquals(listOf("Due Mon 21 Dec", "To pay"), unpaid)
    }

    @Test fun `the mails and papers of a medical bill are under the lock`() = all.getValue("lock").jsonArray.forEach { c ->
        val o = c.jsonObject; val zone = java.time.ZoneOffset.UTC; val today = LocalDate.parse("2026-12-19"); fun JsonObject.num(k: String) = this[k]?.jsonPrimitive?.long ?: 0L
        val rows = o.getValue("mails").jsonArray.map { it.jsonObject }
        val mails = rows.map { m -> val id = m.num("id"); val paper = m.str("file").isNotEmpty(); FolderMail(id = id, folderId = 1, account = "", box = "", uid = 0, sender = "", subject = m.str("subject"), at = id * 1_000, text = "Bill",
            place = FolderMail.IN, messageId = if (paper) "" else "<$id@x.example>", refs = m.str("refs"), paper = if (!paper) "" else if (m.num("part") > 0) FolderMail.ATTACHED else FolderMail.CAMERA, part = m.num("part"), file = if (paper) id * 10 else 0, readAt = 1) }
        val files = rows.filter { it.str("file").isNotEmpty() }.map { m -> FolderFile(id = m.num("id") * 10, folderId = 1, mailId = m.num("part"), name = m.str("subject"), mime = "application/pdf", size = m.str("file").length.toLong()) }
        val steps = o.getValue("bills").jsonArray.map { it.jsonObject }.map { b -> val id = b.num("id"); val i = FolderBill.Info("Payee $id", "$id.00", "EUR", "2026-12-28", section = b.str("section"), how = "model")
            FolderEntry(id = id, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = b.num("mail"), at = b.num("mail") * 1_000, plan = FolderBill.write(i)) }
        assertEquals(o.str("id"), o.getValue("under").jsonObject.map { (k, v) -> k.toLong() to v.jsonPrimitive.content }.toMap(), BillCases.medical(FolderState(mails, steps, zone), files, zone, today))
    }
}
