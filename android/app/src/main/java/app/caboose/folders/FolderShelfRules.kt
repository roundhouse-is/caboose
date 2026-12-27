package app.caboose.folders

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

data class FolderNext(val yours: Boolean, val due: String? = null)

/** One folder as the shelf and the folders page see it. */
data class FolderItem(
    val id: String,
    val name: String,
    val state: String = "kept",
    val locked: Boolean = false,
    val order: Boolean = false,
    val next: FolderNext? = null,
    val activity: Long = 0,
    val newMails: Int = 0,
    val newMailAt: Long = 0,
    val stepAt: Long = 0,
    val lastMail: String? = null,
    val busy: Boolean = false,
    val stop: FolderStop? = null,
    val changed: String? = null,
    val kind: String = "",
    val tripFrom: String? = null,
    val tripTo: String? = null,
    val orders: Int = 0,
    val mails: Int = 0,
    val tripClosed: Boolean = false,
    val refunded: Boolean = false,
    val closedOn: String? = null,
    val todayCount: Int = 0,
    /** What the folder says of itself, in place of its turn, mail and last change. */
    val line: String = "",
    /** When a look at every mailbox last went through. 0 for a folder that only asks some of them. */
    val lookedAt: Long = 0,
)

/** A mailbox that wants a sign-in, by its name on the screen. */
data class FolderBox(val id: String, val name: String)

/** What a mailbox or the server wants of the person. It is said once above the folders that wait for it. [box] is the mailbox to sign in to. */
data class FolderFault(val words: String, val action: String, val box: String = "")

data class FolderHome(
    val rows: List<FolderItem>, val allFolders: Int, val moreNeed: Int, val closed: Int = 0, val countLine: String = "",
    val moreNew: Int = 0,
    /** Without the closed ones, for a line that has no room for all. */
    val countShort: String = "",
    val faults: List<FolderFault> = emptyList(),
)
/** [faults] stand first in the group "needs", and its title counts them. */
data class FolderGroup(val key: String, val title: String, val rows: List<FolderItem>, val faults: List<FolderFault> = emptyList())

/** Which folders show on Chats and how the Folders page groups them. The same rule on both phones. */
object FolderShelfRules {
    /** All that a locked folder says of what is in it, however much that is. */
    const val ONE_TODAY = "1 thing today"
    const val ONE_TOMORROW = "1 thing tomorrow"
    const val ONE_LATER = "1 thing later"
    private const val SOON_DAYS = 7
    private const val HALF_YEAR = 183L
    /** As many faults stand above the folders. The others are one line, see [moreFaults]. */
    const val FAULTS_SHOWN = 2
    const val SIGN_IN = "Sign in"
    const val CONNECTIONS = "Connections"
    const val SETTINGS = "Settings"
    fun moreFaults(all: List<FolderFault>): String = (all.size - FAULTS_SHOWN).let { if (it > 0) "and $it more" else "" }
    private fun open(f: FolderItem) = f.state != "closed" && !f.order

    /** Mail since the last visit. A locked folder does not say so. */
    fun isNew(f: FolderItem): Boolean = open(f) && !f.locked && f.newMails > 0

    private fun overdue(n: FolderNext, today: String) = n.due != null && date(n.due).isBefore(date(today))

    /** The look of this folder alone stopped, and only the person can help. One that is tried again by itself is not that. */
    private fun stuck(f: FolderItem) = f.stop?.let { it.needs && !it.shared } == true

    /**
     * What the mailboxes and the server want, each once, the server first. A locked folder adds nothing. When a look at every mailbox went
     * through since a folder was kept from them, they answer, so that is a fault of the folder alone.
     */
    fun faults(folders: List<FolderItem>, today: String): List<FolderFault> {
        val all = own(folders).filter { open(it) && !it.locked }.mapNotNull { it.stop }; val stops = all.filter { it.needs && it.shared }
        fun of(why: String) = stops.filter { it.why == why }.minByOrNull { it.since }
        val server = of(LookStop.SERVICE) ?: of(LookStop.KEY) ?: of(LookStop.SERVER)
        val boxes = all.filter { it.why != LookStop.MAIL }.flatMap { s -> s.boxes.ifEmpty { if (s.why == LookStop.SIGN_IN) listOf(FolderBox("", s.who)) else emptyList() } }
        val known = boxes.filter { it.id.isNotEmpty() }
        val silent = stops.filter { it.why == LookStop.MAIL }; val named = silent.flatMap { it.boxes }.distinct().filter { b -> known.none { it.id == b.id } }.sortedWith(compareBy({ it.name }, { it.id }))
        val mail = named.map { b -> silent.filter { b in it.boxes }.minBy { it.since }.copy(boxes = listOf(b)) }.ifEmpty { listOfNotNull(silent.filter { it.boxes.isEmpty() }.minByOrNull { it.since }) }
        return listOfNotNull(server?.let { FolderFault(faultWords(it, date(today)), SETTINGS) }) +
            (known + boxes.filter { b -> b.id.isEmpty() && known.none { it.name == b.name } }).distinct().sortedWith(compareBy({ it.name }, { it.id })).map { FolderFault("${it.name} needs you to sign in again.", SIGN_IN, it.id) } +
            mail.map { FolderFault(faultWords(it, date(today)), CONNECTIONS) }
    }

    private fun own(folders: List<FolderItem>): List<FolderItem> {
        val answered = folders.filter { open(it) && !it.locked }.maxOfOrNull { it.lookedAt } ?: 0L
        return folders.map { f -> if (f.stop?.why == LookStop.MAIL && f.stop.needs && answered > f.stop.first) f.copy(stop = f.stop.copy(why = LookStop.OTHER)) else f }
    }

    /** Something is wanted of the person: today, a step of their own, one overdue at the other side, or a look of this folder that only they can help. New mail alone is not that. */
    fun needs(f: FolderItem, today: String): Boolean = open(f) &&
        (f.todayCount > 0 || !f.locked && (f.next?.let { it.yours || overdue(it, today) } == true || stuck(f)))

    /** The place in the order, 0 first, of a folder that needs the person or has new mail. Null for one that does not. */
    fun rank(f: FolderItem, today: String): Int? {
        if (f.todayCount > 0 && open(f)) return 0
        val n = f.next?.takeIf { needs(f, today) }
        if (n?.yours == true && n.due != null && overdue(n, today)) return 1
        if (needs(f, today) && stuck(f)) return 2
        if (n?.yours == true && n.due != null && ChronoUnit.DAYS.between(date(today), date(n.due)) <= SOON_DAYS) return 3
        return when {
            isNew(f) -> 4
            !needs(f, today) -> null
            n?.yours == true -> if (n.due != null) 5 else 6
            else -> 7
        }
    }

    private fun wantedOrder(today: String): Comparator<FolderItem> = Comparator { a, b ->
        val ra = rank(a, today) ?: 99
        val rb = rank(b, today) ?: 99
        if (ra != rb) return@Comparator ra - rb
        val by: Int = when (ra) {
            1, 3, 5, 7 -> (a.next?.due.orEmpty()).compareTo(b.next?.due.orEmpty())
            4 -> b.newMailAt.compareTo(a.newMailAt)
            6 -> a.stepAt.compareTo(b.stepAt)
            else -> b.activity.compareTo(a.activity)
        }
        if (by != 0) by else a.id.compareTo(b.id)
    }

    private fun newest(a: FolderItem, b: FolderItem) = if (a.activity != b.activity) b.activity.compareTo(a.activity) else a.id.compareTo(b.id)

    fun home(folders: List<FolderItem>, today: String, big: Boolean, inTurn: Set<String> = emptySet()): FolderHome {
        val usable = own(folders).filter { !it.order }
        val opens = usable.filter { open(it) }
        val closed = usable.filter { it.state == "closed" }
        val wanted = opens.filter { rank(it, today) != null }.sortedWith(wantedOrder(today))
        val rest = opens.filter { rank(it, today) == null }.sortedWith(::newest)
        val ordered = wanted + rest
        val cap = if (big) 2 else 3
        val selected = if (opens.size <= cap + 1 && closed.isEmpty()) ordered else ordered.take(cap)
        val drawn = selected.filter { it.id !in inTurn }
        val total = usable.size
        val all = if (total > drawn.size) total else 0
        val left = opens.filter { o -> selected.none { it.id == o.id } && o.id !in inTurn }
        val more = left.count { needs(it, today) }
        val moreNew = left.count { isNew(it) && !needs(it, today) }
        val closedCount = closed.size
        val short = if (all == 0) "" else listOfNotNull(
            total.toString(),
            if (more > 0) "$more need${if (more == 1) "s" else ""} you" else null,
            if (moreNew > 0) "$moreNew with new mail" else null,
        ).joinToString(", ")
        val count = if (all > 0 && closedCount > 0) "$short, $closedCount closed" else short
        return FolderHome(drawn, all, more, closedCount, count, moreNew, short, faults(folders, today))
    }

    fun page(folders: List<FolderItem>, today: String): List<FolderGroup> {
        val usable = own(folders).filter { !it.order }
        val faults = faults(folders, today)
        val opens = usable.filter { open(it) }
        val (needs, new) = opens.filter { rank(it, today) != null }.sortedWith(wantedOrder(today)).partition { needs(it, today) }
        val rest = opens.filter { rank(it, today) == null }.sortedWith(::newest)
        val closed = usable.filter { it.state == "closed" }.sortedWith(::newest)
        return listOfNotNull(
            needs.takeIf { it.isNotEmpty() || faults.isNotEmpty() }?.let { FolderGroup("needs", "Needs you \u00b7 ${it.size + faults.size}", it, faults) },
            new.takeIf { it.isNotEmpty() }?.let { FolderGroup("new", "New mail \u00b7 ${it.size}", it) },
            rest.takeIf { it.isNotEmpty() }?.let { FolderGroup("open", "Open \u00b7 ${it.size}", it) },
            closed.takeIf { it.isNotEmpty() }?.let { FolderGroup("closed", "Closed \u00b7 ${it.size}", it) },
        )
    }

    /**
     * How many things of a folder fall on [today]: bookings that begin, arrive, are given back or left on it, each once, appointments,
     * deliveries, asks and deadlines, never a step.
     */
    fun todayCount(state: FolderState, today: LocalDate): Int {
        val day = today.toString()
        val current = state.timeline.filter { !it.gone && it.replacedBy == null }
        // The bookings as all their mails tell them. One without a place is not in the trip, and still counts.
        val folded = FolderTrip.of(state, java.time.ZoneId.systemDefault(), least = 1)?.stops.orEmpty().associateBy { it.entry.id }
        fun time(e: FolderEntry) = FolderCheck.time(e.value)?.toString()
        val plans = ArrayList<Triple<FolderEntry, Leg, LocalDate>>()
        for (e in current) {
            if (e.kind != Leg.KIND) continue
            val l = folded[e.id]?.leg ?: state.leg(e) ?: continue
            val start = FolderCheck.date(e.value) ?: continue
            val ends = (l.moves || l.type == Leg.STAY || l.type == Leg.CAR) && FolderCheck.date(l.end) == today
            // What the person closed is no thing of today any more.
            val begins = start == today && l.part != Leg.END && !closed(state, e, l, false, start)
            if (l.cancelled || !begins && !(ends && !closed(state, e, l, true, today))) continue
            if (plans.none { (p, pl, day) -> BookingTerms.oneVisit(p, e) || !BookingTerms.apart(p, e) && BookingTerms.sameMoment(pl, day, time(p), p.words, l, start, time(e), e.words) }) plans += Triple(e, l, start)
        }
        val others = current.count { e ->
            when (e.kind) {
                "appointment", "expect", "act", "deadline", "event" -> (FolderCheck.date(e.value) ?: FolderCheck.date(e.due))?.toString() == day
                else -> false
            }
        }
        return plans.size + others
    }

    private fun closed(state: FolderState, e: FolderEntry, l: Leg, ends: Boolean, day: LocalDate): Boolean {
        val role = if (ends) (if (l.moves) return false else "end") else if (l.moves) "departure" else "start"
        val time = (if (ends) FolderCheck.time(l.end) else FolderCheck.time(e.value))?.toString()
        return state.closings.any { it.holds(role, l, day, time, e.words, state.chain(e).map { x -> x.id }) }
    }

    private fun date(s: String): LocalDate = LocalDate.parse(s)
    private fun label(d: LocalDate, today: LocalDate, short: Boolean, weekday: Boolean): String {
        val pattern = (if (weekday) (if (short) "EEE d MMM" else "EEEE d MMMM") else (if (short) "d MMM" else "d MMMM")) + if (d.year != today.year) " yyyy" else ""
        return d.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))
    }

    private fun shortDay(d: LocalDate, now: LocalDate): String {
        val year = if (d.year != now.year) " ${d.year}" else ""
        return "${d.dayOfMonth} ${d.format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH))}$year"
    }

    private fun closedLine(f: FolderItem, now: LocalDate): String {
        if (f.tripClosed) return "Closed after the trip"
        if (f.refunded) return "Closed, refund received"
        val cd = f.closedOn?.takeIf { it.isNotBlank() }?.let { FolderCheck.date(it) }
        if (cd != null) return "Closed " + shortDay(cd, now)
        val lm = f.lastMail?.takeIf { it.isNotBlank() }?.let { FolderCheck.date(it) }
        if (lm != null) return "Closed, last mail " + shortDay(lm, now)
        val ch = f.changed?.takeIf { it.isNotBlank() }?.let { FolderCheck.date(it) }
        if (ch != null) return "Closed, changed " + shortDay(ch, now)
        return "Closed"
    }

    fun newMails(n: Int): String = if (n == 1) "New mail" else "$n new mails"

    /** Whose turn it is. After [joined] words it goes on in their sentence, with no weekday, and with no year for a day within half a year. */
    private fun turn(n: FolderNext, now: LocalDate, short: Boolean, joined: Boolean): String {
        val whose = (if (n.yours) "Your turn" else "Their turn").let { if (joined) it.replaceFirstChar(Char::lowercase) else it }
        val d = n.due?.let(::date) ?: return whose
        return whose + (if (joined) " " else ", ") + (if (d.isBefore(now)) "was due " else "by ") + label(d, if (joined && ChronoUnit.DAYS.between(now, d) in 0..HALF_YEAR) d else now, short, weekday = !joined)
    }

    private fun faultWords(s: FolderStop, now: LocalDate): String {
        val since = FolderCheck.date(s.since)?.let { " since " + label(it, now, short = true, weekday = false) }.orEmpty()
        return when (s.why) {
            LookStop.SIGN_IN -> "${s.who} needs you to sign in again."
            LookStop.SERVICE -> "Your server needs you to sign in again."
            LookStop.KEY -> "Your server refused the key."
            LookStop.SERVER -> "Your server has not answered$since."
            LookStop.MAIL -> when (s.boxes.size) {
                0 -> "Your mailbox has not answered$since."
                1 -> "${s.boxes[0].name} has not answered$since."
                else -> "${s.boxes[0].name} and ${s.boxes.size - 1} more have not answered$since."
            }
            else -> "Not read to the end$since. Open it to see why."
        }
    }

    /** What only the person can help with: the reason, and what to do. For a row with no button beside it. */
    private fun stuckWords(s: FolderStop, now: LocalDate): String = faultWords(s, now) + when (s.why) {
        LookStop.SERVICE, LookStop.KEY, LookStop.SERVER -> " See Settings."
        LookStop.MAIL -> " See Connections."
        else -> ""
    }

    /**
     * Where a folder stands, and what stopped its look. A step of the person, today or one overdue goes first, and the fault is never left out.
     * A look that is tried again by itself says that after where the matter stands. With [above] the fault of a mailbox or the server stands
     * over the rows, see [faults], and the row only says what waits for it.
     */
    fun stands(f: FolderItem, today: String, short: Boolean, above: Boolean = false): String {
        val s = f.stop
        if (s == null || !open(f) || f.locked) return standing(f, today, short)
        fun and(more: String) = standing(f, today, short).trimEnd('.') + ". " + more
        if (!s.needs) return and(if (!s.ofMail) "Still reading" else if (isNew(f) && f.next == null) "Still looking for more" else "Still looking for new mails")
        if (above && s.shared) return and(if (!s.ofMail) "Not read for now" else if (isNew(f)) "No more for now" else "No new mails for now")
        val words = stuckWords(s, date(today))
        return if (f.todayCount > 0 || f.next?.let { it.yours || overdue(it, today) } == true) and(words)
            else if (isNew(f)) newMails(f.newMails) + ". " + words else words
    }

    /** Why a folder stands where it does, then where the matter stands, in one line. The year is left out in the current year and the day short at the largest text. */
    private fun standing(f: FolderItem, today: String, short: Boolean): String {
        if (f.locked) return if (f.todayCount > 0) ONE_TODAY else ""
        val now = date(today)
        if (f.state == "closed") return closedLine(f, now)
        val new = if (isNew(f)) newMails(f.newMails) else ""
        val n = f.next
        if (f.todayCount > 0) return (if (f.todayCount == 1) ONE_TODAY else "${f.todayCount} things today") + (if (new.isEmpty()) "" else ", ${new.replaceFirstChar(Char::lowercase)}")
        if (new.isNotEmpty()) return new + (n?.let { ", " + turn(it, now, short, joined = true) } ?: "")
        if (f.line.isNotEmpty()) return f.line
        if (n != null) return turn(n, now, short, joined = false)
        val lm = f.lastMail?.takeIf { it.isNotBlank() }
        val ch = f.changed?.takeIf { it.isNotBlank() }
        if (lm != null && (ch == null || !date(ch).isAfter(date(lm)))) return "Mail " + mailDay(date(lm), now, short)
        if (ch != null) return "Changed " + changedDay(date(ch), now, short)
        return kind(f, now)
    }

    private fun mailDay(d: LocalDate, now: LocalDate, short: Boolean): String {
        val off = ChronoUnit.DAYS.between(d, now)
        return when {
            off == 0L -> "today"
            off in 1..6 -> "on " + d.format(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH))
            else -> "on " + label(d, now, short = short, weekday = false)
        }
    }

    private fun changedDay(d: LocalDate, now: LocalDate, short: Boolean): String {
        val off = ChronoUnit.DAYS.between(d, now)
        return when {
            off <= 0L -> "today"
            off == 1L -> "yesterday"
            off < 7L -> "$off days ago"
            else -> "on " + label(d, now, short = short, weekday = false)
        }
    }

    private fun kind(f: FolderItem, now: LocalDate): String = when (f.kind.lowercase()) {
        "trip" -> {
            val a = f.tripFrom?.let { FolderCheck.date(it) }
            val b = f.tripTo?.let { FolderCheck.date(it) } ?: a
            if (a == null) "Trip" else "Trip, " + span(a, b ?: a, now)
        }
        "shopping" -> if (f.orders > 0) "Your shopping, ${f.orders} order${if (f.orders == 1) "" else "s"}" else "Your shopping"
        "health" -> "Your health"
        "bills" -> "Your bills"
        else -> if (f.mails > 0) "Folder, ${f.mails} mail${if (f.mails == 1) "" else "s"}" else "No mail yet"
    }

    private fun span(a: LocalDate, b: LocalDate, now: LocalDate): String {
        fun d(x: LocalDate) = x.dayOfMonth.toString() + " " + x.format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH))
        val year = if (b.year != now.year) " ${b.year}" else ""
        return when {
            a == b -> d(a) + year
            a.year == b.year && a.month == b.month -> "${a.dayOfMonth} to ${d(b)}$year"
            else -> "${d(a)} to ${d(b)}$year"
        }
    }
}
