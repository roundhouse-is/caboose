package app.caboose.agent

import app.caboose.data.Memory
import app.caboose.folders.BillTotals
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** What Caboose counts in trips and bills, from the cases that both phones share. Most of them must not become a thing. */
class InsightsTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/insights.json")!!.readText()).jsonObject
    private val day = 86_400_000L; private val now = 1_000 * day
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.all(k: String) = (this[k] as? JsonArray).orEmpty()
    private fun JsonObject.words(k: String) = all(k).map { it.jsonPrimitive.content }
    private fun JsonObject.ids(k: String = "ids") = all(k).map { it.jsonPrimitive.long }
    /** All cases that go wrong are said at once. */
    private fun JsonObject.each(k: String, run: (JsonObject) -> Unit) { val l = all(k); assertTrue(l.isNotEmpty()); assertEquals("", l.mapNotNull { runCatching { run(it.jsonObject) }.exceptionOrNull()?.message }.joinToString("\n")) }
    private fun sum(s: String) = s.split(" ").let { if (it.size < 2) null to "" else BillTotals.cents(it[0]) to it[1] }

    private fun ride(s: String) = s.split("|").let { (p) -> val f = s.split("|"); val (cents, coin) = sum(f[6]); val (from, to) = f[2].split(">")
        Insights.Ride(p.toLong(), f[1], from, to, f[3], f[4].toLong(), f[5], cents, coin, f[7].split(",").filter { it.isNotEmpty() }) }
    private fun charge(s: String) = s.split("|").let { f -> val (cents, coin) = sum(f[4]); Insights.Charge(1, f[0], f[1], f[2], f[3], cents!!, coin) }
    private fun row(o: JsonObject) = Memory(o["id"]!!.jsonPrimitive.long, o.s("text").ifEmpty { text(o.s("key")) }, o.s("source"), o.b("pinned"), now - o["days"]!!.jsonPrimitive.long * day, never = o.b("never"), topic = "travel", key = o.s("key"),
        counted = if (o.s("source") == Insights.FOUND) Insights.Counted(o.s("line"), "", until = o.s("ended")).text else "", fresh = o.b("fresh"))
    private fun text(key: String) = when (key) { "train_time" -> "Trains after 8:00"; "trip_start" -> "Trips start at Nordheim Süd"; else -> key }

    @Test fun whatBecomesAThingAndWhatDoesNot() = v.each("find") { c ->
        val today = LocalDate.parse(c.s("today").ifEmpty { v.s("today") }); val kinds = c.words("kinds")
        val gone = (c["gone"] as? JsonObject)?.mapValues { LocalDate.parse(it.value.jsonPrimitive.content) }.orEmpty()
        val got = Insights.find(c.words("rides").map(::ride), c.words("bills").map(::charge), today, gone, c.words("own")).filter { kinds.isEmpty() || it.kind in kinds }
        val want = c.all("found").map { it.jsonObject }
        assertEquals(c.s("say"), want.map { it.s("key") }, got.map { it.key })
        want.zip(got).forEach { (w, g) ->
            assertEquals(c.s("say"), listOf(w.s("text"), w.s("line"), w.s("proof")), listOf(g.text, g.counted.line, g.counted.proof))
            if ("groups" in w) assertEquals(c.s("say"), w.words("groups"), g.counted.groups.map { "${it.name}: ${it.sum}" })
            if ("from" in w) assertEquals(c.s("say"), w.words("from"), g.counted.from.map { f -> listOf("${f.day} ${f.name}", f.sum, f.note).filter { it.isNotEmpty() }.joinToString(", ") })
            assertTrue("the whole of it goes along: ${g.text}", (g.text + ". " + g.counted.line).length <= 200)
        }
    }

    @Test fun whoThePersonIsByTheirAddresses() = v["along"]!!.jsonObject.each("own") { c -> assertEquals(c.s("say"), c.words("own"), Insights.own(c.words("of"))) }
    @Test fun whatComesNextAndWhatGoes() = v.each("next") { c ->
        val found = c.words("found").map { Insights.Finding(it, "travel", text(it), Insights.Counted("", "")) }
        val n = Insights.next(found, c.all("rows").map { row(it.jsonObject) }, (c["gone"] as? JsonObject)?.mapValues { now - it.value.jsonPrimitive.long * day }.orEmpty(), now)
        assertEquals(c.s("say"), listOf(c.s("add"), c.ids("update"), c.ids("drop")), listOf(n.add?.key.orEmpty(), n.update.map { it.id }, n.drop.map { it.id }))
        n.add?.let { assertTrue(it.fresh); assertEquals(AboutMe.FITS, AboutMe.lever(it)) }
    }
    @Test fun whatStandsOnTopOfThePage() = v.each("top") { c -> assertEquals(c.s("say"), c["top"]!!.jsonPrimitive.long, Insights.top(c.all("rows").map { row(it.jsonObject) }, now)?.id ?: 0) }

    @Test fun whatWasCountedGoesAlongWithItsNumbers() {
        val a = v["along"]!!.jsonObject; val rows = a.all("rows").map { row(it.jsonObject) }
        assertEquals(a.s("words"), AboutMe.atEnd(AboutMe.words(rows[0])))
        a.each("start") { assertEquals(it.s("say"), it.ids(), AboutMe.start(rows, it["room"]!!.jsonPrimitive.int, it.b("tells")).map { m -> m.id }) }
        a.each("tail") { assertEquals(it.s("say"), it.ids(), AboutMe.along(rows, it.s("text"), emptyMap(), 8).map { m -> m.id }) }
        val old = Insights.ended(rows[0].copy(counted = Insights.Counted(Insights.counted(rows[0])!!.line, "", from = listOf(Insights.From("2026-10-02", "A to B"), Insights.From("2026-12-04", "A to B"))).text))
        assertEquals(listOf(a.s("ended"), a.s("endedProof"), old), listOf(AboutMe.atEnd(AboutMe.words(old)), AboutMe.proof(old), Insights.ended(old)))
        a.each("gone") { c -> val now = listOf(rows[0].copy(never = c.b("never")).let { if (c.s("ended").isEmpty()) it else old })
            assertEquals(c.s("say"), c.words("gone"), AboutMe.gone(now, "", "[Background. Also known: ${c.s("words")}.]")); assertEquals(c.s("say") + ", in the start", c.words("gone"), AboutMe.gone(now, "Hello.\nKnown about the user:\n- ${c.s("words")}.\n\nMore.", "")) }
        a.each("sent") { val l = AboutMe.sent(rows, it.s("end")); assertEquals(it.s("say"), it.ids(), l.map { m -> m.id }); assertEquals(it.s("line"), AboutMe.sentLine(l.size)) }
    }
    @Test fun onlyMoneyIsAPrice() = v.each("paid") { c -> assertEquals(c.s("text"), c["cents"]?.jsonPrimitive?.long?.let { it to c.s("currency") }, Insights.paid(c.s("text"))) }
    @Test fun anUnlockedBackupHasWhatCountsAlwaysAndWhatWasTurnedDown() {
        val c = Insights.Counted("Line", "Proof", from = listOf(Insights.From("2026-12-04", "A to B", folder = 7, entry = 9)))
        val l = listOf(Memory(1, "Trains after 8:00", Insights.FOUND, createdAt = 1, key = "train_time", counted = c.text), Memory(2, "Trips start at Nordheim Süd", Insights.FOUND, createdAt = 1, never = true, key = "trip_start", counted = c.text), Memory(3, "Eats no meat", createdAt = 1))
        assertEquals("a folder has another number on another phone", c.copy(from = listOf(Insights.From("2026-12-04", "A to B"))).let { listOf(it, it, null) }, Insights.carried(l, true).map { Insights.counted(it) })
        assertFalse("folder" in Insights.carried(l, true)[0].counted)
        assertEquals(l.map { it.id }, Insights.carried(l, true).map { it.id }); assertEquals(listOf(l[1].copy(counted = ""), l[2]), Insights.carried(l, false))
        assertEquals("what counts always is there with its day, and without the tickets", listOf(Insights.Counted("Line", "Proof", until = "2026-12-04")), Insights.carried(listOf(l[0].copy(pinned = true)), false).map { Insights.counted(it) })
    }
}
