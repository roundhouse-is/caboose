package app.caboose.folders

import app.caboose.mail.MailData
import app.caboose.mail.MailText
import kotlinx.serialization.json.*
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** What the booking data of a mail says, read by code alone. It wins over what a model read in the same mail, see [join]. */
object Bookings {
    /** [doubt] is blank, or [FolderEntry.COMPARE] when its time fits neither the place nor the words of the mail. */
    class Booked(val start: String, val leg: Leg, val doubt: String)

    private val types = mapOf("Flight" to Leg.FLIGHT, "Train" to Leg.TRAIN, "Bus" to Leg.BUS, "Boat" to Leg.BOAT, "Lodging" to Leg.STAY, "RentalCar" to Leg.CAR, "FoodEstablishment" to Leg.TABLE, "Event" to Leg.OTHER, "Taxi" to Leg.OTHER)
    /** Not booked yet, so it is no plan. */
    private val open = setOf("ReservationPending", "ReservationHold")

    /** The bookings in [data], see [MailData]. [text] is the mail as a person reads it. */
    fun of(data: String, text: String): List<Booked> {
        if (data.isBlank()) return emptyList()
        val all = runCatching { Json.parseToJsonElement(data) as? JsonArray }.getOrNull().orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> one(o, text) } }
        // One booking for each traveller is still one flight.
        return all.groupBy { listOf(it.start, it.leg.type, Leg.plain(it.leg.number), Leg.plain(it.leg.booking), it.leg.from.shown, it.leg.name) }.values.map { l ->
            val first = l.first(); Booked(first.start, first.leg.copy(people = l.flatMap { it.leg.people }.distinct(), cancelled = l.all { it.leg.cancelled }), l.firstOrNull { it.doubt.isNotEmpty() }?.doubt.orEmpty())
        }
    }

    private fun JsonObject.o(vararg k: String): JsonObject? = k.firstNotNullOfOrNull { n -> this[n].let { if (it is JsonArray) it.firstOrNull() else it } as? JsonObject }
    /** The text of a field, or the name of the thing that stands there. What talks to an assistant is no name of anything. */
    private fun JsonObject.s(vararg k: String): String = k.firstNotNullOfOrNull { n ->
        when (val v = this[n].let { if (it is JsonArray) it.firstOrNull() else it }) { is JsonPrimitive -> v.contentOrNull; is JsonObject -> v.s("name"); else -> null }?.let { Leg.clean(it) }?.takeIf { it.isNotEmpty() && !MailText.suspicious(it) }
    }.orEmpty()

    private fun one(r: JsonObject, text: String): Booked? {
        val type = types[MailData.type(r).removeSuffix("Reservation")] ?: return null
        val status = MailData.name(r["reservationStatus"] ?: r["status"]); if (status in open) return null
        val what = r.o("reservationFor") ?: JsonObject(emptyMap())
        val maker = what.o("airline", "provider", "busCompany", "rentalCompany") ?: r.o("provider", "broker")
        val ticket = r.o("reservedTicket"); val seat = (ticket?.o("ticketedSeat") ?: r.o("ticketedSeat"))?.s("seatNumber").orEmpty().ifEmpty { r.s("airplaneSeat") }
        val name = r.s("underName").ifEmpty { ticket?.s("underName").orEmpty() }
        var leg = Leg(type, booking = r.s("reservationNumber", "reservationId", "confirmationNumber"), people = if (name.isEmpty() && seat.isEmpty()) emptyList() else listOf(Rider(name, seat)), cancelled = status.endsWith("Cancelled"), data = true)
        val (from, to) = when (type) {
            Leg.FLIGHT -> what.s("departureTime") to what.s("arrivalTime"); Leg.TRAIN, Leg.BUS, Leg.BOAT -> what.s("departureTime") to what.s("arrivalTime")
            Leg.STAY -> r.s("checkinTime", "checkinDate") to r.s("checkoutTime", "checkoutDate"); Leg.CAR -> r.s("pickupTime") to r.s("dropoffTime")
            Leg.TABLE -> r.s("startTime") to r.s("endTime"); else -> what.s("startDate", "startTime").ifEmpty { r.s("pickupTime", "startTime") } to what.s("endDate", "endTime").ifEmpty { r.s("endTime") }
        }
        leg = when (type) {
            Leg.FLIGHT -> { val line = maker?.s("iataCode").orEmpty(); val n = what.s("flightNumber")
                leg.copy(number = if (line.isEmpty() || n.startsWith(line, true)) n else "$line $n".trim(), name = maker?.s("name").orEmpty(), from = spot(what.o("departureAirport"), what.s("departureTerminal"), what.s("departureGate")), to = spot(what.o("arrivalAirport"), what.s("arrivalTerminal"), what.s("arrivalGate"))) }
            Leg.TRAIN, Leg.BUS, Leg.BOAT -> leg.copy(number = what.s("trainNumber", "busNumber", "trainName", "busName", "name"), name = maker?.s("name").orEmpty(),
                from = spot(what.o("departureStation", "departureBusStop", "departureBoatTerminal"), "", what.s("departurePlatform")), to = spot(what.o("arrivalStation", "arrivalBusStop", "arrivalBoatTerminal"), "", what.s("arrivalPlatform")))
            Leg.CAR -> leg.copy(name = maker?.s("name").orEmpty(), from = spot(r.o("pickupLocation")), to = spot(r.o("dropoffLocation")))
            Leg.STAY, Leg.TABLE -> leg.copy(name = what.s("name"), from = spot(what))
            else -> leg.copy(name = what.s("name").ifEmpty { maker?.s("name").orEmpty() }, from = spot(what.o("location") ?: r.o("pickupLocation")))
        }
        val begin = time(from, leg.from.zone, text) ?: return null; val end = time(to, leg.last.zone, text); val shut = time(what.s("boardingTime"), leg.from.zone, text)
        leg = leg.copy(from = leg.from.copy(zone = begin.zone), end = end?.value.orEmpty())
        if (end != null) { if (leg.to.known || leg.moves) leg = leg.copy(to = leg.to.copy(zone = end.zone)) }
        if (shut != null && FolderCheck.date(shut.value) == FolderCheck.date(begin.value)) leg = leg.copy(boards = shut.value.substringAfter('T', ""))
        return Booked(begin.value, leg, if (begin.sure && end?.sure != false) "" else FolderEntry.COMPARE)
    }

    private fun spot(o: JsonObject?, terminal: String = "", gate: String = ""): Spot {
        if (o == null) return Spot(terminal = terminal, gate = gate)
        val code = o.s("iataCode").uppercase(); val a = o["address"].let { if (it is JsonArray) it.firstOrNull() else it }; val land = (a as? JsonObject)?.s("addressCountry").orEmpty()
        val address = (a as? JsonObject)?.let { listOf(it.s("streetAddress"), listOf(it.s("postalCode"), it.s("addressLocality")).filter(String::isNotEmpty).joinToString(" "), it.s("addressRegion"), land).filter(String::isNotEmpty).distinct().joinToString(", ") } ?: o.s("address")
        val named = Zones.spot(o.s("name")); val letters = code.ifEmpty { named.code }
        return Spot(named.name.ifEmpty { letters }, letters, terminal, gate, address, o.s("telephone"), Zones.airport(letters).ifEmpty { Zones.country(land) })
    }

    private class Time(val value: String, val zone: String, val sure: Boolean = true)
    private fun local(t: LocalDateTime) = t.withSecond(0).withNano(0).toString()

    /**
     * [s] in the clock of its place. Some senders write that clock and put Z or another offset behind it, so when the two do not agree, the
     * one that stands in the mail for people is right.
     */
    private fun time(s: String, zone: String, text: String): Time? {
        if (s.isEmpty()) return null
        if (!s.contains('T') && !s.trim().contains(' ')) return FolderCheck.date(s)?.let { Time(it.toString(), zone) }
        val t = s.trim().replace(' ', 'T')
        val o = runCatching { OffsetDateTime.parse(t) }.getOrNull() ?: runCatching { OffsetDateTime.parse(t.replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")) }.getOrNull()
            ?: return runCatching { LocalDateTime.parse(t) }.getOrNull()?.let { Time(local(it), zone, Zones.real(it, zone)) } ?: FolderCheck.date(s)?.let { Time(it.toString(), zone) }
        val written = o.toLocalDateTime(); val z = Zones.of(zone)
        if (z == null) return if (o.offset != ZoneOffset.UTC) Time(local(written), o.offset.id) else Time(local(written), "", FolderCheck.clock(text, written.toLocalTime()))
        val there = o.atZoneSameInstant(z).toLocalDateTime()
        if (there == written) return Time(local(written), zone)
        val a = FolderCheck.clock(text, written.toLocalTime()); val b = FolderCheck.clock(text, there.toLocalTime())
        return Time(local(if (a && !b) written else there), zone, a != b)
    }

    /** [read], what a model read in the mail [m], with what the booking data of that mail says in its place. */
    fun join(m: FolderMail, read: List<FolderEntry>): List<FolderEntry> {
        val booked = of(m.data, m.text); if (booked.isEmpty() || m.own) return read
        val left = read.toMutableList(); val out = ArrayList<FolderEntry>()
        for (b in booked) {
            val e = FolderEntry(folderId = m.folderId, kind = Leg.KIND, words = b.leg.title(), value = b.start, quote = "", sourceId = m.id, at = m.at, doubt = b.doubt, plan = b.leg.text)
            val twin = left.filter { it.kind == Leg.KIND }.maxByOrNull { Leg.rank(it, e) }?.takeIf { Leg.rank(it, e) > 0 }
            if (twin == null) { out += e; continue }
            left -= twin
            // A field that the data leaves open comes from the words of the mail, when those were found to agree with it.
            val l = Leg.of(twin)!!; val full = if (twin.doubt.isEmpty()) l.with(b.leg, sameStart(twin.value, b.start)) else b.leg
            // A quote that failed its check is not copied onto an entry that the data made sure.
            val quote = if (twin.doubt.isEmpty()) twin.quote else ""
            out += e.copy(words = full.title(twin.words), value = if (b.start.length == 10 && twin.doubt.isEmpty() && twin.value.startsWith(b.start)) twin.value else b.start, quote = quote, plan = full.text)
        }
        // The same time once more, as a plain appointment, says nothing new.
        return out + left.filterNot { e -> e.kind == "appointment" && out.any { sameStart(it.value, e.value) } }
    }

    fun sameStart(a: String, b: String) = a == b || a.take(10) == b.take(10) && (a.length == 10 || b.length == 10)
}
