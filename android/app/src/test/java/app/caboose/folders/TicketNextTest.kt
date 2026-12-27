package app.caboose.folders

import app.caboose.calendar.MomentCard
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What is cancelled is no next step, also when only the ticket says so: the shared cases of ticket-next.json, which the iPhone app runs too. */
class TicketNextTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2027-02-08T08:00:00Z")
    private val cases = Json.parseToJsonElement(javaClass.getResource("/ticket-next.json")!!.readText()).jsonObject["cases"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String) = this[k]?.jsonPrimitive?.longOrNull ?: 0L
    private fun JsonObject.all(k: String) = this[k]?.jsonArray?.map { it.jsonObject }.orEmpty()

    private fun entry(e: JsonObject): FolderEntry {
        val plan = if (e.s("kind") == "plan") Leg(type = Leg.TRAIN, number = e.s("number"), booking = e.s("booking"), from = Spot(e.s("from")), to = Spot(e.s("to"))).text
        else TermFact(agreement_kind = e.s("kind"), agreement_id = e.s("agreement"), topic = e.s("topic"), effect = e.s("effect").ifEmpty { TermFact.BASE }, scope = TermFact.AGREEMENT, leg = e.s("leg"),
            label = e.s("topic"), summary = e.s("summary"), detail = (e["detail"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }.orEmpty(), quote = e.s("summary")).text()
        return FolderEntry(id = e.n("id"), folderId = 1, kind = if (e.s("kind") == "plan") Leg.KIND else TermFact.KIND, words = "Train", value = e.s("start").ifEmpty { e.s("summary") }, quote = "q${e.n("id")}", sourceId = e.n("source"), at = e.n("at"), plan = plan, replacedBy = e["replaced"]?.jsonPrimitive?.longOrNull)
    }
    private fun told(c: JsonObject) = c.all("told").map { CancelTold(it.n("mail"), it.n("ticket"), it.s("order"), it["not"]?.jsonPrimitive?.booleanOrNull == true, it.s("by").ifEmpty { CancelTold.YOU }) }
    private fun state(c: JsonObject, told: List<CancelTold>? = told(c)) = FolderState(emptyList(), c.all("entries").map(::entry), zone, cancels = told)
    private fun days(c: JsonObject, k: String) = c[k]!!.jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) }

    @Test fun theBookingsOfACancelledTicketDoNotRun() {
        assertEquals(cases.joinToString("\n") { c -> "${c.s("id")}: ${c["lost"]!!.jsonArray.map { it.jsonPrimitive.long }.sorted()}" },
            cases.joinToString("\n") { c -> "${c.s("id")}: ${TicketCancel.lost(state(c), told(c)).sorted()}" })
    }

    /** The cards, the notices, the Timetable, the widget and Leave by all come from the moments of the trip. */
    @Test fun nothingNamesACancelledTrainAsNext() {
        for (c in cases) {
            val s = state(c); val trip = FolderTrip.of(s, zone, least = 1)!!; val terms = AgreementTerms.of(s.given, s.mails, zone, told(c)); val left = days(c, "left")
            assertEquals(c.s("id"), left, trip.moments().filter { it.role == "departure" }.map { it.day }.distinct().sorted())
            assertEquals(c.s("id"), left, MomentCard.all(trip, terms).map { it.day }.distinct())
            assertEquals(c.s("id"), left, Ahead.of(s, zone, terms = terms).map { it.card.day }.distinct().sorted())
            val card = MomentCard.of(trip, terms, now, LocalDate.parse("2027-02-08"))!!
            assertEquals(c.s("id"), left.first(), card.day); assertEquals("${c.s("id")}: ${card.after}", left.size > 1, card.after.isNotEmpty())
            assertTrue(c.s("id"), MomentCard.lost(trip, terms).map { it.day }.toSet().none { it in left && it == left.first() })
        }
    }

    /** The person may have said that the ticket stands, so a place that did not look takes nothing away. */
    @Test fun whereNobodyLookedAtWhatWasSaidEveryTrainStays() {
        for (c in cases) assertTrue(c.s("id"), FolderTrip.of(state(c, null), zone, least = 1)!!.moments().filter { it.role == "departure" }.map { "${it.day}" }.containsAll(listOf("2027-02-09", "2027-02-14")))
    }
}
