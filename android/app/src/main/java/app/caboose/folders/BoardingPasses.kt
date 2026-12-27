package app.caboose.folders

import app.caboose.calendar.BringLines
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Supported barcode formats for travel tickets and boarding passes. */
object TravelCodeFormat {
    const val QR = "QR"
    const val AZTEC = "AZTEC"
    const val PDF417 = "PDF417"
    const val CODE128 = "CODE128"
}

/** A barcode detected on a page or read from a `.pkpass` file. */
@Serializable
data class DetectedCode(
    val page: Int,
    val format: String,
    val value: String,
    val cropPath: String,
    val blurry: Boolean,
    val isPass: Boolean = false,
    val pkpassBoarding: Boolean = false,
    val alt: String = "",
    @Required val raw: ByteArray = ByteArray(0),
)

/** A flight, train, bus or boat that a ticket covers. */
data class TicketRide(
    /** The booking on the page, see [Stop.entry]. */ val entry: Long,
    val title: String,
    val whenLine: String,
    /** "13:14", the time of [whenLine]. */ val clock: String,
    val placeLine: String,
    /** "13:14 train to Nordhafen", for a screen reader. */ val said: String,
    /** The seats, when the rides of the ticket have different ones. */ val seats: String,
    val day: LocalDate,
    /** When the ticket is no longer needed for it, see [FolderTrip.ticketOver]. */ val over: Instant,
    /** The page does not agree with the paper of the ticket: a doubtful reading, or a later mail with another time or train. */ val doubtful: Boolean,
    /** What differs, see [BookingCompare]. */ val note: BookingCompare.Note? = null,
)

/** One pass card shown on the trip page and in the full-screen code view. */
data class BoardingPassItem(
    /** The paper and the place of the code in it. It stays while the list around it changes. */
    val id: String,
    val paperId: Long,
    val fileId: Long,
    val page: Int,
    val kindLabel: String,
    val title: String,
    val whenLine: String,
    val placeLine: String,
    val who: String,
    val seat: String,
    val format: String,
    val value: String,
    val cropPath: String,
    val blurry: Boolean,
    val isPass: Boolean,
    val alt: String,
    val day: LocalDate?,
    val endDay: LocalDate?,
    val raw: ByteArray = ByteArray(0),
    /** "Way out, today", "Way back, Sun 14 Feb", or only the day. */ val name: String = "",
    /** Every ride that the ticket covers, in time order. Empty when it is not clear which one the code is for. */ val rides: List<TicketRide> = emptyList(),
    /** The bookings that the code may be for, also the doubtful ones. */ val entries: Set<Long> = emptySet(),
    /** The sentence for each ride of the paper that the ticket does not cover. */ val uncovered: List<String> = emptyList(),
    /** "Mara Beispiel, 2 people, coach 23, seats 51 and 53", as far as the booking has it. */ val party: String = "",
    /** What the terms of this ticket ask the person to have with them. */ val bring: List<String> = emptyList(),
    val order: String = "",
    /** When it is over, or null when no ride is known. */ val over: Instant? = null,
    /** The day that [name] says. */ val nameDay: LocalDate? = null,
    /** It is not clear which ride and which person the code is for, see [TicketMatch]. */ val unsure: Boolean = false,
    /** Of [entries] of an [unsure] one, those that do not agree with the paper by now, and what differs. */ val changed: Map<Long, BookingCompare.Note> = emptyMap(),
    /** The paper has a web link as a code too, which is no ticket of its own. */ val link: Boolean = false,
) {
    /** True when the bookings on the page and the paper of the ticket do not agree. */
    val doubtful get() = unsure || rides.any { it.doubtful }
    /** When [r] leaves, without the day that [name] says already. Blank when nothing is left to say. */
    fun time(r: TicketRide): String = if (r.day == nameDay) r.clock else r.whenLine
}

/** The ordered set of passes for a trip and whether the card should show today. */
data class BoardingPassDeck(
    val visible: Boolean,
    val initialIndex: Int,
    val passes: List<BoardingPassItem>,
) {
    companion object {
        val HIDDEN = BoardingPassDeck(false, 0, emptyList())
        const val REDRAWN_NOTE = "Redrawn from the code because the original was blurry."
        const val LINK_NOTE = "This paper also has a web link code."
    }
}

/** Filters out known payment QR payloads so bills are never treated as travel tickets. */
object TravelCodeFilter {
    fun isPaymentCode(value: String): Boolean {
        val trimmed = value.trimStart { it == '\uFEFF' || it.isWhitespace() }
        if (trimmed.startsWith("BCD\n") || trimmed.startsWith("BCD\r\n")) return true
        if (trimmed.startsWith("SPC\n") || trimmed.startsWith("SPC\r\n")) return true
        return trimmed.lowercase().startsWith("upi://")
    }

    /** True for the address of a web page, which a ticket often prints beside its own code. */
    fun isLink(value: String): Boolean = value.trimStart { it == '\uFEFF' || it.isWhitespace() }.lowercase().let { it.startsWith("https://") || it.startsWith("http://") }

    /** [codes] without the web links, as long as another code is there: some tickets are links. */
    fun withoutLinks(codes: List<DetectedCode>): List<DetectedCode> = codes.filter { it.isPass || !isLink(it.value) }.ifEmpty { codes }
}

/** Pure sharpness and contrast check deciding whether a crop is too blurry and should be redrawn from raw bytes. */
object TravelCodeSharpness {
    fun isBlurry(grey: ByteArray, width: Int, height: Int, format: String): Boolean {
        if (width <= 0 || height <= 0 || grey.size < width * height) return true
        if (format == TravelCodeFormat.PDF417) {
            if (width < 160 || height < 40) return true
        } else {
            if (minOf(width, height) < 90) return true
        }
        val img: ByteArray
        val w: Int
        val h: Int
        if (maxOf(width, height) > 360) {
            val scale = 240.0 / maxOf(width, height)
            w = (width * scale).toInt().coerceAtLeast(16)
            h = (height * scale).toInt().coerceAtLeast(16)
            val down = ByteArray(w * h)
            for (y in 0 until h) {
                val sy0 = y * height / h
                val sy1 = maxOf(sy0 + 1, (y + 1) * height / h).coerceAtMost(height)
                for (x in 0 until w) {
                    val sx0 = x * width / w
                    val sx1 = maxOf(sx0 + 1, (x + 1) * width / w).coerceAtMost(width)
                    var sum = 0
                    var count = 0
                    for (sy in sy0 until sy1) {
                        val row = sy * width
                        for (sx in sx0 until sx1) {
                            sum += grey[row + sx].toInt() and 0xFF
                            count++
                        }
                    }
                    down[y * w + x] = (if (count > 0) sum / count else 0).toByte()
                }
            }
            img = down
        } else {
            img = grey
            w = width
            h = height
        }
        val x0 = w / 10
        val x1 = w - x0
        val y0 = h / 10
        val y1 = h - y0
        if (x1 - x0 < 4 || y1 - y0 < 4) return true

        val hist = IntArray(256)
        var total = 0
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                hist[img[row + x].toInt() and 0xFF]++
                total++
            }
        }
        val p5Target = maxOf(1, total * 5 / 100)
        val p95Target = maxOf(1, total * 95 / 100)
        var acc = 0
        var p5 = 0
        var p95 = 255
        var got5 = false
        for (i in 0 until 256) {
            acc += hist[i]
            if (!got5 && acc >= p5Target) { p5 = i; got5 = true }
            if (acc >= p95Target) { p95 = i; break }
        }
        if (p95 - p5 < 60) return true

        var sumSq = 0.0
        var samples = 0
        for (y in (y0 + 1) until (y1 - 1)) {
            val row = y * w
            for (x in (x0 + 1) until (x1 - 1)) {
                val c = img[row + x].toInt() and 0xFF
                val lap = 4 * c -
                    (img[row + x - 1].toInt() and 0xFF) -
                    (img[row + x + 1].toInt() and 0xFF) -
                    (img[row - w + x].toInt() and 0xFF) -
                    (img[row + w + x].toInt() and 0xFF)
                sumSq += lap.toDouble() * lap.toDouble()
                samples++
            }
        }
        if (samples <= 0) return true
        return (sumSq / samples) < 250.0
    }
}

/** Builds the trip page boarding pass deck strictly from detected codes and model-read [Leg] facts. */
object BoardingPasses {
    private val nonMovingLegTypes = setOf(Leg.STAY, Leg.CAR) + Leg.visits

    private data class LinkedRow(
        val item: BoardingPassItem,
        val begins: Instant,
        val riderIndex: Int,
        val paperId: Long,
        val page: Int,
    )

    private data class UnlinkedRow(
        val item: BoardingPassItem,
        val at: Long,
        val paperId: Long,
        val page: Int,
    )

    fun of(
        trip: FolderTrip?,
        frame: TripFrame?,
        state: FolderState,
        codesByPaper: Map<Long, List<DetectedCode>>,
        today: LocalDate,
        terms: AgreementTerms.Result? = null,
        now: Instant = today.atStartOfDay(ZoneId.systemDefault()).toInstant(),
        same: (String, String) -> Boolean? = { _, _ -> null },
    ): BoardingPassDeck {
        val linked = ArrayList<LinkedRow>()
        val unlinked = ArrayList<UnlinkedRow>()

        for (paper in state.papers) {
            if (paper.place != FolderMail.IN) continue
            val rawCodes = codesByPaper[paper.id].orEmpty()
            val all = dedupe(rawCodes.filter { it.value.isEmpty() || !TravelCodeFilter.isPaymentCode(it.value) })
            val filtered = TravelCodeFilter.withoutLinks(all); val link = filtered.size < all.size
            if (filtered.isEmpty()) continue

            val directEntries = state.timeline.filter { it.source == FolderEntry.MAIL && it.sourceId == paper.id && !it.gone }
            val matchedStops = matchStops(paper, trip, state)
            val printed = trip?.let { TicketMatch.printed(paper, state) }; val stands = printed?.rides.orEmpty().associateWith { place(it, trip!!, state) }

            when {
                trip != null && printed != null && stands.values.any { it.stop?.leg?.cancelled == false } -> {
                    linked += expandLinked(paper, filtered, printed, stands, trip, state, codesByPaper, terms, today, now, same).map { it.copy(item = it.item.copy(link = link)) }
                }
                matchedStops.isNotEmpty() || hasNonTravelEntry(directEntries) -> continue
                else -> for ((i, code) in filtered.withIndex()) {
                    val kind = if (code.pkpassBoarding) "Boarding pass" else "Ticket"
                    unlinked += UnlinkedRow(
                        BoardingPassItem(
                            id = "${paper.id}:${code.page}:$i",
                            paperId = paper.id,
                            fileId = paper.file,
                            page = code.page,
                            kindLabel = kind,
                            title = "",
                            whenLine = "",
                            placeLine = "",
                            who = "",
                            seat = "",
                            format = code.format,
                            value = code.value,
                            cropPath = code.cropPath,
                            blurry = code.blurry,
                            isPass = code.isPass,
                            alt = code.alt,
                            day = null,
                            endDay = null,
                            raw = code.raw,
                            link = link,
                        ),
                        paper.at,
                        paper.id,
                        code.page,
                    )
                }
            }
        }

        val sortedLinked = linked.sortedWith(
            compareBy<LinkedRow>({ it.begins }, { it.item.doubtful }, { it.riderIndex }, { it.item.who.lowercase() }, { it.paperId }, { it.page })
        ).map { it.item }

        val sortedUnlinked = unlinked.sortedWith(
            compareBy<UnlinkedRow>({ it.at }, { it.paperId }, { it.page })
        ).map { it.item }

        val passes = sortedLinked + sortedUnlinked
        if (passes.isEmpty()) return BoardingPassDeck.HIDDEN

        val (start, end) = window(frame, trip, sortedLinked)
        if (start == null || end == null) return BoardingPassDeck.HIDDEN
        // A train that arrives late at night still needs its ticket after midnight.
        val visible = !today.isBefore(start.minusDays(1)) && (!today.isAfter(end) || sortedLinked.any { it.over != null && it.over > now })
        if (!visible) return BoardingPassDeck(false, 0, passes)

        return BoardingPassDeck(true, first(passes, now), passes)
    }

    /** The first of [passes] that is not over at [now], by time and not by day. */
    fun first(passes: List<BoardingPassItem>, now: Instant): Int = passes.indexOfFirst { it.over == null || it.over > now }.coerceAtLeast(0)

    private fun dedupe(codes: List<DetectedCode>): List<DetectedCode> {
        val seen = HashSet<String>()
        val out = ArrayList<DetectedCode>()
        for (c in codes) {
            if (c.value.isEmpty() || seen.add("${c.format}|${c.value}")) out += c
        }
        return out
    }

    private fun matchStops(paper: FolderMail, trip: FolderTrip?, state: FolderState): List<Stop> {
        trip ?: return emptyList()
        val direct = trip.stops.filter { stop ->
            state.chain(stop.entry).any { it.source == FolderEntry.MAIL && it.sourceId == paper.id }
        }
        if (direct.isNotEmpty()) return direct
        if (paper.part == 0L) return emptyList()
        return trip.stops.filter { stop -> paper.part in trip.mails(stop) }
    }

    private fun hasNonTravelEntry(entries: List<FolderEntry>): Boolean = entries.any { e ->
        if (e.kind == "bill" || e.kind == "invoice" || FolderBill.of(e) != null) true
        else e.kind == Leg.KIND && Leg.of(e)?.let { it.type in nonMovingLegTypes || it.cancelled } == true
    }

    /** Where a ride that the paper prints stands by now: its [stop] on the page, or [gone] when the person took it out. With neither nobody can say. */
    private class Placed(val stop: Stop?, val gone: Boolean = false)

    private fun place(ride: TicketMatch.Ride, trip: FolderTrip, state: FolderState): Placed {
        trip.stops.firstOrNull { s -> state.chain(s.entry).any { it.id == ride.entry.id } }?.let { return Placed(it) }
        val written = state.writtenBookings.associateBy { it.id }; val seen = HashSet<Long>()
        var e = written[ride.entry.id] ?: return Placed(null)
        while (!e.gone && seen.add(e.id)) e = written[e.replacedBy] ?: break
        return Placed(trip.stops.firstOrNull { it.entry.id == e.id }, e.gone)
    }

    /**
     * Who travels on [ride]: those whom the paper itself names, each with the newest seat. When it names nobody and another ticket stands for
     * the same ride, nobody, since the names of the booking may be those of the other ticket.
     */
    private fun riders(ride: TicketMatch.Ride, stop: Stop, paper: FolderMail, trip: FolderTrip, state: FolderState, codes: Map<Long, List<DetectedCode>>): List<Rider> {
        val chain = state.chain(stop.entry)
        if (ride.own && ride.leg.people.isNotEmpty()) return ride.leg.people.map { p ->
            if (p.name.isBlank()) return@map p
            val seats = chain.mapNotNull { e -> Leg.of(e)?.people?.filter { Riders.same(it.name, p.name) }?.singleOrNull()?.seat?.takeIf { it.isNotEmpty() } }
            p.copy(seat = seats.lastOrNull() ?: p.seat)
        }
        val told = chain.filter { it.source == FolderEntry.MAIL }
        val other = state.papers.any { p -> p.id != paper.id && p.place == FolderMail.IN && (told.any { it.sourceId == p.id } || p.id in codes && stop in matchStops(p, trip, state)) }
        return if (other) emptyList() else stop.leg.people
    }

    /** The later mail, that is no ticket itself, which has a seat for [ride] and does not say clearly for whom of [people]. */
    private fun seatOpen(ride: TicketMatch.Ride, stop: Stop, people: List<Rider>, state: FolderState): FolderEntry? {
        val tickets = state.papers.map { it.id }.toSet(); val known = people.map { it.seat }
        return state.chain(stop.entry).firstOrNull { e ->
            e.at > ride.entry.at && e.source == FolderEntry.MAIL && e.sourceId !in tickets &&
                Leg.of(e)?.people.orEmpty().any { n -> n.seat.isNotBlank() && n.seat !in known && (n.name.isBlank() || people.any { it.name.isBlank() }) }
        }
    }

    /** True when the page now has another time or another train than the paper of the ticket. */
    private fun moved(ride: TicketMatch.Ride, stop: Stop): Boolean {
        val said = ride.entry
        // The person said what holds.
        if (said.id == stop.entry.id || stop.entry.confirmed || stop.entry.mine) return false
        val time = FolderCheck.time(said.value)
        return FolderCheck.date(said.value) != stop.day || time != null && stop.time != null && time != stop.time ||
            ride.leg.number.isNotEmpty() && stop.leg.number.isNotEmpty() && Leg.plain(ride.leg.number) != Leg.plain(stop.leg.number)
    }

    /** The codes of [paper], matched by [TicketMatch], and only then with what is known of their rides by now: [stands]. */
    private fun expandLinked(
        paper: FolderMail,
        codes: List<DetectedCode>,
        printed: TicketMatch.Printed,
        stands: Map<TicketMatch.Ride, Placed>,
        trip: FolderTrip,
        state: FolderState,
        codesByPaper: Map<Long, List<DetectedCode>>,
        terms: AgreementTerms.Result?,
        today: LocalDate,
        now: Instant,
        same: (String, String) -> Boolean?,
    ): List<LinkedRow> {
        val byNow = { l: List<TicketMatch.Ride> -> l.mapNotNull { r -> stands.getValue(r).stop?.takeIf { !it.leg.cancelled }?.let { r to it } }.sortedWith(compareBy({ trip.begins(it.second) }, { it.second.entry.id })) }
        val paid = printed.paid; val live = byNow(paid)
        // The paper says that it does not cover them, also when another ticket or the word of the person covers the train by now.
        val open = byNow(printed.rides - paid.toSet()).map { it.second }; val rides = live.map { it.second }
        if (rides.isEmpty() && (paid.isNotEmpty() || open.isEmpty())) return emptyList()
        val differs = { r: TicketMatch.Ride, s: Stop, people: List<Rider> ->
            (if (s.doubtful || moved(r, s)) BookingCompare.ticket(r, s, state) else null)
                ?: seatOpen(r, s, people, state)?.let { e -> BookingCompare.seat(people, Leg.of(e)?.people.orEmpty(), state.mail(e)?.let { BookingCompare.source(it, state.zone) } ?: "A later mail") }
        }
        val changed = live.mapNotNull { (r, s) -> differs(r, s, r.leg.people)?.let { s.entry.id to it } }.toMap()
        val sure = rides.filter { !it.doubtful }.ifEmpty { rides }
        val agreement = agreement(paper, sure, trip, state, terms)
        if (agreement?.cancelled == true) return emptyList()
        val order = (live.filter { it.second in sure }.map { (r, s) -> r.leg.booking.ifBlank { s.leg.booking } }.ifEmpty { open.map { it.leg.booking } }).filter { it.isNotBlank() }.distinct().joinToString(", ")
        val bring = agreement?.let { a -> (a.effective + a.conflicts.flatMap { listOf(it.first, it.second) }).filter { it.fact.topic == "bring" }.sortedByDescending { it.entry.at }.map { it.fact.summary }.let { BringLines.shown(it, same) } }.orEmpty()
        val way = agreement?.takeIf { a -> lines(a).any { it.entry.sourceId == paper.id } }?.way.orEmpty()
        val covers = paid.ifEmpty { printed.rides }; val start = covers.minByOrNull { it.entry.value }
        return codes.mapIndexedNotNull { i, code ->
            // Nobody knows where one of its rides went: then it names none.
            val share = TicketMatch.share(i, codes.size, printed)?.takeIf { s -> s.rides.all { r -> stands.getValue(r).let { it.stop != null || it.gone } } }
            val mine = byNow(share?.rides.orEmpty())
            // Its rides are cancelled or taken out, so nobody needs it.
            if (mine.isEmpty() && share != null) return@mapIndexedNotNull null
            val people = mine.map { (r, s) -> riders(r, s, paper, trip, state, codesByPaper).let { l -> if (share?.rider != null) listOfNotNull(l.getOrNull(share.rider)) else l } }
            val seats = people.map { l -> l.filter { it.seat.isNotBlank() }.distinctBy { it.seat } }; val oneSeating = seats.map { l -> l.map { it.seat } }.distinct().size <= 1
            val names = Riders.names(people.flatten().map { it.name }); val count = maxOf(people.maxOfOrNull { it.size } ?: 0, names.size)
            val party = listOf(names.joinToString(", "), if (count > 1 && names.size < count) "$count people" else "",
                seats.firstOrNull()?.takeIf { oneSeating && it.isNotEmpty() }?.let(TripNumbers::seatWords)?.let { w -> if (count > 1 && names.size < count || names.isNotEmpty()) w.replaceFirstChar(Char::lowercase) else w }.orEmpty()).filter { it.isNotEmpty() }.joinToString(", ")
            val list = mine.mapIndexed { n, (r, s) ->
                val l = s.leg; val clock = (s.time?.toString() ?: s.boards?.let { "boarding $it" }).orEmpty(); val note = differs(r, s, people[n])
                TicketRide(s.entry.id, l.title(s.entry.words), listOf(TripFrame.short(s.day), clock).filter { it.isNotEmpty() }.joinToString(", "), clock, place(l),
                    listOfNotNull(s.time?.toString(), l.type, l.to.name.ifEmpty { l.to.code }.takeIf { it.isNotEmpty() }?.let { "to $it" }).joinToString(" ") + (if (s.time == null && clock.isNotEmpty()) ", $clock" else ""),
                    seats[n].takeIf { !oneSeating && it.isNotEmpty() }?.let(TripNumbers::seatWords).orEmpty(), s.day, trip.ticketOver(s), note != null, note)
            }
            val known = mine.map { it.second }.ifEmpty { rides }.ifEmpty { open }
            // The name counts for the ride that comes next. Where it is not clear which one that is, it has only a day that they all have.
            val next = list.indexOfFirst { it.over > now }.let { if (it < 0) list.lastIndex else it }
            val day = list.getOrNull(next)?.day ?: known.map { it.day }.distinct().singleOrNull()
            val dayWord = day?.let { if (it == today) "today" else TripFrame.short(it) }.orEmpty()
            // The way is the one that the ticket begins with. On a ticket for both ways it is not that of the ride back, also on one day.
            val named = mine.getOrNull(next)?.first ?: covers.singleOrNull()
            val wayWord = if (named != null && named === start) way else ""
            LinkedRow(BoardingPassItem(
                id = "${paper.id}:${code.page}:$i", paperId = paper.id, fileId = paper.file, page = code.page,
                kindLabel = if (known.any { it.leg.type == Leg.FLIGHT } || code.pkpassBoarding) "Boarding pass" else "Ticket",
                title = list.firstOrNull()?.title.orEmpty(), whenLine = list.firstOrNull()?.whenLine.orEmpty(), placeLine = list.firstOrNull()?.placeLine.orEmpty(),
                who = names.joinToString(", "), seat = people.firstOrNull()?.singleOrNull()?.seat.orEmpty(),
                format = code.format, value = code.value, cropPath = code.cropPath, blurry = code.blurry, isPass = code.isPass, alt = code.alt,
                day = known.minOf { it.day }, endDay = known.maxOf { it.endDay ?: it.day }, raw = code.raw,
                name = listOf(wayWord, dayWord).filter { it.isNotEmpty() }.joinToString(", ").replaceFirstChar(Char::uppercase), nameDay = day,
                rides = list, entries = known.takeIf { rides.isNotEmpty() }.orEmpty().map { it.entry.id }.toSet(), unsure = mine.isEmpty() && paid.isNotEmpty(), changed = if (mine.isEmpty()) changed else emptyMap(),
                uncovered = open.map { it.coverLine }.filter { it.isNotEmpty() }, party = party, bring = bring, order = order,
                over = known.maxOf(trip::ticketOver),
            ), known.minOf(trip::begins), share?.rider ?: if (mine.isEmpty()) i else 0, paper.id, code.page)
        }
    }

    private fun lines(a: AgreementTerms.Agreement) = a.effective + a.history + a.conflicts.flatMap { listOf(it.first, it.second) }

    /** The terms of the ticket on [paper]: those that it prints itself, else the only ones of its booking, unless they stand on another ticket. */
    private fun agreement(paper: FolderMail, rides: List<Stop>, trip: FolderTrip, state: FolderState, terms: AgreementTerms.Result?): AgreementTerms.Agreement? {
        val all = terms?.agreements.orEmpty().filter { it.kind in Leg.ways }
        val own = all.filter { a -> lines(a).any { it.entry.sourceId == paper.id } }
        if (own.isNotEmpty()) return own.singleOrNull()
        val papers = state.papers.map { it.id }.toSet()
        return all.filter { a -> rides.isNotEmpty() && rides.all { BookingTerms.matches(a, it, trip) } && lines(a).none { it.entry.sourceId in papers } }.singleOrNull()
    }

    private fun place(leg: Leg): String {
        val spot = leg.from
        val main = if (leg.type == Leg.FLIGHT) spot.code.ifEmpty { spot.name } else spot.name.ifEmpty { spot.code }
        return listOf(
            main,
            if (spot.terminal.isEmpty()) "" else "terminal ${spot.terminal}",
            if (spot.gate.isEmpty()) "" else if (leg.type == Leg.FLIGHT) "gate ${spot.gate}" else "platform ${spot.gate}",
        ).filter { it.isNotEmpty() }.joinToString(", ")
    }

    private fun window(frame: TripFrame?, trip: FolderTrip?, linked: List<BoardingPassItem>): Pair<LocalDate?, LocalDate?> {
        val starts = ArrayList<LocalDate>()
        val ends = ArrayList<LocalDate>()
        if (frame != null && !frame.month && frame.first != null) {
            starts += frame.first
            ends += frame.last ?: frame.first
        }
        for (item in linked) {
            item.day?.let { d ->
                starts += d
                ends += item.endDay ?: d
            }
        }
        if (starts.isEmpty() && trip != null) {
            val active = trip.stops.filter { !it.leg.cancelled }
            val minD = active.minOfOrNull { it.day }
            val maxD = active.maxOfOrNull { it.endDay ?: it.day }
            if (minD != null && maxD != null) {
                starts += minD
                ends += maxD
            }
        }
        return starts.minOrNull() to ends.maxOrNull()
    }
}
