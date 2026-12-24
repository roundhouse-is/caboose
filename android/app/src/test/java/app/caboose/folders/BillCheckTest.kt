package app.caboose.folders

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** When a person is asked to look at the sum of a bill, and why (bills-check.json, which both apps are held to), for a new bill and for a kept one. */
class BillCheckTest {
    private val data = Json.parseToJsonElement(javaClass.getResource("/bills-check.json")!!.readText()).jsonObject
    private val today = LocalDate.parse("2026-12-22"); private val zone = ZoneId.of("UTC"); private val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun list(k: String) = data.getValue(k).jsonArray.map { it.jsonObject }
    private fun paper(c: JsonObject, id: Long = 1) = FolderPapers.added(1, FolderMail.CAMERA, "Scan", now, c.s("text")).copy(id = id, codes = FolderBill.keepCodes(c.getValue("codes").jsonArray.map { it.jsonPrimitive.content }))
    /** The step that the folder keeps of the paper of [c] when the server read [server], blank for nothing. */
    private fun step(c: JsonObject, server: String, m: FolderMail = paper(c)): FolderEntry {
        val said = BillPaper.Read(kind = BillPaper.PAY, payee = BillPaper.Field("Riverside Energy"), amount = BillPaper.Field(server), due = BillPaper.Field("2027-01-10"))
        return FolderBill.merge(m, emptyList(), FolderBill.read(m.text, today, said, FolderBill.codes(m)), said).single { FolderBill.of(it) != null }.copy(id = m.id)
    }
    /** [e] as version 0.18.1 kept it, which put this check on every sum that nothing else confirmed. */
    private fun old(e: FolderEntry, typed: Boolean = false) = e.copy(plan = FolderBill.write(FolderBill.of(e)!!.copy(check = !typed, why = "", noPay = "", typed = if (typed) listOf(FolderBill.AMOUNT) else emptyList())))
    private fun state(m: List<FolderMail>, l: List<FolderEntry>) = BillCases.of(FolderState(m, l, zone), zone, today)

    @Test fun `a plain bill is to pay next, and only a wrong sum is asked about`() {
        for (c in list("plain")) {
            val m = paper(c); val money = "${c.s("amount")} ${c.s("currency")}"
            // A sum that only the rules read is enough when the paper explains its other sums.
            step(c, "").let { e -> assertEquals("${c.s("name")}, alone", listOf(money, c.s("alone")), FolderBill.of(e)!!.let { listOf("${it.amount} ${it.currency}", it.why) }) }
            for (server in listOfNotNull(money, "".takeIf { c.s("alone").isEmpty() })) for (e in step(c, server).let { listOf(it, FolderBill.rechecked(listOf(old(it)), listOf(m)).single()) }) {
                val i = FolderBill.of(e)!!; val name = "${c.s("name")}, server \"$server\""; assertEquals(name, listOf(money, "", "false"), listOf("${i.amount} ${i.currency}", i.why, "${i.check}"))
                val x = state(listOf(m), listOf(e)); assertEquals(name, 1, BillsPage.next(x).size); assertTrue(name, BillsPage.needs(x).isEmpty()); assertEquals(name, "", BillsPage.notCounted(x))
                BillTotals.month(x, LocalDate.parse("2027-01-05")).let { l -> assertEquals(name, listOf(BillTotals.cents(c.s("amount"))) to 0, l.due.map { it.cents } to l.check.size) }
            }
            val wrong = step(c, "${c.s("wrong")} ${c.s("currency")}"); val again = FolderBill.rechecked(listOf(old(wrong)), listOf(m)).single()
            for (e in listOf(wrong, again)) { assertEquals("${c.s("name")}, a wrong sum", FolderBill.READINGS, FolderBill.of(e)!!.why); assertEquals(1, BillsPage.needs(state(listOf(m), listOf(e))).size) }
        }
    }

    @Test fun `a bill is asked about for a true reason, which its page names`() {
        val says = data.getValue("says").jsonObject; val misses = mutableListOf<String>()
        fun same(name: String, want: Any, got: Any) { if (want != got) misses += "$name: wanted $want, got $got" }
        for (c in list("cases")) {
            val name = c.s("name"); val want = c.getValue("want").jsonObject; val m = paper(c); val e = step(c, c.s("server")); val i = FolderBill.of(e)!!
            same(name, listOf(want.s("amount"), want.s("why"), "${want.s("why").isNotEmpty()}"), listOf(i.amount, i.why, "${i.check}"))
            if (i.check) same(name, says.s(i.why), BillsPage.checkWhy(i))
            val kept = FolderBill.rechecked(listOf(old(e)), listOf(m)).single(); val k = FolderBill.of(kept)!!
            same("$name, kept", listOf(want.s("amount"), c.s("kept"), "${c.s("kept").isNotEmpty()}"), listOf(k.amount, k.why, "${k.check}"))
            if (k.check) same("$name, kept", says.s(k.why), BillsPage.checkWhy(k))
            assertTrue("$name: looked at once", FolderBill.rechecked(listOf(kept), listOf(m)).isEmpty() && FolderBill.rechecked(listOf(e), listOf(m)).isEmpty())
            assertTrue("$name: a typed sum stays", FolderBill.rechecked(listOf(old(e, typed = true)), listOf(m)).isEmpty())
        }
        assertEquals("", misses.joinToString("\n"))
    }

    @Test fun `the kept bills lose a false question once, also without their paper and behind the words about the bill of the mail`() = runBlocking {
        val dao = FakeFolders(); val w = FolderWork(dao, { emptyList() }, { error("no model here") }, clock = { now }, zone = zone); val id = w.bills()
        val plain = list("plain").first(); val two = list("cases").first { it.s("name").startsWith("all is paid,") }
        suspend fun put(c: JsonObject, gone: Boolean = false, change: (FolderEntry) -> FolderEntry = { it }): Long { val m = paper(c, 0).copy(folderId = id); val n = dao.insertMail(m); val e = change(old(step(c, "", m.copy(id = n)))).copy(id = 0, folderId = id); if (gone) dao.updateMails(listOf(m.copy(id = n, text = ""))); return dao.insertEntries(listOf(e)).single() }
        val held = { e: FolderEntry -> val i = FolderBill.of(e)!!; e.copy(plan = FolderBill.write(i.copy(amount = "50.00", check = false, typed = listOf(FolderBill.AMOUNT), held = FolderBill.Held(listOf(FolderBill.AMOUNT), i.amount, i.currency, check = true)))) }
        val ids = listOf(put(plain), put(two), put(two, gone = true), put(plain, change = held)); suspend fun all() = dao.entriesOnce(id).associateBy { it.id }.let { l -> ids.map { FolderBill.of(l.getValue(it))!! } }
        w.recheckBills(); val (a, b, c, d) = all(); assertEquals(listOf("", FolderBill.SUMS, "", ""), listOf(a, b, c, d).map { it.why }); assertEquals(listOf(false, true, false, false), listOf(a, b, c, d).map { it.check })
        assertEquals("50.00", d.amount); assertEquals(false, FolderBill.released(d).check); assertEquals("48.50", FolderBill.released(d).amount)
        assertEquals("only the papers of these bills", 4, dao.loaded.size)
        val once = dao.entriesOnce(id); w.recheckBills(); assertEquals(once, dao.entriesOnce(id)); assertEquals("nothing is loaded again", 4, dao.loaded.size)
        assertNotNull(w.fillBill(id, ids[1], "66,00", "EUR")); all()[1].let { assertEquals(listOf("66.00", "", "false"), listOf(it.amount, it.why, "${it.check}")) }
    }
}
