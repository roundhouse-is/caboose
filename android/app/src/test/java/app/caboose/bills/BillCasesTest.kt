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
                    putAll(mapOf("scheme" to b.scheme, "biller" to b.biller, "particulars" to b.particulars, "code" to b.codeField))
                    put("marks", listOf(b.marks.payee, b.marks.account, b.marks.amount, b.marks.reference, b.marks.due, b.marks.biller, b.marks.particulars, b.marks.codeField).map { it.name })
                    put("late", b.late(today)); put("accounts", b.accounts); put("wrong", b.wrong)
                    put("differs", b.differs.map { listOf(it.field, it.code, it.print) }); put("abroad", b.abroad?.let { listOf(it.account, it.sender) })
                }
                if (e.str("kind") == Bill.SEVERAL) put("codes", b.options.size)
            }
            val want = buildMap<String, Any?> {
                put("kind", e.str("kind"))
                if (e.str("kind") == Bill.PAY) {
                    listOf("payee", "account", "amount", "currency", "reference", "due", "scheme", "biller", "particulars", "code").forEach { put(it, e.str(it)) }
                    put("marks", e.getValue("marks").jsonObject.let { m -> listOf("payee", "account", "amount", "reference", "due", "biller", "particulars", "code").map { m.str(it) ?: "missing" } })
                    put("late", e["late"]?.jsonPrimitive?.boolean ?: false); put("accounts", e.list("accounts").map { it.jsonPrimitive.content }); put("wrong", e.list("wrong").map { it.jsonPrimitive.content })
                    put("differs", e.list("differs").map { d -> listOf("field", "code", "print").map { d.jsonObject.str(it) } }); put("abroad", e["abroad"]?.jsonObject?.let { listOf(it.str("account"), it.str("sender")) })
                }
                if (e.str("kind") == Bill.SEVERAL) put("codes", e.getValue("codes").jsonPrimitive.int)
            }
            want.keys.filter { got[it] != want[it] }.ifEmpty { null }?.let { k -> "${o.str("id")}: " + k.joinToString { "$it was ${got[it]}, not ${want[it]}" } }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** Both apps have to read these alike with no server at all. */
    @Test fun `a paper is read on the phone alone`() {
        val wrong = all.list("offline").flatMap { c ->
            val o = c.jsonObject; val e = o.getValue("expect").jsonObject
            val b = BillRead.read(o.list("pages").map(::words), o.list("codes").map { Found(1, it.jsonObject.str("text")!!) }, today)
            val got = mapOf("kind" to b.kind, "payee" to b.payee, "account" to b.account, "amount" to b.amount, "currency" to b.currency, "reference" to b.reference, "due" to b.due, "mark" to b.marks.amount.name)
            (e.keys - "coins" - "sums").filter { got[it] != e.str(it) }.map { "${o.str("id")}: $it was ${got[it]}, not ${e.str(it)}" } +
                listOf(e.list("coins").map { it.jsonPrimitive.content }).filter { it != b.coins }.map { "${o.str("id")}: coins were ${b.coins}, not $it" } +
                listOfNotNull(e["sums"]?.jsonArray?.map { it.jsonPrimitive.content }).filter { it != b.sums }.map { "${o.str("id")}: sums were ${b.sums}, not $it" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test fun `a gap in a sum is read both ways`() = assertEquals("", all.list("sums").map { it.jsonObject }.flatMap { c ->
        fun cents(k: String) = c.list(k).map { it.jsonPrimitive.content.toLong() }
        val line = c.str("line")!!; val whole = cents("cents"); val behind = cents("behind").ifEmpty { whole }
        listOf(BillRead.cents(line) to whole, BillRead.cents(line, behind = true) to behind).filter { it.first != it.second }.map { "$line: ${it.first}, not ${it.second}" }
    }.joinToString("\n"))

    /** Pounds and dollars go another way than by a code, and the card is closed all the same. */
    @Test fun `a bill without an account is kept`() {
        val n = BillNote(BillRead.read(listOf("Harbour Water\nTotal to pay £53.95\nPlease pay by 8 January 2027."), emptyList(), today))
        assertFalse(n.keepsOnly)
        val typed = n.type("payee", "Harbour Water"); assertTrue(typed.keepsOnly && !typed.ready); assertNull(PaymentPicture.code(typed.bill))
        assertFalse("an account that was misread is typed first", typed.copy(bill = typed.bill.copy(wrong = listOf("DE00"))).keepsOnly)
    }

    @Test fun `a model that takes one side of a gap is not enough`() {
        fun filled(page: String) = BillAnswer.fill(Bill(), page, mapOf("amount" to "250,00"), today)
        assertEquals("1250.00" to listOf("1250.00", "250.00"), filled("To pay 1 250,00").let { it.amount to it.sums })
        assertEquals("250.00" to emptyList<String>(), filled("To pay 1 250,00\n250,00").let { it.amount to it.sums })
        assertEquals("1250.00", BillNote(filled("To pay 1 250,00")).also { assertFalse(it.ready) }.sum("1250.00").also { assertTrue(it.bill.sums.isEmpty()) }.bill.amount)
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

    @Test fun `new zealand accounts pass the Inland Revenue sum and a changed digit fails`() {
        val nz = all.getValue("misread").jsonObject.getValue("newzealand").jsonObject
        nz.list("right").map { it.jsonPrimitive.content }.forEach { s -> assertNotNull(s, BillCheck.nzAccount(s)) }
        nz.list("wrong").map { it.jsonPrimitive.content }.forEach { s -> assertNull(s, BillCheck.nzAccount(s)) }
        assertEquals("01-0902-0068389-00", BillCheck.nzAccount("01-902-0068389-00"))
        assertEquals("08-6523-1954512-001", BillCheck.nzAccount("08-6523-1954512-001"))
        assertEquals("26-2600-0320871-032", BillCheck.nzAccount("26-2600-0320871-032"))
    }

    @Test fun `copied details follow the order of the bank app`() {
        val nz = BillRead.read(all.list("bills").first { it.jsonObject.str("id") == "new-zealand-words" }.jsonObject.list("pages").map(::words), emptyList(), today)
        assertEquals(listOf("Payee", "Account", "Amount", "Particulars", "Code", "Reference"), BillSay.details(nz).map { it.title })
        assertEquals("Example Power Limited\n01-0902-0068389-00\n184.50\nPOWER 417\n0402\n2026-0417", BillSay.allDetails(nz))
        val au = BillRead.read(all.list("bills").first { it.jsonObject.str("id") == "australia-bpay" }.jsonObject.list("pages").map(::words), emptyList(), today)
        assertEquals(listOf("Biller code", "Reference (CRN)", "Amount"), BillSay.details(au).map { it.title })
        assertEquals("75556\n123456789012\n245.00", BillSay.allDetails(au))
    }

    @Test fun `what a model says counts only when it is on the page`() = all.list("answers").forEach { c ->
        val o = c.jsonObject
        fun map(k: String) = o.getValue(k).jsonObject.mapValues { it.value.jsonPrimitive.content }
        assertEquals(o.str("id"), map("kept"), BillAnswer.kept(words(o.getValue("page")), map("said")))
    }
    private fun made(id: String): Pair<List<String>, Bill> = all.list("bills").first { it.jsonObject.str("id") == id }.jsonObject.let { o ->
        o.list("pages").map(::words) to BillRead.read(o.list("pages").map(::words), o.list("codes").map { Found(it.jsonObject.getValue("page").jsonPrimitive.int, it.jsonObject.str("text")!!) }, today)
    }

    @Test fun `a bill with a code asks the server only for a day it lacks, and takes nothing else from it`() {
        val (pages, open) = made("reminder-cut-off-only"); val text = pages.joinToString("\n")
        assertTrue(BillAnswer.asks(open, text, today))
        assertFalse("no date near on the page", BillAnswer.asks(open, "Muster Praxis GmbH\nBetrag 85,50 EUR\nSeite 1 von 1 vom 01.01.2019", today))
        assertFalse(BillAnswer.asks(made("reminder-with-code").second, text, today))
        assertFalse(BillAnswer.asks(open.copy(due = "2026-12-27", reference = null), text, today))
        val page = words(all.list("answers").first { it.jsonObject.str("id") == "due-beside-a-code" }.jsonObject.getValue("page"))
        val b = BillAnswer.fill(open, page, mapOf("due" to "27.12.2026", "payee" to "Muster Praxis GmbH", "reference" to "Zahlungserinnerung", "amount" to "85,50 €"), today)
        assertEquals(listOf("2026-12-27", Mark.printed), listOf(b.due, b.marks.due))
        assertEquals(open.copy(due = b.due, marks = open.marks.copy(due = Mark.printed)), b)
    }

    @Test fun `the day to pay by says where it comes from unless the person typed it`() {
        val b = made("reminder-with-code").second
        assertEquals("Due 27 December. From the bill.", BillSay.due(b, today))
        assertEquals("Due 27 December", BillSay.due(b, today, typed = true))
    }
}
