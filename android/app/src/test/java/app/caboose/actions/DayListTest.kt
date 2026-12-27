package app.caboose.actions

import app.caboose.calendar.MomentCard
import app.caboose.folders.Ahead
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The one list by day against the cases that the iPhone app reads too. All data is invented. */
class DayListTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/daylist.json")!!.readText()).jsonObject
    private val zone = ZoneId.of(doc.str("zone"))
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.list(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.words(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun JsonObject.flag(k: String) = this[k]?.jsonPrimitive?.boolean ?: false
    private fun at(s: String): ZonedDateTime = (if ('T' in s) LocalDateTime.parse(s) else LocalDate.parse(s).atTime(12, 0)).atZone(zone)

    private fun board(rows: List<JsonObject>, now: ZonedDateTime) = ActionRules.build(rows.map { o ->
        ActionInput(id = o.str("id"), kind = ActionKind.of(o.str("kind"))!!, title = o.str("title"), fromKind = "Folder", fromName = "Bike service", at = 0,
            dueDay = o.str("due").ifEmpty { null }?.let(LocalDate::parse), dueTime = o.str("time").ifEmpty { null }?.let(LocalTime::parse),
            target = if ("pickup" in o) ActionTarget.Pickup(o.str("id"), last = o.str("pickup") == "last", unsure = o.str("pickup") == "unsure") else ActionTarget.None, health = o.str("health"))
    }, now.toLocalDate())
    private fun one(o: JsonObject): Ahead.One {
        val start = at(o.str("start")); val timed = 'T' in o.str("start")
        return Ahead.One(MomentCard.Card(day = start.toLocalDate(), time = if (timed) start.toLocalTime().toString() else null, title = o.str("title"), booking = o.str("booking"), place = o.str("place"),
            entryId = o.getValue("entry").jsonPrimitive.long, folderId = 1, legType = o.str("type"), role = o.str("role").ifEmpty { "start" }, at = start.toInstant(), past = at(o.str("past")).toInstant(),
            closed = o.flag("closed"), cancelled = o.flag("cancelled"), asks = o.flag("asks")), hidden = o.flag("hidden"), covered = o.flag("covered"))
    }
    private fun name(i: DayList.Item) = i.key.replaceFirst(Regex("^(one|lost):1:"), "$1:")
    private fun order(b: DayList.Board) = b.sections.flatMap { s -> s.items.map { "${s.part.key}:${name(it)}" } }
    private fun hero(b: DayList.Board) = b.card?.let(::name).orEmpty()

    @Test fun `every case has its order`() {
        val wrong = ArrayList<String>(); val cases = doc.list("cases"); assertEquals(37, cases.size)
        for (c in cases) {
            val now = at(c.str("now")); val want = c.getValue("want").jsonObject; val id = c.str("id")
            fun same(what: String, a: Any?, b: Any?) { if (a != b) wrong += "$id $what: want $a, got $b" }
            val plain = board(c.list("rows"), now); val b = DayList.build(plain, c.list("booked").map(::one), c.list("lost").map(::one), now)
            same("order", want.words("order"), order(b)); same("hero", want.str("hero"), hero(b)); same("glance", want.str("glance"), DayList.glance(DayList.glances(c.list("booked").map(::one), now.toInstant(), zone), c.list("rows").filter { it.str("pickup") == "last" }.map { DayList.Next("Pick up a parcel", "", false, now.toLocalDate().atStartOfDay(zone).toInstant(), now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()) }, now.toInstant())?.words.orEmpty())
            if ("near" in want) same("near", want.words("near"), DayList.near(b).map(::name))
            same("count", want.getValue("count").jsonPrimitive.int, b.count); same("overdue", want.getValue("overdue").jsonPrimitive.int, b.overdue)
            same("later", want.str("later"), b.of(DayList.Part.LATER).let { if (it.isEmpty()) "" else DayList.later(it, now) })
            want["then"]?.jsonObject?.let { t -> same("then", t.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.long } }, b.items.filter { it.then.isNotEmpty() }.associate { name(it) to it.then.map { o -> o.card.entryId } }) }
            want["titles"]?.jsonObject?.forEach { (k, v) -> same("title", v.jsonPrimitive.content, b.items.first { name(it) == k }.one?.let(DayList::title)) }
            want["buttons"]?.jsonObject?.forEach { (k, v) -> same("button", v.jsonPrimitive.content, b.items.first { name(it) == k }.row?.button) }
            // No step, button, menu or count is lost against the list as it was.
            same("steps", plain.rows.toSet(), b.items.mapNotNull { it.row }.toSet()); same("each once", b.items.size, b.items.map { it.key }.toSet().size)
            same("spoken", b.sections.filter { it.part != DayList.Part.EARLIER }.sumOf { it.items.size }.coerceAtMost(12), DayList.lines(b, now).size)
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `the home screen goes on by itself`() {
        for (g in doc.list("glances")) {
            val all = DayList.glances(g.list("booked").map(::one), at(g.str("now")).toInstant(), zone)
            val want = g.getValue("want").jsonArray.map { l -> l.jsonArray.map { it.jsonPrimitive.content } }
            assertEquals(g.str("id"), want.map { (a, z, words) -> Triple(at(a).toInstant(), at(z).toInstant(), words) }, all.map { Triple(it.from, it.until, it.words) })
        }
    }

    /** The answer to "what is next" is for the person, so it names what the display hides. */
    @Test fun `an answer names the visit that the display hides`() {
        val now = at("2027-03-17T10:47"); val o = one(doc.list("cases").first { it.str("id") == "health-says-only-that" }.list("booked").first())
        assertEquals(listOf("- Today: 15:00 Dr. Wendel, blood test"), DayList.lines(DayList.build(board(emptyList(), now), listOf(o), emptyList(), now), now))
    }

    @Test fun `a locked folder has one line that says nothing`() {
        for (c in doc.list("shut")) {
            val now = at(c.str("now")); val want = c.getValue("want").jsonObject; val b = DayList.build(board(c.list("rows"), now), emptyList(), emptyList(), now); val shut = DayList.shut(b)
            assertEquals(c.str("id"), want.words("order"), order(shut)); assertEquals("${c.str("id")}, on Chats", want.words("near"), DayList.near(shut).map(::name))
            assertEquals("${c.str("id")}, the count", b.count to b.overdue, shut.count to shut.overdue)
            shut.of(DayList.Part.LATER).let { l -> if (l.isNotEmpty()) assertEquals("${c.str("id")}, later", want.str("later"), DayList.later(l, now)) }
        }
    }

    @Test fun `it holds still while it is looked at`() {
        for (h in doc.list("hold")) {
            val a = at(h.str("first")); val z = at(h.str("then")); val gone = h.words("closed").toSet(); val want = h.getValue("want").jsonObject
            val was = DayList.build(board(h.list("rows"), a), h.list("booked").map(::one), emptyList(), a)
            val new = DayList.build(board(h.list("rows").filter { r -> h.list("changed").none { it.str("id") == r.str("id") } } + h.list("changed") + h.list("late"), z), h.list("booked").filter { it.str("entry") !in gone }.map(::one), emptyList(), z)
            val held = DayList.hold(was, new)
            assertEquals(h.str("id"), want.words("order"), order(held)); assertEquals(h.str("id"), want.str("hero"), hero(held))
            assertEquals("${h.str("id")}, on coming back", h.words("again"), order(DayList.hold(null, new)))
        }
    }
}
