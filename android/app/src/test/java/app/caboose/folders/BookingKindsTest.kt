package app.caboose.folders

import app.caboose.calendar.MomentCard
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Every kind of booking and every awkward case in booking-kinds.json, which the iPhone app reads too. */
class BookingKindsTest {
    private val cases = Json.parseToJsonElement(javaClass.getResource("/booking-kinds.json")!!.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    @Test fun everyKindOfBooking() {
        assertEquals(36, cases.size)
        val wrong = cases.flatMap(::faults)
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    private fun faults(c: JsonObject): List<String> {
        fun s(k: String) = c.getValue(k).jsonPrimitive.content
        val id = s("id"); val zone = ZoneId.of(s("zone")); val now = LocalDateTime.parse(s("now")).atZone(zone).toInstant(); val today = LocalDate.parse(s("today"))
        val state = FolderState(emptyList(), VectorEntries.ofRows(c.getValue("entries").jsonArray), zone); val terms = AgreementTerms.of(state.given, emptyList(), zone)
        val card = if ("visit" in c) Ahead.of(state, zone).first().card else FolderTrip.of(state, zone, least = 1)?.let { if ("lost" in c) MomentCard.cancelled(it, terms, now).firstOrNull() else MomentCard.of(it, terms, now, today) { _, _ -> false } }
        val e = c.getValue("expect").jsonObject.getValue("card")
        if (e is JsonNull) return if (card == null) emptyList() else listOf("$id: a card for ${card.title}")
        card ?: return listOf("$id: no card")
        fun at(i: Instant?) = i?.atZone(zone)?.toLocalDateTime()?.toString().orEmpty()
        return e.jsonObject.mapNotNull { (k, v) ->
            val want: Any = if (v is JsonArray) v.map { it.jsonPrimitive.content } else v.jsonPrimitive.let { it.booleanOrNull ?: it.content }
            val got: Any = when (k) {
                "title" -> card.title; "day" -> card.day.toString(); "clock" -> card.clock; "before" -> card.before; "closing" -> card.closing; "closable" -> card.closable(now, today)
                "booking" -> card.booking; "phone" -> card.phone; "address" -> card.address; "directions" -> card.directions; "bring" -> card.bring; "deposit" -> card.deposit; "fuel" -> card.fuel
                "agreed" -> card.agreed; "people" -> card.people; "elsewhere" -> card.elsewhere; "after" -> card.after; "change" -> card.change; "short" -> card.short
                "cancelled" -> card.cancelled; "others" -> card.others; "question" -> card.question; "phoneClock" -> Ahead.onPhone(card, zone)
                "comes" -> at(card.comes(zone)); "past" -> at(card.past); "due" -> at(Leave.due(card, zone))
                else -> error("$id: $k is not known")
            }
            if (want == got) null else "$id: $k is \"$got\", not \"$want\""
        } + if ("lost" in c) app.caboose.ui.BookingNow.of(card.entryId, listOf("${card.day}", card.time).filterNotNull().joinToString("T"), state, terms, now).let { b ->
            // The card under an answer says it too, and not that the booking was moved.
            if (b?.card?.cancelled == true && !b.moved) emptyList() else listOf("$id: the chat has ${b?.card?.title}, cancelled ${b?.card?.cancelled}, moved ${b?.moved}")
        } else emptyList()
    }
}
