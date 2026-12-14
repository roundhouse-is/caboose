package app.caboose.bills

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The bills and codes that both apps must read alike. */
class BillCasesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(all.getValue("today").jsonPrimitive.content)
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.list(k: String) = this[k]?.jsonArray.orEmpty()
    private fun words(e: JsonElement) = e.jsonArray.joinToString("\n") { it.jsonPrimitive.content }

    @Test fun `every bill gives what it says`() {
        val wrong = all.list("bills").mapNotNull { c ->
            val o = c.jsonObject; val e = o.getValue("expect").jsonObject
            val b = BillRead.read(o.list("pages").map(::words), o.list("codes").map { Found(it.jsonObject.getValue("page").jsonPrimitive.int, it.jsonObject.str("text")!!) }, today)
            val got = buildMap<String, Any?> {
                put("kind", b.kind)
                if (e.str("kind") == Bill.PAY) {
                    putAll(mapOf("payee" to b.payee, "account" to b.account, "amount" to b.amount, "currency" to b.currency, "reference" to b.reference, "due" to b.due))
                    put("marks", listOf(b.marks.payee, b.marks.account, b.marks.amount, b.marks.reference, b.marks.due).map { it.name })
                    put("late", b.late(today)); put("accounts", b.accounts); put("wrong", b.wrong)
                    put("differs", b.differs.map { listOf(it.field, it.code, it.print) }); put("abroad", b.abroad?.let { listOf(it.account, it.sender) })
                }
                if (e.str("kind") == Bill.SEVERAL) put("codes", b.options.size)
            }
            val want = buildMap<String, Any?> {
                put("kind", e.str("kind"))
                if (e.str("kind") == Bill.PAY) {
                    listOf("payee", "account", "amount", "currency", "reference", "due").forEach { put(it, e.str(it)) }
                    put("marks", e.getValue("marks").jsonObject.let { m -> listOf("payee", "account", "amount", "reference", "due").map { m.str(it) } })
                    put("late", e["late"]?.jsonPrimitive?.boolean ?: false); put("accounts", e.list("accounts").map { it.jsonPrimitive.content }); put("wrong", e.list("wrong").map { it.jsonPrimitive.content })
                    put("differs", e.list("differs").map { d -> listOf("field", "code", "print").map { d.jsonObject.str(it) } }); put("abroad", e["abroad"]?.jsonObject?.let { listOf(it.str("account"), it.str("sender")) })
                }
                if (e.str("kind") == Bill.SEVERAL) put("codes", e.getValue("codes").jsonPrimitive.int)
            }
            want.keys.filter { got[it] != want[it] }.ifEmpty { null }?.let { k -> "${o.str("id")}: " + k.joinToString { "$it was ${got[it]}, not ${want[it]}" } }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `every code is read by its standard or not at all`() = all.list("codes").forEach { c ->
        val o = c.jsonObject; val e = o["expect"] as? JsonObject; val id = o.str("id")
        val got = BillCode.read(o.str("text")!!)
        if (e == null) assertNull(id, got)
        else assertEquals(id, PayCode(e.str("kind")!!, e.str("payee")!!, e.str("account"), e.str("amount"), e.str("currency")!!, e.str("reference"), e.str("due"), e.str("wrong")), got!!.copy(raw = ""))
    }

    @Test fun `a code is made only when nothing gets lost, and reads back the same`() = all.list("made").forEach { c ->
        val o = c.jsonObject; val f = o.getValue("fields").jsonObject
        val made = BillCode.make(f.str("payee")!!, f.str("account"), f.str("amount"), f.str("currency"), f.str("reference"))
        assertEquals(o.str("id"), o.str("text"), made)
        if (made != null) BillCode.read(made)!!.let { assertEquals(listOf(f.str("payee"), f.str("account"), f.str("amount"), f.str("reference")), listOf(it.payee, it.account, it.amount, it.reference)) }
    }

    @Test fun `one wrong digit never passes`() {
        val m = all.getValue("misread").jsonObject
        fun each(k: String, ok: (String) -> Boolean) = m.list(k).map { it.jsonPrimitive.content }.forEach { s ->
            assertTrue(s, ok(s))
            s.indices.filter { s[it].isDigit() }.forEach { i -> ('0'..'9').filter { it != s[i] }.forEach { d -> s.replaceRange(i, i + 1, d.toString()).let { assertFalse(it, ok(it)) } } }
        }
        each("accounts", Checks::account); each("references", Checks::reference)
    }

    @Test fun `what a model says counts only when it is on the page`() = all.list("answers").forEach { c ->
        val o = c.jsonObject
        fun map(k: String) = o.getValue(k).jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(o.str("id"), map("kept"), BillAnswer.kept(words(o.getValue("page")), map("said")))
    }
}
