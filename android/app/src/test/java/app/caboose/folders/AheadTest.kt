package app.caboose.folders

import app.caboose.calendar.MomentCard
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

/** The two notices about bookings and the closings, in ahead.json, which the iPhone app reads too. */
class AheadTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/ahead.json")!!.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    private val birthdays = Json.parseToJsonElement(javaClass.getResource("/ahead.json")!!.readText()).jsonObject.getValue("birthdays").jsonObject

    @Test fun aBirthdayIsNamedTheEveningBefore() {
        val zone = ZoneId.of(birthdays.s("zone")); val blank = FolderEntry(kind = People.DATE, quote = "")
        val all = Ahead.birthdays(birthdays.getValue("birthdays").jsonArray.map { it.jsonObject }.map { People.Birthday(it.getValue("entry").jsonPrimitive.long, blank, "", java.time.LocalDate.parse(it.s("day")), it.s("title"), it.s("from")) }, 7, zone)
        for (l in birthdays.getValue("looks").jsonArray.map { it.jsonObject }) {
            val now = LocalDateTime.parse(l.s("now")).atZone(zone); val named = all.map { it.key }.filter { k -> l.all("named").any(k::startsWith) }.toSet()
            fun same(k: String, got: Ahead.Say?) { val want = l[k] ?: return; assertEquals("${l.s("now")} $k", (want as? JsonObject)?.let { w -> listOf("title", "text", "locked", "lockedText").map { w.s(it) } }, got?.let { listOf(it.title, it.text, it.locked, it.lockedText) }) }
            same("evening", Ahead.eveningOf(all, now.toLocalDate().plusDays(1), zone)); same("today", Ahead.morning(all, now, named, emptySet(), emptySet(), emptySet())); same("go", Ahead.go(all, now))
            if ("next" in l) assertEquals(l.s("next"), Ahead.next(all, now, Duration.ZERO, emptySet(), emptySet(), named)?.toLocalDateTime().toString())
        }
    }

    @Test fun eachLookGivesTheNoticesOfItsTime() {
        assertEquals(34, cases.size); val wrong = ArrayList<String>()
        fun assertEquals(about: String, want: Any?, got: Any?) { if (want != got) wrong += "$about\n  want $want\n  got  $got" }
        for (c in cases) {
            val zone = ZoneId.of(c.s("zone")); val state = FolderState(emptyList(), VectorEntries.ofRows(c.getValue("entries").jsonArray), zone)
            val all = Ahead.of(state, zone, c.all("cards").toSet(), c.all("ended").toSet(), hidden = c["hidden"]?.jsonPrimitive?.boolean == true)
            for (l in c.getValue("looks").jsonArray.map { it.jsonObject }) {
                val now = LocalDateTime.parse(l.s("now")).atZone(zone); val at = "${c.s("id")} ${l.s("now")}"
                fun same(k: String, got: Ahead.Say?) {
                    val want = l[k] ?: return
                    if (want is JsonNull) { assertEquals("$at $k", null, got?.title); return }
                    val w = want.jsonObject
                    assertEquals("$at $k", listOf("title", "text", "locked", "lockedText").map { w.s(it) }, got?.let { listOf(it.title, it.text, it.locked, it.lockedText) })
                    if ("quiet" in w) assertEquals("$at $k quiet", w["quiet"]!!.jsonPrimitive.boolean, got?.quiet)
                    if ("until" in w) assertEquals("$at $k until", w.s("until"), got?.until?.atZone(zone)?.toLocalDateTime().toString())
                    if ("lead" in w) assertEquals("$at $k lead", w.s("lead"), got?.lead)
                }
                same("evening", Ahead.eveningOf(all, now.toLocalDate().plusDays(1), zone))
                fun keys(k: String) = all.map { it.key }.filter { key -> l.all(k).any(key::startsWith) }.toSet()
                val gone = keys("gone"); val said = keys("said"); val named = keys("named")
                same("go", Ahead.go(all, now, gone = gone, said = said, named = named))
                same("today", Ahead.morning(all, now, named, said, gone, emptySet()))
                if ("next" in l) assertEquals("$at next", l.s("next"), Ahead.next(all, now, Duration.ZERO, said, emptySet(), named)?.toLocalDateTime()?.toString().orEmpty())
                val trip = FolderTrip.of(state, zone, least = 1); val terms = AgreementTerms.of(state.given, emptyList(), zone)
                if ("card" in l) assertEquals("$at card", l.s("card"), MomentCard.of(trip!!, terms, now.toInstant(), now.toLocalDate())?.title.orEmpty())
                if ("after" in l) assertEquals("$at after", l.s("after"), MomentCard.of(trip!!, terms, now.toInstant(), now.toLocalDate())?.after.orEmpty())
                if ("fuel" in l) assertEquals("$at fuel", l.s("fuel"), MomentCard.of(trip!!, terms, now.toInstant(), now.toLocalDate())?.fuel.orEmpty())
                if ("earlier" in l) assertEquals("$at earlier", l.all("earlier"), MomentCard.earlier(trip!!, terms, now.toInstant(), now.toLocalDate()).map { it.title })
            }
        }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    /** The phone that cannot ring on time asks to be woken half an hour sooner, and says it then. */
    @Test fun withoutExactAlarmsItComesHalfAnHourSooner() {
        val c = cases.first { it.s("id") == "only-a-train" }; val zone = ZoneId.of(c.s("zone")); val half = Duration.ofMinutes(30)
        val all = Ahead.of(FolderState(emptyList(), VectorEntries.ofRows(c.getValue("entries").jsonArray), zone), zone)
        val now = LocalDateTime.parse("2026-03-17T11:09").atZone(zone)
        assertEquals("2026-03-17T11:10", Ahead.next(all, now, half, emptySet(), emptySet())!!.toLocalDateTime().toString())
        assertEquals(null, Ahead.go(all, now, half)); assertEquals("Train at 12:40", Ahead.go(all, now.plusMinutes(1), half)!!.locked)
        assertTrue("on time it is not yet", Ahead.go(all, now.plusMinutes(1)) == null)
    }

    /** What the person closed is no news for the model: the list that goes with a reading is the same as before. */
    @Test fun aClosingChangesNoPromptAndNoSentence() {
        val rows = VectorEntries.ofRows(cases.first { it.s("id") == "picked-up-at-the-desk" }.getValue("entries").jsonArray).map { it.copy(fix = FolderEntry.MINE.takeIf { _ -> it.kind == Closing.KIND }.orEmpty()) }
        val before = rows.filter { it.kind != Closing.KIND }; val zone = ZoneId.of("Europe/Berlin")
        assertEquals(FolderRead.known(before), FolderRead.known(rows))
        fun state(l: List<FolderEntry>) = FolderState(emptyList(), l, zone)
        assertEquals(state(before).timeline.map { it.id }, state(rows).timeline.map { it.id })
        assertEquals("a reading drops nothing the person said", rows, FolderState.settle(rows, emptyList(), zone))
    }
}
