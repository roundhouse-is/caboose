package app.caboose.folders

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** Whom a message is about, and what of it is kept, as people-notes.json says. The iPhone reads the same cases. */
class PeopleNoteTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/people-notes.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(all.text("today"))
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun entries(o: JsonObject, k: String) = o[k]!!.jsonArray.map { it.jsonObject }.map { e ->
        FolderEntry(id = e["id"]!!.jsonPrimitive.long, kind = e.text("kind"), label = e.text("label"), words = e.text("words"), value = e.text("value"), about = e["about"]?.jsonPrimitive?.long ?: 0,
            quote = "", source = FolderEntry.ADDED, at = today.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli())
    }
    private val book = People.Book(entries(all, "entries"), today, ZoneOffset.UTC)

    private fun shown(c: JsonObject): List<String> {
        val text = c.text("text"); val say = c["other"]?.let { PeopleNote.Say(it.jsonPrimitive.double, c["worth"]!!.jsonPrimitive.double, c["private"]!!.jsonPrimitive.double, c["doubt"]?.jsonPrimitive?.double ?: 0.1, c["plain"]?.jsonPrimitive?.double ?: 0.1) }
        if (!PeopleNote.reads(text, book, say)) return listOf("not read")
        return PeopleNote.of("${c["raw"]}", text, book, today, say)!!.map { PeopleNote.settled(it, c["odds"]?.jsonObject?.mapValues { (_, v) -> v.jsonPrimitive.double }) }.map { f ->
            val card = PeopleCard(1, 1, if (f.state == PeopleNote.KEEP) PeopleCard.KEPT else f.state, f.person, f.name, f.notes, f.options, f.secret)
            assertEquals(card, PeopleCard.of(card.text()))
            PeopleCard.title(card) + (if (f.secret) ", private" else "") + (if (f.options.isEmpty()) "" else " " + f.options.map { book.person(it)!!.name }) + " | " + f.notes.joinToString(" | ") { "${it.head}: ${it.line(today)}" }
        }
    }

    @Test fun whomAMessageIsAbout() {
        val wrong = all["cases"]!!.jsonArray.map { it.jsonObject }.mapNotNull { c -> val got = shown(c); if (got == c["expect"]!!.jsonArray.map { it.jsonPrimitive.content }) null else "${c.text("text")} (${c.text("why")}): $got" }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun undoTakesBackOnlyWhatTheCardWrote() = all["undo"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        val card = PeopleCard(1, 1, PeopleCard.KEPT, c["person"]!!.jsonPrimitive.long, "Nora", emptyList(), added = c["added"]!!.jsonArray.map { it.jsonPrimitive.long }, was = entries(c, "was"), wrote = entries(c, "wrote"))
        val b = card.back(entries(c, "held")); val name = c.text("name")
        assertEquals(name, c["put"]!!.jsonArray.map { it.jsonPrimitive.content } to c["drop"]!!.jsonArray.map { it.jsonPrimitive.long }.toSet(), b.put.map { it.value } to b.drop)
        assertEquals(name, c.text("title") to c.text("stay"), PeopleCard.title(card.copy(state = PeopleCard.UNDONE, all = b.all)) to b.stay)
    }

    @Test fun anotherBirthdayTakesThePlaceOfTheOneOnThePage() {
        val lea = book.person(5)!!
        val (change, add) = PeopleNote.entries(listOf(PersonNote(People.DATE, value = "1990-06-12", label = People.BIRTHDAY), PersonNote(People.PERSON, "son", "Tobi", due = "age:4")), lea, today)
        assertEquals(listOf(21L to "1990-06-12"), change.map { it.id to it.value })
        assertEquals(listOf(listOf("person" to 5L, "date" to PeopleWork.FIRST)), add.map { l -> l.map { it.kind to it.about } })
    }
}
