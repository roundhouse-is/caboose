package app.caboose.folders

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** One flight in the code of a boarding pass. It has no time. */
data class CodedFlight(val name: String, /** [name] filled its field, so its end may be missing. */ val cut: Boolean, val booking: String, val from: String, val to: String, val number: String, val day: LocalDate, val seat: String)

/**
 * The code on a boarding pass, in the form that all airlines use (IATA Resolution 792, "BCBP"): flight, day, airports, seat and name. It was
 * written by the airline for a machine, so it is sure where the words of the pass were misread. It never goes to a model or a log.
 * The iPhone app has the same rules, and both read flight-card.json.
 */
object BoardingCode {
    private const val HEAD = 23; private const val LEG = 37; private const val AHEAD = 60L
    private val list = ListSerializer(String.serializer())

    /**
     * The flights in [value], or none when it is no such code. The code has the day of the year and no year. That comes from the day the pass
     * was made, which most codes have, else from the days with a year that the paper has [printed], else from the day the paper came, [near].
     */
    fun of(value: String, near: LocalDate, printed: List<LocalDate> = emptyList()): List<CodedFlight> {
        val count = value.getOrNull(1)?.digitToIntOrNull() ?: return emptyList()
        if (value[0] != 'M' || count !in 1..4 || value.length < HEAD + LEG) return emptyList()
        val field = value.substring(2, 22); val name = field.trim(); val out = ArrayList<CodedFlight>(); var at = HEAD; val made = made(value, near)
        repeat(count) {
            if (value.length < at + LEG) return if (out.isEmpty()) emptyList() else out
            val s = value.substring(at, at + LEG); fun f(a: Int, b: Int) = s.substring(a, b).trim()
            val from = f(7, 10); val to = f(10, 13); val line = f(13, 16); val flight = f(16, 21).trimStart('0'); val day = f(21, 24).toIntOrNull()?.let { day(it, near, made, printed) }
            val more = s.substring(35, 37).toIntOrNull(16)
            if (!airport(from) || !airport(to) || line.length !in 2..3 || flight.none(Char::isDigit) || day == null || more == null) return emptyList()
            out += CodedFlight(name, field.last() != ' ', f(0, 7), from, to, "$line $flight", day, f(25, 29).trimStart('0').takeIf { s -> s.any(Char::isDigit) }.orEmpty())
            at += LEG + more
        }
        return out
    }
    private fun airport(s: String) = s.length == 3 && s.all { it in 'A'..'Z' }
    private fun day(year: Int, n: Int): LocalDate? = LocalDate.of(year, 1, 1).let { if (n in 1..it.lengthOfYear()) it.withDayOfYear(n) else null }
    /** The day on which the pass was made: the last digit of its year and the day of that. A pass is made before its paper comes. */
    private fun made(value: String, near: LocalDate): LocalDate? {
        val at = HEAD + LEG; val size = value.substring(at - 2, at).toIntOrNull(16) ?: return null
        if (size < 11 || value.length < at + 11 || value[at] != '>' || (value.substring(at + 2, at + 4).toIntOrNull(16) ?: 0) < 7) return null
        val year = value[at + 7].digitToIntOrNull() ?: return null; val n = value.substring(at + 8, at + 11).toIntOrNull() ?: return null
        return (near.year + 1 downTo near.year - 9).filter { it % 10 == year }.mapNotNull { day(it, n) }.firstOrNull { it <= near.plusDays(2) }
    }
    /** Nobody has a pass more than [AHEAD] days before the flight, so without another word it is the last such day until then. */
    private fun day(n: Int, near: LocalDate, made: LocalDate?, printed: List<LocalDate>): LocalDate? =
        if (made != null) (made.year..made.year + 8).mapNotNull { day(it, n) }.firstOrNull { it >= made.minusDays(1) }
        else printed.filter { it.dayOfYear == n }.minByOrNull { abs(ChronoUnit.DAYS.between(near, it)) } ?: (near.year + 1 downTo near.year - 8).mapNotNull { day(it, n) }.firstOrNull { it <= near.plusDays(AHEAD) }

    /** What [FolderMail.codes] keeps when the codes [values] were found on a paper: what it [had] and the codes of boarding passes. Null when that is no change. */
    fun keep(had: String, values: List<String>): String? {
        val new = values.filter { of(it, LocalDate.ofEpochDay(0)).isNotEmpty() }; if (new.isEmpty()) return null
        val old = kept(had); return if (old.containsAll(new)) null else Json.encodeToString(list, (old + new).distinct())
    }
    private fun kept(s: String): List<String> = if (s.isEmpty()) emptyList() else runCatching { Json.decodeFromString(list, s) }.getOrDefault(emptyList())
    private fun flights(m: FolderMail, zone: ZoneId): List<CodedFlight> { val at = Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate(); val printed = FolderDates.find(m.text).mapNotNull(::full); return kept(m.codes).flatMap { of(it, at, printed) }.distinct() }
    private fun full(s: SeenDay): LocalDate? = s.year?.takeIf { !s.unsure }?.let { y -> runCatching { LocalDate.of(y, s.month, s.day) }.getOrNull() }

    /** True when a code of a boarding pass was found on [m]. */
    fun has(m: FolderMail): Boolean = kept(m.codes).any { of(it, LocalDate.ofEpochDay(0)).isNotEmpty() }

    /** True when a code of [m] has the flight [number] on [day]. */
    fun on(m: FolderMail, number: String, day: LocalDate, zone: ZoneId): Boolean = m.codes.isNotEmpty() && flights(m, zone).any { plain(it.number) == plain(number) && it.day == day }

    /** What to check when the words of the paper [m] have another day or seat than its code for the flight [number] on [day], else blank. */
    fun differs(m: FolderMail, number: String, day: LocalDate, zone: ZoneId): String {
        if (!m.isPaper || !on(m, number, day, zone)) return ""
        val seen = FolderDates.find(m.text).filter { !it.unsure }
        val other = if (seen.any { it.names(day) }) null else (1L..3L).flatMap { listOf(day.minusDays(it), day.plusDays(it)) }.firstOrNull { d -> seen.any { it.names(d) } }
        if (other == null) {
            val has = flights(m, zone).filter { plain(it.number) == plain(number) && it.day == day }.map { it.seat }.filter { it.isNotEmpty() }; val words = PassRows.seats(m.text)
            return if (has.size != 1 || words.size != 1 || has == words) "" else "The code of the pass has seat ${has[0]} and its words have seat ${words[0]}. Check the seat."
        }
        return "The code of the pass has ${TripFrame.short(day)} and its words have ${TripFrame.short(other)}. Check the day."
    }

    /** [all] with what the codes on the boarding passes among [mails] say. What the person wrote or confirmed stays. */
    fun known(mails: List<FolderMail>, all: List<FolderEntry>, zone: ZoneId): List<FolderEntry> {
        val coded = mails.filter { it.codes.isNotEmpty() && it.isPaper && it.place == FolderMail.IN }.ifEmpty { return all }
        return coded.fold(all) { l, m -> val f = flights(m, zone); if (f.isEmpty()) l else with(m, l, f, false) }
    }

    /** [read], what a model read on the paper [m], with what its code says, and with a booking for a flight that nobody read. [beside] are the bookings the folder has. */
    fun join(m: FolderMail, read: List<FolderEntry>, beside: List<FolderEntry>, zone: ZoneId): List<FolderEntry> {
        val coded = flights(m, zone); if (coded.isEmpty() || !m.isPaper) return read
        val out = with(m, read, coded, true)
        // The times that the pass itself explains, when it is of one flight.
        val alone = coded.distinctBy { plain(it.number) to it.day }.size == 1; val told = if (alone) PassRows.told(m.text) else null; val boards = if (alone) PlanCheck.boarding(m.text)?.toString().orEmpty() else ""
        val new = coded.groupBy { plain(it.number) to it.day }.values.filter { l -> (out + beside.filter { m.part != 0L && it.sourceId == m.part || it.sourceId == m.id }).none { e -> Leg.of(e)?.let { it.type == Leg.FLIGHT && plain(it.number) == plain(l[0].number) } == true } }.map { l ->
            val f = l[0]; val leg = Leg(Leg.FLIGHT, f.number, booking = f.booking, from = spot(f.from), to = spot(f.to), people = Riders.once(l.map { Rider(it.name, it.seat) }), boards = boards).let { x -> x.copy(end = told?.lands?.let { PlanCheck.landing(x, f.day, told.leaves, null, it, m.text) }.orEmpty()) }
            FolderEntry(folderId = m.folderId, kind = Leg.KIND, words = leg.title(), value = told?.let { f.day.atTime(it.leaves).toString() } ?: "${f.day}", quote = "", source = FolderEntry.MAIL, sourceId = m.id, at = m.at, plan = leg.text)
        }
        return out + new
    }
    private fun spot(code: String) = Spot(code, code, zone = Zones.airport(code))

    /** [fresh]: a doubt is only that of the check. Later it can also be that a mail has another time. */
    private fun with(m: FolderMail, all: List<FolderEntry>, coded: List<CodedFlight>, fresh: Boolean): List<FolderEntry> {
        val own = all.filter { it.kind == Leg.KIND && it.source == FolderEntry.MAIL && it.sourceId == m.id && Leg.of(it)?.type == Leg.FLIGHT }
        val lone = own.singleOrNull()?.id.takeIf { coded.distinctBy { plain(it.number) to it.day }.size == 1 }
        return all.map { e ->
            if (e.kind != Leg.KIND || e.source != FolderEntry.MAIL || e.mine || e.confirmed || e.gone) return@map e
            val part = m.part != 0L && e.sourceId == m.part; if (e.sourceId != m.id && !part) return@map e
            val l = Leg.of(e)?.takeIf { it.type == Leg.FLIGHT } ?: return@map e
            // The mail of the pass may have more flights and other days, so there the number and the day have to agree.
            val mine = coded.filter { plain(it.number) == plain(l.number) && (!part || it.day == FolderCheck.date(e.value)) }.let { n -> if (n.isEmpty() && e.id == lone && !part) coded else n }
            val f = mine.firstOrNull { it.day == FolderCheck.date(e.value) } ?: mine.firstOrNull() ?: return@map e
            one(m, e, l, mine.filter { it.day == f.day }, fresh, coded.distinctBy { plain(it.number) to it.day }.size == 1)
        }
    }

    private fun one(m: FolderMail, e: FolderEntry, l: Leg, coded: List<CodedFlight>, fresh: Boolean, /** The pass has no other flight. */ alone: Boolean): FolderEntry {
        val f = coded[0]; val was = FolderCheck.date(e.value); val time = FolderCheck.time(e.value); val open = e.doubt.isNotEmpty()
        // The code makes the flight and its day sure, and no time. A time of a doubtful reading is sure only where the pass says what it is. Else it stays and asks.
        val told = if (alone) PassRows.told(m.text) else null; var asks = false
        val boarding = time != null && PlanCheck.boards(m.text, time); val landing = time != null && PlanCheck.arrives(m.text, time)
        val leaves = time?.takeIf { !open || PlanCheck.departs(m.text, it) } ?: told?.leaves?.takeIf { time == null || told.other(time) }
        val stays = time?.takeIf { leaves == null && !boarding && !landing }
        if (stays != null || leaves == null && time == null && PassRows.unexplained(m.text)) asks = true
        val had = FolderTrip.clock(l.boards)
        val boards = had?.takeIf { !open || PlanCheck.boards(m.text, it) } ?: (if (boarding && leaves != time) time else null) ?: (if (alone) PlanCheck.boarding(m.text)?.takeIf { b -> leaves == null || PlanCheck.soon(b, leaves) } else null) ?: had?.also { asks = true }
        if (FolderTrip.clock(l.closes)?.let { !FolderCheck.clock(m.text, it) } == true || listOf(l.from.gate, l.from.terminal).any { it.isNotEmpty() && !FolderCheck.has(m.text.uppercase(), it.uppercase()) } || PassRows.otherGate(m.text, l.from.gate) || PassRows.otherTerminal(m.text, l.from.terminal)) asks = true
        val lands = FolderCheck.time(l.end) ?: FolderTrip.clock(l.end) ?: (if (landing && leaves != time) time else null) ?: told?.lands
        val end = if (!open && was == f.day && (l.end.isNotEmpty() || lands == null)) l.end else if (lands == null) "" else if (!open || PlanCheck.arrives(m.text, lands)) PlanCheck.landing(l, f.day, leaves ?: stays, null, lands, m.text).orEmpty() else { asks = true; if (was == f.day) l.end else "T$lands" }
        fun at(s: Spot, code: String) = if (s.code == code) s else if (s.code.isEmpty() && s.name.isNotEmpty()) s.copy(code = code, zone = Zones.airport(code).ifEmpty { s.zone }) else Spot(code, code, s.terminal, s.gate, zone = Zones.airport(code))
        // A cut name can fit two of one family: then the seat says who it is, and nobody is taken by two names.
        val taken = HashMap<Int, String>()
        val people = coded.fold(l.people) { p, c ->
            val fit = p.indices.filter { (it !in taken || !c.cut && taken[it] == c.name) && Riders.coded(p[it].name, c.name, c.cut) }
            val i = fit.firstOrNull { c.seat.isNotEmpty() && p[it].seat.trimStart('0') == c.seat } ?: fit.firstOrNull() ?: if (p.size == 1 && p[0].name.isBlank()) 0 else -1
            taken[if (i < 0) p.size else i] = c.name
            if (i < 0) p + Rider(c.name, c.seat) else p.mapIndexed { n, r -> if (n == i) Rider(r.name.ifBlank { c.name }, c.seat.ifEmpty { r.seat }) else r }
        }
        val leg = l.copy(number = if (plain(l.number) == plain(f.number)) l.number else f.number, booking = l.booking.ifEmpty { f.booking }, from = at(l.from, f.from), to = at(l.to, f.to), end = end, boards = boards?.toString().orEmpty(), people = Riders.once(people))
        val sure = e.copy(value = (leaves ?: stays)?.let { f.day.atTime(it).toString() } ?: "${f.day}", words = leg.title(), plan = leg.text, doubt = if (open && asks) FolderEntry.COMPARE else if (fresh || leaves == null) "" else e.doubt)
        return if (sure == e) e else sure
    }

    /** "NV 0482" and "nv482" are one number. */
    private fun plain(s: String): String { val p = Leg.plain(s); val i = p.drop(2).indexOfFirst(Char::isDigit); return if (i < 0) p else p.take(2 + i) + p.drop(2 + i).trimStart('0') }
}
