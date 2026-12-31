package app.caboose.folders

import app.caboose.net.Decide
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which section of Your bills a case is in, as the cases under `sections` in bills.json say. The iPhone reads the same cases. */
class BillSectionsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject.getValue("sections").jsonObject
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.strings(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }

    @Test fun `the five sections, in the order of the page, each with its sentence`() {
        val want = all.getValue("order").jsonArray.map { it.jsonObject.let { o -> Triple(o.str("key"), o.str("heading"), o.str("means")) } }
        assertEquals(want, BillSections.all.map { Triple(it.key, it.heading, it.means) })
        assertEquals(BillSections.all.associate { it.key to it.means }, BillSections.options)
    }

    @Test fun `plain facts are read from a paper`() = all.getValue("facts").jsonArray.forEach { c ->
        val o = c.jsonObject; val e = o.getValue("expect").jsonObject
        val f = BillSections.facts(o.str("payee"), o.strings("text").joinToString("\n"))
        assertEquals(o.str("id"), e.strings("top"), f.top)
        assertEquals(o.str("id"), e.getValue("contract").jsonPrimitive.boolean, f.contract)
        assertEquals(o.str("id"), e.getValue("period").jsonPrimitive.boolean, f.period)
        assertEquals(o.str("id"), e.getValue("authority").jsonPrimitive.boolean, f.authority)
        assertEquals(o.str("id"), e.strings("lines"), f.lines)
        assertEquals(o.str("id"), o.str("rule"), BillSections.rule(f))
    }

    @Test fun `the chances of the decision model pick a section from 0 point 6`() = all.getValue("pick").jsonArray.forEach { c ->
        val o = c.jsonObject
        val odds = (o["odds"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.double }
        val got = BillSections.pick(odds)
        val e = o["expect"] as? JsonObject
        if (e == null) assertNull(o.str("id"), got) else assertEquals(o.str("id"), BillSections.Pick(e.str("section"), e.str("how")), got)
    }

    @Test fun `a later bill of a payee that the person moved follows the move`() = all.getValue("follow").jsonArray.forEach { c ->
        val o = c.jsonObject
        val earlier = o.getValue("earlier").jsonArray.map { it.jsonObject.let { x -> FolderBill.Info(payee = x.str("payee"), section = x.str("section"), how = x.str("how")) } }
        val e = o["expect"] as? JsonObject
        val got = BillSections.follow(o.str("payee"), earlier)
        if (e == null) assertNull(o.str("id"), got) else assertEquals(o.str("id"), BillSections.Pick(e.str("section"), e.str("how")), got)
    }

    @Test fun `a bill with no section kept is drawn in the section of the rule, and a kept one where it was put`() {
        val power = "Vertragsnummer: V-48151\nAbschlag 84,00 EUR"
        assertEquals(BillSections.Pick("subscriptions", "rule"), BillSections.of(FolderBill.Info("Stromwerk Beispiel"), power))
        assertEquals(BillSections.Pick("one_off", "rule"), BillSections.of(FolderBill.Info("Stromwerk Beispiel"), "Rechnung 84,00 EUR"))
        assertEquals(BillSections.Pick("taxes", "person"), BillSections.of(FolderBill.Info("Stromwerk Beispiel", section = "taxes", how = "person"), power))
        assertEquals("a section that is not one is none", BillSections.Pick("one_off", "rule"), BillSections.of(FolderBill.Info("X", section = "hobby", how = "model"), ""))
    }

    @Test fun `the question for the decision model names every section and holds the facts, never the picture`() {
        val q = Decide.choice(BillSections.QUESTION, BillSections.options)
        assertEquals(BillSections.all.map { it.key }, q.getValue("criteria").jsonObject.keys.toList())
        val s = BillSections.state(BillSections.facts("Stromwerk Beispiel", "Vertragsnummer: V-48151"))
        assertEquals(setOf("creditor", "top_of_paper", "names_a_contract_number", "names_a_period", "names_a_law_or_an_authority", "line_items"), s.keys)
        assertTrue(s.getValue("names_a_contract_number").jsonPrimitive.boolean)
    }

    @Test fun `shortDisplay strips trailing legal suffixes for display while payeeKey stays strict`() {
        assertEquals("Looma AI", BillSections.shortDisplay("Looma AI Limited"))
        assertEquals("Looma AI", BillSections.shortDisplay("Looma AI Ltd."))
        assertEquals("Nordtel", BillSections.shortDisplay("Nordtel GmbH"))
        assertEquals("Müller & Söhne", BillSections.shortDisplay("Müller & Söhne GmbH & Co. KG"))
        assertEquals("Cloud Nine", BillSections.shortDisplay("Cloud Nine Ireland Ltd."))
        assertEquals("Kite Mobile", BillSections.shortDisplay("Kite Mobile Pte. Ltd."))
        assertEquals("Harbour Print", BillSections.shortDisplay("Harbour Print, Ltd."))
        assertEquals("Limited", BillSections.shortDisplay("Limited"))
        assertEquals("", BillSections.shortDisplay("  "))
        assertEquals("loomaailimited", BillSections.payeeKey("Looma AI Limited"))
    }
}
