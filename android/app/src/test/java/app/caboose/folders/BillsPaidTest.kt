package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The brief's example, from the cases under `paidCases` in bills-mail.json: a direct debit, receipt papers and an invoice
 * with its receipt. Each payment is one case, with its state, and a receipt that paid an invoice is no second row.
 * The join is decided by [BillJoin.match], never set by hand. The iPhone reads the same cases.
 */
class BillsPaidTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills-mail.json")!!.readText()).jsonObject
    private val zone = ZoneOffset.UTC

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    @Test fun `each payment is one case with its state`() = all.getValue("paidCases").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today"))
        val papers = o.getValue("bills").jsonArray.map { b -> val x = b.jsonObject
            FolderMail(id = x.getValue("id").jsonPrimitive.long, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Paper", at = x.getValue("id").jsonPrimitive.long, text = "Paper", place = FolderMail.IN, readAt = 1)
        }
        val known = ArrayList<Pair<FolderEntry, FolderBill.Info>>()
        val steps = o.getValue("bills").jsonArray.map { b -> val x = b.jsonObject
            val id = x.getValue("id").jsonPrimitive.long
            var i = FolderBill.Info(payee = x.str("payee"), amount = x.str("amount"), currency = x.str("currency"), due = x.str("due"), number = x.str("number"),
                paper = x.str("paper"), paid = x.str("paid"))
            i = when (val v = BillJoin.match(i, BillJoin.groups(known))) {
                is BillJoin.Verdict.Same -> i.copy(join = BillJoin.SAME, into = v.head, rule = v.rule)
                is BillJoin.Verdict.Ask -> i.copy(join = BillJoin.ASK, ask = v.head, rule = v.rule)
                BillJoin.Verdict.None -> i.copy(join = BillJoin.NEW)
            }
            val e = FolderEntry(id = id, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due,
                quote = "Paper", source = FolderEntry.MAIL, sourceId = id, at = id, plan = FolderBill.write(i))
            known += e to i
            e
        }
        val state = FolderState(papers, FolderState.settle(steps, papers, zone), zone)
        val cases = BillCases.of(state, zone, today)
        val rows = BillCases.order(cases).map { k -> buildJsonObject { put("id", k.id); put("name", k.name); put("amount", k.amount); put("payBy", k.payBy); put("state", k.state); put("lamp", k.lamp.word) } }
        assertEquals(o.str("id"), o.getValue("rows").jsonArray.map { JsonObject(it.jsonObject.filterKeys { k -> k != "spoken" }) }, rows)
        assertEquals(o.str("id"), o.getValue("next").jsonArray.map { it.jsonPrimitive.long }, BillCases.next(cases, 3).map { it.id })
    }
}
