package app.caboose.folders

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The shared cases of `folder-work.json`, which the iPhone reads too. */
class FolderWorkTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-work.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.getValue("zone").jsonPrimitive.content)
    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val now = ms(doc.getValue("now").jsonPrimitive.content)
    private fun JsonObject.s(k: String) = this[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private fun list(o: JsonObject, k: String) = o.getValue(k).jsonArray.map { it.jsonPrimitive.content }

    private fun rows(o: JsonObject) = o.getValue("rows").jsonArray.map { r -> r.jsonObject.let {
        Exchanges.Row(it.s("id")!!, it.s("title").orEmpty(), it.s("line").orEmpty(), Exchanges.State.valueOf(it.s("state")!!.replaceFirstChar(Char::uppercase)), ms(it.s("at")!!))
    } }

    @Test fun workPartFollowsTheSharedCases() {
        for (el in doc.getValue("part").jsonArray) {
            val c = el.jsonObject; val id = c.s("id"); val rows = rows(c)
            for ((size, big) in listOf("normal" to false, "big" to true)) {
                val e = c.getValue(size).jsonObject; val p = Exchanges.part(rows, now, big)
                assertEquals("$id $size: shown", e.getValue("shown").jsonPrimitive.boolean, p.shown)
                assertEquals("$id $size: needs", list(e, "needs"), p.needs.map { it.id })
                assertEquals("$id $size: working", list(e, "working"), p.working.map { it.id })
                assertEquals("$id $size: recent", list(e, "recent"), p.recent.map { it.id })
                assertEquals("$id $size: summary", e.s("summary"), p.summary)
            }
        }
    }

    @Test fun showAllGroupsAndSearches() {
        for (el in doc.getValue("all").jsonArray) {
            val c = el.jsonObject; val rows = rows(c)
            val want = c.getValue("groups").jsonArray.map { g -> g.jsonObject.s("title")!! to list(g.jsonObject, "rows") }
            assertEquals(want, Exchanges.groups(rows, now).map { (t, l) -> t to l.map { it.id } })
            for (q in c.getValue("search").jsonArray) assertEquals("search ${q.jsonObject.s("q")}", list(q.jsonObject, "rows"), Exchanges.search(rows, q.jsonObject.s("q")!!).map { it.id })
        }
    }

    @Test fun thirtyMinutesOfQuietStartsANewExchange() {
        for (el in doc.getValue("startsNew").jsonArray) {
            val c = el.jsonObject
            assertEquals(c.s("id"), c.getValue("expect").jsonPrimitive.boolean, Exchanges.startsNew(ms(c.s("opened")!!), c.s("said")?.let(::ms) ?: 0, ms(c.s("at")!!)))
        }
    }

    @Test fun wordsOfTimes() {
        for (el in doc.getValue("stamp").jsonArray) el.jsonObject.let { assertEquals(it.s("expect"), Exchanges.stamp(ms(it.s("at")!!), now, zone)) }
        for (el in doc.getValue("started").jsonArray) el.jsonObject.let { assertEquals(it.s("expect"), Exchanges.started(ms(it.s("at")!!), now, zone)) }
        for (el in doc.getValue("closed").jsonArray) el.jsonObject.let { assertEquals(it.s("expect"), Exchanges.closed(ms(it.s("at")!!), now, zone)) }
    }

    @Test fun theLineOfARow() {
        for (el in doc.getValue("line").jsonArray) el.jsonObject.let { assertEquals(it.s("answer"), it.s("expect"), Exchanges.line(it.s("answer")!!, it.getValue("noted").jsonPrimitive.boolean)) }
    }

    @Test fun theWorkLineAndTheNotesInTheCard() {
        for (el in doc.getValue("workLine").jsonArray) el.jsonObject.let { c ->
            val working = c.getValue("rows").jsonArray.map { r -> r.jsonObject.let { Exchanges.Row("", it.s("title")!!, "", Exchanges.State.Working, ms(it.s("at")!!)) } }
            assertEquals(c.s("expect"), Exchanges.workLine(working, now, zone))
        }
        for (el in doc.getValue("extras").jsonArray) el.jsonObject.let { c ->
            assertEquals(list(c, "expect"), Exchanges.extras(list(c, "lines"), c.getValue("room").jsonPrimitive.int))
        }
    }

    @Test fun theNewLineStandsAboveTheFirstUnseenAnswer() {
        for (el in doc.getValue("newLine").jsonArray) el.jsonObject.let { c ->
            assertEquals(c.toString(), c["expect"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.int, Exchanges.newAt(list(c, "roles").map { it == "assistant" }, c.getValue("seen").jsonPrimitive.int))
        }
    }

    /** A notice of a question opens it in its folder's sheet while the folder is there, and as a chat once it is gone. */
    @Test fun aNoticeOpensAQuestionInItsFolder() {
        assertEquals(3L to "ask:c1", Exchanges.opens("c1", 3, Folder.KEPT))
        assertEquals(3L to "ask:c1", Exchanges.opens("c1", 3, Folder.CLOSED))
        assertNull("a deleted folder", Exchanges.opens("c1", 3, Folder.REMOVED))
        assertNull("a folder that is no longer there", Exchanges.opens("c1", 3, null))
        assertNull("a chat of Chats", Exchanges.opens("c1", 0, Folder.KEPT))
    }
}
