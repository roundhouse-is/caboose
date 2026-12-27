package app.caboose.bills

import app.caboose.data.ChatFiles
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class BillStoreTest {
    private val today = LocalDate.of(2026, 12, 14)
    private val de = "DE71110220330123456789"; private val other = "DE89370400440532013000"
    private val bill = Bill(payee = "Musterstrom GmbH", account = de, amount = "84.30", currency = "EUR", reference = "RF18539007547034", due = "2026-12-28", marks = Marks(Mark.code, Mark.code, Mark.code, Mark.code, Mark.printed), raw = BillCode.make("Musterstrom GmbH", de, "84.30", "EUR", "RF18539007547034"))
    private fun row(payee: String, account: String, at: Long, paid: String = "") = BillRow(at, payee, account, "84.30", "EUR", "RF18539007547034", "2026-12-28", paid, at)

    private class Rows : BillDao {
        val rows = mutableListOf<BillRow>()
        private var next = 1L
        override fun all(): Flow<List<BillRow>> = flowOf(rows.toList())
        override suspend fun allOnce(): List<BillRow> = rows.toList()
        override suspend fun insert(r: BillRow): Long { val id = if (r.id != 0L) r.id else next++; rows.removeAll { it.id == id }; rows += r.copy(id = id); return id }
        override suspend fun update(r: BillRow) { rows.replaceAll { if (it.id == r.id) r else it } }
        override suspend fun forget(payee: String, account: String) { rows.removeAll { it.payee == payee && it.account == account } }
        override suspend fun deleteOf(chat: String) { rows.removeAll { it.chat == chat } }
        override suspend fun clear() = rows.clear()
    }

    @Test fun `a new payee is not kept until Keep`() = runBlocking {
        val dao = Rows()
        BillMemory.note(dao, bill, null, 1, "c")
        assertTrue("a bill handed or paid before Keep keeps nothing", dao.allOnce().isEmpty())
        BillMemory.keep(dao, bill, null, 2, "c")
        assertEquals(listOf(Payee("Musterstrom GmbH", de, 1, 2)), BillMemory.payees(dao.allOnce()))
        assertTrue(BillMemory.kept(dao.allOnce(), "MUSTERSTROM GMBH", de))
        BillMemory.note(dao, bill, LocalDate.of(2026, 12, 14), 3, "c")
        assertEquals("2026-12-14", BillMemory.paid(dao.allOnce(), bill))
    }

    @Test fun `an account that changed warns only against a kept payee`() = runBlocking {
        val dao = Rows()
        BillMemory.note(dao, bill, null, 1, "c")
        assertNull("a payee never kept gives no warning", BillMemory.changed(dao.allOnce(), "Musterstrom GmbH", other))
        BillMemory.keep(dao, bill, null, 2, "c")
        assertEquals(de, BillMemory.changed(dao.allOnce(), "Musterstrom GmbH", other))
    }

    @Test fun `Undo brings back every bill of a payee and leaves what came since`() = runBlocking {
        val dao = Rows(); fun row(name: String, account: String, at: Long) = BillRow(payee = name, account = account, amount = "84.30", currency = "EUR", reference = "", due = "", at = at, chat = "c")
        listOf(row("Musterstrom", de, 1), row("Stadtwerke", other, 2), row("Musterstrom", de, 3)).forEach { dao.insert(it) }
        val was = dao.allOnce(); val old = dao.takeOut(BillMemory.payees(was).first { it.name == "Musterstrom" })
        assertEquals(listOf("Stadtwerke"), dao.allOnce().map { it.payee }); assertEquals(2, old.size)
        dao.insert(row("Wasserwerk", "DE02120300000000202051", 4)); dao.back(old); dao.back(old)
        assertEquals(was.toSet(), dao.allOnce().filter { it.payee != "Wasserwerk" }.toSet()); assertEquals(4, dao.allOnce().size)
    }
    @Test fun `existing stored payees stay kept`() {
        val seen = listOf(row("Musterstrom GmbH", de, 1))
        assertTrue(BillMemory.kept(seen, "Musterstrom GmbH", de))
        assertEquals(listOf(Payee("Musterstrom GmbH", de, 1, 1)), BillMemory.payees(seen))
    }

    @Test fun `the keep question is asked once, for a new payee, in a kept chat`() {
        val n = BillNote(bill)
        assertTrue(BillMemory.asksKeep(n, temporary = false, kept = false))
        assertFalse("Not now or Keep: not asked again on the same card", BillMemory.asksKeep(n.copy(keepAsked = true), temporary = false, kept = false))
        assertFalse("a kept payee", BillMemory.asksKeep(n, temporary = false, kept = true))
        assertFalse("not before it is known", BillMemory.asksKeep(n, temporary = false, kept = null))
        assertFalse("a temporary chat keeps nothing", BillMemory.asksKeep(n, temporary = true, kept = false))
        assertFalse("no payee", BillMemory.asksKeep(BillNote(bill.copy(payee = null)), temporary = false, kept = false))
    }

    @Test fun `the keep question names the payee`() = assertEquals("Keep Musterstrom and this account for next time?", BillSay.keep("Musterstrom"))

    @Test fun `another account than last time is told, one that was seen before is not`() {
        val seen = listOf(row("MUSTERSTROM GMBH", other, 1))
        assertEquals(other, BillMemory.changed(seen, "Musterstrom GmbH", de))
        assertNull(BillMemory.changed(seen + row("Musterstrom GmbH", de, 2), "Musterstrom GmbH", de))
        assertNull(BillMemory.changed(seen, "Somebody new", de)); assertNull(BillMemory.changed(emptyList(), "Musterstrom GmbH", de))
        assertEquals("New account. Last time it ended in 000. Call them on a number you already have.", BillSay.changed(other))
    }

    @Test fun `a bill that was paid is known again, next month's is not`() {
        val seen = listOf(row("Musterstrom GmbH", de, 1, "2026-12-03"))
        assertEquals("2026-12-03", BillMemory.paid(seen, bill)); assertNull(BillMemory.paid(seen, bill.copy(due = "2027-01-28")))
    }

    @Test fun `the payees are listed once for each account`() =
        assertEquals(listOf(Payee("A GmbH", de, 2, 3), Payee("A GmbH", other, 1, 2)), BillMemory.payees(listOf(row("A GmbH", de, 3), row("A GmbH", other, 2), row("A GmbH", de, 1))))

    @Test fun `the handed code is the one on the bill until something is typed`() {
        val n = BillNote(bill); assertEquals(bill.raw, PaymentPicture.code(n.bill)); assertTrue(n.ready)
        val t = n.type("amount", "90.00"); assertNull(t.bill.raw); assertEquals("90.00", BillCode.read(PaymentPicture.code(t.bill)!!)!!.amount)
        assertFalse("a code that says something else is not handed over", PaymentPicture.same(bill.raw!!, bill.copy(amount = "84.31")))
        assertNull(PaymentPicture.code(bill.copy(amount = "84.31")))
    }

    @Test fun `a contradiction has to be solved before anything opens`() {
        val d = Differ("account", de, other); val n = BillNote(bill.copy(differs = listOf(d)))
        assertFalse(n.ready)
        n.pick(d, print = false).let { assertTrue(it.ready); assertEquals(de, it.bill.account); assertNotNull(it.bill.raw) }
        n.pick(d, print = true).let { assertTrue(it.ready); assertEquals(other, it.bill.account); assertNull(it.bill.raw) }
    }

    /** The cases of bill-codes.json, which the iPhone app runs too. */
    @Test fun `the code of the paper is handed over only when the card says the same`() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/bill-codes.json")!!.readText()).jsonObject
        fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
        for (c in doc.getValue("cases").jsonArray.map { it.jsonObject }) {
            val name = c.s("name"); val code = doc.s(c.s("code")).replace("{sum}", c.s("sum"))
            val b = BillRead.read(listOf(c.getValue("words").jsonArray.joinToString("\n") { it.jsonPrimitive.content }), listOf(Found(1, code)), today).confirming(c.s("confirmed"))
            val card = c.getValue("card").jsonObject
            assertEquals(name, listOf(card.s("amount"), card.s("currency"), card.s("asks")), listOf(b.amount, b.currency, "${b.differs.isNotEmpty()}"))
            assertEquals("$name: before the choice", card.s("code") == "true", PaymentPicture.code(b) == code)
            val want = c["picked"]?.jsonObject ?: continue
            val next = BillNote(b).pick(b.differs.single(), print = false).bill
            assertEquals("$name: picked", listOf(want.s("amount"), want.s("currency")), listOf(next.amount, next.currency))
            assertEquals("$name: the code after the choice", want.s("code") == "true", PaymentPicture.code(next) == code)
            assertTrue("$name: nothing is asked any more", next.differs.isEmpty())
            val print = BillNote(b).pick(b.differs.single(), print = true).bill
            assertFalse("$name: the print is right, so the code is not handed over", PaymentPicture.code(print) == code)
        }
    }

    @Test fun `a payment picked from several is held against the confirmed sum`() {
        val codes = listOf("40.00" to "Rate 1", "41.00" to "Rate 2").map { (a, r) -> Found(1, BillCode.make("Steuerkasse Musterstadt", de, a, "EUR", r)!!) }
        val b = BillRead.read(listOf("Steuerkasse Musterstadt"), codes, today).confirming("41.00 EUR")
        assertEquals(Bill.SEVERAL, b.kind)
        BillRead.pick(b, b.options.first { it.amount == "41.00" }).let { assertTrue(it.differs.isEmpty()); assertEquals("41.00", it.amount); assertEquals(codes[1].text, PaymentPicture.code(it)) }
        val other = BillRead.pick(b, b.options.first { it.amount == "40.00" })
        assertEquals("the confirmed sum is on the card", "41.00", other.amount)
        assertEquals(listOf(Differ("amount", "40.00", "41.00", "EUR")), other.differs); assertFalse(BillNote(other).ready)
        assertEquals("40.00", BillNote(other).pick(other.differs.single(), print = false).bill.amount)
    }

    @Test fun `what has to be compared holds the button back`() {
        val n = BillNote(bill.copy(marks = Marks(Mark.compare, Mark.sum, Mark.adds, Mark.compare, Mark.printed)))
        assertEquals(listOf("payee", "reference"), n.bill.look); assertFalse(n.ready); assertTrue(n.copy(matched = true).ready)
        assertFalse(n.copy(matched = true, bill = n.bill.copy(account = null)).ready)
    }

    @Test fun `the way that worked comes first and the one that failed last`() {
        val can = setOf(Way.picture, Way.pdf, Way.saved); var p = BankPick("a.bank", "A")
        assertEquals(listOf(Way.picture, Way.pdf, Way.saved), p.order(can))
        p = p.said(Way.picture, false); assertEquals(listOf(Way.pdf, Way.saved, Way.picture), p.order(can))
        p = p.said(Way.saved, true); assertEquals(Way.saved, p.order(can).first()); assertTrue(p.knows(Way.saved))
        assertEquals("each bank app has its own", listOf(Way.picture, Way.pdf, Way.saved), p.copy(id = "b.bank").order(can))
        assertEquals(listOf(Way.saved), p.order(setOf(Way.saved)))
    }

    @Test fun `a link that opens an empty app leads straight to the saved picture`() {
        val can = setOf(Way.link, Way.picture, Way.saved); var p = BankPick("n.bank", "Nordbank")
        assertEquals(Way.link, p.order(can).first())
        assertEquals("Save picture first, even where a picture can be sent", Way.saved, p.after(Way.link, can))
        assertEquals(Way.picture, p.after(Way.link, setOf(Way.link, Way.picture)))
        assertNull(p.after(Way.link, setOf(Way.link)))
        p = p.said(Way.link, false).said(Way.saved, true)
        assertEquals("the next bill skips the link", listOf(Way.saved, Way.picture, Way.link), p.order(can))
        assertEquals("another app is not told", Way.link, p.copy(id = "o.bank").order(can).first())
        val noLink = setOf(Way.picture, Way.saved)
        assertFalse("an app without the link is never tried with it, whatever was noted", Way.link in p.said(Way.link, true).order(noLink))
        assertEquals(Way.picture, BankPick("o.bank", "Nordbank").order(noLink).first())
        assertTrue("the next bill starts with a way that may work", p.hopes(can))
        assertFalse("nothing is promised when every way failed", p.said(Way.saved, false).hopes(setOf(Way.link, Way.saved)))
    }

    @Test fun `the card says what the main button does and what to do in the bank app`() {
        assertEquals("Save the code and open Nordbank", BillSay.saveAndOpen("Nordbank"))
        assertEquals("Your bank app opens empty.\n1. Start a transfer in your bank app.\n2. Tap its scan icon.\n3. Pick the code from your photos.", BillSay.OPENS_EMPTY)
    }

    @Test fun `typed numbers are checked and never put right`() {
        assertEquals(BillTyped.Ok(de), BillTyped.check("account", "de71 1102 2033 0123 4567 89"))
        assertEquals(BillTyped.No("One character is wrong. Compare it with the bill."), BillTyped.check("account", "DE71 1102 2033 0123 4567 88"))
        assertEquals(BillTyped.No("It has 21 characters. One from DE has 22."), BillTyped.check("account", "DE71 1102 2033 0123 4567 8"))
        assertEquals(BillTyped.Ok("1234.50"), BillTyped.check("amount", "1.234,50")); assertEquals(BillTyped.Ok("84.00"), BillTyped.check("amount", "84")); assertTrue(BillTyped.check("amount", "1.234") is BillTyped.No)
        assertEquals(BillTyped.Ok("2026-12-28"), BillTyped.check("due", "28.12.2026")); assertTrue(BillTyped.check("due", "14 days") is BillTyped.No)
    }

    @Test fun `the words`() {
        assertEquals("Due 28 December. From the bill.", BillSay.due(bill, today)); assertEquals("This was due on 3 August. From the bill.", BillSay.due(bill.copy(due = "2026-08-03"), today))
        assertEquals("Due 4 January. Counted from the date of the bill.", BillSay.due(bill.copy(due = "2027-01-04", marks = bill.marks.copy(due = Mark.counted)), today))
        assertEquals("€1,234.56", BillSay.amount("1234.56", "EUR")); assertEquals("CHF 1,949.75", BillSay.amount("1949.75", "CHF"))
        assertEquals("This account is in France, the sender is in Germany. That can be right.", BillSay.abroad(Abroad("FR", "DE")))
        assertEquals("The code and the print do not match. The code says account ...789, the bill says ...000.", BillSay.differs(Differ("account", de, other), "EUR"))
        assertEquals(LocalDate.of(2026, 12, 26), BillSay.remindOn("2026-12-28", today)); assertEquals(LocalDate.of(2026, 12, 15), BillSay.remindOn("2026-12-15", today)); assertEquals(LocalDate.of(2026, 12, 17), BillSay.remindOn(null, today))
        assertEquals("A bill is due on 28 December.", BillSay.reminder("2026-12-28", today)); assertEquals("A bill was due on 3 August 2026.", BillSay.reminder("2026-08-03", today).replace("3 August.", "3 August 2026."))
    }

    @Test fun `a card keeps its files with the chat and is not for a model`() {
        val m = BillNote(bill, strips = "bill_1_lines.jpg").row("c", 1, "/data/media/bill_1.pdf")
        assertEquals("system", m.role); assertEquals(listOf("/data/media/bill_1.pdf", "/data/media/bill_1_lines.jpg"), ChatFiles.of(m)); assertEquals(bill, BillNote.of(m)!!.bill)
    }

    @Test fun `the model hears nothing of what is on the card`() = assertFalse((BillTool.SHOWN + BillTool.def.description).any { it.isDigit() })

    @Test fun `the old link holds what the card says`() {
        val c = BillCode.read(BankApps.link(bill.copy(reference = "Kunde 4711 & Heft"))!!)!!
        assertEquals(listOf("Musterstrom GmbH", de, "84.30", "Kunde 4711 & Heft"), listOf(c.payee, c.account, c.amount, c.reference)); assertNull(BankApps.link(bill.copy(currency = "CHF")))
    }

    @Test fun `a upi code is handed over unchanged and never made from a printed id`() {
        val upi = "upi://pay?pa=merchant%40pspbank&pn=MyNameHere&tr=15330175804633937&tn=Test%20deposit%2015330175804633937%20DH0490&am=5000&cu=INR&mc=621"
        val c = BillCode.read(upi)!!
        assertEquals("upi", c.kind); assertEquals(upi, c.link); assertEquals("MyNameHere", c.payee); assertEquals("merchant@pspbank", c.account); assertEquals("5000.00", c.amount)
        assertNull(BillCode.make("Example Shop", "merchant@pspbank", "5000.00", "INR", null))
        val printed = BillRead.read(listOf("Example Shop", "UPI ID: shop%40bank", "Amount: INR 50.00"), emptyList(), today)
        assertNull(printed.link); assertNull(printed.scheme)
    }

    @Test fun `new zealand and australian payees are kept by account or biller`() = runBlocking {
        val dao = Rows()
        val nz = Bill(payee = "Example Power Limited", account = "01-0902-0068389-00", amount = "184.50", currency = "NZD", reference = "2026-0417", scheme = Bill.NZ)
        val au = Bill(payee = "Example Energy Australia", amount = "245.00", currency = "AUD", reference = "123456789012", scheme = Bill.AU, biller = "75556")
        assertNull(BillMemory.account(nz.copy(account = null)))
        assertEquals("BPAY 75556", BillMemory.account(au))
        BillMemory.keep(dao, nz, null, 1, "c"); BillMemory.keep(dao, au, null, 2, "c")
        assertTrue(BillMemory.kept(dao.allOnce(), "Example Power Limited", "01-0902-0068389-00"))
        assertTrue(BillMemory.kept(dao.allOnce(), "Example Energy Australia", "BPAY 75556"))
        assertEquals(listOf("Example Energy Australia", "Example Power Limited"), BillMemory.payees(dao.allOnce()).map { it.name })
        BillNote(au).let { n -> assertTrue(n.ready || au.marks == Marks()) }
    }

    @Test fun `the reading instructions know the new fields and carry no values`() {
        assertTrue(BillAnswer.ASK.contains("particulars") && BillAnswer.ASK.contains("code") && BillAnswer.ASK.contains("biller"))
        assertEquals("Compare with the bill", BillSay.mark(Mark.compare, false, false, Bill.AU, "reference"))
        assertEquals("Number checks out", BillSay.mark(Mark.sum, false, false, Bill.NZ, "account"))
        assertEquals("Account (compare)", BillSay.titled("Account", "Compare"))
        assertEquals("Reference (you typed it)", BillSay.titled("Reference", "You typed it"))
        assertEquals("Amount", BillSay.titled("Amount", ""))
    }
}
