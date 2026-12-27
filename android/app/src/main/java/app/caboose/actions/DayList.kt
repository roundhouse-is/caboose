package app.caboose.actions

import app.caboose.calendar.MomentCard
import app.caboose.folders.Ahead
import app.caboose.folders.FolderShelfRules
import app.caboose.folders.Leg
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The one list by day: what is booked and what the person has to do. Chats, the Timetable, the widget and Live read it, so the first thing is
 * the same everywhere. It adds the bookings to [ActionBoard] and takes no step out. Pure.
 * The iPhone app has the same rules, and both read daylist.json.
 */
object DayList {
    /** The groups in their order. [WRONG]: cancelled, and something else can still be had. */
    enum class Part(val key: String, val title: String) {
        WRONG("wrong", "Cancelled"), NOW("now", "Today"), TODAY("today", "Today"), EARLIER("earlier", "Earlier today"),
        OK("ok", ActionGroup.OK.title), OVERDUE("overdue", ActionGroup.OVERDUE.title), TOMORROW("tomorrow", "Tomorrow"), LATER("later", "Later"),
    }

    /** A step in [row], or a booking in [one]. [then]: the other trains of the same booking, which stand under it. [shut]: neither, but the name of the locked health folder whose steps it stands for, and [day] and [part] when, see [DayList.shut]. */
    data class Item(val row: ActionRow? = null, val one: Ahead.One? = null, val then: List<Ahead.One> = emptyList(), val shut: String = "", val day: LocalDate? = null, val part: Part = Part.TODAY) {
        val key: String get() = if (shut.isNotEmpty()) (if (part == Part.TODAY) "shut:$shut" else "shut:${part.key}:$shut") else row?.let { "row:${it.id}" } ?: one!!.card.let { "${if (it.cancelled) "lost" else "one"}:${it.folderId}:${it.entryId}:${it.role}" }
        /** The entry of the booking for the page of its folder. */
        val card: MomentCard.Card? get() = one?.card
        /** What the line of [shut] says: neither what it is nor how much. */
        val words: String get() = when (part) { Part.TOMORROW -> FolderShelfRules.ONE_TOMORROW; Part.LATER -> FolderShelfRules.ONE_LATER; else -> FolderShelfRules.ONE_TODAY }
    }

    data class Section(val part: Part, val items: List<Item>)

    /** [hero]: the key of the booking that is drawn as a card, the next one of today, or in the evening that of tomorrow. [eve]: the keys of the bookings of tomorrow that have come up, from 18:00 on. */
    data class Board(val sections: List<Section> = emptyList(), val count: Int = 0, val overdue: Int = 0, val hero: String = "", val eve: Set<String> = emptySet()) {
        val items: List<Item> get() = sections.flatMap { it.items }
        val card: Item? get() = items.firstOrNull { it.key == hero }
        fun of(vararg parts: Part): List<Item> = sections.filter { it.part in parts }.flatMap { it.items }
        /** Nothing but what can wait. */
        val quiet: Boolean get() = sections.all { it.part == Part.LATER || it.part == Part.EARLIER }
    }

    /**
     * Until when a booking that has begun is on top: its end, or the notice of a later one of [all]. A train whose mail names no arrival has
     * no end before midnight, and nobody says that a car is picked up. One that is closed or over counts too, so nothing comes back on top.
     */
    private fun until(o: Ahead.One, all: List<Ahead.One>): Instant =
        if (!o.card.timed) o.card.past else all.filter { it.card.timed && it.card.at > o.card.at }.minOfOrNull { it.alert }?.let { minOf(o.card.past, maxOf(it, o.card.at)) } ?: o.card.past

    fun build(board: ActionBoard, booked: List<Ahead.One>, lost: List<Ahead.One>, now: ZonedDateTime): Board {
        val at = now.toInstant(); val zone = now.zone; val today = now.toLocalDate(); val parts = LinkedHashMap<Part, MutableList<Item>>()
        fun add(p: Part, i: Item) { parts.getOrPut(p) { ArrayList() } += i }
        lost.sortedBy { it.card.at }.forEach { add(Part.WRONG, Item(one = it)) }
        val letters = board.rows.filter { it.kind == ActionKind.LETTER_STEP }.mapNotNull { it.input.dueDay }.toSet()
        // The card of a letter has the same appointment as a step with its own button, and one line is enough.
        val open = booked.filter { !it.card.closed && !(it.covered && day(it, zone) in letters) }.distinctBy { it.key to it.card.title }
        val (gone, rest) = open.sortedWith(inTime(zone)).partition { until(it, booked) <= at }
        // What gave way waits behind the rest of its day.
        val behind = gone.filter { it.card.past > at }.map { Item(one = it) }
        (gone.filter { it.card.past <= at }.map { Item(one = it) } + fold(rest, zone)).forEach { i ->
            val o = i.one!!; val d = day(o, zone)
            when {
                o.card.past <= at -> if (d == today && o.card.closing.isNotEmpty()) add(Part.EARLIER, i)
                o.card.timed && o.alert <= at -> add(Part.NOW, i)
                d <= today -> add(Part.TODAY, i)
                d == today.plusDays(1) -> add(Part.TOMORROW, i)
                else -> add(Part.LATER, i)
            }
        }
        board.sections.forEach { s -> s.rows.forEach { r -> add(when (s.group) {
            ActionGroup.OK -> Part.OK; ActionGroup.OVERDUE -> Part.OVERDUE; ActionGroup.TODAY -> Part.TODAY; ActionGroup.TOMORROW -> Part.TOMORROW
            ActionGroup.LATER, ActionGroup.NO_DAY, ActionGroup.LOOK -> Part.LATER
        }, Item(row = r)) } }
        val sections = Part.entries.mapNotNull { p -> parts[p]?.let { l -> Section(p, if (p in BY_TIME) l.sortedWith(compareBy({ on(it, zone) ?: LocalDate.MAX }, { time(it, zone) ?: LocalTime.MAX })) else l) } }
            .let { l -> if (behind.isEmpty()) l else Part.entries.mapNotNull { p -> (l.firstOrNull { it.part == p }?.items.orEmpty() + if (p == Part.TODAY) behind else emptyList()).let { if (it.isEmpty()) null else Section(p, it) } } }
        fun up(p: Part) = sections.filter { it.part == p }.flatMap { it.items }.filter { it !in behind && it.one?.card?.let { c -> c.comes(zone) <= at } == true }
        // A parcel on its last day stands before a booking whose time to go has not come yet.
        val parcel = sections.filter { it.part == Part.TODAY }.flatMap { it.items }.firstOrNull { (it.row?.input?.target as? ActionTarget.Pickup)?.last == true }
        val eve = up(Part.TOMORROW); val hero = up(Part.NOW).firstOrNull() ?: parcel ?: (up(Part.TODAY) + eve).firstOrNull()
        return Board(sections, board.count, board.overdueCount, hero?.key.orEmpty(), eve.map { it.key }.toSet())
    }

    /**
     * The first [most] for Chats: what is of today, waits or is late, and in the evening what is up for tomorrow. The next booking always
     * has a place, the last one if it comes after.
     */
    fun near(b: Board, most: Int = 3): List<Item> {
        // A parcel on its last day is the only card that is no booking, and it stands first.
        val parcel = b.card?.takeIf { it.row != null }
        val all = (b.of(Part.WRONG, Part.NOW, Part.TODAY, Part.OK, Part.OVERDUE) + b.of(Part.TOMORROW).filter { it.key in b.eve }).let { l -> if (parcel == null) l else listOf(parcel) + (l - parcel) }
        val next = b.card?.takeIf { it.one != null } ?: all.firstOrNull { it.one?.card?.cancelled == false }
        return if (next == null || next in all.take(most)) all.take(most) else all.take(most - 1) + next
    }

    /** Whether [i] is something to do in a health folder or a chat on one. A question of such a chat hides its own words. */
    fun covered(i: Item): Boolean = i.row != null && i.row.kind != ActionKind.APPROVAL && i.row.input.health.isNotEmpty()

    /**
     * [b] as Chats and the Timetable show it while the lock is shut. All that is to do today or late in one health folder is one line in the
     * place of the first, which says neither what nor how much. So is what is of tomorrow, and what comes later. The counts stay.
     */
    fun shut(b: Board): Board {
        val seen = HashSet<String>()
        return b.copy(sections = b.sections.mapNotNull { s ->
            val part = if (s.part == Part.OVERDUE) Part.TODAY else s.part
            s.items.mapNotNull { i -> if (!covered(i)) i else i.row!!.input.let { r -> Item(shut = r.health, day = r.dueDay, part = part).takeIf { seen.add(it.key) } } }.let { l -> if (l.isEmpty()) null else s.copy(items = l) }
        })
    }

    /** The word above [near]. In the evening the card says itself that it is of tomorrow. */
    fun head(b: Board, near: List<Item>): String = if (b.of(Part.TOMORROW).containsAll(near)) "Next" else "Today"

    private val BY_TIME = setOf(Part.TODAY, Part.TOMORROW, Part.LATER)
    private fun inTime(zone: ZoneId): Comparator<Ahead.One> = compareBy({ day(it, zone) }, { !it.card.timed }, { it.card.at })
    private fun day(o: Ahead.One, zone: ZoneId): LocalDate = if (o.card.timed) o.card.at.atZone(zone).toLocalDate() else o.card.day
    private fun on(i: Item, zone: ZoneId): LocalDate? = i.one?.let { day(it, zone) } ?: i.day ?: i.row?.takeIf { it.group != ActionGroup.LOOK }?.input?.dueDay
    private fun time(i: Item, zone: ZoneId): LocalTime? = if (i.one != null) i.one.card.takeIf { it.timed }?.at?.atZone(zone)?.toLocalTime() else i.row?.input?.dueTime

    /** The trains of one booking on one day are one line. */
    private fun fold(all: List<Ahead.One>, zone: ZoneId): List<Item> = all.fold(ArrayList()) { out, o ->
        val c = o.card
        val with = if (!Leg(type = c.legType).moves || c.booking.isBlank()) -1 else out.indexOfLast { i -> i.one!!.let { f -> f.card.folderId == c.folderId && f.card.legType == c.legType && f.card.booking == c.booking && day(f, zone) == day(o, zone) } }
        if (with < 0) out += Item(one = o) else out[with] = out[with].let { it.copy(then = it.then + o) }
        out
    }

    /**
     * [new] in the order of [was], so that nothing moves under a finger while the screen is looked at. What is gone goes, and what is new
     * comes in at its place, and so does a mail that the person looked at and called real. Coming back to the screen starts anew.
     */
    fun hold(was: Board?, new: Board): Board {
        if (was == null) return new
        val sure = new.items.filter { it.row != null && it.row.group != ActionGroup.LOOK }.map { it.key }.toSet()
        val old = was.sections.flatMap { s -> s.items.filterNot { it.row?.group == ActionGroup.LOOK && it.key in sure }.map { it.key to s.part } }.toMap(); val place = old.keys.withIndex().associate { it.value to it.index }
        val parts = new.sections.flatMap { s -> s.items.map { (old[it.key] ?: s.part) to it } }.groupBy({ it.first }, { it.second })
        val sections = Part.entries.mapNotNull { p -> parts[p]?.let { l ->
            val out = l.filter { it.key in place }.sortedBy { place.getValue(it.key) }.toMutableList()
            l.forEachIndexed { i, x -> if (x.key !in place) { val next = l.drop(i + 1).firstOrNull { it.key in place }; out.add(if (next == null) out.size else out.indexOf(next), x) } }
            Section(p, out)
        } }
        // The card stays the card until it is gone.
        return new.copy(sections = sections, hero = was.hero.takeIf { h -> h.isNotEmpty() && sections.any { s -> s.part != Part.EARLIER && s.items.any { it.key == h } } } ?: new.hero)
    }

    // ---- the words ----

    /** What the line of a booking says. Your health says only that there is an appointment. */
    fun title(o: Ahead.One): String = if (o.hidden) (if (o.card.cancelled) "A cancelled appointment" else "An appointment") else o.card.title

    private val near = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
    private val far = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

    /** "4. Next: Sat, Return the car. 2 without a day" for the row that holds what comes later. */
    fun later(items: List<Item>, now: ZonedDateTime): String {
        val first = items.firstOrNull { on(it, now.zone) != null } ?: return "${items.size} without a day"
        val d = on(first, now.zone)!!; val none = items.count { on(it, now.zone) == null }
        return "${items.size}. Next: ${(if (ChronoUnit.DAYS.between(now.toLocalDate(), d) < 7) near else far).format(d)}, ${first.one?.let(::title) ?: first.shut.ifEmpty { first.row!!.title }}" + if (none == 0) "" else ". $none without a day"
    }

    /** "in 43 min", "in 3 h", or "now". */
    fun until(at: Instant, now: Instant): String {
        val m = ChronoUnit.MINUTES.between(now, at)
        return when { m < 1 -> "now"; m < 60 -> "in $m min"; m < 24 * 60 -> "in ${m / 60} h" + (if (m % 60 == 0L || m >= 180) "" else " ${m % 60} min"); else -> "in ${m / (24 * 60)} days" }
    }

    /** A booking as the home screen says it, [from] when [until] when, such as "11:30 Pick-up" or "Tomorrow 06:00 Flight". Never a name, a place or a number. */
    data class Next(val kind: String, val time: String, val tomorrow: Boolean, val from: Instant, val until: Instant, /** When it is time to go. */ val go: Instant = from) { val words: String get() = listOf(if (tomorrow) "Tomorrow" else "", time, kind).filter { it.isNotEmpty() }.joinToString(" ") }
    /** What the home screen says one after the other, so that it goes on by itself: each booking from when it is the card until it is past or gives way, with its day in the words before midnight. */
    fun glances(all: List<Ahead.One>, now: Instant, zone: ZoneId): List<Next> = all.filter { !it.card.closed && !it.card.cancelled }.sortedWith(inTime(zone)).flatMap { o ->
        val day = day(o, zone); val midnight = day.atStartOfDay(zone).toInstant(); val from = maxOf(minOf(o.card.comes(zone), o.alert), day.minusDays(1).atStartOfDay(zone).toInstant()); val end = until(o, all)
        fun one(tomorrow: Boolean, a: Instant, z: Instant) = Next(kind(o), o.card.time ?: o.card.times.firstOrNull().orEmpty(), tomorrow, a, z, o.alert)
        listOf(one(true, from, minOf(midnight, end)), one(false, maxOf(from, midnight), end)).filter { it.from < it.until && now < it.until }
    }.take(12)
    fun glance(all: List<Next>, now: Instant): Next? = all.firstOrNull { it.from <= now && now < it.until }
    /** The same with the [parcels] of today: one of them stands before a booking whose time to go has not come. */
    fun glance(all: List<Next>, parcels: List<Next>, now: Instant): Next? { val b = glance(all, now); val p = glance(parcels, now); return if (p == null || b != null && b.go <= now) b else p }

    private fun kind(o: Ahead.One): String {
        val end = o.card.role == "end"
        return if (o.hidden) "Appointment" else when (o.card.legType) {
            Leg.CAR -> if (o.card.asks) "Rental car" else if (end) "Return" else "Pick-up"; Leg.STAY -> if (end) "Check-out" else "Check-in"
            in Leg.ways if o.card.boarding -> "Boarding"; Leg.FLIGHT -> "Flight"; Leg.TRAIN -> "Train"; Leg.BUS -> "Bus"; Leg.BOAT -> "Boat"; Leg.TABLE -> "Table"; Leg.EVENT -> "Event"
            else -> "Appointment"
        }
    }

    const val ORDER = "The person's list by day in the app, first thing first:"
    /** The list for the answer to "what is next", in its order, one line for each, also for what the display hides. At most [most] lines. */
    fun lines(b: Board, now: ZonedDateTime, most: Int = 12): List<String> {
        fun one(p: Part, i: Item): String {
            val o = i.one ?: return "- ${group(p)}: " + i.row!!.let { r -> listOf(r.title, r.whenText, if (r.kind == ActionKind.PICKUP) r.fromText else "").filter { it.isNotEmpty() }.joinToString(", ") }
            val c = o.card; val d = day(o, now.zone)
            return "- ${group(p)}: " + listOf(if (p == Part.LATER || p == Part.WRONG) far.format(d) else "", c.clock, c.title).filter { it.isNotEmpty() }.joinToString(" ")
        }
        return b.sections.filter { it.part != Part.EARLIER }.flatMap { s -> s.items.map { one(s.part, it) } }.take(most)
    }
    private fun group(p: Part) = if (p == Part.NOW) "Now" else p.title
}
