package app.caboose.agent

import app.caboose.net.Json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** `past-chats.json` says what a search in past chats finds and which days a time means. The iPhone app runs the same cases. */
class PastChatsVectorsTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/past-chats.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private fun list(k: String) = all.getValue(k).jsonArray.map { it.jsonObject }
    private val zone = ZoneId.of(all.s("zone"))
    private val now = LocalDateTime.parse(all.s("now")).atZone(zone)
    private val lines = list("chats").associate { c ->
        c.s("id") to c.getValue("lines").jsonArray.map { it.jsonObject }.mapIndexed { i, l -> PastLine(i + 1L, l.s("role"), l.s("text"), LocalDate.parse(l.s("day")).atTime(10, 0).atZone(zone).toInstant().toEpochMilli(), l.getValue("again").jsonPrimitive.boolean) }
    }

    private fun find(c: JsonObject): String = runBlocking {
        val span = PastChats.span(c.s("from"), c.s("to"), now, DayOfWeek.MONDAY)
        PastChats.search(list("chats").map { PastChat(it.s("id"), it.s("title")) }, "me000000-9", c.s("words"), span, now, c.getValue("room").jsonPrimitive.int) { id -> lines.getValue(id).filter { it.createdAt >= span.from && it.createdAt < span.to } }
    }
    private fun days(c: JsonObject): Pair<String, String> = runCatching { PastChats.span(c.s("from"), c.s("to"), now, DayOfWeek.MONDAY) }.fold({ s ->
        fun day(ms: Long) = if (ms == 0L || ms == Long.MAX_VALUE) "open" else Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
        day(s.from) to day(s.to)
    }, { "refused" to "refused" })

    @Test fun theSameChatsAreFound() { for (c in list("cases").also { assertEquals(13, it.size) }) assertEquals(c.s("finds"), find(c)) }
    @Test fun aTimeMeansTheSameDays() { for (c in list("times").also { assertEquals(14, it.size) }) assertEquals(c.s("first") to c.s("end"), days(c)) }
}
