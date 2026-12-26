package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Subscriptions as the cases under `subscriptions` in bills.json say. The iPhone reads the same cases. */
class BillSubsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject.getValue("subscriptions").jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.strings(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.clause(k: String) = (this[k] as? JsonObject)?.let { BillSubs.Clause(it.str("value"), it.str("quote")) } ?: BillSubs.Clause()
    private fun JsonObject.data() = BillSubs.Data(str("provider"), str("what"), str("billing"), clause("start"), clause("term"), clause("notice"), clause("renewal"), clause("cancelBy"), clause("cancelUrl"))
    private fun JsonObject.info(): FolderBill.Info = FolderBill.Info(str("payee"), str("amount"), str("currency"), str("due"), section = str("section"), sub = getValue("sub").jsonObject.data())

    @Test fun `the model answers the subscription fields and the checks of the reading hold each against its sentence`() { val wrong = ArrayList<String>(); all.getValue("read").jsonArray.forEach { c ->
        val o = c.jsonObject; val id = o.str("id"); val text = o.strings("text").joinToString("\n")
        val paper = FolderMail(id = 1, folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = o.str("sender"), subject = "Contract.pdf", at = 1_700_000_000_000L, text = text,
            place = FolderMail.IN, readAt = 1, paper = FolderMail.SHARED, byPerson = true, filesAt = 1)
        val raw = (o["answer"] as? JsonObject)?.toString().orEmpty()
        val read = FolderRead.parsed(raw, listOf(FolderRead.Piece(paper, text)), java.time.ZoneId.of("Europe/Berlin")).orEmpty().map { it.copy(sourceId = paper.id) }
        val got = BillSubs.read(read, paper.id, paper.sender)
        val e = o.getValue("expect").jsonObject
        val want = BillSubs.Data(e.str("provider"), e.str("what"), e.str("billing"),
            BillSubs.Clause(e.str("start"), e.str("startQuote")), BillSubs.Clause(e.str("term"), e.str("termQuote")), BillSubs.Clause(e.str("notice"), e.str("noticeQuote")),
            BillSubs.Clause(e.str("renewal"), e.str("renewalQuote")), BillSubs.Clause(e.str("cancelBy"), e.str("cancelByQuote")), BillSubs.Clause(e.str("cancelUrl"), e.str("cancelUrlQuote")), e.str("kind"))
        if (want != got) wrong += "$id\n  want $want\n  got  $got"
    }; assertEquals("", wrong.joinToString("\n")) }

    @Test fun `a subscription shows name and what for, per month and per year, next charge and how to end it`() = all.getValue("cases").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today")); val id = o.str("id")
        val k = BillCases.case(1, o.getValue("info").jsonObject.info(), null, today)
        val s = BillSubs.sub(k, today); val e = o.getValue("expect").jsonObject
        assertEquals(id, e.str("name"), s.displayName)
        assertEquals(id, e.str("money"), s.money)
        assertEquals(id, e.str("next"), s.next)
        assertEquals(id, e.str("end"), s.end)
        assertEquals(id, e.str("howToEnd"), s.howToEnd)
        assertEquals(id, e.str("ends"), s.ends)
        assertEquals(id, o["expect"]!!.jsonObject["cancelBy"]?.jsonPrimitive?.contentOrNull.orEmpty(), s.cancelBy?.toString().orEmpty())
        assertEquals(id, e.getValue("yearly").jsonPrimitive.boolean, s.yearly)
        assertEquals(id, e.str("cancelUrl"), s.cancelUrl)
    }

    @Test fun `the total at the top of the section adds the subscriptions per currency, per month and per year`() = all.getValue("total").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse("2026-12-20")
        val subs = o.getValue("bills").jsonArray.mapIndexed { i, b -> val x = b.jsonObject; BillSubs.sub(BillCases.case(i + 1L, x.info(), null, today), today) }
        val want = o["expect"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull
        assertEquals(o.str("id"), want, BillSubs.total(subs))
    }

    @Test fun `a yearly contract gets one cancel row 14 days before its cancel-by day, and Keep it ends it for that term`() = all.getValue("turn").jsonArray.forEach { c ->
        val o = c.jsonObject; val today = LocalDate.parse(o.str("today"))
        val info = FolderBill.Info(payee = o.str("payee"), amount = o.str("amount"), currency = "EUR", due = o.str("due"), section = "subscriptions", sub = o.getValue("sub").jsonObject.data())
        val k = BillCases.case(o.getValue("idCase").jsonPrimitive.long, info, null, today)
        val s = BillSubs.sub(k, today)
        val kept = o.getValue("kept").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val got = BillSubs.cancelRow(s, today, kept); val e = o["expect"] as? JsonObject
        if (e == null) assertNull(o.str("id"), got) else assertEquals(o.str("id"), BillSubs.CancelRow(e.str("id"), e.str("title"), LocalDate.parse(e.str("dueDay")), LocalDate.parse(e.str("cancelBy"))), got)
    }

    @Test fun `the cancellation mail is drafted from the contract`() = all.getValue("draft").jsonArray.forEach { c ->
        val o = c.jsonObject
        val info = FolderBill.Info(payee = o.str("payee"), amount = o.str("amount"), currency = "EUR", due = o.str("due"), section = "subscriptions", sub = o.getValue("sub").jsonObject.data())
        val s = BillSubs.sub(BillCases.case(1, info, null, LocalDate.parse("2026-12-20")), LocalDate.parse("2026-12-20"))
        val e = o.getValue("expect").jsonObject
        assertEquals(o.str("id"), e.str("subject") to e.str("body"), BillSubs.cancelDraft(s))
    }
}
