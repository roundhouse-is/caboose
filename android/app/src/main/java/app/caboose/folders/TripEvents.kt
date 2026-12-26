package app.caboose.folders

import kotlinx.serialization.json.*

/** Bookings as a call of the calendar tool. It checks them, shows them and writes them after one OK, like for a chat. */
object TripEvents {
    fun call(stops: List<Stop>): JsonObject = buildJsonObject { put("events", JsonArray(stops.filter { !it.leg.cancelled && it.entry.sure }.sortedBy { it.start }.map(::event))) }

    private fun event(s: Stop): JsonObject = buildJsonObject {
        val l = s.leg; val title = l.title(s.entry.words); val zone = Zones.of(l.from.zone)
        // A stay is every day of it. So is what starts at a time whose zone is not known: a time in the calendar would be a guess.
        val whole = l.type == Leg.STAY || l.type == Leg.CAR || s.time == null || zone == null
        put("title", if (whole && s.time != null && l.type != Leg.STAY && l.type != Leg.CAR) "$title, ${s.time} local time" else title)
        if (whole) { put("start", s.day.toString()); s.endDay?.takeIf { it > s.day }?.let { put("end", it.toString()) } }
        else {
            put("start", s.start); put("zone", l.from.zone)
            val end = s.endDay?.let { d -> s.endTime?.let { t -> Zones.of(l.last.zone)?.let { z -> d.atTime(t).atZone(z).withZoneSameInstant(zone).toLocalDateTime() } } }
            if (end != null && end > s.day.atTime(s.time)) put("end", end.toString())
        }
        l.from.let { listOf(it.shown.takeIf { n -> n != l.name }.orEmpty(), it.address) }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }?.let { put("location", it) }
        val from = if (l.moves || l.part == Leg.END) "" else if (s.time == null) "" else if (whole) "From ${s.time}" else ""
        listOf(from, if (l.closes.isNotEmpty()) "Gate closes ${l.closes}" else "", if (s.endTime != null && l.moves) "Arrives ${s.endTime}, ${Zones.shown(l.to.zone)}" else if (s.endTime != null && whole) "Until ${s.endTime}" else "",
            if (l.booking.isNotEmpty()) "Booking ${l.booking}" else "", l.people.filter { it.seat.isNotEmpty() }.joinToString(", ") { "${it.name} ${it.seat}".trim() }.let { if (it.isEmpty()) "" else "Seats: $it" }).filter { it.isNotEmpty() }.joinToString(". ").ifEmpty { null }?.let { put("notes", it) }
    }
}
