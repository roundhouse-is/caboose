package app.caboose.folders

import app.caboose.calendar.BringLines
import app.caboose.calendar.MomentCard
import app.caboose.mail.MailText
import app.caboose.messages.Gate
import app.caboose.messages.Quiet
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * The two notices about bookings: the evening before, for all of tomorrow, and the time to go. What neither of them can say comes in the
 * morning of its day. Pure: the same moments and the same time give the same notices, so what is planned is worked out again each time and
 * nothing planned is kept. The moments are those of [MomentCard].
 * The iPhone app has the same rules, and both read ahead.json.
 */
object Ahead {
    /** A moment that can speak up. [hidden]: it is of Your health and the lock is on, so no notice says what it is. [covered]: the card of a letter says it the evening before.
     *  [plan]: when to leave for it, where that is known. [rang]: when its notice came, so that a new travel time does not bring it once more.
     *  [ticket]: the id of its ticket, see [TicketKept]. */
    data class One(val card: MomentCard.Card, val hidden: Boolean = false, val covered: Boolean = false, val plan: Leave.Plan? = null, val rang: Instant? = null, val ticket: String? = null, /** What the evening asks about it, see [AheadAsk]. */ val ask: AheadAsk.Ask? = null) {
        /** What the phone remembers as said: another time is another notice, and the same booking in two folders is one. */
        val key: String get() = "${card.legType}:${card.role}:${named.epochSecond / 60}"
        /** Its name while only the time of boarding was known. */
        val was: String? get() = card.boards?.let { "${card.legType}:${card.role}:${it.epochSecond / 60}" }
        /** A visit has only the clock of its mail, so the same visit keeps its name when the phone lands in another zone. */
        private val named get() = if (doctor) card.day.atTime(card.time?.let(FolderTrip::clock) ?: LocalTime.NOON).toInstant(ZoneOffset.UTC) else card.at
        /** The way there can bring the notice sooner and never later. */
        val alert: Instant get() = listOfNotNull(card.at.minus(card.lead), plan?.takeIf { !it.there }?.leave?.minus(Leave.READY), rang).min()
        internal val doctor get() = card.legType == Closing.APPOINTMENT
        internal fun day(zone: ZoneId): LocalDate = card.at.atZone(zone).toLocalDate()
    }

    /**
     * A notice. [locked] and [lockedText] are what a locked phone shows: what and when, and never where, which number or what for. [lead] names
     * the thing where [locked] says less than [title], for a phone whose notice has one title. [head] is that one title.
     */
    data class Say(val of: List<One>, val title: String, val text: String, val locked: String, val lockedText: String, val lead: String, val until: Instant, val quiet: Boolean = false,
        /** "Leave by 10:55", which [title] begins with already. Blank when it is not known, and for what is hidden. */ val leave: String = "",
        /** The one question of an evening notice, and the moment it is about. */ val ask: AheadAsk.Ask? = null, val asked: One? = null,
        /** The trip whose packing list the notice of the evening speaks of. */ val pack: Long? = null, val head: String = locked)

    val EVENING: LocalTime = LocalTime.of(18, 0)
    private val MORNING: LocalTime = LocalTime.of(7, 0)
    private val quiet = Quiet()
    /** Two that come this close are one notice. */
    private val CLOSE = Duration.ofMinutes(30)
    const val UNLOCK = "Unlock to see where"
    const val UNLOCK_BIRTHDAY = "Unlock to see whose"
    const val UNLOCK_HEALTH = "Unlock to see more"
    private const val ASK = "Your rental car, return or pick-up?"
    private const val WHICH = "Open to say which."

    /** The birthdays of Your people in the folder [folder], which the evening before names as it names what is booked. They have no hour. */
    fun birthdays(l: List<People.Birthday>, folder: Long, zone: ZoneId): List<One> = l.map { b ->
        One(MomentCard.Card(day = b.day, title = b.title, place = b.from, entryId = b.entry, folderId = folder, legType = People.BIRTHDAY, role = "${b.entry}", sources = listOf(b.entry),
            at = b.day.atTime(LocalTime.NOON).atZone(zone).toInstant(), past = b.day.plusDays(1).atStartOfDay(zone).toInstant()))
    }

    /** The moments of a folder. A doubtful booking speaks up on its page only, but for a return that another mail is sure of. [cards]: the days that the card of a letter takes care of, and [ended] those that are done on it. */
    fun of(s: FolderState, zone: ZoneId, cards: Set<String> = emptySet(), ended: Set<String> = emptySet(), hidden: Boolean = false, terms: AgreementTerms.Result = AgreementTerms.of(s.given, s.mails, zone), /** See [AheadAsk.of]. */ looked: Map<Long, Long> = emptyMap()): List<One> {
        val booked = returns(s, zone, terms, FolderTrip.of(s, zone, 1, doubts = false)?.let { MomentCard.all(it, terms) }.orEmpty()).map { c -> c.copy(bring = BringLines.shown(c.bring) { _, _ -> null }) }
        val visits = s.timeline.filter { it.current && it.kind == "appointment" }.mapNotNull { e -> val day = FolderRemind.day(e.kind, e.value); if (day in ended) null else visit(s, e, zone)?.let { One(it, hidden, covered = day in cards) } }
            // A booking that starts then is the same thing.
            .filter { v -> booked.none { it.at == v.card.at && it.timed == v.card.timed } }
        return (booked.map { One(it, hidden) } + visits).map { o -> o.copy(ask = AheadAsk.of(o.card, s, looked)) }.sortedBy { it.card.at }
    }

    /** [l] with the returns that another mail tells, see [RentalEnd.End]. Of two times the first one counts: too early is a wait, too late is a fee. */
    private fun returns(s: FolderState, zone: ZoneId, terms: AgreementTerms.Result, l: List<MomentCard.Card>): List<MomentCard.Card> {
        if (s.rentalEnds.isEmpty()) return l
        val all by lazy { FolderTrip.of(s, zone, 1)?.let { MomentCard.all(it, terms) }.orEmpty() }
        return s.rentalEnds.fold(l) { out, e ->
            fun of(c: MomentCard.Card) = c.legType == Leg.CAR && c.role == "end" && e.rental in c.sources
            val c = out.firstOrNull(::of) ?: all.firstOrNull(::of) ?: return@fold out
            val had = listOfNotNull(c.time).plus(c.times).mapNotNull(FolderTrip::clock); val times = (had + e.times).distinct().sorted(); val t = times.firstOrNull()
            val at = if (t == null) c.at else c.at.plus(Duration.between(had.minOrNull() ?: LocalTime.NOON, t))
            out.filterNot(::of) + c.copy(time = t?.toString(), times = emptyList(), conflict = false, at = at, asks = e.asks, told = if (times.size > 1) times.map { it.toString() } else emptyList(), title = if (e.asks) ASK else c.title)
        }
    }

    private fun visit(s: FolderState, e: FolderEntry, zone: ZoneId): MomentCard.Card? {
        val d = FolderCheck.date(e.value) ?: return null; val t = FolderCheck.time(e.value); val words = MailText.header(e.words)
        val at = d.atTime(t ?: LocalTime.NOON).atZone(zone).toInstant(); val p = TripPlace.of(e.place); val leg = Leg(type = Closing.APPOINTMENT, name = e.words)
        return MomentCard.Card(day = d, time = t?.toString(), title = words.ifBlank { "Appointment" }, place = p?.at.orEmpty(), address = p?.address.orEmpty(), lat = p?.lat ?: 0.0, lon = p?.lon ?: 0.0,
            entryId = e.id, folderId = e.folderId, legType = Closing.APPOINTMENT, sources = listOf(e.id), at = at,
            past = if (t == null) d.plusDays(1).atStartOfDay(zone).toInstant() else at.plus(Duration.ofHours(2)),
            closed = s.closings.any { it.holds("start", leg, d, t?.toString(), e.words, s.chain(e).map { x -> x.id }) })
    }

    /** [keys], and the name that a flight of them has now that its departure is known, so that this brings no second notice. */
    fun carried(all: List<One>, keys: Set<String>): Set<String> = keys + all.filter { o -> o.was?.let { it in keys } == true }.map { it.key }

    // ---- when ----

    /** The hours in which the evening notice can come: from 18:00 until the quiet hours. */
    fun evening(now: ZonedDateTime): Boolean = now.toLocalTime() >= EVENING && !Gate.inQuiet(quiet, now.hour)

    /** The one notice for all of [day], in the order of that day: what has a time first. The day is that of the phone, counted from the instant. */
    fun eveningOf(all: List<One>, day: LocalDate, zone: ZoneId, /** Midnight has passed since it came. */ today: Boolean = false): Say? =
        daySay(all.filter { !it.card.closed && !it.covered && it.day(zone) == day }, zone, today, day.atTime(MORNING).atZone(zone).toInstant(), asks = true)

    /**
     * What of today no evening named, [named], and no time to go says, neither a coming one nor one of [said]: it has no time, or it was read or
     * the phone came on when both were over. It comes from 07:00 until the quiet hours, and what [told] has stands until it is past.
     */
    fun morning(all: List<One>, now: ZonedDateTime, named: Set<String>, said: Set<String>, gone: Set<String>, told: Set<String>): Say? {
        val at = now.toInstant(); val awake = now.toLocalTime() >= MORNING && !Gate.inQuiet(quiet, now.hour)
        val l = all.filter { o -> val c = o.card; !c.closed && !o.covered && o.day(now.zone) == now.toLocalDate() && o.key !in named && o.key !in said && o.key !in gone && at < c.past && (o.key in told || awake && (!c.timed || o.alert <= at && at < c.at)) }
        return l.maxOfOrNull { it.card.past }?.let { daySay(l, now.zone, true, it) }
    }

    private fun daySay(all: List<One>, zone: ZoneId, today: Boolean, until: Instant, asks: Boolean = false): Say? {
        val l = all.distinctBy { it.key to it.card.title }.sortedWith(compareBy({ !it.card.timed }, { it.card.at }))
        val first = l.firstOrNull() ?: return null; val c = first.card
        // One question at a time. The next one stands there when this one has its answer.
        val asked = if (asks) l.firstOrNull { it.ask != null } else null
        fun question(o: One) = if (o === asked) o.ask!!.words else ""
        val then = l.drop(1).map { o -> "Then " + (if (o.hidden) "an appointment" else later(o.card, zone)) + "." + question(o).let { if (it.isEmpty()) "" else " $it" } }
        val text = (if (first.hidden) emptyList() else flight(first, zone) + listOf(both(c), if (c.gateCloses.isEmpty()) "" else "Gate closes ${c.gateCloses}.", if (c.bring.isEmpty()) "" else "Bring: ${c.bring.joinToString("; ").trimEnd('.')}.", clocks(c, zone))) + question(first) + then
        val day = if (today) "Today" else "Tomorrow"; val fly = c.legType == Leg.FLIGHT && c.goes.isNotEmpty() && !first.hidden; val open = fly && (c.boarding || !c.timed)
        val on = day + (if (c.timed) "${if (c.boarding) "," else ""} ${by(c)}${there(c, zone)}" else "") + ": "
        val short = if (first.doctor) "${if (today) "Today" else "Tomorrow"}: appointment" else on + thing(c)
        return Say(l, if (first.hidden) short else if (open) "$day: flight to ${c.goes}" else on + small(c), text.filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { if (first.hidden) "Open it to read more." else "" }, short, if (first.doctor) UNLOCK_HEALTH else if (c.legType == People.BIRTHDAY) UNLOCK_BIRTHDAY else UNLOCK,
            // The locked words of a visit leave the hour out as well.
            if (first.hidden || open || small(c) == thing(c)) "" else (if (first.doctor && c.timed) "${there(c, zone)}, " else "") + c.title + ".", until, ask = asked?.ask, asked = asked,
            head = if (fly) day + (if (open) "" else " " + there(c, zone)) + ": flight to ${c.goes}" else short)
    }
    /** What counts first of a journey: when and where one has to be, the seat, and when to leave. Of anything else only where it is. */
    private fun flight(o: One, zone: ZoneId): List<String> {
        val c = o.card; if (c.legType !in Leg.ways) return listOf(where(c))
        val at = place(c); val open = c.legType == Leg.FLIGHT && c.goes.isNotEmpty() && (c.boarding || !c.timed)
        return listOf(if (c.boarding && open) "Boarding ${hour(c)}" + (if (at.isEmpty()) "." else " at $at") else where(c), if (c.boarding && open) told(c) else "", c.people.filter { it.contains("seat ", true) }.joinToString("; ").let { if (it.isEmpty()) "" else "$it." },
            if (open) "${c.title.substringBefore(" to ")}." else "", o.plan?.let { Leave.leave(it, zone) + "." }.orEmpty())
    }

    /** The moments with a time, together where their notices come close. Closed ones count, so that a word of the person does not move another notice. */
    private fun together(all: List<One>): List<List<One>> = all.filter { it.card.timed }.distinctBy { it.key to it.card.title }.sortedWith(compareBy({ it.alert }, { it.card.at })).fold(ArrayList<ArrayList<One>>()) { out, o ->
        out.apply { if (lastOrNull()?.let { o.alert <= it.first().alert.plus(CLOSE) } == true) last() += o else add(arrayListOf(o)) }
    }

    /** When the notice of each moment comes, by its key: with the first of those that it stands together with. */
    fun starts(all: List<One>): Map<String, Instant> = together(all).flatMap { l -> l.map { it.key to l.first().alert } }.toMap()

    /** The notice of now, which is the last one whose time has come. [early]: how much sooner the phone rings when it cannot ring on time. [gone]: what was swiped away. What has begun is said no more, but
     * a notice of [said] stands until its moment is past. In the quiet hours it makes no sound when an evening notice that rang [named] all of it. */
    fun go(all: List<One>, now: ZonedDateTime, early: Duration = Duration.ZERO, gone: Set<String> = emptySet(), said: Set<String> = emptySet(), named: Set<String> = emptySet()): Say? {
        val at = now.toInstant(); val zone = now.zone
        val l = together(all).lastOrNull { it.first().alert.minus(early) <= at }.orEmpty().filter { !it.card.closed && it.key !in gone && at < (if (it.key in said) it.card.past else it.card.at) }
        val first = l.firstOrNull() ?: return null; val c = first.card
        fun go(o: One) = o.plan?.takeIf { !o.hidden }?.let { Leave.leave(it, zone) }.orEmpty()
        fun rest(o: One) = if (o.hidden) emptyList() else listOf(o.plan?.let { Leave.way(it, zone) + "." }.orEmpty(), if (o.plan == null) "" else Leave.counted(o.card), where(o.card), both(o.card), if (o.card.gateCloses.isEmpty()) "" else "Gate closes ${o.card.gateCloses}.", if (o.card.booking.isEmpty()) "" else "Booking ${o.card.booking}.", clocks(o.card, zone)).filter { it.isNotEmpty() }
        val text = rest(first).joinToString(" ") + l.drop(1).joinToString("") { o -> "\n" + (listOf(title(o).let { if (it.endsWith("?")) it else "$it." }, go(o).let { if (it.isEmpty()) "" else "$it." }) + rest(o)).filter { it.isNotEmpty() }.joinToString(" ") } +
            // The one behind it is named once: as a line of its own in this notice, or here.
            (if (l.size > 1 || first.hidden) "" else first.plan?.then?.takeIf { it.isNotEmpty() }?.let { "\n$it" }.orEmpty())
        val own = l.drop(1).joinToString("") { "${short(it, zone)}\n" }
        val leave = go(first)
        return Say(l, if (leave.isEmpty()) title(first) else "$leave: " + if (c.asks) title(first).replaceFirstChar(Char::lowercase) else "${small(c)}, ${by(c)}${hour(c)}", text.trim().ifEmpty { if (first.hidden) "Open it to read more." else "" }, short(first, zone), own + if (first.doctor) UNLOCK_HEALTH else UNLOCK,
            if (first.hidden || c.legType == Leg.CAR || c.legType == Leg.STAY) "" else c.title + ".", l.maxOf { it.card.past }, quiet = Gate.inQuiet(quiet, now.hour) && l.all { it.covered || it.key in named }, leave = leave)
    }

    /** The next time that a notice can come after [now], or null. [said] are the moments and [days] the evenings that were said already, and [named] what an evening or a morning has named. */
    fun next(all: List<One>, now: ZonedDateTime, early: Duration, said: Set<String>, days: Set<LocalDate>, named: Set<String> = emptySet()): ZonedDateTime? {
        val zone = now.zone; val open = all.filter { !it.card.closed && !it.covered }
        val mornings = open.filter { !it.card.timed && it.key !in named }.map { it.day(zone).atTime(MORNING).atZone(zone) }
        val evenings = open.map { it.day(zone) }.distinct().filter { it !in days }.map { it.minusDays(1).atTime(EVENING).atZone(zone) }
        val goes = together(all).filter { l -> l.any { !it.card.closed && it.key !in said } }.map { it.first().alert.minus(early).atZone(zone) }
        return (evenings + mornings + goes).filter { it > now }.minOrNull()
    }

    // ---- on the page ----

    /** The appointments that the page speaks of: from the evening before until they are past. */
    fun visits(all: List<One>, now: ZonedDateTime): List<MomentCard.Card> = all.filter { it.doctor && !it.covered && !it.card.closed && it.day(now.zone).minusDays(1).atTime(EVENING).atZone(now.zone) <= now && now.toInstant() < it.card.past }.map { it.card }

    /** The appointments of today that are past without a word of the person. */
    fun missed(all: List<One>, now: ZonedDateTime): List<MomentCard.Card> = all.filter { it.doctor && !it.covered && !it.card.closed && it.card.day == now.toLocalDate() && it.card.past <= now.toInstant() }.map { it.card }

    // ---- the words ----

    /** "19:05 on your phone", blank when both show the same. */
    fun onPhone(c: MomentCard.Card, zone: ZoneId): String = here(c, zone)?.let { "$it on your phone" }.orEmpty()

    private fun by(c: MomentCard.Card) = if (c.legType == Leg.STAY && c.role == "start") "from " else if (c.role == "end" && !c.asks) "by " else if (c.boarding) "boarding " else ""
    private fun hour(c: MomentCard.Card) = c.time ?: c.times.joinToString(" or ")
    private fun own(c: MomentCard.Card) = c.legType == Leg.CAR || c.legType == Leg.STAY
    private fun small(c: MomentCard.Card) = if (own(c)) c.title.replaceFirstChar(Char::lowercase) else c.title
    /** What it is without a name or a place. */
    private fun thing(c: MomentCard.Card) = if (own(c)) small(c) else when (c.legType) { Leg.TABLE -> "a table"; Leg.EVENT -> "an event"; in Leg.ways -> "a ${c.legType}"; Closing.APPOINTMENT -> "an appointment"; People.BIRTHDAY -> "a birthday"; else -> "a booking" }
    private fun title(o: One) = if (o.hidden) "Appointment, ${hour(o.card)}" else if (o.card.asks) "Your rental car, ${hour(o.card)}, return or pick-up?" else "${o.card.title}, ${by(o.card)}${hour(o.card)}"
    private fun short(o: One, zone: ZoneId): String {
        val c = o.card
        val name = when (c.legType) { Leg.CAR -> if (c.asks) "Car return or pick-up" else if (c.role == "end") "Car return" else "Pick-up"; Leg.STAY -> if (c.role == "end") "Check-out" else "Check-in"; Leg.TABLE -> "Table"; Leg.EVENT -> "Event"; in Leg.ways -> c.legType.replaceFirstChar(Char::uppercase); else -> "Booking" }
        return (if (o.doctor) "Appointment, ${hour(c)}" else "$name ${by(c).ifEmpty { "at " }}${hour(c)}") + (here(c, zone)?.let { ", $it on your phone" } ?: "")
    }
    /** "Boarding 11:00.", when the notice counts from the departure. The check names both already. */
    private fun both(c: MomentCard.Card) = if (c.both.isEmpty() || c.check.isNotEmpty() && c.boards?.let { it > c.at } == true) "" else "${c.both}."
    private fun later(c: MomentCard.Card, zone: ZoneId) = if (c.asks) (if (c.timed) "${there(c, zone)}: " else "") + "${small(c)} ${WHICH.dropLast(1)}" else (if (c.timed) "${by(c)}${there(c, zone)}: " else "") + (if (c.timed) c.title else small(c)) + c.companyShown.let { if (it.isEmpty()) "" else if (c.legType == Leg.STAY) (if (c.role == "end") " of $it" else " at $it") else ", $it" } + (if (c.gateCloses.isEmpty()) "" else ", gate closes ${c.gateCloses}") + (here(c, zone)?.let { ", " + (if (far(c, zone)) "${hour(c)} " else "") + Zones.shown(c.zoneId) } ?: "")
    /** "Two times are told: 10:00 and 17:00.", blank when there is one. */
    fun told(c: MomentCard.Card): String = if (c.check.isNotEmpty()) c.check else if (c.told.isEmpty()) "" else "${if (c.told.size == 2) "Two" else "${c.told.size}"} times are told: ${c.told.dropLast(1).joinToString(", ")} and ${c.told.last()}."
    /** Where to be, as the card says it, with what the card says of an address that no mail gave. */
    private fun where(c: MomentCard.Card) = listOf(if (c.asks) WHICH else "", told(c), if (c.places.size > 1) "Two places are told: ${c.places.joinToString(" and ")}." else place(c)).filter { it.isNotEmpty() }.joinToString(" ")
    private fun place(c: MomentCard.Card) = listOf(c.placeLine.removePrefix("${c.title}, "), if (c.placeLine.contains(c.placeShown)) "" else c.placeShown, c.gateLine).filter { it.isNotEmpty() && it != c.title }.joinToString(", ").let { if (it.isEmpty()) "" else "$it." } +
        listOf(c.found, c.coverLine).filter { it.isNotEmpty() }.joinToString("") { " " + it.trimEnd('.') + "." }
    /** The hour on the phone, when its clock shows another one than that of the place. */
    private fun here(c: MomentCard.Card, zone: ZoneId): String? {
        val at = stated(c) ?: return null
        return at.withZoneSameInstant(zone).takeIf { it.offset != at.offset }?.toLocalTime()?.toString()
    }
    /** The time as the mail has it, on the clocks of its place. [MomentCard.Card.at] can be later: nobody checks in before the landing. */
    private fun stated(c: MomentCard.Card): ZonedDateTime? = Zones.of(c.zoneId)?.let { z -> (c.time ?: c.times.firstOrNull())?.let(FolderTrip::clock)?.let { c.day.atTime(it).atZone(z) } }
    /** True when the place has another date then than the phone. */
    private fun far(c: MomentCard.Card, zone: ZoneId) = here(c, zone) != null && stated(c)?.withZoneSameInstant(zone)?.toLocalDate() != c.day
    /** The hour beside "Tomorrow": that of the place, but where the place has another date the word and the hour would not belong together. */
    private fun there(c: MomentCard.Card, zone: ZoneId) = if (far(c, zone)) here(c, zone) else hour(c)
    private fun clocks(c: MomentCard.Card, zone: ZoneId) = here(c, zone)?.let { "${hour(c)}${if (far(c, zone)) " on ${FolderTrip.on(c.day)}" else ""} is ${Zones.shown(c.zoneId)}, $it on your phone." }.orEmpty()
}
