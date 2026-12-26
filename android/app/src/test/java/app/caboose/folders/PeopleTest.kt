package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Ages, days and the pages of Your people, as people.json says. The iPhone reads the same cases. */
class PeopleTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/people.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(all.text("today"))
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.each(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.lines(k: String) = this[k]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun day(s: String) = LocalDate.parse(s)
    private fun entries(o: JsonObject) = o.each("entries").map { e ->
        FolderEntry(id = e["id"]!!.jsonPrimitive.long, kind = e.text("kind"), label = e.text("label"), words = e.text("words"), value = e.text("value"), due = e.text("due"), about = e["about"]?.jsonPrimitive?.long ?: 0,
            quote = "", source = FolderEntry.ADDED, at = day(e.text("on").ifEmpty { "2026-12-16" }).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli())
    }
    private fun book(o: JsonObject) = People.Book(entries(o), today, ZoneOffset.UTC)
    private fun row(r: People.Row) = listOf(r.title, r.line, r.extra).filter { it.isNotEmpty() }.joinToString(" | ")
    private fun page(p: People.Page) = listOfNotNull(p.role.ifEmpty { null }, p.moment?.let { "! " + row(it) }) + p.parts.flatMap { s -> listOf("# ${s.head}") + s.rows.map { (if (s.ticks) "[ ] " else "") + row(it) } }

    @Test fun aTypedBirthdayIsUnderstood() = all.each("births").forEach { c ->
        val b = People.birth(c.text("text"), today, c["us"]?.jsonPrimitive?.boolean == true)
        assertEquals(c.text("text"), c.text("value") to c.text("echo"), b?.value.orEmpty() to b?.echo.orEmpty())
    }
    @Test fun agesAreCounted() = all.each("ages").forEach { c ->
        assertEquals("$c", c.text("age"), People.age(c.text("value"), day(c.text("on").ifEmpty { c.text("today") }), day(c.text("today"))))
    }
    @Test fun theNextBirthday() = all.each("next").forEach { c -> assertEquals("$c", c.text("next"), People.next(c.text("value"), day(c.text("today")))?.toString().orEmpty()) }

    @Test fun theListAndWhatComesUp() = all.each("books").forEach { c ->
        val b = book(c)
        assertEquals(c.text("name"), c.lines("coming"), b.coming.map(::row))
        assertEquals(c.text("name"), c.lines("all"), b.all.map(::row))
        assertEquals(c.text("name"), c.text("stand"), b.stand)
        c["away"]?.let { assertEquals(c.lines("away"), b.away.map { it.name }) }
    }
    @Test fun aPageForEachPerson() = all.each("books").forEach { c -> val b = book(c)
        c["pages"]!!.jsonObject.forEach { (id, l) -> assertEquals("${c.text("name")}, $id", l.jsonArray.map { it.jsonPrimitive.content }, page(b.page(b.person(id.toLong())!!))) }
    }
    @Test fun theSearch() = all.each("books").forEach { c -> val b = book(c)
        c["find"]?.jsonObject?.forEach { (words, l) -> assertEquals(words, l.jsonArray.map { it.jsonPrimitive.content }, b.find(words).map(::row)) }
    }
    @Test fun whoComesFromTheContactsAndTheCalendar() { val c = all["take"]!!.jsonObject; val now = LocalDate.parse("2026-12-26")
        for (b in c.each("births")) assertEquals(b.text("date"), b.text("value"), PeopleTake.birth(b.text("date"), now))
        for (t in c["names"]!!.jsonArray.map { it.jsonArray }) assertEquals("$t", t[1].jsonPrimitive.content, PeopleTake.name(t[0].jsonPrimitive.content))
        for (t in c["titles"]!!.jsonArray.map { it.jsonArray }) assertEquals("$t", t[1].jsonPrimitive.contentOrNull, PeopleTake.whose(t[0].jsonPrimitive.content))
        val book = People.Book(entries(c), now, ZoneOffset.UTC); val found = c.each("found").map { PeopleTake.Found(it.text("name"), it.text("birth")) }
        assertEquals(c.lines("expect"), PeopleTake.entries(found, book).map { l -> l.joinToString(", ") { e -> if (e.kind == People.PERSON) "person ${e.value}" else (if (e.about > 0) "${e.about}: " else "") + "birthday ${e.value}" } })
        assertEquals(c.text("said"), PeopleTake.said(PeopleTake.fresh(found, book)))
    }

    @Test fun whoseBirthdayIsNext() { val c = all["birthdays"]!!.jsonObject
        assertEquals(c.lines("expect"), People.Book(entries(c), day(c.text("today")), ZoneOffset.UTC).birthdays.map { "${it.day} | ${it.title} | ${it.from}" }) }

    @Test fun whatAChatReads() { val c = all["told"]!!.jsonObject; assertEquals(c.lines("lines"), book(c).told(listOf(c["first"]!!.jsonPrimitive.long))) }
    @Test fun whoIsAskedAbout() { val c = all["told"]!!.jsonObject; val b = book(c)
        c["asked"]!!.jsonObject.forEach { (text, l) -> assertEquals(text, l.jsonArray.map { it.jsonPrimitive.long }, b.asked(text)) }
        c["named"]!!.jsonObject.forEach { (text, l) -> assertEquals(text, l.jsonArray.map { it.jsonPrimitive.long }, b.there(text).filter { b.written(it, text) }.map { it.id }) }
        assertEquals(c.lines("alone"), b.told(listOf(1L), alone = true))
    }

    @Test fun aPersonGoesWithAllThatIsAboutThem() {
        val b = book(all.each("books").first())
        assertEquals(setOf(13L, 14, 15, 16, 17, 18, 19, 20, 21, 22), b.person(13)!!.all.map { it.id }.toSet())
        assertEquals(13L, b.of(16)?.id)
    }
}
