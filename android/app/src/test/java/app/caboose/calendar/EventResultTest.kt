package app.caboose.calendar

import app.caboose.data.Message
import app.caboose.net.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** What the calendar acts of a chat come to, by the cases that both apps read. */
class EventResultTest {
    private val zone = ZoneId.of("Europe/Berlin"); private val now = ms("2026-12-28T12:00")
    private val all = Json.parseToJsonElement(javaClass.getResource("/event-result.json")!!.readText()).jsonObject
    private fun ms(s: String) = if ('T' in s) LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli() else LocalDate.parse(s).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.l(k: String) = s(k)?.toLong() ?: 0
    private fun seen(o: JsonObject?) = Seen(o?.s("title") ?: "Cello lesson", ms(o?.s("start") ?: "2027-01-07T16:15"), ms(o?.s("end") ?: "2027-01-07T17:00"), o?.s("allDay") == "true", o?.s("place").orEmpty(), remind = o?.s("remind")?.toInt())
    private fun written(o: JsonObject): Written { val s = seen(o["seen"]?.jsonObject)
        return Written(o.l("id"), s.title, s.begin, how = o.s("how").orEmpty(), seen = s, from = o["from"]?.jsonObject?.let(::seen), on = o.l("on"), instead = o.s("instead").orEmpty()) }
    private fun rows(c: JsonObject) = c["rows"]!!.jsonArray.map { it.jsonObject }.map { r ->
        val made = r["made"]?.jsonArray?.map { written(it.jsonObject) }
        Message(id = r.l("id"), conversationId = "c", role = if (r.s("user") == "true") "user" else if (made != null) "system" else "assistant", content = r.s("content") ?: "Words", createdAt = 1, kind = r.s("kind") ?: if (made != null) CalendarAdd.KIND else "text", made = made?.let { Json.encodeToString(it) })
    }

    /** The words of an Undo that went through in part, for one, two and three events on each side: one case file, the same words on the iPhone. */
    @Test fun theWordsOfAnUndoInPartAreThoseOfBothPhones() {
        for (c in all["undoInPart"]!!.jsonArray.map { it.jsonObject }) {
            fun l(k: String) = c[k]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(c.s("name"), c.s("want"), CalendarAdd.part(l("back"), l("stands"), c.s("unreached") == "true"))
        }
    }

    @Test fun oneCardForEachAnswer() {
        for (c in all["groups"]!!.jsonArray.map { it.jsonObject }) {
            val got = EventResults.of(rows(c)).map { g -> buildJsonObject { put("at", g.at); put("rows", JsonArray(g.rows.map { JsonPrimitive(it.id) })); put("step", JsonArray(g.step.map { JsonPrimitive(it.id) })); put("events", JsonArray(g.events.map { JsonPrimitive(it.key) })); put("whole", g.whole) } }
            assertEquals(c.s("name"), c["want"]!!.jsonArray.toList(), got)
        }
    }

    /** A later answer made it the time that the source has: the card before it no longer says that the source has another one, and offers no tap for it. */
    @Test fun anOlderCardKeepsNoNoteOfATimeThatALaterAnswerSet() {
        val one = Written(1, "Cello lesson", ms("2027-01-07T16:15"), "call", seen = seen(null), says = "The mail says 16:15.", better = listOf("16:15"))
        val e = KeptEvent(listOf(KeptEvent.Act(Message(id = 1, conversationId = "c", role = "system", content = "Added", createdAt = 1), one)))
        assertEquals(one, e.says(one)); assertEquals(one, e.says(null)); assertNull(e.says(one.copy(says = "", better = emptyList(), call = "later")))
    }

    @Test fun theWordsOfAChange() {
        for (c in all["changes"]!!.jsonArray.map { it.jsonObject }) { val a = seen(c["from"]!!.jsonObject); val b = seen(c["to"]!!.jsonObject)
            assertEquals(c.s("was"), EventResults.was(a, b, now, zone)); assertEquals(c.s("saved"), EventResults.saved(a, b, now, zone)); assertEquals(c.s("wanted"), EventResults.wanted(a, b, now, zone)) }
        for (c in all["did"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("words"), EventResults.did(EventResults.of(rows(c)).single(), c["auto"]!!.jsonPrimitive.boolean, now, zone))
    }

    @Test fun whatIsTheSameStandsOnceOverALongList() {
        for (c in all["alike"]!!.jsonArray.map { it.jsonObject }) assertEquals(c.s("words"), EventResults.alike(c["days"]!!.jsonArray.map { it.jsonPrimitive.content }.map { d -> Seen("Cello lesson", ms("${d}T16:15"), ms("${d}T17:00")) }, now, zone))
    }

    @Test fun theNextMessageCarriesATapAlong() {
        val id = Regex("\\{id: [^}]+\\}")
        for (c in all["tail"]!!.jsonArray.map { it.jsonObject }) {
            // The name of the event is made from its number and its time, so the cases have none.
            val names = mapOf("16:30" to "phone:7", "16:15" to "phone:7"); fun named(t: String) = t.replace("{id: ID}", "{id: ${EventId.of("phone:7", "Cello lesson", ms("2027-01-07T" + names.keys.first { "$it to" in t }))}}")
            val told = c["told"]!!.jsonArray.map { named(it.jsonPrimitive.content) }
            assertEquals(c.s("name"), if ("ID" in c.s("says")!!) named(c.s("says")!!) else c.s("says"), EventResults.tail(rows(c), told, zone).also { if (it.isNotEmpty() && "is out" !in it) assertTrue(id.containsMatchIn(it)) })
        }
    }
}
