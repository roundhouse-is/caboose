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
    val stopped: Boolean = false,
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
)

data class FolderHome(val rows: List<FolderItem>, val allFolders: Int, val moreNeed: Int, val closed: Int = 0, val countLine: String = "")
data class FolderGroup(val key: String, val title: String, val rows: List<FolderItem>)

/** Which folders show on Chats and how the Folders page groups them. The same rule on both phones. */
object FolderShelfRules {
    /** All that a locked folder says of what is in it, however much that is. */
    const val ONE_TODAY = "1 thing today"
    const val ONE_TOMORROW = "1 thing tomorrow"
    const val ONE_LATER = "1 thing later"
    private fun open(f: FolderItem) = f.state != "closed" && !f.order

    /** 0 for a folder with something today, 1..6 for a folder that needs the person, null for one that does not. */
    fun rank(f: FolderItem, today: String): Int? {
        if (!open(f)) return null
        if (f.todayCount > 0) return 0
        if (f.locked) return null
        val n = f.next
        if (n != null) {
            val due = n.due
            val passed = due != null && LocalDate.parse(due).isBefore(LocalDate.parse(today))
            if (n.yours) return when {
                due != null && passed -> 1
                due != null -> 2
                else -> 3
            }
            if (!n.yours && due != null && passed) return 4
        }
        if (f.newMails > 0) return 5
        if (f.stopped && !f.busy) return 6
        return null
    }

    private fun needsOrder(today: String): Comparator<FolderItem> = Comparator { a, b ->
        val ra = rank(a, today) ?: 99
        val rb = rank(b, today) ?: 99
        if (ra != rb) return@Comparator ra - rb
        val by: Int = when (ra) {
            1, 2, 4 -> (a.next?.due.orEmpty()).compareTo(b.next?.due.orEmpty())
            3 -> a.stepAt.compareTo(b.stepAt)
            5 -> b.newMailAt.compareTo(a.newMailAt)
            else -> b.activity.compareTo(a.activity)
        }
        if (by != 0) by else a.id.compareTo(b.id)
    }

    private fun newest(a: FolderItem, b: FolderItem) = if (a.activity != b.activity) b.activity.compareTo(a.activity) else a.id.compareTo(b.id)

    fun home(folders: List<FolderItem>, today: String, big: Boolean, inTurn: Set<String> = emptySet()): FolderHome {
        val usable = folders.filter { !it.order }
        val opens = usable.filter { open(it) }
        val closed = usable.filter { it.state == "closed" }
        val needs = opens.filter { rank(it, today) != null }.sortedWith(needsOrder(today))
        val rest = opens.filter { rank(it, today) == null }.sortedWith(::newest)
        val ordered = needs + rest
        val cap = if (big) 2 else 3
        val selected = if (opens.size <= cap + 1 && closed.isEmpty()) ordered else ordered.take(cap)
        val drawn = selected.filter { it.id !in inTurn }
        val total = usable.size
        val all = if (total > drawn.size) total else 0
        val more = opens.filter { o -> rank(o, today) != null && selected.none { it.id == o.id } && o.id !in inTurn }.size
        val closedCount = closed.size
        val count = if (all == 0) "" else buildList {
            add(total.toString())
            if (more > 0) add("$more need${if (more == 1) "s" else ""} you")
            if (closedCount > 0) add("$closedCount closed")
        }.joinToString(", ")
        return FolderHome(drawn, all, more, closedCount, count)
    }

    fun page(folders: List<FolderItem>, today: String): List<FolderGroup> {
        val usable = folders.filter { !it.order }
        val opens = usable.filter { open(it) }
        val needs = opens.filter { rank(it, today) != null }.sortedWith(needsOrder(today))
        val rest = opens.filter { rank(it, today) == null }.sortedWith(::newest)
        val closed = usable.filter { it.state == "closed" }.sortedWith(::newest)
        return listOfNotNull(
            needs.takeIf { it.isNotEmpty() }?.let { FolderGroup("needs", "Needs you \u00b7 ${it.size}", it) },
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

    /** Where a folder stands, in one line. The year is left out in the current year and the day short at the largest text. */
    fun stands(f: FolderItem, today: String, short: Boolean): String {
        if (f.locked) return if (f.todayCount > 0) ONE_TODAY else ""
        if (f.state != "closed" && f.todayCount > 0) return if (f.todayCount == 1) ONE_TODAY else "${f.todayCount} things today"
        val now = date(today)
        if (f.state == "closed") return closedLine(f, now)
        if (f.line.isNotEmpty()) return f.line
        val n = f.next
        if (n != null) {
            val whose = if (n.yours) "Your turn" else "Their turn"
            val due = n.due
            if (due != null) {
                val d = date(due)
                return whose + (if (d.isBefore(now)) ", was due " else ", by ") + label(d, now, short, weekday = true)
            }
            return whose
        }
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
