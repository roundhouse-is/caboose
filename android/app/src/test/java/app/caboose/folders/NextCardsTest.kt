package app.caboose.folders

import app.caboose.calendar.BringLines
import app.caboose.calendar.DayLookup
import app.caboose.calendar.MomentCard
import app.caboose.calendar.Moments
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The next booking and term cases in next-cards.json, which the iPhone app reads too. */
class NextCardsTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/next-cards.json")!!.readText()).jsonObject

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private fun JsonObject.all(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }

    private fun card(c: JsonObject): Pair<MomentCard.Card?, AgreementTerms.Result> {
        val zone = ZoneId.of(c.s("zone").orEmpty())
        val today = LocalDate.parse(c.s("today").orEmpty())
        val now = ZonedDateTime.of(LocalDate.parse(c.s("now").orEmpty().take(10)),
            java.time.LocalTime.parse(c.s("now").orEmpty().substringAfter('T')), zone)
        val entries = VectorEntries.ofRows(c.getValue("entries").jsonArray)
        val state = FolderState(emptyList(), entries, zone)
        val trip = FolderTrip.of(state, zone, least = 1, doubts = true)
        val terms = AgreementTerms.of(state.given, emptyList(), zone)
        val same = c["same"]?.jsonObject.orEmpty().mapValues { (k, v) -> (k to (v.jsonPrimitive.booleanOrNull ?: false)) }.entries.associate { (k, v) ->
            val p = k.split('|', limit = 2)
            BringLines.key(p[0], p[1]) to v.second
        }
        return (trip?.let { MomentCard.of(it, terms, now.toInstant(), today) { a, b -> same[BringLines.key(a, b)] } }) to terms
    }

    @Test fun theNextCardCases() {
        val cases = doc.getValue("cases").jsonArray.map { it.jsonObject }
        assertEquals(79, cases.size)
        for (c in cases) {
            val id = c.s("id").orEmpty()
            val (card, _) = card(c)
            val e = c["expect"]!!.jsonObject["card"]
            if (e == null || e is JsonNull) { assertNull(id, card); continue }
            assertNotNull(id, card)
            val want = e.jsonObject
            if ("day" in want) assertEquals(id, want.s("day").orEmpty(), card!!.day.toString())
            if ("time" in want) assertEquals(id, want.s("time"), card!!.time)
            if ("times" in want) assertEquals(id, want.all("times"), card!!.times)
            if ("conflict" in want) assertEquals(id, want.b("conflict"), card!!.conflict)
            if ("title" in want) assertEquals(id, want.s("title") ?: "", card!!.title)
            if ("found" in want) assertEquals(id, want.s("found") ?: "", card!!.found)
            if ("way" in want) assertEquals(id, want.s("way") ?: "", card!!.way)
            if ("place" in want) assertEquals(id, want.s("place") ?: "", card!!.place)
            if ("shown" in want) assertEquals(id, want.s("shown") ?: "", card!!.placeShown)
            if ("map" in want) assertEquals(id, want.s("map") ?: "", card!!.map)
            if ("placeLine" in want) assertEquals(id, want.s("placeLine") ?: "", card!!.placeLine)
            if ("directions" in want) assertEquals(id, want.s("directions") ?: "", card!!.directions)
            if ("booking" in want) assertEquals(id, want.s("booking") ?: "", card!!.booking)
            if ("phone" in want) assertEquals(id, want.s("phone") ?: "", card!!.phone)
            if ("address" in want) assertEquals(id, want.s("address") ?: "", card!!.address)
            if ("hours" in want) assertEquals(id, want.s("hours") ?: "", card!!.hours)
            if ("deposit" in want) assertEquals(id, want.s("deposit") ?: "", card!!.deposit)
            if ("bring" in want) assertEquals(id, want.all("bring"), card!!.bring)
            if ("after" in want) assertEquals(id, want.s("after") ?: "", card!!.after)
            if ("coverLine" in want) assertEquals(id, want.s("coverLine") ?: "", card!!.coverLine)
            if ("company" in want) assertEquals(id, want.s("company") ?: "", card!!.company)
            if ("doubtful" in want) assertEquals(id, want.b("doubtful"), card!!.doubtful)
            if ("sources" in want) assertEquals(id, want.all("sources").map { it.toLong() }, card!!.sources)
        }
    }

    /**
     * What the folded trip names as next is what the card shows, and the place that it names too. Two cases differ on purpose: a mail
     * without the time stands at noon in the trip and lasts all day, and the card has the time from the other mail of that booking.
     */
    @Test fun theCardIsAboutWhatTheTripNamesNext() {
        val own = setOf("a-mail-without-the-time-does-not-move-the-order", "the-end-comes-from-the-mail-with-the-time")
        // Their mails write the street in two ways, or name two streets, and the card shows one of them. The cases say which one.
        val twoStreets = setOf("one-street-with-the-company-in-front", "one-street-with-its-last-word-cut-short", "one-german-street-cut-short", "another-number-of-one-street-is-another-desk",
            "another-kind-of-street-is-another-desk", "a-street-without-its-number-is-another-desk", "a-park-is-not-a-parkway",
            "a-street-is-not-a-station", "a-cut-word-that-is-no-short-form-is-another-desk")
        for (c in doc.getValue("cases").jsonArray.map { it.jsonObject }.filter { it.s("id") !in own }) {
            val id = c.s("id").orEmpty(); val zone = ZoneId.of(c.s("zone").orEmpty()); val now = java.time.LocalDateTime.parse(c.s("now").orEmpty()).atZone(zone).toInstant()
            val trip = FolderTrip.of(FolderState(emptyList(), VectorEntries.ofRows(c.getValue("entries").jsonArray), zone), zone, least = 1)!!
            val first = trip.next(now).first(); val got = card(c).first!!
            assertTrue("$id: ${got.title} is not \"${first.words}\"", first.stop.entry.id in got.sources)
            assertEquals("$id: ${first.words}", first.day, got.day)
            if (!got.conflict) assertEquals("$id: ${first.words}", first.time, got.time)
            // The mail that the trip reads there does not say that the car goes back at another place.
            if (id != "a-one-way-return-does-not-take-the-address-of-the-pick-up" && id !in twoStreets) assertNamesThePlace(id, trip, first, got)
        }
    }

    @Test fun theEndedTermCases() {
        val cases = doc.getValue("terms").jsonArray.map { it.jsonObject }
        assertEquals(5, cases.size)
        for (c in cases) {
            val id = c.s("id").orEmpty()
            val today = LocalDate.parse(c.s("today").orEmpty())
            val entries = VectorEntries.ofRows(c.getValue("entries").jsonArray)
            val state = FolderState(emptyList(), entries, ZoneId.of("Europe/Berlin"))
            val zone = ZoneId.of("Europe/Berlin")
            val res = AgreementTerms.of(state.given, emptyList(), zone)
            val a = res.agreements.first { it.kind == c.s("kind") }
            val trip = FolderTrip.of(state, zone, least = 1, doubts = true)
            val got = TermsView.card(a, c.s("kind").orEmpty(), today, trip).ended
            assertEquals(id, c["expect"]!!.jsonObject.b("ended"), got)
        }
    }

    @Test fun bringLinesJoinOrKeepNewestWithoutAnAnswer() {
        val lines = listOf("Driving licence and credit card", "Photo ID and a card", "Passport")
        assertEquals(listOf("Driving licence and credit card", "Passport"), BringLines.shown(lines) { a, b -> if (a.startsWith("Driving") && b.startsWith("Photo")) true else false })
        assertEquals(listOf("Driving licence and credit card"), BringLines.shown(lines) { _, _ -> null })
        assertEquals(lines, BringLines.shown(lines) { _, _ -> false })
        assertTrue("no word list joins these", BringLines.shown(listOf("Photo ID", "Passport")) { _, _ -> null }.size == 1)
    }

    @Test fun bringFactsInOneTermsCardFollowTheDecision() {
        fun bring(id: Long, at: Long, summary: String, item: String) = FolderEntry(id = id, folderId = 1, kind = TermFact.KIND, label = "What to bring",
            words = "What to bring", value = summary, quote = "Bring $summary.", sourceId = 1, at = at,
            plan = TermFact(agreement_kind = "car", agreement_id = "KC-1", parties = "Cars", topic = "bring", scope = TermFact.ITEM,
                item = item, label = "What to bring", summary = summary, quote = "Bring $summary.").text())
        val entries = listOf(bring(1, 1, "Driving licence and credit card", "licence"), bring(2, 2, "Photo ID and a card", "photo"))
        val a = AgreementTerms.of(entries).agreements.single()
        val today = LocalDate.parse("2026-03-17")
        val same = TermsView.card(a, "car", today) { _, _ -> true }
        assertEquals(listOf("Photo ID and a card"), same.rows.filter { it.line.fact.topic == "bring" }.map { it.value })
        val none = TermsView.card(a, "car", today)
        assertEquals(listOf("Photo ID and a card"), none.rows.filter { it.line.fact.topic == "bring" }.map { it.value })
        val different = TermsView.card(a, "car", today) { _, _ -> false }
        assertEquals(listOf("Photo ID and a card", "Driving licence and credit card"), different.rows.filter { it.line.fact.topic == "bring" }.map { it.value })
        assertEquals(2, a.effective.count { it.fact.topic == "bring" })
    }
}
