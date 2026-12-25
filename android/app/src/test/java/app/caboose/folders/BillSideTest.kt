package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Who owes whom on a paper, the fields of one, and whether its money was taken. The iPhone runs the same cases. */
class BillSideTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills-side.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(all.str("today")); private val came = LocalDate.parse(all.str("came")); private val own = all.words("own")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.words(k: String) = (this[k] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
    private fun paper(lines: List<String>) = FolderMail(id = 1, folderId = 1, account = "", box = "", uid = 0, sender = "", senderName = "", subject = "paper.pdf", at = came.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), text = lines.joinToString("\n"), place = FolderMail.IN, paper = FolderMail.SHARED)
    private fun fields(i: FolderBill.Info) = mapOf("paper" to i.paper, "payee" to i.payee, "billedTo" to i.billedTo, "amount" to i.amount, "currency" to i.currency, "due" to i.due, "paid" to i.paid, "account" to i.account, "number" to i.number)

    @Test fun `every field that stands on the paper is kept, however the model gave it`() = all.getValue("read").jsonArray.map { it.jsonObject }.forEach { c ->
        val m = paper(c.words("lines")); val expect = c.getValue("expect").jsonObject
        val mail = if ("mail" in c) m.copy(id = 2, paper = "", part = 0, text = c.words("mail").joinToString("\n")) else null
        val pieces = listOfNotNull(mail, if (mail == null) m else m.copy(part = 2)).map { FolderRead.Piece(it, it.text) }
        val got = FolderRead.parsed(c.getValue("answer").toString(), pieces, ZoneOffset.UTC)!!
        val said = BillPaper.read(got, 1, m.text, mail != null); val kept = FolderBill.merge(m, got, FolderBill.read(m.text, today, said, alone = true), said)
        val i = kept.firstNotNullOfOrNull(FolderBill::of) ?: error("no bill: ${c.str("id")}"); val case = BillCases.case(1, i, null, today)
        assertEquals(c.str("id"), fields(i).mapValues { expect.str(it.key) } + ("name" to expect.str("name")) + ("state" to expect.str("state")) + ("shown" to expect.str("shown")),
            fields(i) + ("name" to case.name) + ("state" to case.state) + ("shown" to case.amount))
    }

    private fun info(o: JsonObject) = FolderBill.Info(payee = o.str("payee"), billedTo = o.str("billedTo"), amount = o.str("amount"), currency = o.str("currency"), due = o.str("due"), account = o.str("account"), number = o.str("number"), paper = o.str("paper"), kind = o.str("kind"), side = o.str("side"), paid = o.str("paid"), marked = "old" !in o)
    private fun step(id: Long, i: FolderBill.Info) = FolderEntry(id = id, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "", source = FolderEntry.MAIL, sourceId = id, at = id, plan = FolderBill.write(i))
    private fun facts(c: JsonObject): BillSide.Facts {
        val mail = c["mail"] as? JsonObject ?: return BillSide.Facts(c.words("lines").joinToString("\n"), own, came)
        return BillSide.Facts(c.words("lines").joinToString("\n"), own, came, mail.str("sender"), mail.str("name"), mail.words("to"), mail.words("cc"), mail.str("subject"), mail.str("words"))
    }

    @Test fun `the answer is held against the mail, the names and what the person said`() = all.getValue("sides").jsonArray.map { it.jsonObject }.forEach { c ->
        val f = facts(c); val expect = c.getValue("expect").jsonObject; val said = (c["answer"] as? JsonObject)?.let { BillSide.parsed("Sure: $it", f)!! } ?: BillSide.Said()
        val known = BillSide.known(c.getValue("known").jsonArray.mapIndexed { n, k -> info(k.jsonObject).let { i -> step(n + 10L, i).let { if (i.side == BillSide.SENT) BillSide.sent(it, i, by = true) else it } } })
        val i = BillSide.filled(info(c.getValue("bill").jsonObject), said, f)
        assertEquals(c.str("id"), expect.str("side"), BillSide.side(i, said, f, known).name.lowercase())
        for ((k, v) in expect - "side") assertEquals("${c.str("id")} $k", v.jsonPrimitive.content, (fields(i) + ("why" to i.why)).getValue(k))
    }

    @Test fun `a paper that speaks against being paid is asked about`() = all.getValue("unpaid").jsonArray.map { it.jsonObject }.forEach { c ->
        assertEquals(c.str("id"), c.getValue("expect").jsonPrimitive.boolean, BillUnpaid.against(c.words("lines").joinToString("\n"), c.str("words"), c.str("amount"), c.str("number"), "receipt" in c, "mail" in c))
    }

    @Test fun `nothing readable is no answer, and the question names the addresses last`() {
        val f = facts(all.getValue("sides").jsonArray[0].jsonObject)
        assertNull(BillSide.parsed("I cannot tell.", f)); assertNull(BillSide.parsed("{\"owner\":", f))
        val asked = BillSide.input(f); assertTrue(asked.contains("to: accounts@muster.example\ncopy to: lena@harbour.example")); assertTrue(asked.endsWith("The owner's own addresses: lena@harbour.example, lena.h@oakpost.example"))
    }

    @Test fun `an invoice that the person sent is no bill, and comes back as it was`() {
        val i = info(all.getValue("sides").jsonArray[0].jsonObject.getValue("bill").jsonObject); val e = step(1, i); val sent = BillSide.sent(e, i, by = true)
        assertNull(FolderBill.of(sent)); assertEquals("Invoice to Muster GmbH, sent by you", sent.words); assertTrue(sent.confirmed)
        val back = BillSide.back(sent, "", emptyList())!!
        assertEquals(e.copy(plan = ""), back.copy(plan = "")); assertEquals(i.copy(side = BillSide.PAYS, looked = true), FolderBill.of(back))
    }

    @Test fun `sums, names and addresses`() {
        all.getValue("sums").jsonArray.map { l -> l.jsonArray.map { it.jsonPrimitive.content } }.forEach { (a, c, out) -> assertEquals(out, BillTotals.shown(a, c)) }
        all.getValue("names").jsonArray.map { l -> l.jsonArray.map { it.jsonPrimitive.content } }.forEach { (raw, out) -> assertEquals(out, FolderBill.who(raw)) }
        for (l in all.getValue("whole").jsonArray.map { it.jsonArray }) { val (k, v, page) = l.map { it.jsonPrimitive.contentOrNull }; assertEquals("$k $v in $page", l[3].jsonPrimitive.contentOrNull, BillPaper.where(k!!, v!!, page!!, came)) }
        for (l in all.getValue("named").jsonArray.map { it.jsonArray }) assertEquals("$l", l[2].jsonPrimitive.boolean, BillSide.named(l[0].jsonPrimitive.content, l[1].jsonArray.map { it.jsonPrimitive.content }))
        all.getValue("addresses").jsonArray.map { it.jsonArray }.forEach { (raw, out) -> assertEquals(out.jsonArray.map { it.jsonPrimitive.content }, BillSide.addresses(raw.jsonPrimitive.content)) }
    }
}
