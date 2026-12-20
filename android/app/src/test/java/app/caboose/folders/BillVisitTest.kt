package app.caboose.folders

import app.caboose.net.Decide
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Medical bills as the cases under `medical` in bills.json say: the visit line, the creditor and the visit in Your health. The iPhone reads the same cases. */
class BillVisitTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject.getValue("medical").jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.strings(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }

    @Test fun `the doctor as printed and the treatment day are the answer of the model, kept after the checks of the reading`() = all.getValue("read").jsonArray.forEach { c ->
        val o = c.jsonObject; val e = o["expect"] as? JsonObject
        val text = o.strings("text").joinToString("\n")
        val paper = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "", subject = "Bill.pdf", at = 1_700_000_000_000L, text = text,
            place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)
        val raw = (o["answer"] as? JsonObject)?.toString().orEmpty()
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(paper, text)), java.time.ZoneId.of("Europe/Berlin")).orEmpty().map { it.copy(sourceId = paper.id) }
        val got = BillVisit.of(read, paper.id)
        if (e == null) assertNull(o.str("id"), got) else assertEquals(o.str("id"), BillVisit.Visit(e.str("treated"), e.str("doctor")), got)
    }

    @Test fun `cases of one treatment day and one doctor stand under one visit line`() = all.getValue("groups").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today"))
        val cases = o.getValue("cases").jsonArray.map { it.jsonObject.let { x -> BillCases.case(x.getValue("id").jsonPrimitive.long, FolderBill.Info("Praxis", doctor = x.str("doctor"), treated = x.str("treated")), null, today) } }
        val want = o.getValue("expect").jsonArray.map { it.jsonObject.let { g -> g.str("line").takeIf { _ -> g["line"] !is JsonNull } to g.getValue("ids").jsonArray.map { i -> i.jsonPrimitive.long } } }
        assertEquals(o.str("id"), want, BillVisit.groups(cases, today).map { g -> g.line to g.cases.map { it.id } })
    }

    @Test fun `the decision model names the creditor from 0 point 6 and the name beside the account stands otherwise`() = all.getValue("creditor").jsonArray.forEach { c ->
        val o = c.jsonObject; val f = BillSections.Facts(o.str("payee"), o.strings("top"), false, false, false, emptyList())
        if (o["asked"]?.jsonPrimitive?.boolean == false) { assertNull(o.str("id"), BillVisit.options(f)); return@forEach }
        val odds = (o["odds"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.double }
        assertEquals(o.str("id"), o.str("expect"), BillVisit.creditor(f, odds))
    }

    @Test fun `the question for the decision model holds the lines on top and the name beside the account, never the picture`() {
        val f = BillSections.Facts("Abrechnungsstelle Nord GmbH", listOf("Praxis Dr. Muster", "Rechnung"), false, false, false, listOf("Honorar 187,40 EUR"))
        val q = Decide.choice(BillVisit.QUESTION, BillVisit.options(f)!!)
        assertEquals(listOf("paid_to", "line_1", "line_2"), q.getValue("criteria").jsonObject.keys.toList())
        assertTrue(q.getValue("criteria").jsonObject.getValue("line_1").jsonPrimitive.content.endsWith("Praxis Dr. Muster"))
        assertEquals(setOf("creditor", "top_of_paper"), BillVisit.state(f).keys)
    }

    @Test fun `Your health has the visit when exactly one appointment is on the treatment day`() = all.getValue("health").jsonArray.forEach { c ->
        val o = c.jsonObject
        val ap = o.getValue("appointments").jsonArray.map { it.jsonObject.let { a -> a.getValue("id").jsonPrimitive.long to a.str("value") } }
        assertEquals(o.str("id"), o["expect"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.long, BillVisit.inHealth(o.str("treated"), ap))
    }
}
