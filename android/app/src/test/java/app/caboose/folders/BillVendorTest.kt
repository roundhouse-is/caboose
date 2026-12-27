package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** What an answer about one bill of a company does to its others. The iPhone runs the same cases. */
class BillVendorTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/bills-vendor.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(all.getValue("today").jsonPrimitive.content); private val zone = ZoneOffset.UTC; private val json = Json { ignoreUnknownKeys = true }
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.sub(k: String) = (this[k] as? JsonObject) ?: JsonObject(emptyMap())
    private val base = all.sub("base")
    private fun bill(answer: String, over: JsonObject) = json.decodeFromJsonElement(FolderBill.Info.serializer(), JsonObject(base + all.sub("doubts").sub(answer) + over))
    private fun step(n: Long, i: FolderBill.Info) = FolderEntry(id = n, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Total", source = FolderEntry.MAIL, sourceId = n, at = at(n), plan = FolderBill.write(i))
    private fun at(n: Long) = today.minusDays(5).atStartOfDay(zone).toInstant().toEpochMilli() + n
    private fun mail(n: Long, text: String) = FolderMail(id = n, folderId = 1, account = "g1", box = "all", uid = n, sender = "bill@energy.example", subject = "Bill", at = at(n), text = text, place = FolderMail.IN, readAt = at(n), foundAt = at(n))
    /** The word of the person about [e], as the folder keeps it. */
    private fun told(e: FolderEntry, a: String, alone: Boolean = false): List<FolderEntry> = listOf((if (a == "paid") e else BillVendor.told(e, a)).let { x -> if (alone) x.copy(plan = FolderBill.write(FolderBill.of(x)!!.copy(alone = true))) else x }) +
        if (a != "paid") emptyList() else listOf(FolderEntry(id = e.id + 1000, folderId = 1, kind = "event", label = FolderEntry.DONE, words = FolderState.did(BillVendor.free(e).words), quote = "Done", source = FolderEntry.SAID, sourceId = -9, at = at(2000), fix = FolderEntry.MINE, fixedAt = at(2000), plan = BillMail.writePaid(BillMail.PaidProof(undated = true, step = e.id))))
    private fun follow(mails: List<FolderMail>, l: List<FolderEntry>): List<FolderEntry> { val new = BillVendor.follow(mails, l, zone, today).associateBy { it.id }; return l.map { new[it.id] ?: it } }
    private fun cases(mails: List<FolderMail>, l: List<FolderEntry>) = BillCases.of(FolderState(mails, l, zone), zone, today)

    @Test fun `an answer counts for the next bill of the company, or it asks again`() = all.getValue("rows").jsonArray.map { it.jsonObject }.forEach { r ->
        val id = r.str("id"); val a = r.str("answer"); val expect = r.getValue("expect").jsonPrimitive.boolean; val said = r.sub("said")
        val one = step(1, bill(a, JsonObject(said - "alone"))); val two = step(2, bill(a, r.sub("next")))
        val mails = listOf(mail(1, all.str("text")), mail(2, if ("text" in r) r.str("text") else all.str("text")))
        val before = told(one, a, alone = "alone" in said) + two; val after = follow(mails, before)
        assertEquals(id, if (expect) a else "", FolderBill.of(after.first { it.id == 2L })!!.follows)
        // What the person answered about is not touched, nor is a bill that does not follow.
        assertEquals(id, before.filter { it.id != 2L || !expect }, after.filter { it.id != 2L || !expect })
        if (expect) {
            val c = cases(mails, after).firstOrNull { it.id == 2L }; assertNull(id, c?.let(BillsPage::need)); assertEquals(id, a == BillVendor.NOTHING, c == null); assertEquals(id, a == BillVendor.NO_DAY, c?.open == true)
            assertEquals(id, 1, BillVendor.others(after, 1, today)!!.size); assertEquals(id, after, follow(mails, after))
            assertFalse(id, c != null && "mail" in c.state)
        } else assertEquals(id, two, BillVendor.free(after.first { it.id == 2L }))
        // Without the answer everything is as it was, and taken back it asks both times.
        assertEquals(id, listOf(one, two), follow(mails, after.filter { it.id <= 2 }.map { if (it.id == 1L) one else it }))
        if (expect) { val back = BillVendor.back(after, 1).associateBy { it.id }; assertEquals(id, listOf(one, two), follow(mails, after.map { back[it.id] ?: it })) }
        if (expect) { val back = BillVendor.back(after, 2).associateBy { it.id }; val l = follow(mails, after.map { back[it.id] ?: it }); assertEquals(id, two, l.first { it.id == 2L }); assertEquals(id, a, BillVendor.answer(FolderBill.of(l.first { it.id == 1L })!!)) }
    }

    @Test fun `the receipt says for how many others it counts`() = all.getValue("receipts").jsonArray.map { it.jsonObject }.forEach { r -> assertEquals(r.str("text"), BillVendor.receipt(r.str("said"), (r["others"] as? JsonArray)?.map { it.jsonPrimitive.content }, "Riverside Energy")) }

    /** The same numbers on both phones. */
    private class Dice(var n: Long) { fun of(most: Int): Int { n = (n * 1_103_515_245L + 12_345L) and 0x7fffffffL; return ((n shr 8) % most).toInt() }; fun <T> one(l: List<T>) = l[of(l.size)]; fun <T> mixed(l: List<T>): List<T> { val o = l.toMutableList(); for (i in o.size - 1 downTo 1) { val k = of(i + 1); val x = o[i]; o[i] = o[k]; o[k] = x }; return o } }

    @Test fun `any answers, papers and order of arrival give the same bills, and none that has another reason to be paid or hidden`() {
        val asks = listOf(BillVendor.NO_DAY, BillVendor.TAKEN, BillVendor.NOTHING); var followed = 0
        for (seed in 1L..400L) {
            val d = Dice(seed * 7_919); val two = listOf(d.one(asks), d.one(asks))
            fun over(vararg p: Pair<String, String>) = JsonObject(p.associate { it.first to JsonPrimitive(it.second) })
            val bills = (1L..(4 + d.of(5)).toLong()).associateWith { n ->
                val a = d.one(two); val i = bill(a, over("payee" to d.one(listOf("Riverside Energy", "Riverside Energy", "Riverside Energy", "Riverside Energy", "Quill Books", "")), "account" to d.one(listOf("", "", "", "DE89370400440532013000", "FR1420041010050500013M02606")), "number" to "N-$n", "amount" to d.one(listOf("${20 + n}.00", "${20 + n}.00", "${20 + n}.00", "240.00")), "paperWord" to d.one(listOf("Credit note", "Credit note", "Credit note", "")),
                    "kind" to d.one(listOf("", "", "", "reminder")), "section" to d.one(listOf("subscriptions", "subscriptions", "subscriptions", "subscriptions", "medical", "")), "due" to if (a == BillVendor.NO_DAY) d.one(listOf("", "", "2027-01-10")) else ""))
                (if (d.of(5) == 0) i.copy(money = "open") else i).copy(join = BillJoin.NEW) to a }
            val mails = bills.map { (n, b) -> mail(n, "${b.first.payee}\nInvoice\nTotal ${b.first.amount} EUR") }; val steps = bills.map { (n, b) -> step(n, b.first) }
            val said = bills.filter { (_, b) -> BillVendor.asks(b.first) == b.second && d.of(3) == 0 }.keys
            fun all(gone: Set<Long> = emptySet()) = follow(mails, steps.flatMap { e -> if (e.id in said && e.id !in gone) told(e, bills.getValue(e.id).second) else listOf(e) })
            val whole = all(); val name = "seed $seed"
            // Bill by bill and answer by answer, in another order, with a look at the others after each.
            var now = emptyList<FolderEntry>(); val late = ArrayList<Long>()
            for (n in d.mixed(bills.keys.toList())) {
                now = follow(mails, now + steps.first { it.id == n }); if (n in said) { if (d.of(2) == 0) late += n else now = follow(mails, now.filter { it.id != n } + told(now.first { it.id == n }, bills.getValue(n).second)) }
            }
            for (n in d.mixed(late)) now = follow(mails, now.filter { it.id != n } + told(now.first { it.id == n }, bills.getValue(n).second))
            assertEquals(name, whole.sortedBy { it.id }, now.sortedBy { it.id })
            for (e in whole.filter { it.id in bills }) {
                val (i, a) = bills.getValue(e.id); val x = FolderBill.of(e)!!
                if (x.follows.isEmpty()) { if (e.id !in said) assertEquals(name, steps.first { it.id == e.id }, e); continue }
                followed++; assertEquals(name, a, x.follows); assertFalse(name, e.id in said)
                val from = said.map { it to bills.getValue(it) }.filter { (_, b) -> b.second == a && b.first.payee == i.payee && b.first.kind.isEmpty() }.map { it.second.first }
                assertTrue(name, from.isNotEmpty() && i.payee.isNotEmpty() && i.kind.isEmpty() && i.due.isEmpty() && (a == BillVendor.NO_DAY || i.account.isEmpty() || from.any { it.account == i.account }))
                if (a == BillVendor.TAKEN) assertTrue(name, from.any { BillTotals.cents(i.amount)!! <= 2 * BillTotals.cents(it.amount)!! })
                if (a != BillVendor.NO_DAY) assertEquals(name, json.decodeFromJsonElement(FolderBill.Info.serializer(), JsonObject(base + this.all.sub("doubts").sub(a))).money, i.money)
                if (a == BillVendor.NOTHING) assertTrue(name, i.section !in setOf("medical", "") && i.paperWord.isNotEmpty())
                assertEquals(name, steps.first { it.id == e.id }, BillVendor.free(e))
            }
            // Each answer taken away again, with Undo, leaves what the others say, and the last one leaves nothing.
            for (n in said) { val undone = follow(mails, whole.filter { it.id != n + 1000 }.map { e -> if (e.id == n) steps.first { it.id == n } else e }); assertEquals(name, all(setOf(n)), undone) }
            assertEquals(name, steps, follow(mails, whole.filter { it.id in bills }.map { e -> if (e.id in said) steps.first { it.id == e.id } else e }))
        }
        assertTrue("$followed", followed > 100)
    }

    private fun one(o: JsonObject) = json.decodeFromJsonElement(FolderBill.Info.serializer(), o)

    @Test fun `what the person called no bill stays out when it comes once more, and the bill of another month does not`() = all.getValue("again").jsonArray.map { it.jsonObject }.forEach { r ->
        val id = r.str("id"); val expect = r.getValue("expect").jsonPrimitive.boolean; val said = step(1, one(r.sub("said"))); val apart = (if ("sameDay" in r) 0L else r["apart"]?.jsonPrimitive?.long ?: 2L) * 86_400_000L
        val next = step(2, one(r.sub("next"))).let { it.copy(at = it.at + apart) }; val mails = listOf(mail(1, "Total"), mail(2, "Total"))
        val out = BillVendor.told(said, BillVendor.NO_BILL); val after = follow(mails, listOf(out, next)); val x = after.first { it.id == 2L }
        assertEquals(id, expect, x.gone); assertEquals(id, if (expect) BillVendor.NO_BILL else "", FolderBill.of(x)!!.follows); assertEquals(id, after, follow(mails, after)); assertEquals(id, next, BillVendor.free(x))
        fun back(n: Long) = BillVendor.back(after, n).associateBy { it.id }.let { b -> follow(mails, after.map { b[it.id] ?: it }) }
        // Taken back on the first one both are bills again, and on the second it alone is.
        assertEquals(id, listOf(said, next), back(1)); if (expect) back(2).let { l -> assertEquals(id, next, l.first { it.id == 2L }); assertTrue(id, l.first { it.id == 1L }.gone) }
    }

    @Test fun `two paid bills of nearly one name may be one, whichever came first`() = all.getValue("twice").jsonArray.map { it.jsonObject }.forEach { r ->
        val a = one(r.sub("a")); val b = one(r.sub("b")); val expect = r.getValue("expect").jsonPrimitive.boolean
        assertEquals(r.str("id"), expect, BillJoin.twice(a, b)); assertEquals(r.str("id"), expect, BillJoin.twice(b, a))
    }
}
